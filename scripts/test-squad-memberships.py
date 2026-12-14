"""Issues #112 and #113: HTTP and PostgreSQL squad membership integration."""
import argparse
import importlib.util
import json
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Barrier
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location(
    "invitations", ROOT / "scripts/test-squad-invitations.py"
)
invitations = importlib.util.module_from_spec(spec)
spec.loader.exec_module(invitations)
db = invitations.db
db.PROJECT = f"habitraid-membership-test-{uuid4().hex[:8]}"
ARTIFACTS = ROOT / "artifacts/squad-memberships"
check = invitations.check
passed = invitations.passed


def post(path, token, expected, payload):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    request = Request(
        db.BASE_URL + "/api/v1/" + path, json.dumps(payload).encode(), headers
    )
    try:
        response = build_opener(ProxyHandler({})).open(request, timeout=20)
    except HTTPError as error:
        response = error
    with response:
        body = response.read()
        statuses = expected if isinstance(expected, tuple) else (expected,)
        check(response.status in statuses, f"{path}: {response.status}, expected {expected}")
        if response.status in (204, 401):
            check(not body, f"{path}: unexpected response body")
        data = json.loads(body) if body and response.status < 500 else None
        return response.status, data


def join(invite, actor, expected=201, request_id=None):
    return post("squad-invitations/join", actor, expected, {
        "code": invite["code"], "requestId": request_id or str(uuid4()),
    })


def change(squad, action, actor, membership_id, expected=204):
    return post(f"squads/{squad}/{action}", actor, expected, {
        "membershipId": membership_id,
    })[0]


def rows(squad):
    return json.loads(db.sql(f'''SELECT COALESCE(json_agg(m ORDER BY m."Id"), '[]')
        FROM "SquadMemberships" m WHERE "SquadId" = '{squad}';'''))


def verify_membership(squad, result, account_id):
    membership = next((m for m in rows(squad) if m["Id"] == result["membershipId"]), None)
    check(result["squadId"] == squad and membership is not None, "Join returned incorrect IDs")
    check(membership["AccountId"] == account_id and membership["Role"] == "Member"
          and membership["EndedAtUtc"] is None, "Join did not persist the expected active member")


def concurrently(*operations):
    barrier = Barrier(len(operations), timeout=10)

    def run(operation):
        barrier.wait()
        return operation()

    with ThreadPoolExecutor(max_workers=len(operations)) as pool:
        return list(pool.map(run, operations))


@contextmanager
def inject_failure(table, event, condition):
    # Trigger fires inside the actual PostgreSQL transaction and is scoped to the fixture.
    db.sql(f'''CREATE FUNCTION fail_membership_test() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN
            IF {condition} THEN RAISE EXCEPTION 'intentional_membership_test_failure'; END IF;
            RETURN NEW;
        END $$;
        CREATE TRIGGER fail_membership_test BEFORE {event} ON "{table}"
        FOR EACH ROW EXECUTE FUNCTION fail_membership_test();''')
    try:
        yield
    finally:
        db.sql(f'''DROP TRIGGER fail_membership_test ON "{table}";
            DROP FUNCTION fail_membership_test();''')


def check_join(owner, alice, bob):
    alice_id, alice_token = alice
    bob_id, bob_token = bob
    squad = invitations.team(owner)
    invite = invitations.create(squad, owner)
    invitations.request(f"squads/{squad}", alice_token, 404)
    join(invite, None, 401)
    key = str(uuid4())
    first, second = concurrently(
        lambda: join(invite, alice_token, (200, 201), key),
        lambda: join(invite, alice_token, (200, 201), key),
    )
    check(sorted((first[0], second[0])) == [200, 201] and first[1] == second[1],
          "Concurrent replay did not produce a single shared membership")
    verify_membership(squad, first[1], alice_id)
    check(join(invite, alice_token, 200, key)[1] == first[1], "Replay changed membership")
    check(join(invite, alice_token, 409)[1]["errorCode"] == "already_squad_member",
          "A different request duplicated the membership")
    for actor, is_me in ((owner, False), (alice_token, True)):
        roster = invitations.request(f"squads/{squad}/members", actor)["items"]
        matches = [m for m in roster if m["membershipId"] == first[1]["membershipId"]]
        check(len(matches) == 1 and matches[0]["isMe"] == is_me, "Roster differs between participants")
    check(len(rows(squad)) == 2, "Concurrent replay created extra rows")
    passed("valid-join-and-concurrent-idempotency")

    fresh = invitations.team(owner)
    fresh_invite = invitations.create(fresh, owner)
    check(join(fresh_invite, alice_token, 409, key)[1]["errorCode"] == "squad_request_conflict",
          "Request ID reuse with a different code was accepted")
    db.sql(f'''UPDATE "SquadInvitations" SET "CreatedAtUtc"=now()-interval '2 days',
        "ExpiresAtUtc"=now()-interval '1 day' WHERE "Id"='{fresh_invite["id"]}';''')
    check(join(fresh_invite, bob_token, 410)[1]["errorCode"] == "invitation_expired",
          "Expired invite was accepted")
    revoked = invitations.create(fresh, owner)
    invitations.revoke(fresh, revoked["id"], owner)
    check(join(revoked, bob_token, 410)[1]["errorCode"] == "invitation_revoked",
          "Revoked invite was accepted")
    check(len(rows(fresh)) == 1, "Invalid invites created a membership")
    passed("expired-revoked-and-conflicting-requests")

    small = invitations.team(owner, 2)
    last_seat = invitations.create(small, owner)
    results = concurrently(
        lambda: join(last_seat, alice_token, (201, 409)),
        lambda: join(last_seat, bob_token, (201, 409)),
    )
    check(sorted(status for status, _ in results) == [201, 409], "Last seat did not have one winner")
    for (status, result), account_id in zip(results, (alice_id, bob_id)):
        if status == 201:
            verify_membership(small, result, account_id)
        else:
            check(result["errorCode"] == "squad_full", "Last-seat loser got the wrong error")
    check(len(rows(small)) == 2, "Last-seat race overfilled the squad")
    passed("last-seat-race")

    rollback = invitations.team(owner)
    live = invitations.create(rollback, owner)
    key = str(uuid4())
    before = rows(rollback)
    with inject_failure("SquadJoinRequests", "INSERT", f'NEW."RequestId" = \'{key}\''):
        join(live, bob_token, 500, key)
        check(rows(rollback) == before, "Failed join changed memberships")
    verify_membership(rollback, join(live, bob_token, 201, key)[1], bob_id)
    passed("failed-join-rolls-back-and-can-retry")


def check_management(owner, alice, bob, guest):
    _, alice_token = alice
    bob_id, bob_token = bob
    squad = invitations.team(owner)
    invite = invitations.create(squad, owner)
    alice_key = str(uuid4())
    alice_result = join(invite, alice_token, request_id=alice_key)[1]
    alice_member = alice_result["membershipId"]
    bob_member = join(invite, bob_token)[1]["membershipId"]
    leader_member = next(m["Id"] for m in rows(squad) if m["Role"] == "Leader")
    before = rows(squad)
    for action in ("leave", "remove", "transfer-leadership"):
        change(squad, action, None, alice_member, 401)
        change(squad, action, guest, alice_member, 404)
    change(squad, "leave", alice_token, bob_member, 404)
    change(squad, "leave", owner, leader_member, 409)
    change(squad, "remove", alice_token, bob_member, 403)
    change(squad, "transfer-leadership", alice_token, bob_member, 403)
    change(squad, "remove", owner, leader_member, 409)
    change(squad, "transfer-leadership", owner, leader_member, 409)
    check(rows(squad) == before, "Rejected management requests changed memberships")
    passed("membership-management-permissions")

    change(squad, "leave", alice_token, alice_member)
    invitations.request(f"squads/{squad}", alice_token, 404)
    invitations.request(f"squads/{squad}/members", alice_token, 404)
    check(join(invite, alice_token, 200, alice_key)[1] == alice_result, "Ended membership replay changed IDs")
    ended = next(m for m in rows(squad) if m["Id"] == alice_member)
    check(ended["EndReason"] == "Left" and ended["EndedAtUtc"], "Leave did not record end state")
    invitations.request(f"squads/{squad}", alice_token, 404)
    new_alice_member = join(invite, alice_token)[1]["membershipId"]
    check(new_alice_member != alice_member, "Rejoin recycled a historical membership")
    change(squad, "leave", alice_token, alice_member, 404)
    change(squad, "remove", owner, alice_member, 404)
    change(squad, "remove", owner, new_alice_member)
    invitations.request(f"squads/{squad}", alice_token, 404)
    ended = next(m for m in rows(squad) if m["Id"] == new_alice_member)
    check(ended["EndReason"] == "Removed" and ended["EndedAtUtc"], "Remove did not record end state")
    new_alice_member = join(invite, alice_token)[1]["membershipId"]
    passed("leave-remove-rejoin-and-access-revocation")

    before = rows(squad)
    condition = f'NEW."Id" = \'{bob_member}\' AND NEW."Role" = \'Leader\''
    with inject_failure("SquadMemberships", "UPDATE", condition):
        change(squad, "transfer-leadership", owner, bob_member, 500)
        check(rows(squad) == before, "Failed promotion did not restore original leadership")
    passed("failed-transfer-rolls-back")

    outcomes = concurrently(
        lambda: change(squad, "transfer-leadership", owner, bob_member, (204, 403)),
        lambda: change(squad, "transfer-leadership", owner, new_alice_member, (204, 403)),
    )
    check(sorted(outcomes) == [204, 403], "Concurrent transfers did not have one winner")
    winners = [m for m in rows(squad) if m["Role"] == "Leader" and m["EndedAtUtc"] is None]
    winner_id = bob_member if outcomes[0] == 204 else new_alice_member
    winner_token = bob_token if outcomes[0] == 204 else alice_token
    check(len(winners) == 1 and winners[0]["Id"] == winner_id, "Database leader disagrees with winner")
    if outcomes[0] == 204:
        check(winners[0]["AccountId"] == bob_id, "Transfer changed the target account")
    invitations.current(squad, owner, 403)
    invitations.current(squad, winner_token)
    passed("concurrent-transfer-keeps-one-leader-and-updates-permissions")

    other_id, other_token = ((new_alice_member, alice_token) if outcomes[0] == 204
                             else (bob_member, bob_token))
    race = concurrently(
        lambda: change(squad, "transfer-leadership", winner_token, other_id, (204, 404)),
        lambda: change(squad, "leave", other_token, other_id, (204, 409)),
    )
    check(race in ([204, 409], [404, 204]), "Transfer/leave race inconsistent")
    leaders = [m["Id"] for m in rows(squad) if m["Role"] == "Leader" and not m["EndedAtUtc"]]
    check(leaders == [other_id if race[0] == 204 else winner_id], "Transfer/leave lost leadership")
    passed("transfer-racing-leave-keeps-one-leader")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image", help="Use a local API image instead of building deploy/Dockerfile")
    args = parser.parse_args()
    ARTIFACTS.mkdir(parents=True, exist_ok=True)
    report = dict(issues=[112, 113], project=db.PROJECT, status="failed", cases=invitations.CASES)
    with TemporaryDirectory(dir=ARTIFACTS) as temporary:
        if args.api_image:
            override = Path(temporary) / "local-image.json"
            override.write_text(json.dumps({"services": {"api": {"image": args.api_image}}}))

            def compose(*items, check=True, input_text=None):
                items = [item for item in items if item != "--build"]
                if items[0] == "up":
                    items.insert(1, "--no-build")
                return subprocess.run(
                    ["docker", "compose", "--project-name", db.PROJECT,
                     "-f", "compose.yaml", "-f", "compose.data-model-test.yaml",
                     "-f", str(override), *items],
                    cwd=ROOT, env=db.ENV, input=input_text, text=True, capture_output=True, check=check,
                )

            db.compose = compose
        try:
            db.start_api("--build")
            invitations.wait_for_api()
            _, owner = invitations.account()
            alice = invitations.account()
            bob = invitations.account()
            _, guest = invitations.account()
            check_join(owner, alice, bob)
            check_management(owner, alice, bob, guest)
            report["status"] = "passed"
        except Exception as error:
            report["error"] = str(error)
            if getattr(error, "stdout", None):
                (ARTIFACTS / "build.log").write_text(error.stdout, encoding="utf-8")
            raise
        finally:
            logs = db.compose("logs", "--no-color", check=False)
            log_text = logs.stdout + logs.stderr
            for code in invitations.CODES:
                log_text = log_text.replace(code, "[REDACTED_INVITATION]")
            (ARTIFACTS / "compose.log").write_text(log_text, encoding="utf-8")
            cleanup = db.compose("down", "-v", "--remove-orphans", check=False)
            report["cleanupExitCode"] = cleanup.returncode
            if cleanup.returncode:
                report["status"] = "failed"
            (ARTIFACTS / "results.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
            check(cleanup.returncode == 0, "Test resource cleanup failed")
    print(f"Issues #112 and #113: {len(invitations.CASES)} integration groups passed.", flush=True)


if __name__ == "__main__":
    main()
