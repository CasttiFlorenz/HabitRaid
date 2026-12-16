"""Issues #51/#47: real HTTP + PostgreSQL checks in a disposable Compose project.

No external API URL is accepted: fault injection always targets our own database.
Run: python scripts/test-private-data-integrity.py
"""

import argparse
import importlib.util
import json
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4


ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("isolated_database", ROOT / "scripts/test-data-model.py")
db = importlib.util.module_from_spec(spec)
spec.loader.exec_module(db)
db.PROJECT = f"habitraid-integrity-test-{uuid4().hex[:8]}"
cases = []


def check(condition, message):
    if not condition:
        raise AssertionError(message)


def request(path, expected, payload=None, token=None):
    # A new opener has no cookie jar, default Authorization or proxy credentials.
    headers = {"Content-Type": "application/json"}
    if token is not None:
        headers["Authorization"] = f"Bearer {token}"
    req = Request(db.BASE_URL + "/api/v1/" + path,
                  data=json.dumps(payload).encode() if payload is not None else None,
                  headers=headers)
    try:
        response = build_opener(ProxyHandler({})).open(req, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        body = response.read().decode()
        check(response.status == expected,
              f"{req.get_method()} {path}: expected {expected}, got {response.status}: {body}")
        if expected == 401:
            check(not body, f"Unauthorized response exposed a body: {body}")
        return json.loads(body) if body else None


def snapshot():
    # Retain both counts and full rows, detecting updates/deletes as well as inserts.
    return json.loads(db.sql('''SELECT json_build_object(
        'habits', (SELECT COALESCE(json_agg(h ORDER BY h."Id"), '[]') FROM "Habits" h),
        'plans', (SELECT COALESCE(json_agg(p ORDER BY p."Id"), '[]') FROM "CheckInPlans" p));'''))


def record(name, before, after, **details):
    counts = lambda rows: {key: len(value) for key, value in rows.items()}
    cases.append(dict(case=name, before=before, after=after, **details))
    print(f"PASS {name}: {counts(before)} -> {counts(after)}", flush=True)


def unchanged(name, before, **details):
    after = snapshot()
    check(before == after, f"{name}: database rows changed")
    record(name, before, after, **details)


def run_checks():
    account = {"email": f"integrity-{uuid4().hex}@example.test",
               "password": "ValidPass123", "code": "042731"}
    db.seed_code(account["email"], account["code"], write_sql=db.sql, key=db.ENV["RESEND_API_KEY"])
    account_id = request("auth/register", 201, account)["id"]
    token = request("auth/login", 200, account)["accessToken"]
    check(request("auth/me", 200, token=token)["id"] == account_id, "Profile control failed")

    before = snapshot()
    check(before == {"habits": [], "plans": []}, "Test database must start empty")
    payload = {"name": "  Private daily reading  ", "requestId": str(uuid4())}
    created = request("habits", 201, payload, token)
    after = snapshot()
    check(len(after["habits"]) == len(after["plans"]) == 1, "Expected exactly one habit/plan pair")
    habit, plan = after["habits"][0], after["plans"][0]
    check(habit["Id"] == created["id"] and habit["AccountId"] == account_id
          and habit["Name"] == created["name"] == payload["name"].strip(), "Habit values differ")
    check(plan["HabitId"] == created["id"] and plan["Version"] == 1
          and plan["Method"] == "ManualConfirmation", "Initial plan is missing or incorrect")
    check(request("habits", 200, token=token) == [created], "List control failed")
    record("47-success", before, after, http_status=201)

    # Keep private data in the database so an accidentally public read cannot pass.
    for path, body in (("auth/me", None), ("habits", None),
                       ("habits", {"name": "Anonymous write", "requestId": str(uuid4())})):
        before = snapshot()
        request(path, 401, body)
        unchanged(f"51-anonymous-{'POST' if body else 'GET'}-{path}", before, http_status=401)

    for invalid in (None, "", "  ", "a", "a" * 101, "ab\0cd"):
        before = snapshot()
        result = request("habits", 400, {"name": invalid, "requestId": str(uuid4())}, token)
        check(result["errorCode"] == "invalid_habit_name", "Unexpected validation error")
        unchanged("47-invalid-name", before, http_status=400, input_name=invalid)

    # PostgreSQL sequences are not rolled back. Advancing this one proves that the
    # plan insert reached the trigger AFTER its parent habit was visible in the tx.
    db.sql('''CREATE SEQUENCE integrity_plan_attempts;
        CREATE FUNCTION integrity_fail_plan() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN
            IF NOT EXISTS (SELECT 1 FROM "Habits" WHERE "Id" = NEW."HabitId") THEN
                RAISE EXCEPTION 'integrity_parent_not_visible';
            END IF;
            PERFORM nextval('integrity_plan_attempts');
            RAISE EXCEPTION 'integrity_injected_plan_failure';
        END $$;
        CREATE TRIGGER integrity_fail_plan BEFORE INSERT ON "CheckInPlans"
        FOR EACH ROW EXECUTE FUNCTION integrity_fail_plan();''')
    retry = {"name": "Recover after failure", "requestId": str(uuid4())}
    before = snapshot()
    try:
        request("habits", 500, retry, token)
        check(db.sql("SELECT is_called AND last_value = 1 FROM integrity_plan_attempts;") == "t",
              "Plan failure trigger was not reached with a visible parent habit")
        unchanged("47-plan-write-failure", before, http_status=500, plan_insert_attempts=1)
        check(request("habits", 200, token=token) == [created], "Failed habit leaked through list")
    finally:
        db.sql('''DROP TRIGGER integrity_fail_plan ON "CheckInPlans";
            DROP FUNCTION integrity_fail_plan(); DROP SEQUENCE integrity_plan_attempts;''')

    recovered = request("habits", 201, retry, token)
    after = snapshot()
    check(len(after["habits"]) == len(after["plans"]) == 2, "Retry did not persist one pair")
    check(sum(p["HabitId"] == recovered["id"] for p in after["plans"]) == 1, "Retry plan mismatch")
    check(all(row in after[key] for key in before for row in before[key]), "Retry changed existing rows")
    record("47-retry-after-recovery", before, after, http_status=201)
    before = after
    check(request("habits", 201, retry, token) == recovered, "Replay returned a different habit")
    unchanged("47-retry-idempotent", before, http_status=201)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--report-dir", type=Path, default=ROOT / "artifacts/private-data-integrity")
    args = parser.parse_args()
    args.report_dir.mkdir(parents=True, exist_ok=True)
    report = dict(project=db.PROJECT, started_at=datetime.now(timezone.utc).isoformat(),
                  issues=[51, 47], status="failed", cases=cases)
    try:
        db.start_api("--build")
        db.wait_for_api()
        run_checks()
        report["status"] = "passed"
    except Exception as error:
        report["error"] = str(error)
        raise
    finally:
        logs = db.compose("logs", "--no-color", check=False)
        (args.report_dir / "compose.log").write_text(logs.stdout + logs.stderr, encoding="utf-8")
        cleanup = db.compose("down", "-v", "--remove-orphans", check=False)
        report["cleanup_exit_code"] = cleanup.returncode
        if cleanup.returncode:
            report["status"] = "failed"
        report["finished_at"] = datetime.now(timezone.utc).isoformat()
        (args.report_dir / "results.json").write_text(
            json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"Report: {args.report_dir / 'results.json'}", flush=True)
        check(cleanup.returncode == 0, f"Container cleanup failed: {cleanup.stderr}")
    print("Issues #51 and #47 integration checks passed.", flush=True)


if __name__ == "__main__":
    main()
