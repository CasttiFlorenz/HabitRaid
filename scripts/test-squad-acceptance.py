"""#127 squad acceptance: isolated PostgreSQL, real multi-account HTTP and before/after evidence.

Run: python scripts/test-squad-acceptance.py [--api-image candidate-image]
Reuses #112/#113 cases; no production data or email delivery is involved.
"""
import argparse
import hashlib
import importlib.util
import json
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path
from tempfile import TemporaryDirectory
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts/squad-acceptance"
spec = importlib.util.spec_from_file_location("membership", ROOT / "scripts/test-squad-memberships.py")
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)
inv, db = m.invitations, m.db
db.PROJECT = "habitraid-squad-acceptance-" + uuid4().hex[:8]
check = m.check
CASES, CALLS, ACCOUNTS = [], [], []
ACTORS = {}


def redact(value):
    if isinstance(value, dict):
        return {key: ({"sha256": hashlib.sha256(item.encode()).hexdigest(), "length": len(item)}
                      if key == "code" and isinstance(item, str) else redact(item))
                for key, item in value.items()
                if key.lower() not in {"accesstoken", "refreshtoken", "password", "protectedcode", "codehash"}}
    if isinstance(value, list):
        return [redact(item) for item in value]
    return value


def snapshot():
    return json.loads(db.sql('''SELECT json_build_object(
        'squads', (SELECT COALESCE(json_agg(s ORDER BY s."Id"), '[]') FROM "Squads" s),
        'members', (SELECT COALESCE(json_agg(m ORDER BY m."Id"), '[]') FROM "SquadMemberships" m),
        'invitations', (SELECT COALESCE(json_agg(i ORDER BY i."Id"), '[]') FROM
          (SELECT "Id", "SquadId", "CreatedAtUtc", "ExpiresAtUtc", "RevokedAtUtc"
           FROM "SquadInvitations") i));'''))


original_request, original_post, original_account = inv.request, m.post, inv.account


def account():
    aid, token = original_account()
    ACTORS[token] = aid
    return aid, token


def request(path, token=None, expected=200, payload=None, method=None):
    result = original_request(path, token, expected, payload, method)
    if path == "auth/register":
        ACCOUNTS.append(dict(id=result["id"], email=result["email"]))
    elif not path.startswith("auth/"):
        CALLS.append(redact(dict(method=method or ("POST" if payload is not None else "GET"),
                                 actor=ACTORS.get(token), path=path, expected=expected,
                                 request=payload, response=result)))
    return result


def post(path, token, expected, payload):
    before = snapshot() if expected == 500 else None
    status, result = original_post(path, token, expected, payload)
    CALLS.append(redact(dict(method="POST", actor=ACTORS.get(token), path=path,
                            status=status, request=payload, response=result)))
    if before is not None:
        after = snapshot()
        check(before == after, "Injected failure left database changes")
        CALLS.append(dict(injectedFailure=path, status=status, before=before, after=after))
    return status, result


inv.request, m.post, inv.account = request, post, account
previous = None
original_concurrently = m.concurrently


def concurrently(*operations):
    before = snapshot()
    result = original_concurrently(*operations)
    CALLS.append(dict(concurrentResults=redact(list(result)), before=before, after=snapshot()))
    return result


m.concurrently = concurrently


def passed(name):
    global previous
    after = snapshot()
    old_squads = {row["Id"]: row for row in previous["squads"]}
    new_squads = {row["Id"]: row for row in after["squads"]}
    changed = {key for key in old_squads.keys() | new_squads.keys() if old_squads.get(key) != new_squads.get(key)}
    changed.update(set(re.findall(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", json.dumps(CALLS))) &
                   (old_squads.keys() | new_squads.keys()))
    # Membership-only or invitation-only changes must also select their squads.
    for table in ("members", "invitations"):
        old = {row["Id"]: row for row in previous[table]}
        new = {row["Id"]: row for row in after[table]}
        for key in old.keys() | new.keys():
            if old.get(key) != new.get(key): changed.add((new.get(key) or old[key])["SquadId"])
    def selected(state):
        return {table: [row for row in rows if (row["Id"] if table == "squads" else row["SquadId"]) in changed]
                for table, rows in state.items()}
    CASES.append(dict(name=name, status="passed", before=selected(previous), after=selected(after), calls=list(CALLS)))
    CALLS.clear()
    previous = after
    print("PASS " + name, flush=True)


m.passed = passed


def configuration(owner, member, guest):
    _, leader = owner
    member_id, member_token = member
    _, outsider = guest
    data = dict(name="Acceptance readers", description="Evening club", visibility="private", memberLimit=5)
    created = request("squads", leader, 201, dict(**data, requestId=str(uuid4())))
    sid = created["id"]
    path = f"squads/{sid}"
    invite = inv.create(sid, leader)
    preview = inv.preview(invite["code"], member_token)
    check(preview["squadId"] == sid, "Invitation preview refers to another squad")
    m.join(invite, member_token)
    for actor, role in ((leader, "Leader"), (member_token, "Member")):
        expected = dict(id=sid, **data, memberCount=2, status="Active", version=1, myRole=role,
                        permissions=dict(canViewMembers=True, canEdit=role == "Leader", canDisband=role == "Leader"))
        check(request(path, actor) == expected, "Complete squad configuration or permissions differ")
        check(expected in request("squads", actor)["items"], "Own list differs from detail")
        roster = request(path + "/members", actor)["items"]
        check(len(roster) == 2 and sorted(row["role"] for row in roster) == ["Leader", "Member"], "Roster roles/count")
        check(sum(row["isMe"] for row in roster) == 1, "Roster current user flag")
        check(all(set(row) == {"membershipId", "role", "nickname", "avatar", "isMe"} for row in roster), "Private account fields leaked")
    request(path, outsider, 404)
    request(path + "/members", outsider, 404)
    check(request("squads", outsider)["items"] == [], "Outsider own list leaked a private squad")
    inv.current(sid, member_token, 403)
    inv.create(sid, member_token, expected=403)
    inv.current(sid, outsider, 404)
    request(path, None, 401)
    passed("complete-configuration-roster-invitation-and-private-visibility")

    edit = dict(data, name="Updated readers", visibility="public", expectedVersion=1)
    request(path, member_token, 403, edit, "PUT")
    request(path, outsider, 404, edit, "PUT")
    updated = request(path, leader, 200, edit, "PUT")
    check(updated["version"] == 2 and updated["name"] == "Updated readers", "Edit response")
    for actor, role in ((leader, "Leader"), (member_token, "Member"), (outsider, None)):
        view = request(path, actor)
        check(view == dict(updated, myRole=role, permissions=dict(canViewMembers=role is not None,
              canEdit=role == "Leader", canDisband=role == "Leader")), "Edited settings did not read back")
    request(path + "/members", outsider, 404)
    m.change(sid, "remove", member_token, next(r["Id"] for r in m.rows(sid) if r["AccountId"] == member_id), 403)
    passed("settings-readback-public-summary-and-management-permissions")

    body = dict(confirmed=True, expectedVersion=2)
    request(path + "/disband", member_token, 403, body)
    request(path + "/disband", outsider, 404, body)
    result = request(path + "/disband", leader, 200, body)
    check(result["status"] == "Disbanded" and result["memberCount"] == 2, "Disband response")
    for actor in (leader, member_token):
        check(request(path, actor)["status"] == "Disbanded", "Disband history missing")
        check(not request("squads", actor)["items"], "Disbanded squad remains active")
    request(path, outsider, 404)
    inv.preview(invite["code"], outsider, 410)
    passed("disband-history-and-invitation-invalidation")


def main():
    global previous
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image", help="Candidate API image; omit to build current checkout")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    report = dict(issue=127, candidateSha=subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip(),
                  scriptSha256=hashlib.sha256(Path(__file__).read_bytes()).hexdigest(), project=db.PROJECT,
                  startedAtUtc=datetime.now(timezone.utc).isoformat(), status="failed", accounts=ACCOUNTS, cases=CASES)
    with TemporaryDirectory(dir=OUT) as temporary:
        if args.api_image:
            override = Path(temporary) / "image.json"
            override.write_text(json.dumps({"services": {"api": {"image": args.api_image}}}))
            def compose(*items, check=True, input_text=None):
                items = [item for item in items if item != "--build"]
                if items and items[0] == "up": items.insert(1, "--no-build")
                return subprocess.run(["docker", "compose", "--project-name", db.PROJECT, "-f", "compose.yaml",
                    "-f", "compose.data-model-test.yaml", "-f", str(override), *items], cwd=ROOT, env=db.ENV,
                    input=input_text, capture_output=True, text=True, check=check)
            db.compose = compose
        try:
            db.start_api("--build")
            inv.wait_for_api()
            cid = db.compose("ps", "-q", "api").stdout.strip()
            report["apiImageId"] = subprocess.check_output(["docker", "inspect", "--format", "{{.Image}}", cid], text=True).strip()
            owner, alice, bob, guest = [inv.account() for _ in range(4)]
            previous = snapshot()
            configuration(owner, alice, guest)
            m.check_join(owner[1], alice, bob)
            m.check_management(owner[1], alice, bob, guest[1])
            report["status"] = "passed"
        except Exception as error:
            report["error"] = str(error)
            try:
                report["failureState"] = snapshot() if db.BASE_URL else None
            except Exception:
                report["failureState"] = None
            report["pendingCalls"] = list(CALLS)
            raise
        finally:
            cleanup = db.compose("down", "-v", "--remove-orphans", check=False)
            report["cleanupExitCode"] = cleanup.returncode
            if cleanup.returncode: report["status"] = "failed"
            report["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
            (OUT / "results.json").write_text(json.dumps(redact(report), ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            check(cleanup.returncode == 0, "Acceptance resources were not cleaned up")
    print(f"Issue #127: {len(CASES)} groups passed.", flush=True)


if __name__ == "__main__": main()
