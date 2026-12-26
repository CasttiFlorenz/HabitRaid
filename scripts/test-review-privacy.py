"""#358: old review links, original memberships and Shanghai week-boundary privacy."""
import argparse
from datetime import datetime, timedelta, timezone
import hashlib
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import time
from tempfile import TemporaryDirectory
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("review357", Path(__file__).with_name("test-review-concurrency.py"))
shared = importlib.util.module_from_spec(spec)
spec.loader.exec_module(shared)
reviews, inv, db, check = shared.reviews, shared.inv, shared.db, shared.check
db.PROJECT = "habitraid-review-privacy-" + uuid4().hex[:10]
OUT = db.ROOT / "artifacts/review-privacy"
CASES, MATRIX, STATES = [], [], []
ACTORS, ROWS = {}, {}
CLOCK = None
NOW = None


def prepare_clock(root):
    global CLOCK
    # TemporaryDirectory is 0700 on Linux. Mount only a traversable child,
    # leaving the parent and Compose override private.
    directory = Path(root) / "clock"
    directory.mkdir()
    directory.chmod(0o755)
    CLOCK = directory / "clock.txt"
    return directory


def clock(value):
    global NOW
    NOW = value
    # FileClock is already restricted to Testing. Replace the file atomically so
    # a concurrent background read never sees a truncated timestamp.
    pending = CLOCK.with_suffix(".next")
    pending.write_text(value.isoformat(), encoding="utf-8")
    # The API runs as a different UID. Keep every replacement readable even
    # when the runner's umask is restrictive; the bind mount remains read-only.
    pending.chmod(0o644)
    pending.replace(CLOCK)


def passed(name):
    CASES.append(name)
    print("PASS " + name, flush=True)


def request(path, actor="A", expected=200, payload=None, method=None):
    token = ACTORS[actor][1] if actor in ACTORS else None
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    req = Request(db.BASE_URL + "/api/v1/" + path,
        json.dumps(payload).encode() if payload is not None else None, headers, method=method)
    try:
        response = build_opener(ProxyHandler({})).open(req, timeout=20)
    except HTTPError as error:
        response = error
    with response:
        if path.startswith("check-ins/records"):
            check(response.headers.get("Cache-Control") == "private, no-store", "Private history must not be cached")
        raw = response.read()
        content_type = response.headers.get("Content-Type", "").split(";")[0]
        image = content_type.startswith("image/")
        body = json.loads(raw) if raw and not image else None
        summary = dict(sha256=hashlib.sha256(raw).hexdigest(), bytes=len(raw)) if image else (
            dict(items=[dict(id=x["id"], status=x["status"], canDecide=x.get("canDecide")) for x in body])
            if isinstance(body, list) else {key: value for key, value in (body or {}).items()
                if key in ("id", "status", "canDecide", "imageIds", "errorCode", "pointsAwarded")})
        MATRIX.append(dict(atUtc=NOW.isoformat(), actor=actor, method=req.get_method(), path=path,
            expectedStatus=expected, status=response.status, response=summary,
            cacheControl=response.headers.get("Cache-Control"),
            **({"decision": payload["decision"]} if payload and "decision" in payload else {})))
        check(response.status == expected, f"{actor} {req.get_method()} {path}: HTTP {response.status}, expected {expected}")
        if path.startswith("evidence-images/") and token:
            check(response.headers.get("Cache-Control") == "private, no-store" and
                  response.headers.get("X-Content-Type-Options") == "nosniff", "Private image cache headers missing")
        if image:
            check(expected == 200 and content_type == "image/png" and raw.startswith(b"\x89PNG\r\n\x1a\n"), "Invalid evidence response")
            return summary
        if expected in (401, 404):
            # CheckInError keeps nullable progress fields in its JSON contract.
            check(not raw or (isinstance(body, dict) and body.get("errorCode") == "review_not_found" and
                  all(value is None for key, value in body.items() if key != "errorCode")),
                  "Denied response leaked review data")
        return body


def decide(label, actor, decision="approve", expected=200):
    return request(f"review-submissions/{ROWS[label]['id']}/decisions", actor, expected, dict(decision=decision))


def snapshot(stage):
    state = json.loads(db.sql('''SELECT json_build_object(
      'submissions', COALESCE((SELECT json_agg(t ORDER BY t."Id") FROM
        (SELECT "Id","Status","ApprovedAt","WeekStart","EndExclusive" FROM "ReviewSubmissions")t),'[]'),
      'votes', COALESCE((SELECT json_agg(t ORDER BY t."SubmissionId",t."ReviewerId") FROM
        (SELECT "SubmissionId","ReviewerId","MembershipId","Vote","DecidedAt" FROM "ReviewInvitations")t),'[]'),
      'memberships', COALESCE((SELECT json_agg(t ORDER BY t."Id") FROM
        (SELECT "Id","AccountId","EndedAtUtc" FROM "SquadMemberships")t),'[]'),
      'images', COALESCE((SELECT json_agg(t ORDER BY t."Id") FROM
        (SELECT "Id","SubmissionId","ExpiresAt",octet_length("Content") AS bytes FROM "EvidenceImages")t),'[]'),
      'records', COALESCE((SELECT json_agg(t ORDER BY t."Id") FROM
        (SELECT "Id","AccountId","HabitId","Status","PointsAwarded" FROM "DailyCheckIns")t),'[]'),
      'balances', COALESCE((SELECT json_agg(t ORDER BY t."AccountId") FROM "ActionPointAccounts" t),'[]'),
      'ledger', COALESCE((SELECT json_agg(t ORDER BY t."Id") FROM
        (SELECT "Id","AccountId","CheckInId","Amount","Direction" FROM "ActionPointLedgerEntries")t),'[]'));'''))
    STATES.append(dict(stage=stage, atUtc=NOW.isoformat(), database=state))
    return state


def submit(habit, squad, label, voters):
    image = reviews.upload(ACTORS["A"][1])
    row = inv.request(f"habits/{habit}/review-submissions", ACTORS["A"][1], 201,
        dict(requestId=str(uuid4()), squadId=squad, reviewerIds=[ACTORS[x][0] for x in voters],
             imageIds=[image], note="Synthetic privacy fixture"))
    ROWS[label] = dict(id=row["id"], imageId=image, reviewers=voters)
    return row


def read_matrix(phase, week, statuses, visible, *, current_week=False):
    before = snapshot(phase + "-before-reads")
    for actor in ACTORS:
        inbox = request("reviews/inbox", actor)
        check({x["id"] for x in inbox} == {ROWS[x]["id"] for x in visible.get(actor, [])}, f"{phase}: {actor} inbox mismatch")
        archive = request("review-submissions/mine?weekStart=" + week, actor)
        expected = {ROWS[x]["id"] for x in ROWS} if actor == "A" else set()
        check({x["id"] for x in archive} == expected and all(not x["canDecide"] for x in archive), "Archive ownership/read-only failure")
        for label, row in ROWS.items():
            actionable = label in visible.get(actor, [])
            allowed = actor == "A" or actionable or (current_week and actor == "B" and label == "approved")
            detail = request("review-submissions/" + row["id"], actor, 200 if allowed else 404)
            picture = request("evidence-images/" + row["imageId"], actor, 200 if allowed else 404)
            if allowed:
                check(detail["status"] == statuses[label] and detail["canDecide"] == actionable and
                      detail["imageIds"] == [row["imageId"]], f"{phase}: {actor}/{label} detail mismatch")
                if "image" in row:
                    check(picture == row["image"], "Same image address changed bytes")
                else:
                    row["image"] = picture
    approvals = [x for x in request("check-ins/records", "B") if x["reviewedByMe"]]
    check({x["id"] for x in approvals} == {row["id"] for label, row in ROWS.items()
          if label in ("approved", "last_moment")}, "Reviewer approval history mismatch")
    for receipt in approvals:
        if current_week:
            check(receipt["submitterName"] and receipt["habitName"] == "Privacy verification" and
                  receipt["note"] == "Synthetic privacy fixture" and receipt["imageIds"] == [ROWS["approved"]["imageId"]],
                  "Current-week reviewer details missing")
        else:
            check(not receipt.get("submitterName") and not receipt.get("habitId") and
                  receipt["habitName"] == "图文审核" and not receipt.get("note") and not receipt["imageIds"],
                  "Expired approval history disclosed another user's content")
    check(snapshot(phase + "-after-reads") == before, "Read endpoints mutated database")
    passed(phase + "-role-list-detail-image-matrix")


def exercise(base, restart):
    for actor in "ABCDE":
        ACTORS[actor] = inv.account()
        shared.SECRETS.append(ACTORS[actor][1])
    team = inv.team(ACTORS["A"][1], limit=5)

    def join(actor):
        return inv.request("squad-invitations/join", ACTORS[actor][1], 201,
            dict(code=inv.create(team, ACTORS["A"][1])["code"], requestId=str(uuid4())))["membershipId"]

    members = {actor: join(actor) for actor in "BCDE"}
    habit = inv.request("habits", ACTORS["A"][1], 201,
        dict(name="Privacy verification", weeklyReviewTarget=10, requestId=str(uuid4())))["id"]
    for label, voters in dict(pending="BCE", partial="BC", approved="BC", rejected="BC", departed="E").items():
        submit(habit, team, label, voters)
    decide("partial", "B", "reject")
    decide("approved", "B")
    decide("rejected", "B", "reject")
    decide("rejected", "C", "reject")
    week = request("review-submissions/" + ROWS["pending"]["id"])["weekStart"]
    # Expired unbound sentinel must remain while the cleanup worker is disabled.
    sentinel = reviews.upload(ACTORS["A"][1])
    db.sql(f'''UPDATE "EvidenceImages" SET "ExpiresAt"='{base.isoformat()}'::timestamptz-interval '1 second'
      WHERE "Id"='{sentinel}';''')
    before = snapshot("disabled-cleanup-before-restart")
    restart()
    check(snapshot("disabled-cleanup-after-restart") == before, "Cleanup disabled fixture changed on restart")
    request("evidence-images/" + sentinel, "A", 404)
    check(any(x["Id"] == sentinel for x in before["images"]), "Expired sentinel missing")
    passed("disabled-cleanup-retains-expired-image")

    for label in ("pending", "departed"):
        request("review-submissions/" + ROWS[label]["id"], "E")
        request("evidence-images/" + ROWS[label]["imageId"], "E")
    request(f"squads/{team}/leave", "E", 204, dict(membershipId=members["E"]))
    # The author's status must not depend on a former reviewer attempting a stale vote.
    archived = {x["id"]: x["status"] for x in request("review-submissions/mine")}
    for label, status in (("pending", "Pending"), ("departed", "Invalidated")):
        submission_id = ROWS[label]["id"]
        check(archived[submission_id] == status, "Archive disagrees with remaining reviewer eligibility")
        check(request("review-submissions/" + submission_id)["status"] == status, "Detail disagrees after leave")
    for label in ("pending", "departed"):
        request("review-submissions/" + ROWS[label]["id"], "E", 404)
        request("evidence-images/" + ROWS[label]["imageId"], "E", 404)
    decide("pending", "E", expected=404)
    decide("departed", "E", expected=404)
    check(request("review-submissions/" + ROWS["departed"]["id"])["status"] == "Invalidated", "No-reviewer submission not invalidated")
    passed("leaving-revokes-saved-links-and-decisions")
    replacement = join("E")
    check(replacement != members["E"], "Rejoin reused old membership")
    request("reviews/inbox", "E")
    request("review-submissions/" + ROWS["pending"]["id"], "E", 404)
    request("evidence-images/" + ROWS["pending"]["imageId"], "E", 404)
    decide("pending", "E", expected=404)
    submit(habit, team, "rejoined", "E")
    request("review-submissions/" + ROWS["rejoined"]["id"], "E")
    decide("rejoined", "E", "reject")
    request(f"squads/{team}/leave", "E", 204, dict(membershipId=replacement))
    passed("rejoin-requires-new-invitation")

    clock(base + timedelta(minutes=1))  # Shanghai Sunday 23:59.
    statuses = dict(pending="Pending", partial="Pending", approved="Approved", rejected="Rejected",
                    departed="Invalidated", rejoined="Rejected")
    read_matrix("sunday-2359", week, statuses, dict(B=["pending"], C=["pending", "partial"]), current_week=True)
    before = snapshot("sunday-denied-writes-before")
    for label in ROWS:
        for actor in ("A", "D", "E"):
            decide(label, actor, expected=404)
    for actor in ("B", "C"):
        for label in ("approved", "rejected"):
            result = decide(label, actor, "reject")
            check(result["status"] == statuses[label] and result["pointsAwarded"] == 0, "Terminal decision rewritten")
    check(snapshot("sunday-denied-writes-after") == before, "Denied/terminal writes changed records")
    passed("sunday-unauthorized-and-terminal-writes-immutable")
    for actor in ("anonymous", "D"):
        expected = 401 if actor == "anonymous" else 404
        request("review-submissions/" + str(uuid4()), actor, expected)
        request("evidence-images/" + str(uuid4()), actor, expected)
        request("review-submissions/" + str(uuid4()) + "/decisions", actor, expected, dict(decision="approve"))
    request("reviews/inbox", "anonymous", 401)
    request("review-submissions/mine?weekStart=" + week, "anonymous", 401)
    passed("anonymous-and-guessed-ids-no-disclosure")

    # Control: a request one microsecond before midnight still succeeds.
    submit(habit, team, "last_moment", "B")
    clock(base + timedelta(minutes=2) - timedelta(microseconds=1))
    check(decide("last_moment", "B")["status"] == "Approved", "Pre-boundary approval rejected")
    statuses["last_moment"] = "Approved"
    passed("approval-immediately-before-week-boundary")
    boundary = snapshot("before-monday-boundary")
    clock(base + timedelta(minutes=2))  # Shanghai Monday 00:00 exactly.
    check(snapshot("monday-before-any-request") == boundary, "Background modified boundary fixture")
    statuses.update(pending="Expired", partial="Expired")
    read_matrix("monday-0000", week, statuses, {})
    check(request("review-submissions/mine") == [], "New week default archive included last week")
    check(snapshot("monday-read-only-projection") == boundary, "Expiration relied on cleanup mutation")
    passed("week-boundary-expires-without-background-cleanup")

    before = snapshot("monday-writes-before")
    for label in ROWS:
        for actor in ACTORS:
            for vote in ("approve", "reject"):
                decide(label, actor, vote, 404)
    after = snapshot("monday-writes-after")
    # Lazy persistence of Pending -> Expired is allowed; votes and financial data must be identical.
    for key in before.keys() - {"submissions"}:
        check(after[key] == before[key], "Closed-week decision changed " + key)
    check({x["Id"]: x["Status"] for x in after["submissions"]} ==
          {ROWS[label]["id"]: status for label, status in statuses.items()}, "Historical status overwritten")
    for row in ROWS.values():
        for method in ("PATCH", "PUT", "DELETE"):
            request("review-submissions/" + row["id"], "A", 405, method=method)
    check(snapshot("monday-unsupported-edits-after") == after, "Historical mutation accepted")
    passed("closed-week-old-decision-links-cannot-change-votes-or-rewards")
    restart()
    read_matrix("monday-after-restart", week, statuses, {})
    check(snapshot("monday-after-restart-check") == after, "Restart changed historical records")
    passed("author-history-survives-api-restart")
    bound = [x for x in after["images"] if x["SubmissionId"]]
    restart(cleanup=True)
    for _ in range(20):
        if db.sql(f'''SELECT count(*) FROM "EvidenceImages" WHERE "Id"='{sentinel}';''') == "0":
            break
        time.sleep(.25)
    else:
        raise AssertionError("Enabled cleanup did not remove sentinel")
    final = snapshot("cleanup-enabled-control")
    check([x for x in final["images"] if x["SubmissionId"]] == bound, "Cleanup removed historical images")
    passed("enabled-cleanup-control-removes-only-expired-unbound-image")


def compact(report):
    result = {key: value for key, value in report.items() if key != "states"}
    result["format"] = "state-deltas-v1"
    if STATES:
        def indexed(row):
            keys = dict(submissions=("Id",), votes=("SubmissionId", "ReviewerId"), memberships=("Id",),
                        images=("Id",), records=("Id",), balances=("AccountId",), ledger=("Id",))
            return {name: {"/".join(str(x[key]) for key in fields):
                    {key: value for key, value in x.items() if key not in fields}
                    for x in row["database"][name]} for name, fields in keys.items()}
        states = [indexed(x) for x in STATES]
        result.update(initialStage=STATES[0]["stage"], initialState=states[0],
            transitions=[dict(stage=row["stage"], atUtc=row["atUtc"], changes=shared.changed_fields(a, b))
                for row, a, b in zip(STATES[1:], states, states[1:])], finalState=states[-1])
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image", help="Reuse an API image built from the current source")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    now = datetime.now(timezone.utc)
    base = (now + timedelta(days=(6 - now.weekday()) % 7)).replace(hour=15, minute=58, second=0, microsecond=0)
    if base <= now:
        base += timedelta(days=7)
    revision = subprocess.run(["git", "rev-parse", "HEAD"], cwd=db.ROOT, capture_output=True, text=True, check=True).stdout.strip()
    report = dict(issue=358, status="failed", revision=revision, apiImage=args.api_image, project=db.PROJECT,
        startedAtUtc=now.isoformat(), cases=CASES, matrix=MATRIX, states=STATES,
        sundayUtc=(base + timedelta(minutes=1)).isoformat(), mondayUtc=(base + timedelta(minutes=2)).isoformat(),
        roles=dict(A="author", B="invited reviewer", C="other invited reviewer", D="unselected member", E="departed reviewer"))
    with TemporaryDirectory(prefix="habitraid-review358-") as root:
        clock_root = prepare_clock(root)
        clock(base)
        override = Path(root) / "compose.json"
        config = dict(services=dict(api=dict(environment=dict(ASPNETCORE_ENVIRONMENT="Testing",
            Testing__ClockFile="/review-clock/clock.txt", Testing__DisableEvidenceCleanup="true"),
            volumes=[dict(type="bind", source=str(clock_root), target="/review-clock", read_only=True)])))
        if args.api_image:
            config["services"]["api"]["image"] = args.api_image
        override.write_text(json.dumps(config), encoding="utf-8")

        def compose(*items, check=True, input_text=None):
            return subprocess.run(["docker", "compose", "--project-name", db.PROJECT,
                "-f", "compose.yaml", "-f", "compose.data-model-test.yaml", "-f", str(override), *items],
                cwd=db.ROOT, env=db.ENV, input=input_text, text=True, capture_output=True, check=check)

        def restart(cleanup=False):
            if cleanup:
                config["services"]["api"]["environment"]["Testing__DisableEvidenceCleanup"] = "false"
                override.write_text(json.dumps(config), encoding="utf-8")
            db.compose("up", "-d", "--no-build", "--force-recreate", "api")
            db.BASE_URL = "http://" + db.compose("port", "api", "8080").stdout.strip()
            inv.wait_for_api()

        db.compose = compose
        try:
            db.start_api("--no-build" if args.api_image else "--build")
            inv.wait_for_api()
            exercise(base, restart)
            report["status"] = "passed"
        except Exception as error:
            report["error"] = shared.redact(str(error))
            if getattr(error, "stdout", None) or getattr(error, "stderr", None):
                (OUT / "build.log").write_text(shared.redact((error.stdout or "") + (error.stderr or "")), encoding="utf-8")
            raise
        finally:
            try:
                logs = db.compose("logs", "--no-color", "--tail=150", check=False)
                (OUT / "compose.log").write_text(shared.redact(logs.stdout + logs.stderr), encoding="utf-8")
            finally:
                cleanup = db.compose("down", "-v", "--remove-orphans", check=False)
                report["cleanupExitCode"] = cleanup.returncode
                if cleanup.returncode:
                    report["status"] = "failed"
                report["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
                report["fixtures"] = ROWS
                (OUT / "results.json").write_text(shared.redact(json.dumps(compact(report), ensure_ascii=False, indent=2)) + "\n", encoding="utf-8")
                check(cleanup.returncode == 0, "Disposable test resource cleanup failed")
    print(f"Issue #358: {len(CASES)} groups passed; evidence: {OUT}", flush=True)


if __name__ == "__main__":
    main()
