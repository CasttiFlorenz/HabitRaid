"""Authenticated API regression for #188–190. Uses a disposable Compose project."""
import argparse
import importlib.util
import json
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Barrier
from uuid import uuid4

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("inv", Path(__file__).with_name("test-squad-invitations.py"))
inv = importlib.util.module_from_spec(spec)
spec.loader.exec_module(inv)
db, request, check = inv.db, inv.request, inv.check
db.PROJECT = f"habitraid-raid-http-{uuid4().hex[:10]}"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--api-image", help="Reuse a local published API image")
    args = parser.parse_args()
    with TemporaryDirectory() as root:
        if args.api_image:
            override = Path(root) / "image.json"
            override.write_text(json.dumps({"services": {"api": {"image": args.api_image}}}), encoding="utf-8")

            def compose(*items, check=True, input_text=None):
                return subprocess.run(
                    ["docker", "compose", "--project-name", db.PROJECT,
                     "-f", "compose.yaml", "-f", "compose.data-model-test.yaml",
                     "-f", str(override), *items], cwd=db.ROOT, env=db.ENV,
                    input=input_text, text=True, capture_output=True, check=check)
            db.compose = compose
        try:
            db.start_api("--no-build" if args.api_image else "--build")
            inv.wait_for_api()
            exercise()
        finally:
            db.compose("down", "-v", "--remove-orphans")


def race(*calls):
    gate = Barrier(len(calls), timeout=15)

    def run(call):
        gate.wait()
        return call()

    with ThreadPoolExecutor(max_workers=len(calls)) as pool:
        return list(pool.map(run, calls))


def exercise():
    _, owner = inv.account()
    _, peer = inv.account()
    _, outsider = inv.account()
    team = inv.team(owner)
    base = f"squads/{team}"
    invite = inv.create(team, owner)

    def join():
        return request("squad-invitations/join", peer, 201,
                       dict(code=invite["code"], requestId=str(uuid4())))["membershipId"]

    options = base + "/raid-options"
    config = base + "/raid-preparation"
    choice = config + "/participation"
    request(options, expected=401)
    request(options, outsider, 404)
    request(config, outsider, 404)
    solo = request(options, owner)
    check(len(solo) == 1 and not solo[0]["selectable"] and solo[0]["disabledReasons"],
          "One member must see the minimum player restriction")
    peer_id = join()
    leader_id = next(m["membershipId"] for m in request(base + "/members", owner)["items"] if m["isMe"])
    item, = request(options, peer)
    check(item["selectable"] and "defeat-boss" in item["objectives"], "No selectable objective")
    check(item["duration"]["minimum"] <= 1440 <= item["duration"]["maximum"], "Bad duration range")
    check(any(d["code"] == "normal" and d["bossVersionId"] for d in item["difficulties"]),
          "Difficulty does not identify the boss version")
    inv.passed("authenticated-options-and-minimum-team-size")

    # Verify the simulation's opening income against the deployed check-in pipeline.
    for actor in (owner, peer):
        check(request("action-points/balance", actor)["balance"] == 0, "Unexpected starting balance")
        habit = request("habits", actor, 201, dict(name="Read", requestId=str(uuid4())))
        path = "habits/" + habit["id"]
        plan = request(path + "/check-in-plan", actor, 200,
                       dict(requestId=str(uuid4()), expectedVersion=1, weeklyTargetDays=3,
                            method="count", targetCount=10, unit="pages"), method="PUT")
        submit = dict(requestId=str(uuid4()), planVersion=plan["version"], count=10, unit="pages")
        request(path + "/check-ins", actor, 201, submit)
        request(path + "/check-ins", actor, 200, submit)
        check(request("action-points/balance", actor)["balance"] == item["costs"]["attack"],
              "One genuine daily credit must fund exactly one v1 attack")
    inv.passed("two-players-earn-opening-cost-with-idempotent-check-ins")

    def put(actor, data, expected=200, url=config):
        return request(url, actor, expected, data, method="PUT")

    initial = dict(templateId=item["templateId"], templateVersion=item["templateVersion"],
                   expectedVersion=None, participantMembershipIds=[leader_id, peer_id],
                   objective="defeat-boss", durationMinutes=1440, difficulty="normal")
    put(peer, initial, 403)
    put(outsider, initial, 404)
    for patch in [dict(objective="wrong"), dict(durationMinutes=1), dict(difficulty="wrong"),
                  dict(participantMembershipIds=[leader_id, str(uuid4())])]:
        put(owner, initial | patch, 400)
    saved = put(owner, initial, (200, 201))
    v1 = saved["version"]
    prep = saved["preparationId"]
    edit_base = initial | dict(preparationId=prep)
    check(v1 == 1 and saved["readyCount"] == 0, "Unexpected initial configuration")
    read = request(config, peer)
    check(read["preparationId"] == prep and read["version"] == v1, "Member could not read config")
    check({m["membershipId"] for m in read["members"]} == {leader_id, peer_id}, "Wrong scope")
    inv.passed("leader-only-save-and-shared-scope")

    yes = dict(preparationId=prep, version=v1, participating=True)
    put(outsider, yes, 404, choice)
    put(peer, yes | dict(membershipId=leader_id), 400, choice)
    put(peer, yes | dict(accountId=str(uuid4())), 400, choice)
    check(put(peer, yes, url=choice)["readyCount"] == 1, "First choice was lost")
    check(put(peer, yes, url=choice)["readyCount"] == 1, "Duplicate counted twice")
    check(put(peer, yes | dict(participating=False), url=choice)["readyCount"] == 0, "Cancel failed")
    race(lambda: put(owner, yes, url=choice), lambda: put(peer, yes, url=choice))
    check(request(config, owner)["readyCount"] == 2, "Concurrent choices lost")
    inv.restart_api()
    check(request(config, peer)["readyCount"] == 2, "Restart lost confirmations")
    inv.passed("self-only-confirm-cancel-concurrent-and-restart")

    put(owner, initial | dict(expectedVersion=v1, preparationId=str(uuid4())), 409)
    put(owner, edit_base | dict(expectedVersion=v1, difficulty="unknown"), 400)
    check(request(config, owner)["readyCount"] == 2, "Rejected edits invalidated existing choices")

    def edit(minutes):
        return put(owner, edit_base | dict(expectedVersion=v1, durationMinutes=minutes), (200, 409))

    edits = race(lambda: edit(2880), lambda: edit(4320))
    check(sum(e.get("version") == v1 + 1 for e in edits) == 1, "Lost update or double save")
    v2 = request(config, peer)
    check(v2["version"] == v1 + 1 and v2["readyCount"] == 0, "Old selections counted")
    check(v2["durationMinutes"] in (2880, 4320), "New duration missing")
    stale = put(peer, yes, 409, choice)
    check(stale["errorCode"] == "raid_reconfirmation_required", "Must distinguish old confirmation")
    put(owner, edit_base | dict(expectedVersion=v1), 409)
    put(peer, edit_base | dict(expectedVersion=v2["version"]), 403)
    check(request(config, owner)["version"] == v2["version"], "Failed edits changed version")
    inv.passed("compare-and-swap-and-invalidate-prior-confirmations")

    current = yes | dict(version=v2["version"])
    put(peer, current, url=choice)
    request(base + "/leave", peer, 204, dict(membershipId=peer_id))
    check(request(config, owner)["readyCount"] == 0, "Departed member still counts")
    new_peer_id = join()
    check(new_peer_id != peer_id, "Expected new membership")
    put(peer, current, 403, choice)
    inv.passed("rejoining-does-not-restore-old-choice")

    db.sql('UPDATE "RaidTemplates" SET "Enabled" = false;')
    check(not any(o["selectable"] for o in request(options, owner)), "Disabled template offered")
    rejected = put(owner, edit_base | dict(expectedVersion=v2["version"],
                                           participantMembershipIds=[leader_id, new_peer_id]), 409)
    check(rejected["errorCode"] == "raid_template_unavailable", "Wrong disabled template error")
    inv.passed("disabled-template-rechecked-on-write")


if __name__ == "__main__":
    main()
