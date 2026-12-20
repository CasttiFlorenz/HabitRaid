"""Issues #103 and #174: real HTTP/SQL comparisons in disposable PostgreSQL."""
import importlib.util
import json
import os
import re
import subprocess
import sys
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("isolated", ROOT / "scripts/test-data-model.py")
db = importlib.util.module_from_spec(spec)
spec.loader.exec_module(db)
db.PROJECT = f"habitraid-query-test-{uuid4().hex[:8]}"
CASES = []
ARTIFACTS = ROOT / "artifacts/checkin-queries"


def check(condition, message):
    if not condition:
        raise AssertionError(message)


def passed(name):
    CASES.append(name)
    print(f"PASS {name}", flush=True)


def request(path, token=None, expected=200, payload=None, method=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = Request(db.BASE_URL + "/api/v1/" + path,
                  json.dumps(payload).encode() if payload is not None else None, headers, method=method)
    try:
        response = build_opener(ProxyHandler({})).open(req, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        body = response.read().decode()
        check(response.status == expected, f"{req.get_method()} {path}: {response.status}, expected {expected}: {body}")
        if expected == 401:
            check(not body, "Unauthorized response exposed data")
        return json.loads(body) if body else None


def account():
    data = {"email": f"query-{uuid4().hex}@example.test", "password": "ValidPass123", "code": "042731"}
    db.seed_code(data["email"], data["code"], write_sql=db.sql, key=db.ENV["RESEND_API_KEY"])
    aid = request("auth/register", expected=201, payload=data)["id"]
    return aid, request("auth/login", payload=data)["accessToken"]


def habit(token, name):
    return request("habits", token, 201, {"name": name, "requestId": str(uuid4())})["id"]


def plan(token, hid, version=1, timed=False):
    body = {"requestId": str(uuid4()), "expectedVersion": version, "weeklyTargetDays": 4 if timed else 3,
            "method": "timed" if timed else "count"}
    body.update({"targetDurationSeconds": 60} if timed else {"targetCount": 10})
    return request(f"habits/{hid}/check-in-plan", token, payload=body, method="PUT")


def submit(token, hid, version, timer=None):
    body = {"requestId": str(uuid4()), "planVersion": version}
    body.update({"timerId": timer} if timer else {"count": 12})
    return request(f"habits/{hid}/check-ins", token, 201, body), body


def rows(table, account_id=None):
    where = f''' WHERE "AccountId" = '{account_id}' ''' if account_id else ""
    return json.loads(db.sql(f'''SELECT COALESCE(json_agg(t), '[]') FROM (SELECT * FROM "{table}"{where}) t;'''))


def normalize(value):
    if isinstance(value, dict):
        return {k: (datetime.fromisoformat(re.sub(r"\.([0-9]+)", lambda m: m[0].ljust(7, "0"), v.replace("Z", "+00:00")))
                    if k.endswith("AtUtc") and isinstance(v, str)
                    else normalize(v)) for k, v in value.items()}
    if isinstance(value, list):
        return [normalize(v) for v in value]
    return value


def expected_detail(row, plans):
    p = next(p for p in plans if p["HabitId"] == row["HabitId"] and p["Version"] == row["PlanVersion"])
    day = date.fromisoformat(row["CheckInDate"])
    monday = day - timedelta(days=day.weekday())
    fields = ("Id", "HabitId", "PlanVersion", "CheckInDate", "SubmittedAtUtc", "Status", "Method",
              "ActualValue", "TargetValue", "Unit", "TimerId", "PointsAwarded", "RuleVersion")
    record = {key[0].lower() + key[1:]: row[key] for key in fields}
    record.update(completionRatio=row["ActualValue"] / row["TargetValue"],
                  actionPointBalance=row["BalanceAfterSubmit"],
                  week=dict(start=str(monday), endExclusive=str(monday + timedelta(days=7)),
                            targetDays=row["WeeklyTargetDays"], achievedDays=row["AchievedDaysAfterSubmit"],
                            targetMet=row["AchievedDaysAfterSubmit"] >= row["WeeklyTargetDays"]))
    return dict(checkIn=record, habitName=row["HabitName"], plan=dict(id=p["Id"], habitId=p["HabitId"], version=p["Version"],
                method=p["Method"], weeklyTargetDays=p["WeeklyTargetDays"], targetCount=p["TargetCount"],
                targetDurationSeconds=p["TargetDurationSeconds"], unit=p["TargetUnit"], effectiveAtUtc=p["CreatedAtUtc"]))


def expected_posting(row):
    fields = ("Id", "CheckInId", "Direction", "Amount", "RuleVersion", "Reason", "PostedAtUtc")
    entry = {key[0].lower() + key[1:]: row[key] for key in fields}
    entry["sourceId"] = row["CheckInId"] or row["RaidActionId"]
    if row["RaidActionId"]:
        entry.update(raidRunId=row["RaidRunId"], raidActionId=row["RaidActionId"])
    return entry


def raid_spend(account_id, token):
    squad_id = request("squads", token, 201, dict(name="Ledger fixture", description="",
                       memberLimit=5, requestId=str(uuid4())))["id"]
    preparation_id, run_id, action_id, debit_id, request_id = (uuid4() for _ in range(5))
    # No public action writer on this baseline. Use a run and debit fixture with the real allocation trigger.
    db.sql(f'''
        BEGIN;
        INSERT INTO "RaidPreparations" ("Id", "SquadId", "CurrentVersion", "IsClosed")
        VALUES ('{preparation_id}', '{squad_id}', 1, true);
        INSERT INTO "RaidPreparationVersions" ("RaidPreparationId", "Version", "RaidRuleVersionId",
            "CreatedAt", "Objective", "DurationMinutes", "Difficulty")
        SELECT '{preparation_id}', 1, "Id", now(), 'defeat-boss', 1440, 'normal'
        FROM "RaidRuleVersions" WHERE "Version" = 1;
        INSERT INTO "RaidRuns" ("Id", "RaidPreparationId", "PreparationVersion", "StartedAt",
            "EndsAt", "BossHp", "Status", "Rules", "StateVersion")
        VALUES ('{run_id}', '{preparation_id}', 1, now(), now() + interval '1 day', 20, 'Active', '{{}}', 1);
        INSERT INTO "RaidRunParticipants" ("RaidRunId", "AccountId", "MembershipId", "Contribution")
        SELECT '{run_id}', "AccountId", "Id", 4 FROM "SquadMemberships"
        WHERE "SquadId" = '{squad_id}' AND "AccountId" = '{account_id}';
        INSERT INTO "ActionPointLedgerEntries" ("Id", "AccountId", "RaidRunId", "RaidActionId", "Direction",
            "Reason", "Amount", "RuleVersion", "PostedAtUtc")
        VALUES ('{debit_id}', '{account_id}', '{run_id}', '{action_id}', 'Debit', 'RaidAction', 1, 1, now());
        INSERT INTO "RaidActions" ("Id", "RaidRunId", "AccountId", "RequestId", "Kind", "VersionBefore",
            "VersionAfter", "BossHpBefore", "BossHpAfter", "ContributionBefore", "ContributionAfter",
            "EffectAmount", "PointCost", "LedgerEntryId", "CreatedAt")
        VALUES ('{action_id}', '{run_id}', '{account_id}', '{request_id}', 'Attack', 0, 1, 24, 20, 0, 4, 4,
            1, '{debit_id}', now());
        UPDATE "ActionPointAccounts" SET "Balance" = "Balance" - 1 WHERE "AccountId" = '{account_id}';
        COMMIT;
    ''')
    return str(run_id), str(action_id), str(debit_id)


def collect(path, token, expected_rows, size=2):
    collected = []
    for page in range(1, (len(expected_rows) + size - 1) // size + 2):
        joiner = "&" if "?" in path else "?"
        response = request(f"{path}{joiner}page={page}&pageSize={size}", token)
        start = (page - 1) * size
        expected = dict(items=expected_rows[start:start + size], page=page, pageSize=size,
                        totalCount=len(expected_rows), hasMore=start + size < len(expected_rows))
        check(normalize(response) == normalize(expected), f"Pagination/SQL mismatch: {path}, page {page}")
        collected.extend(response["items"])
    check(len(collected) == len(expected_rows), "Page duplication or omission")


def checks():
    owner_id, owner = account()
    other_id, other = account()
    routes = [f"check-ins/{uuid4()}", "check-ins", "action-points/balance", "action-points/ledger"]
    for token in (None, "invalid-token"):
        for path in routes:
            request(path, token, 401)
    passed("anonymous-and-invalid-credentials-401")
    for token in (owner, other):
        check(request("action-points/balance", token) == {"balance": 0}, "New account balance")
        for path in ("check-ins", "action-points/ledger"):
            check(request(path, token) == dict(items=[], page=1, pageSize=20, totalCount=0, hasMore=False), "Empty page")
    passed("new-account-zero-balance-and-empty-pages")

    hid = habit(owner, "Historical reading")
    old_plan = plan(owner, hid)
    accepted, replay = submit(owner, hid, old_plan["version"])
    detail = request(f'check-ins/{accepted["id"]}', owner)
    check(detail["checkIn"] == accepted, "Detail differs from submission")
    check(request("check-ins", owner)["items"] == [detail], "History differs from submission")
    ledger = request("action-points/ledger", owner)["items"]
    check(len(ledger) == 1 and ledger[0]["checkInId"] == accepted["id"]
          and ledger[0]["amount"] == accepted["pointsAwarded"], "Submission/ledger mismatch")
    check(request("action-points/balance", owner)["balance"] == accepted["actionPointBalance"], "Initial balance")
    passed("submission-detail-history-ledger-and-balance-agree")
    replacement = plan(owner, hid, old_plan["version"], timed=True)
    check(request(f'check-ins/{accepted["id"]}', owner) == detail, "Plan edit rewrote history")
    check(request(f"habits/{hid}/check-in-plan", owner)["version"] == replacement["version"], "Plan edit failed")
    passed("historical-plan-and-targets-survive-count-to-timer-edit")

    # Isolated historical-date fixture permits records for two versions today.
    yesterday = date.fromisoformat(accepted["checkInDate"]) - timedelta(days=1)
    db.sql(f'''UPDATE "DailyCheckIns" SET "CheckInDate" = '{yesterday}' WHERE "Id" = '{accepted["id"]}';''')
    timer = request(f"habits/{hid}/check-in-timers", owner, 201,
                    {"requestId": str(uuid4()), "planVersion": replacement["version"]})["id"]
    db.sql(f'''UPDATE "CheckInTimers" SET "StartedAtUtc" = now() - interval '70 seconds',
               "RunningSinceUtc" = now() - interval '61 seconds' WHERE "Id" = '{timer}';''')
    timed, _ = submit(owner, hid, replacement["version"], timer)
    check(request(f'check-ins/{timed["id"]}', owner)["checkIn"] == timed, "Timed detail mismatch")
    for i in range(3):
        extra = habit(owner, f"Page fixture {i}")
        configured = plan(owner, extra)
        submit(owner, extra, configured["version"])
    other_habit = habit(other, "Other account reading")
    other_plan = plan(other, other_habit)
    other_record, _ = submit(other, other_habit, other_plan["version"])
    passed("two-accounts-count-and-timer-multiple-page-fixtures")

    # Equal times exercise the UUID tie-breaker, independently checked in SQL order.
    db.sql(f'''UPDATE "DailyCheckIns" SET "SubmittedAtUtc" = '2026-01-01T12:00:00Z' WHERE "AccountId" = '{owner_id}';
        UPDATE "ActionPointLedgerEntries" SET "PostedAtUtc" = '2026-01-01T12:00:00Z' WHERE "AccountId" = '{owner_id}';''')
    run_id, action_id, debit_id = raid_spend(owner_id, owner)
    reversed_id = timed["id"]
    # Pick an unspent credit explicitly because tied timestamps make FIFO depend on the UUID.
    consumed_id = db.sql(f'''SELECT c."CheckInId" FROM "RaidIncomeAllocations" a
        JOIN "ActionPointLedgerEntries" c ON c."Id" = a."CreditId" WHERE a."DebitId" = '{debit_id}';''')
    if reversed_id == consumed_id:
        reversed_id = accepted["id"]
    request(f"check-ins/{reversed_id}/withdraw", owner, 404, method="POST")
    # Preserve legacy reversal read coverage without reintroducing a write API.
    db.sql(f'''BEGIN;
        UPDATE "DailyCheckIns" SET "Status"='Withdrawn' WHERE "Id"='{reversed_id}';
        INSERT INTO "ActionPointLedgerEntries" ("Id","AccountId","CheckInId","Direction",
            "Reason","Amount","RuleVersion","PostedAtUtc")
        SELECT gen_random_uuid(),"AccountId","CheckInId",'Debit','CheckInWithdrawn',"Amount","RuleVersion",now()
        FROM "ActionPointLedgerEntries" WHERE "CheckInId"='{reversed_id}' AND "Direction"='Credit';
        UPDATE "ActionPointAccounts" SET "Balance"="Balance"-1 WHERE "AccountId"='{owner_id}';
        COMMIT;''')
    mixed = request("action-points/ledger", owner)["items"]
    reasons = {"CheckInCompleted": "Credit", "CheckInWithdrawn": "Debit", "RaidAction": "Debit"}
    check({p["reason"]: p["direction"] for p in mixed} == reasons and all(
        p["direction"] == reasons[p["reason"]] and p["amount"] > 0 for p in mixed), "Wrong posting direction or amount")
    raid_debit, = (p for p in mixed if p["reason"] == "RaidAction")
    check(raid_debit["id"] == debit_id and raid_debit["sourceId"] == action_id
          and raid_debit["raidActionId"] == action_id and raid_debit["raidRunId"] == run_id
          and raid_debit["checkInId"] is None, "Raid ledger source mismatch")
    reversal, = (p for p in mixed if p["reason"] == "CheckInWithdrawn")
    check(reversal["sourceId"] == reversal["checkInId"] == reversed_id, "Reversal source mismatch")
    check(all(p["id"] != debit_id for p in request("action-points/ledger", other)["items"]), "Another account saw a raid debit")
    passed("mixed-ledger-sources-and-account-isolation")
    plans = json.loads(db.sql('''SELECT json_agg(p) FROM "CheckInPlans" p;'''))
    evidence = {}
    for aid, token in ((owner_id, owner), (other_id, other)):
        records = json.loads(db.sql(f'''SELECT json_agg(t) FROM (SELECT * FROM "DailyCheckIns"
            WHERE "AccountId" = '{aid}' ORDER BY "SubmittedAtUtc" DESC, "Id" DESC) t;'''))
        expected = [expected_detail(r, plans) for r in records]
        for entry in expected:
            check(normalize(request(f'check-ins/{entry["checkIn"]["id"]}', token)) == normalize(entry), "Detail/SQL mismatch")
        collect("check-ins", token, expected)
        collect("check-ins", token, expected)
        postings = json.loads(db.sql(f'''SELECT json_agg(t) FROM (SELECT * FROM "ActionPointLedgerEntries"
            WHERE "AccountId" = '{aid}' ORDER BY "PostedAtUtc" DESC, "Id" DESC) t;'''))
        expected_postings = [expected_posting(row) for row in postings]
        collect("action-points/ledger", token, expected_postings)
        balance = int(db.sql(f'''SELECT "Balance" FROM "ActionPointAccounts" WHERE "AccountId" = '{aid}';'''))
        check(request("action-points/balance", token) == {"balance": balance}, "Balance/SQL mismatch")
        check(balance == sum(p["Amount"] if p["Direction"] == "Credit" else -p["Amount"] for p in postings), "Ledger balance")
        evidence[aid] = dict(history=expected, ledger=expected_postings, balance=balance)
    (ARTIFACTS / "database-comparison.json").write_text(json.dumps(evidence, indent=2) + "\n", encoding="utf-8")
    passed("all-detail-and-plan-fields-match-postgresql")
    passed("history-and-ledger-pagination-ties-repeat-and-out-of-range")
    passed("both-account-balances-and-ledgers-match-postgresql")
    collect(f"check-ins?habitId={hid}", owner, [r for r in evidence[owner_id]["history"] if r["checkIn"]["habitId"] == hid])
    empty_habit = habit(owner, "No check-ins yet")
    collect(f"check-ins?habitId={empty_habit}", owner, [])
    passed("owned-habit-filter-and-empty-habit")
    request(f'check-ins/{accepted["id"]}', other, 404)
    request(f'check-ins/{other_record["id"]}', owner, 404)
    request(f'check-ins/{uuid4()}', owner, 404)
    for habit_id in (hid, str(uuid4())):
        request(f"check-ins?habitId={habit_id}", other, 404)
    passed("cross-account-details-and-habit-filters-return-404")
    for path in ("check-ins", "action-points/ledger"):
        for query in ("page=0", "page=-1", "pageSize=0", "pageSize=-1", "pageSize=101",
                      "page=2147483647&pageSize=100", "page=x", "pageSize=x"):
            request(path + "?" + query, owner, 400)
        request(path + "?pageSize=1", owner)
        request(path + "?pageSize=100", owner)
    passed("pagination-validation-and-size-boundaries")
    before = rows("DailyCheckIns") + rows("ActionPointLedgerEntries") + rows("ActionPointAccounts")
    for path in ("check-ins", "action-points/ledger", "action-points/balance"):
        request(path, owner)
    check(before == rows("DailyCheckIns") + rows("ActionPointLedgerEntries") + rows("ActionPointAccounts"), "Reads mutated data")
    passed("reads-do-not-mutate-records-or-points")
    request("auth/logout", owner, 204, method="POST")
    for path in routes:
        request(path, owner, 401)
    db.sql(f'''UPDATE "LoginSessions" SET "StartedAtUtc" = now() - interval '31 days' WHERE "AccountId" = '{other_id}';''')
    for path in routes:
        request(path, other, 401)
    passed("logged-out-and-expired-sessions-401")
    env = {**os.environ, **db.ENV, "COMPOSE_PROJECT_NAME": db.PROJECT, "HABITRAID_TEST_URL": db.BASE_URL}
    subprocess.run([sys.executable, str(ROOT / "scripts/test-checkins.py")],
                   cwd=ROOT, env=env, check=True)
    passed("existing-checkin-submission-and-timer-regression")


def main():
    ARTIFACTS.mkdir(parents=True, exist_ok=True)
    report = dict(issue=103, relatedIssues=[174], project=db.PROJECT, status="failed", cases=CASES,
                  startedAtUtc=datetime.now(timezone.utc).isoformat())
    try:
        db.start_api("--build")
        db.wait_for_api()
        checks()
        report["status"] = "passed"
    except Exception as error:
        report["error"] = str(error)
        if getattr(error, "stdout", None):
            (ARTIFACTS / "build-output.log").write_text(error.stdout, encoding="utf-8")
        if getattr(error, "stderr", None):
            print(error.stderr, file=sys.stderr)
        raise
    finally:
        logs = db.compose("logs", "--no-color", check=False)
        (ARTIFACTS / "compose.log").write_text(logs.stdout + logs.stderr, encoding="utf-8")
        cleanup = db.compose("down", "-v", "--remove-orphans", check=False)
        report["cleanupExitCode"] = cleanup.returncode
        if cleanup.returncode:
            report["status"] = "failed"
        report["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
        (ARTIFACTS / "results.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        check(cleanup.returncode == 0, "Cleanup failed")
    print(f"Issues #103 and #174: {len(CASES)} integration groups passed; containers and volumes removed.", flush=True)


if __name__ == "__main__":
    main()
