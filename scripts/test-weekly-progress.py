"""Issue #123: isolated PostgreSQL + HTTP weekly progress integration tests."""
import argparse
import importlib.util
import json
import os
import subprocess
import sys
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("database", ROOT / "scripts/test-data-model.py")
db = importlib.util.module_from_spec(spec)
spec.loader.exec_module(db)
db.PROJECT = f"habitraid-week-test-{uuid4().hex[:8]}"
ARTIFACTS = ROOT / "artifacts/weekly-progress"
CASES = []
EVIDENCE = []


def check(value, message):
    if not value:
        raise AssertionError(message)


def passed(name):
    CASES.append(name)
    print("PASS " + name, flush=True)


def request(path, token=None, expected=200, payload=None, method=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    req = Request(db.BASE_URL + "/api/v1/" + path,
                  json.dumps(payload).encode() if payload is not None else None, headers, method=method)
    try:
        response = build_opener(ProxyHandler({})).open(req, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        body = response.read().decode()
        check(response.status == expected, f"{path}: {response.status}, expected {expected}: {body}")
        if expected == 401:
            check(not body, "401 exposed data")
        return json.loads(body) if body else None


def account():
    data = dict(email=f"week-{uuid4().hex}@example.test", password="ValidPass123", code="042731")
    db.seed_code(data["email"], data["code"], write_sql=db.sql, key=db.ENV["RESEND_API_KEY"])
    aid = request("auth/register", expected=201, payload=data)["id"]
    return aid, request("auth/login", payload=data)["accessToken"]


def habit(token, name):
    return request("habits", token, 201, dict(name=name, requestId=str(uuid4())))["id"]


def save_plan(token, hid, version, target):
    return request(f"habits/{hid}/check-in-plan", token, payload=dict(requestId=str(uuid4()),
                   expectedVersion=version, method="count", weeklyTargetDays=target,
                   targetCount=10, unit="pages"), method="PUT")


def read(hid, token, anchor=None):
    return request(f"habits/{hid}/weekly-progress" + (f"?date={anchor}" if anchor else ""), token)


def verify(hid, aid, token, anchor=None):
    actual = read(hid, token, anchor)
    today = date.fromisoformat(actual["today"])
    day = anchor or today
    start = day - timedelta(days=day.weekday())
    end = start + timedelta(days=7)
    current = today - timedelta(days=today.weekday())
    cutoff = '"CreatedAtUtc" <= now()' if start == current else f'''"CreatedAtUtc" < '{end}T00:00:00+08:00'::timestamptz'''
    plan = json.loads(db.sql(f'''SELECT COALESCE((SELECT json_build_object('version', "Version", 'target', "WeeklyTargetDays")
        FROM "CheckInPlans" WHERE "HabitId" = '{hid}' AND {cutoff} ORDER BY "Version" DESC LIMIT 1), 'null');'''))
    dates = json.loads(db.sql(f'''SELECT COALESCE(json_agg(d), '[]') FROM (SELECT DISTINCT "CheckInDate" AS date
        FROM "DailyCheckIns" WHERE "AccountId" = '{aid}' AND "HabitId" = '{hid}' AND "Status" = 'Valid'
        AND "CheckInDate" >= '{start}' AND "CheckInDate" < '{end}' AND "CheckInDate" <= '{today}') d;'''))
    achieved = len(dates)
    target = plan["target"] if plan else None
    expected = dict(habitId=hid, start=str(start), endExclusive=str(end), timeZone="Asia/Shanghai",
                    planVersion=plan["version"] if plan else None, targetDays=target, achievedDays=achieved,
                    targetMet=target is not None and achieved >= target, today=str(today),
                    todayAchieved=any(d["date"] == str(today) for d in dates))
    check(actual == expected, f"SQL/API mismatch: {actual} vs {expected}")
    EVIDENCE.append(dict(requestDate=str(day), response=actual, databaseDates=dates, databasePlan=plan))
    return actual


def checks():
    aid, owner = account()
    _, other = account()
    hid = habit(owner, "Weekly reading")
    path = f"habits/{hid}/weekly-progress"
    for token in (None, "invalid-token"):
        request(path, token, 401)
    request(path, other, 404)
    request(f"habits/{uuid4()}/weekly-progress", owner, 404)
    passed("authorization-and-ownership")
    empty = verify(hid, aid, owner)
    check(empty["targetDays"] is None and empty["achievedDays"] == 0 and not empty["targetMet"], "Unset goal")
    passed("unconfigured-plan-empty-progress")
    p = save_plan(owner, hid, 1, 3)
    check(verify(hid, aid, owner)["targetDays"] == 3, "Goal not readable")
    body = dict(requestId=str(uuid4()), planVersion=p["version"], count=12, unit="pages")
    accepted = request(f"habits/{hid}/check-ins", owner, 201, body)
    today = date.fromisoformat(accepted["checkInDate"])
    start = today - timedelta(days=today.weekday())
    prev = start - timedelta(days=7)
    before = verify(hid, aid, owner)
    check(before["achievedDays"] == 1 and before["todayAchieved"], "Today not achieved")
    request(f"habits/{hid}/check-ins", owner, payload=body)
    request(f"habits/{hid}/check-ins", owner, 409, {**body, "requestId": str(uuid4())})
    check(verify(hid, aid, owner) == before, "Replay increased progress")
    passed("real-submission-today-and-same-day-retry")

    # Seed historical dates from a real submission; these are isolated test rows.
    db.sql(f'''UPDATE "Habits" SET "CreatedAtUtc" = '{prev - timedelta(days=15)}T00:00:00Z' WHERE "Id" = '{hid}';
        UPDATE "CheckInPlans" SET "CreatedAtUtc" = '{prev - timedelta(days=14)}T00:00:00Z'
        WHERE "HabitId" = '{hid}' AND "Version" = 1;
        UPDATE "CheckInPlans" SET "CreatedAtUtc" = '{prev - timedelta(days=1)}T12:00:00Z'
        WHERE "HabitId" = '{hid}' AND "Version" = 2;''')
    def clone(day, status="Valid"):
        db.sql(f'''INSERT INTO "DailyCheckIns"
            SELECT (jsonb_populate_record(NULL::"DailyCheckIns", to_jsonb(d) || jsonb_build_object(
                'Id', '{uuid4()}', 'RequestId', '{uuid4()}', 'CheckInDate', '{day}',
                'SubmittedAtUtc', '{day}T12:00:00Z', 'Status', '{status}'))).*
            FROM "DailyCheckIns" d WHERE "Id" = '{accepted["id"]}';''')
    clone(prev)
    clone(prev + timedelta(days=2))
    clone(prev, "Withdrawn")
    clone(prev + timedelta(days=3), "Withdrawn")
    old = verify(hid, aid, owner, prev)
    check((old["achievedDays"], old["targetDays"]) == (2, 3) and not old["todayAchieved"], "Expected historical 2/3")
    check(verify(hid, aid, owner, prev + timedelta(days=6)) == old, "Sunday selected wrong week")
    passed("historical-two-of-three-and-withdrawn-exclusion")
    new_plan = save_plan(owner, hid, 2, 4)
    current = verify(hid, aid, owner)
    check((current["targetDays"], current["planVersion"], current["achievedDays"]) == (4, 3, 1), "Midweek edit")
    check(verify(hid, aid, owner, prev) == old, "Edit rewrote previous week")
    passed("goal-edit-immediate-current-week-historical-goal-preserved")
    clone(prev + timedelta(days=4))
    met = verify(hid, aid, owner, prev)
    check(met["targetMet"] and met["achievedDays"] == 3, "Historical target not reached")
    passed("historical-target-met")
    db.sql(f'''UPDATE "DailyCheckIns" SET "Status" = 'Withdrawn' WHERE "Id" = '{accepted["id"]}';''')
    cleared = verify(hid, aid, owner)
    check(cleared["achievedDays"] == 0 and not cleared["todayAchieved"], "Withdrawal not excluded")
    passed("current-week-and-today-recomputed-from-valid-records")
    ancient = verify(hid, aid, owner, prev - timedelta(days=21))
    check(ancient["planVersion"] is None and ancient["targetDays"] is None, "No-plan historical week")
    passed("week-before-first-plan-empty-null-goal")
    for value in ("bad-date", "2026-02-30", "9999-12-31", str(start + timedelta(days=7))):
        request(path + "?date=" + value, owner, 400)
    # Future day within current week still selects the current week.
    verify(hid, aid, owner, start + timedelta(days=6))
    passed("invalid-dates-future-weeks-and-current-sunday")
    # Freeze all relevant rows and verify reads perform no updates.
    def snapshot():
        return db.sql('''SELECT json_build_array(
            (SELECT json_agg(t) FROM "DailyCheckIns" t),
            (SELECT json_agg(t) FROM "CheckInPlans" t),
            (SELECT json_agg(t) FROM "ActionPointAccounts" t));''')
    frozen = snapshot()
    verify(hid, aid, owner)
    verify(hid, aid, owner, prev)
    check(snapshot() == frozen, "Query modified data")
    passed("read-only-query")
    request("auth/logout", owner, 204, method="POST")
    request(path, owner, 401)
    passed("logout-rejects-old-credentials")
    env = {**os.environ, **db.ENV, "COMPOSE_PROJECT_NAME": db.PROJECT, "HABITRAID_TEST_URL": db.BASE_URL}
    subprocess.run([sys.executable, str(ROOT / "scripts/test-checkins.py")], cwd=ROOT, env=env, check=True)
    passed("existing-checkin-timer-and-transaction-regression")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image", help="Use a locally compiled API image instead of building deploy/Dockerfile")
    args = parser.parse_args()
    ARTIFACTS.mkdir(parents=True, exist_ok=True)
    if args.api_image:
        override = ARTIFACTS / "local-image.json"
        override.write_text(json.dumps({"services": {"api": {"image": args.api_image}}}))
        def compose(*items, check=True, input_text=None):
            items = [i for i in items if i != "--build"]
            if items and items[0] == "up":
                items.insert(1, "--no-build")
            return subprocess.run(["docker", "compose", "--project-name", db.PROJECT,
                "-f", "compose.yaml", "-f", "compose.data-model-test.yaml", "-f", str(override), *items],
                cwd=ROOT, env=db.ENV, input=input_text, text=True, capture_output=True, check=check)
        db.compose = compose
    report = dict(issue=123, project=db.PROJECT, status="failed", cases=CASES, apiImage=args.api_image,
                  startedAtUtc=datetime.now(timezone.utc).isoformat())
    try:
        db.start_api("--build")
        db.wait_for_api()
        checks()
        report["status"] = "passed"
    except Exception as error:
        report["error"] = str(error)
        if getattr(error, "stdout", None):
            (ARTIFACTS / "build.log").write_text(error.stdout, encoding="utf-8")
        raise
    finally:
        logs = db.compose("logs", "--no-color", check=False)
        (ARTIFACTS / "compose.log").write_text(logs.stdout + logs.stderr, encoding="utf-8")
        cleanup = db.compose("down", "-v", "--remove-orphans", check=False)
        report["cleanupExitCode"] = cleanup.returncode
        report["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
        if cleanup.returncode:
            report["status"] = "failed"
        (ARTIFACTS / "results.json").write_text(json.dumps(report, indent=2)+'\n', encoding="utf-8")
        (ARTIFACTS / "database-comparison.json").write_text(json.dumps(EVIDENCE, indent=2)+'\n', encoding="utf-8")
        check(cleanup.returncode == 0, "Test resource cleanup failed")
    print(f"Issue #123: {len(CASES)} integration groups passed.", flush=True)


if __name__ == "__main__":
    main()
