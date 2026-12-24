"""#357: three-account review, retry and financial consistency regression in disposable PostgreSQL."""
import argparse
from datetime import datetime, timezone
import http.client
import importlib.util
import json
from pathlib import Path
import re
import subprocess
import sys
from tempfile import TemporaryDirectory
from urllib.parse import urlsplit
from uuid import uuid4

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("reviews", Path(__file__).with_name("test-challenge-reviews.py"))
reviews = importlib.util.module_from_spec(spec)
spec.loader.exec_module(reviews)
raid, inv, db = reviews.raid, reviews.inv, reviews.db
check = raid.check
db.PROJECT = "habitraid-review357-" + uuid4().hex[:10]
# Never inherit a real remote model credential from the developer's .env.
db.ENV.update(AGENT_API_KEY="", AGENT_MODEL="", AGENT_BASE_URL="http://127.0.0.1:1")
OUT = db.ROOT / "artifacts/review-concurrency"
CASES, STATES, REQUESTS, SECRETS = [], [], [], []


def indexed_state(snapshot):
    # Use the same stable-record indexing as test-action-concurrency.py (#221).
    keys = dict(balances=("AccountId",), submissions=("Id",), votes=("SubmissionId", "ReviewerId"),
                records=("Id",), ledger=("Id",))
    database = {name: {"/".join(str(row[key]) for key in fields):
                {key: value for key, value in row.items() if key not in fields}
                for row in snapshot["database"][name]} for name, fields in keys.items()}
    return dict(habitId=snapshot["habitId"], week=snapshot["week"], database=database)


def changed_fields(before, after):
    # Keep #221's state-deltas-v1 convention, including explicit removals.
    changes = {}
    for key in before.keys() | after.keys():
        if key not in after:
            changes[key] = {"$remove": True}
        elif key not in before:
            changes[key] = after[key]
        elif before[key] != after[key]:
            changes[key] = changed_fields(before[key], after[key]) if (
                isinstance(before[key], dict) and isinstance(after[key], dict)) else after[key]
    return dict(sorted(changes.items()))


def compact_report(report):
    result = {key: value for key, value in report.items() if key not in ("cases", "states")}
    result.update(format="state-deltas-v1", cases=[row["name"] for row in report["cases"]],
                  comparisons=report["cases"])
    if report["states"]:
        states = [indexed_state(row) for row in report["states"]]
        result.update(initialStage=report["states"][0]["stage"], initialState=states[0],
            transitions=[dict(stage=row["stage"], changes=changed_fields(before, after))
                for row, before, after in zip(report["states"][1:], states, states[1:])], finalState=states[-1])
    return result


def redact(value):
    for secret in SECRETS + inv.CODES:
        value = value.replace(secret, "[REDACTED]")
    return re.sub(r"[\w.+-]+@[\w.-]+", "[REDACTED_EMAIL]", value)


def call(path, token, expected=200, payload=None, method=None):
    result = inv.request(path, token, expected, payload, method)
    if payload is not None:
        REQUESTS.append(dict(path=path, actor="ABC"[SECRETS.index(token)],
            method=method or "POST", status=expected,
            request={k: v for k, v in payload.items() if k in
                     ("decision", "requestId", "planVersion", "count", "increment", "timerId")},
            response={k: v for k, v in (result or {}).items()
                      if k in ("id", "status", "pointsAwarded", "errorCode")}))
    return result


def lose_response(path, token, payload, expected):
    """Receive committed HTTP headers, then close without reading the response body.

    This deterministically models a lost receipt, not a claim about a network outage.
    The subsequent SQL/API snapshot proves the server committed before replay.
    """
    url = urlsplit(db.BASE_URL)
    connection = http.client.HTTPConnection(url.hostname, url.port, timeout=20)
    try:
        connection.request("POST", "/api/v1/" + path, json.dumps(payload),
            {"Authorization": "Bearer " + token, "Content-Type": "application/json"})
        response = connection.getresponse()
        check(response.status == expected, f"Lost receipt: {path}: HTTP {response.status}")
        REQUESTS.append(dict(path=path, actor="ABC"[SECRETS.index(token)], method="POST", status=response.status,
            request={k: v for k, v in payload.items() if k in ("decision", "requestId")}, body="discarded-unread"))
        response.close()
    finally:
        connection.close()


class Scenario:
    def __init__(self):
        self.actors = dict(zip("ABC", (inv.account() for _ in range(3))))
        for _, token in self.actors.values():
            SECRETS.append(token)
        self.aid, self.a = self.actors["A"]
        self.bid, self.b = self.actors["B"]
        self.cid, self.c = self.actors["C"]
        self.team = inv.team(self.a)
        for token in (self.b, self.c):
            inv.request("squad-invitations/join", token, 201,
                dict(code=inv.create(self.team, self.a)["code"], requestId=str(uuid4())))

    def habit(self, name, method="review"):
        hid = inv.request("habits", self.a, 201, dict(name=name, requestId=str(uuid4())))["id"]
        options = dict(weeklyTargetCount=10) if method == "review" else dict(weeklyTargetDays=3)
        if method == "count":
            options["targetCount"] = 2
        elif method == "timed":
            options["targetDurationSeconds"] = 60
        plan = inv.request(f"habits/{hid}/check-in-plan", self.a, 200,
            dict(requestId=str(uuid4()), expectedVersion=1, method=method, **options), "PUT")
        return hid, plan["version"]

    def payload(self):
        return dict(requestId=str(uuid4()), squadId=self.team, reviewerIds=[self.bid, self.cid],
                    imageIds=[reviews.upload(self.a)], note="Synthetic evidence for issue 357")

    def submit(self, hid, payload=None, expected=201):
        return call(f"habits/{hid}/review-submissions", self.a, expected, payload or self.payload())

    def decide(self, row, token, vote="approve", expected=200):
        return call(f"review-submissions/{row['id']}/decisions", token, expected, dict(decision=vote))

    def snapshot(self, stage, hid):
        ids = ",".join("'" + aid + "'" for aid, _ in self.actors.values())
        state = json.loads(db.sql(f'''SELECT json_build_object(
          'balances', (SELECT json_agg(t ORDER BY t."AccountId") FROM
            (SELECT a."Id" AS "AccountId", COALESCE(p."Balance",0) AS "Balance"
             FROM "Accounts" a LEFT JOIN "ActionPointAccounts" p ON p."AccountId"=a."Id"
             WHERE a."Id" IN ({ids})) t),
          'submissions', COALESCE((SELECT json_agg(t ORDER BY t."Id") FROM
            (SELECT "Id","HabitId","Status","ApprovedAt" FROM "ReviewSubmissions"
             WHERE "AccountId"='{self.aid}') t),'[]'),
          'votes', COALESCE((SELECT json_agg(t ORDER BY t."SubmissionId",t."ReviewerId") FROM
            (SELECT i."SubmissionId",i."ReviewerId",i."Vote",i."DecidedAt" FROM "ReviewInvitations" i
             JOIN "ReviewSubmissions" s ON s."Id"=i."SubmissionId" WHERE s."AccountId"='{self.aid}') t),'[]'),
          'records', COALESCE((SELECT json_agg(t ORDER BY t."Id") FROM
            (SELECT "Id","HabitId","Method","Status","CheckInDate","PointsAwarded","BalanceAfterSubmit"
             FROM "DailyCheckIns" WHERE "AccountId" IN ({ids})) t),'[]'),
          'ledger', COALESCE((SELECT json_agg(t ORDER BY t."Id") FROM
            (SELECT "Id","AccountId","CheckInId","Direction","Amount","Reason"
             FROM "ActionPointLedgerEntries" WHERE "AccountId" IN ({ids})) t),'[]'));'''))
        week = inv.request(f"habits/{hid}/weekly-progress", self.a)
        STATES.append(dict(stage=stage, habitId=hid, week=week, database=state))
        for label, (aid, token) in self.actors.items():
            balance = next(x["Balance"] for x in state["balances"] if x["AccountId"] == aid)
            ledger = [x for x in state["ledger"] if x["AccountId"] == aid]
            check(balance == sum(x["Amount"] * (1 if x["Direction"] == "Credit" else -1) for x in ledger),
                  f"{stage}: {label} balance != ledger net")
            check(inv.request("action-points/balance", token)["balance"] == balance,
                  f"{stage}: {label} SQL/API balance mismatch")
            public = inv.request("action-points/ledger?pageSize=100", token)
            fields = dict(Id="id", CheckInId="checkInId", Direction="direction", Amount="amount", Reason="reason")
            expected = [{wire: row[key] for key, wire in fields.items()} for row in ledger]
            actual = [{wire: row[wire] for wire in fields.values()} for row in public["items"]]
            check(not public["hasMore"] and public["totalCount"] == len(expected) and
                  sorted(actual, key=lambda x: x["id"]) == sorted(expected, key=lambda x: x["id"]),
                  f"{stage}: {label} SQL/API ledger mismatch")
            if label != "A":
                check(balance == 0 and not ledger, f"{stage}: reviewer was credited")
        valid = [r for r in state["records"] if r["HabitId"] == hid and r["Status"] == "Valid"
                 and week["start"] <= r["CheckInDate"] < week["endExclusive"]]
        count = week.get("achievedCount", week["achievedDays"])
        expected_count = len(valid) if "achievedCount" in week else len({r["CheckInDate"] for r in valid})
        check(count == expected_count, f"{stage}: weekly progress != valid records")
        if "achievedCount" in week:
            approved = [s for s in state["submissions"] if s["HabitId"] == hid and s["Status"] == "Approved"]
            check({s["Id"] for s in approved} == {r["Id"] for r in valid},
                  f"{stage}: approved submissions != valid check-ins")
        for record in state["records"]:
            entries = [x for x in state["ledger"] if x["CheckInId"] == record["Id"]]
            check(len(entries) == (1 if record["PointsAwarded"] else 0) and
                  sum(x["Amount"] for x in entries) == record["PointsAwarded"],
                  f"{stage}: check-in credit missing or duplicated")
        balance = next(x["Balance"] for x in state["balances"] if x["AccountId"] == self.aid)
        return dict(database=state, week=week, totals=[count, balance, len(state["ledger"]), len(valid)])

    def expect(self, name, before, after, delta):
        actual = [a - b for a, b in zip(after["totals"], before["totals"])]
        row = dict(name=name, before=before["totals"], after=after["totals"],
                   expectedDelta=delta, actualDelta=actual, status="passed" if actual == delta else "failed")
        CASES.append(row)
        check(actual == delta, f"{name}: expected {delta}, got {actual}")
        print("PASS " + name, flush=True)


def exercise():
    s = Scenario()
    hid, _ = s.habit("All rejections")
    before = s.snapshot("all-reject-before-submit", hid)
    first = s.submit(hid)
    check(first["status"] == "Pending" and first["pointsAwarded"] == 0, "Submission credited early")
    s.expect("submission-does-not-credit", before, s.snapshot("all-reject-pending", hid), [0, 0, 0, 0])
    check(s.decide(first, s.b, "reject")["status"] == "Pending", "First rejection closed C's vote")
    s.expect("first-reject-keeps-pending", before, s.snapshot("all-reject-one-vote", hid), [0, 0, 0, 0])
    check(s.decide(first, s.c, "reject")["status"] == "Rejected", "All rejections not terminal")
    after = s.snapshot("all-reject-after", hid)
    s.expect("all-reject-no-progress-balance-ledger", before, after, [0, 0, 0, 0])
    check(s.decide(first, s.b)["status"] == "Rejected", "Rejected vote was rewritten")
    check(s.snapshot("all-reject-replay", hid) == after, "Rejected replay changed state")

    second = s.submit(hid)
    before = s.snapshot("reject-approve-before", hid)
    check(s.decide(second, s.b, "reject")["status"] == "Pending", "C lost eligibility")
    s.expect("reject-before-approve-no-credit", before, s.snapshot("reject-approve-middle", hid), [0, 0, 0, 0])
    check(s.decide(second, s.c)["pointsAwarded"] == 1, "First approval credit missing")
    after = s.snapshot("reject-approve-after", hid)
    s.expect("reject-then-approve", before, after, [1, 1, 1, 1])

    race_hid, _ = s.habit("Concurrent approvals")
    concurrent = s.submit(race_hid)
    before = s.snapshot("concurrent-before", race_hid)
    replies = raid.race(lambda: s.decide(concurrent, s.b), lambda: s.decide(concurrent, s.c))
    check(all(r["status"] == "Approved" for r in replies) and
          sorted(r["pointsAwarded"] for r in replies) == [0, 1], "Concurrent approval did not serialize")
    after = s.snapshot("concurrent-after", race_hid)
    s.expect("concurrent-approvals-single-checkin-credit", before, after, [1, 1, 1, 1])
    for token in (s.b, s.c):
        check(s.decide(concurrent, token)["pointsAwarded"] == 0, "Replay rewarded")
    check(s.decide(concurrent, s.c, "reject")["status"] == "Approved", "Late rejection changed result")
    replay = s.snapshot("concurrent-terminal-replay", race_hid)
    check(replay == after, "Terminal replay changed vote, record or ledger")
    s.expect("terminal-and-conflicting-vote-replay", after, replay, [0, 0, 0, 0])

    before = s.snapshot("same-day-second-before-submit", race_hid)
    same_day = s.submit(race_hid)
    s.expect("same-day-pending-no-credit", before, s.snapshot("same-day-second-pending", race_hid), [0, 0, 0, 0])
    check(s.decide(same_day, s.b)["pointsAwarded"] == 0, "Second same-day reward")
    after = s.snapshot("same-day-second-after", race_hid)
    s.expect("same-day-second-progress-without-credit", before, after, [1, 0, 0, 1])
    check(after["week"]["achievedCount"] == 2, "Same-day approvals counted as days")

    retry_hid, _ = s.habit("Lost response retry")
    payload = s.payload()
    before = s.snapshot("lost-submission-before", retry_hid)
    path = f"habits/{retry_hid}/review-submissions"
    lose_response(path, s.a, payload, 201)
    committed = s.snapshot("lost-submission-committed", retry_hid)
    replayed = s.submit(retry_hid, payload, 200)
    check(s.snapshot("lost-submission-replayed", retry_hid) == committed, "Submission replay created another row")
    s.expect("lost-submission-receipt-reuses-row", before, committed, [0, 0, 0, 0])
    before = committed
    lose_response(f"review-submissions/{replayed['id']}/decisions", s.b, dict(decision="approve"), 200)
    committed = s.snapshot("lost-approval-committed", retry_hid)
    check(s.decide(replayed, s.b)["pointsAwarded"] == 0, "Lost receipt replay rewarded again")
    check(s.submit(retry_hid, payload, 200)["status"] == "Approved", "Submission retry lost final result")
    check(s.snapshot("lost-approval-replayed", retry_hid) == committed, "Lost approval replay changed database")
    s.expect("lost-approval-receipt-single-posting", before, committed, [1, 1, 1, 1])

    fault_hid, _ = s.habit("Ledger failure retry")
    fault = s.submit(fault_hid)
    before = s.snapshot("ledger-fault-before", fault_hid)
    db.sql(f'''CREATE SEQUENCE review357_seen;
      CREATE FUNCTION review357_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
        IF NEW."AccountId"='{s.aid}' THEN PERFORM nextval('review357_seen');
          RAISE EXCEPTION 'Injected issue357 ledger failure'; END IF; RETURN NEW; END $$;
      CREATE TRIGGER review357_fail BEFORE INSERT ON "ActionPointLedgerEntries"
        FOR EACH ROW EXECUTE FUNCTION review357_fail();''')
    try:
        s.decide(fault, s.b, expected=500)
        check(db.sql("SELECT is_called FROM review357_seen;") == "t", "Fault never reached ledger insert")
        after = s.snapshot("ledger-fault-rollback", fault_hid)
        check(after == before, "Failed posting left approval, vote, balance or check-in behind")
        s.expect("ledger-failure-full-rollback", before, after, [0, 0, 0, 0])
    finally:
        db.sql('DROP TRIGGER review357_fail ON "ActionPointLedgerEntries"; '
               'DROP FUNCTION review357_fail(); DROP SEQUENCE review357_seen;')
    check(s.decide(fault, s.b)["pointsAwarded"] == 1, "Rollback retry failed")
    after = s.snapshot("ledger-fault-retried", fault_hid)
    s.expect("ledger-failure-retry-single-posting", before, after, [1, 1, 1, 1])
    check(s.decide(fault, s.b)["pointsAwarded"] == 0, "Successful retry replay rewarded")
    check(s.snapshot("ledger-fault-retry-replay", fault_hid) == after, "Retry replay changed state")

    count_hid, version = s.habit("Legacy count", "count")
    path = f"habits/{count_hid}/check-ins"
    before = s.snapshot("count-before", count_hid)
    increment = dict(requestId=str(uuid4()), planVersion=version, count=1, increment=True)
    partial = call(path, s.a, 201, increment)
    check(partial["status"] == "InProgress" and partial["pointsAwarded"] == 0, "Partial count credited")
    check(call(path, s.a, 200, increment) == partial, "Count increment replay changed")
    s.expect("count-partial-and-replay-no-credit", before, s.snapshot("count-partial", count_hid), [0, 0, 0, 0])
    increment = increment | dict(requestId=str(uuid4()))
    receipt = call(path, s.a, 201, increment)
    check(receipt["method"] == "Count" and receipt["pointsAwarded"] == 1, "Count completion failed")
    after = s.snapshot("count-completed", count_hid)
    s.expect("legacy-count-completion", before, after, [1, 1, 1, 1])
    check(call(path, s.a, 200, increment) == receipt, "Completed increment replay changed")
    call(path, s.a, 409, increment | dict(requestId=str(uuid4())))
    check(s.snapshot("count-completion-replay", count_hid) == after, "Count completion replay mutated data")

    timer_hid, version = s.habit("Legacy timer", "timed")
    before = s.snapshot("timer-before", timer_hid)
    start = dict(requestId=str(uuid4()), planVersion=version)
    timer = call(f"habits/{timer_hid}/check-in-timers", s.a, 201, start)
    check(call(f"habits/{timer_hid}/check-in-timers", s.a, 200, start)["id"] == timer["id"], "Timer start replay duplicated")
    payload = dict(requestId=str(uuid4()), planVersion=version, timerId=timer["id"])
    path = f"habits/{timer_hid}/check-ins"
    call(path, s.a, 422, payload)
    s.expect("timer-start-and-premature-submit-no-credit", before, s.snapshot("timer-running", timer_hid), [0, 0, 0, 0])
    # Reuse the existing timer test fixture; never change the host/shared server clock.
    db.sql(f'''UPDATE "CheckInTimers" SET "StartedAtUtc"=now()-interval '70 seconds',
      "RunningSinceUtc"=now()-interval '61 seconds' WHERE "Id"='{timer['id']}';''')
    receipt = call(path, s.a, 201, payload)
    check(receipt["method"] == "Timer" and receipt["actualValue"] >= 60 and receipt["pointsAwarded"] == 1,
          "Timer completion failed")
    check(db.sql(f'''SELECT "Status" FROM "CheckInTimers" WHERE "Id"='{timer['id']}';''') == "Completed",
          "Timer was not completed")
    after = s.snapshot("timer-completed", timer_hid)
    s.expect("legacy-timer-completion", before, after, [1, 1, 1, 1])
    check(call(path, s.a, 200, payload) == receipt, "Timer completion replay changed")
    replay = s.snapshot("timer-completion-replay", timer_hid)
    check(replay == after, "Timer replay mutated database")
    s.expect("legacy-timer-replay", after, replay, [0, 0, 0, 0])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image", help="Reuse a locally built API image")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    revision = subprocess.run(["git", "rev-parse", "HEAD"], cwd=db.ROOT,
                              capture_output=True, text=True, check=True).stdout.strip()
    report = dict(issue=357, status="failed", revision=revision, apiImage=args.api_image,
                  project=db.PROJECT, startedAtUtc=datetime.now(timezone.utc).isoformat(),
                  columns=["weeklyProgress", "balance", "ledgerEntries", "validCheckIns"],
                  cases=CASES, states=STATES, requests=REQUESTS)
    with TemporaryDirectory() as root:
        if args.api_image:
            override = Path(root) / "image.json"
            override.write_text(json.dumps({"services": {"api": {"image": args.api_image}}}), encoding="utf-8")

            def compose(*items, check=True, input_text=None):
                return subprocess.run(["docker", "compose", "--project-name", db.PROJECT,
                    "-f", "compose.yaml", "-f", "compose.data-model-test.yaml", "-f", str(override), *items],
                    cwd=db.ROOT, env=db.ENV, input=input_text, text=True, capture_output=True, check=check)
            db.compose = compose
        try:
            db.start_api("--no-build" if args.api_image else "--build")
            inv.wait_for_api()
            exercise()
            report["status"] = "passed"
        except Exception as error:
            report["error"] = redact(str(error))
            if getattr(error, "stdout", None) or getattr(error, "stderr", None):
                (OUT / "build.log").write_text(redact((error.stdout or "") + (error.stderr or "")), encoding="utf-8")
            raise
        finally:
            try:
                logs = db.compose("logs", "--no-color", "--tail=200", check=False)
                (OUT / "compose.log").write_text(redact(logs.stdout + logs.stderr), encoding="utf-8")
            finally:
                cleanup = db.compose("down", "-v", "--remove-orphans", check=False)
                report["cleanupExitCode"] = cleanup.returncode
                if cleanup.returncode:
                    report["status"] = "failed"
                report["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
                (OUT / "results.json").write_text(redact(json.dumps(compact_report(report), ensure_ascii=False, indent=2)) + "\n", encoding="utf-8")
                check(cleanup.returncode == 0, "Disposable test resources were not cleaned up")
    print(f"Issue #357: {len(CASES)} groups passed; evidence: {OUT}", flush=True)


if __name__ == "__main__":
    main()
