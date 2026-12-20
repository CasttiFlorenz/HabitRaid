"""Authenticated API regression for #188–193, #207–213 and #235–237. Uses a disposable Compose project."""
import argparse
import importlib.util
import json
import re
import subprocess
import sys
import time
from datetime import datetime
from urllib.error import HTTPError
from urllib.parse import quote
from urllib.request import ProxyHandler, Request, build_opener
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


def server_clock(snapshot):
    # Python 3.10 expects six fractional digits, .NET emits up to seven.
    stamp = re.sub(r"\.(\d{1,7})(?=Z|[+-])", lambda m: "." + m[1].ljust(6, "0")[:6], snapshot["serverTime"])
    server_time = datetime.fromisoformat(stamp.replace("Z", "+00:00"))
    check(server_time.utcoffset() is not None, "Server time must include a UTC offset")
    return server_time


def battle_state(snapshot):
    server_clock(snapshot)
    return {key: value for key, value in snapshot.items() if key != "serverTime"}


class RaidClient:
    """Native bearer transport with SignalR JSON framing over Long Polling."""
    def __init__(self, token):
        self.headers = {"Authorization": "Bearer " + token, "Content-Type": "text/plain"}
        self.http = build_opener(ProxyHandler({}))
        self.url = db.BASE_URL + "/hubs/raid"
        result = json.loads(self.exchange("POST", b"", "/negotiate?negotiateVersion=1"))
        self.url += "?id=" + quote(result["connectionToken"], safe="")
        self.events = []
        self.notices = []
        self.exchange("GET")
        self.send(dict(protocol="json", version=1))
        check(self.read() == [{}], "Invalid SignalR handshake")

    def exchange(self, method, data=None, suffix=""):
        with self.http.open(Request(self.url + suffix, data, self.headers, method=method), timeout=8) as response:
            return response.read()

    def send(self, message):
        self.exchange("POST", json.dumps(message).encode() + b"\x1e")

    def read(self):
        return [json.loads(m) for m in self.exchange("GET").split(b"\x1e") if m]

    def call(self, run, target="Subscribe", error=None):
        invocation = str(uuid4())
        self.send(dict(type=1, target=target, invocationId=invocation, arguments=[run]))
        while True:
            for message in self.read():
                if message["type"] == 1:
                    if message["target"] == "RaidReportReady":
                        self.notices.extend(message["arguments"])
                        continue
                    check(message["target"] == "RaidChanged", "Unexpected event")
                    self.events.extend(message["arguments"])
                elif message["type"] == 3:
                    check(message["invocationId"] == invocation and
                          (error in message.get("error", "") if error else "error" not in message), str(message))
                    return

    def close(self):
        self.exchange("DELETE")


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


def earn_point(actor, item):
    check(request("action-points/balance", actor)["balance"] == 0, "Unexpected starting balance")
    habit = request("habits", actor, 201, dict(name="Read", requestId=str(uuid4())))
    path = "habits/" + habit["id"]
    plan = request(path + "/check-in-plan", actor, 200,
                   dict(requestId=str(uuid4()), expectedVersion=1, weeklyTargetDays=3,
                        method="count", targetCount=10), method="PUT")
    submit = dict(requestId=str(uuid4()), planVersion=plan["version"], count=10)
    request(path + "/check-ins", actor, 201, submit)
    request(path + "/check-ins", actor, 200, submit)
    check(request("action-points/balance", actor)["balance"] == item["costs"]["attack"],
          "One genuine daily credit must fund exactly one v1 attack")


def exercise():
    owner_account, owner = inv.account()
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
    readiness = config + "/readiness"
    request(readiness, expected=401)
    request(readiness, outsider, 404)
    request(readiness, owner, 404)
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
    check({d["code"]: (d["bossMaxHp"], d["bossDefense"], d["hpPerExtraPlayer"], d["victoryExperience"])
           for d in item["difficulties"]} == {"normal": (16, 1, 8, 10), "hard": (24, 2, 12, 20)},
          "Difficulty stats or victory experience mismatch")
    inv.passed("authenticated-options-and-minimum-team-size")

    # Verify the simulation's opening income against the deployed check-in pipeline.
    for actor in (owner, peer):
        earn_point(actor, item)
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
    pending = request(readiness, owner)
    check(not pending["canStart"] and "pending_confirmation" in pending["blockers"],
          "An unconfirmed member must block starting")
    check(pending["preparation"]["preparationId"] == prep, "Readiness returned wrong preparation")
    check(pending["canConfigure"] and pending["canChoose"], "Leader permissions missing")
    check(put(peer, yes | dict(participating=False), url=choice)["readyCount"] == 0, "Cancel failed")
    race(lambda: put(owner, yes, url=choice), lambda: put(peer, yes, url=choice))
    check(request(config, owner)["readyCount"] == 2, "Concurrent choices lost")
    ready = request(readiness, owner)
    peer_ready = request(readiness, peer)
    check(ready["canStart"] and not ready["blockers"], "Confirmed squad cannot start")
    check(not peer_ready["canStart"] and not peer_ready["canConfigure"] and peer_ready["canChoose"],
          "A selected member must not receive leader permissions")
    preview = ready["preview"]
    check(preview["bossMaxHp"] > 0 and preview["bossDefense"] >= 0 and preview["nextMidnight"],
          "Missing combat preview")
    check({c["membershipId"] for c in preview["characters"]} == {leader_id, peer_id},
          "Combat preview does not match confirmed members")
    check(all(set(c) == {"membershipId", "level", "maxHp", "attack", "defense"}
              for c in preview["characters"]), "Unexpected character detail exposed")
    check(preview["myRisk"] == {"missedHabits": 0, "nightDamage": 0, "shield": 0}, "Unexpected private risk details")
    check(set(ready["canAfford"]) == {"attack", "defense", "support", "rescue"}
          and ready["canAfford"]["attack"], "Missing opening action affordability")
    check(owner_account not in json.dumps(ready) and '"balance"' not in json.dumps(ready),
          "Readiness leaked a raw account identifier or balance")
    request(readiness, outsider, 404)
    inv.passed("authenticated-readiness-permissions-preview-and-privacy")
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
    departed = request(readiness, owner)
    check(not departed["canStart"] and "insufficient_players" in departed["blockers"],
          "Departed member must not count toward the starting quorum")
    request(readiness, peer, 404)
    new_peer_id = join()
    check(new_peer_id != peer_id, "Expected new membership")
    put(peer, current, 403, choice)
    inv.passed("rejoining-does-not-restore-old-choice")

    exercise_start()
    exercise_team_actions(leader_id)
    exercise_rescue(leader_id)

    db.sql('UPDATE "RaidTemplates" SET "Enabled" = false;')
    check(not any(o["selectable"] for o in request(options, owner)), "Disabled template offered")
    rejected = put(owner, edit_base | dict(expectedVersion=v2["version"],
                                           participantMembershipIds=[leader_id, new_peer_id]), 409)
    check(rejected["errorCode"] == "raid_template_unavailable", "Wrong disabled template error")
    inv.passed("disabled-template-rechecked-on-write")

    # Populate the closed preparation and its run in the disposable database.
    run_id = str(uuid4())
    db.sql(f'''
        INSERT INTO "RaidRuns" ("Id","RaidPreparationId","PreparationVersion","StartedAt",
                                "EndsAt","BossHp","Status","Rules")
        SELECT '{run_id}', '{prep}', "Version", NOW(), NOW() + interval '1 day',
               24, 'Active', jsonb_build_object(
               'SquadId','{team}','SquadName','Private readers','RaidTemplateId','{item["templateId"]}',
               'TemplateCode','fixture','TemplateName','Fixture','RaidRuleVersionId',"RaidRuleVersionId",
               'RuleVersion',1,'Objective','defeat-boss','Difficulty','normal','DurationMinutes',1440,
               'MinimumPlayers',2,'MinimumLevel',1,'BossMaxHp',24,'BossDefense',2,'DamagePerMiss',1,
               'NightDamageCap',5,'AttackCost',1,'DefenseCost',1,'SupportCost',1,'RescueCost',1,
               'VictoryExperience',1,'VictoryItemId','fixture')
        FROM "RaidPreparationVersions"
        WHERE "RaidPreparationId" = '{prep}' AND "Version" = {v2["version"]};
        INSERT INTO "RaidRunParticipants" ("RaidRunId","AccountId","MembershipId","Contribution")
        VALUES ('{run_id}','{owner_account}','{leader_id}',0);
        UPDATE "RaidPreparations" SET "IsClosed" = true WHERE "Id" = '{prep}';
    ''')
    started = request(readiness, owner)
    check(started["runId"] == run_id and not started["canStart"] and
          not started["canConfigure"] and not started["canChoose"], "Started preparation permissions incorrect")
    check(request(readiness, peer).get("runId") is None, "New membership must not inherit run access")
    request(readiness, outsider, 404)
    inv.passed("started-run-readback-and-membership-privacy")


def exercise_start():
    _, owner = inv.account()
    peer_account, peer = inv.account()
    _, outsider = inv.account()
    team = inv.team(owner)
    base = f"squads/{team}"
    config = base + "/raid-preparation"
    readiness = config + "/readiness"
    start = config + "/start"
    invite = inv.create(team, owner)

    def join():
        return request("squad-invitations/join", peer, 201,
                       dict(code=invite["code"], requestId=str(uuid4())))["membershipId"]

    peer_id = join()
    owner_id = next(m["membershipId"] for m in request(base + "/members", owner)["items"] if m["isMe"])
    item, = request(base + "/raid-options", owner)

    def save(expected_version=None, preparation_id=None):
        data = dict(templateId=item["templateId"], templateVersion=item["templateVersion"],
                    expectedVersion=expected_version, participantMembershipIds=[owner_id, peer_id],
                    objective="defeat-boss", durationMinutes=1440, difficulty="normal")
        if preparation_id is not None:
            data["preparationId"] = preparation_id
        saved = request(config, owner, (200, 201), data, method="PUT")
        return dict(preparationId=saved["preparationId"], version=saved["version"])

    def confirm(actor, data):
        request(config + "/participation", actor, 200, data | dict(participating=True), method="PUT")

    def reject(path, actor, payload, status, code):
        result = request(path, actor, status, payload)
        check(result["errorCode"] == code, f"{path}: expected {code}, got {result}")

    def run_count(data):
        return int(db.sql(f'''SELECT COUNT(*) FROM "RaidRuns"
                             WHERE "RaidPreparationId" = '{data["preparationId"]}';'''))

    lobby = base + "/raid-lobby"
    cancel = config + "/cancel"
    runs = base + "/raid-runs/"
    request(lobby, expected=401)
    request(lobby, outsider, 404)
    check(request(lobby, owner)["phase"] == "none" and not request(lobby, peer)["canCreate"], "Empty lobby")
    abandoned = save()
    confirm(owner, abandoned)
    reject(cancel, peer, abandoned, 403, "leader_required")
    reject(cancel, owner, abandoned | dict(version=2), 409, "raid_preparation_stale")
    request(cancel, owner, 200, abandoned)
    check(request(lobby, owner)["phase"] == "none", "Cancelled preparation still visible")
    reject(start, owner, abandoned, 409, "raid_preparation_stale")
    current = save()
    check(current != abandoned and request(config, owner)["readyCount"] == 0, "Reused cancelled confirmation")
    check(request(lobby, peer)["canChoose"] and not request(lobby, peer)["canCancel"], "Member permissions")
    inv.passed("cancel-before-start-and-invalidate-old-version")
    request(start, expected=401, payload=current)
    request(start, outsider, 404, current)
    reject(start, owner, current | dict(version=0), 400, "invalid_raid_start")
    reject(start, peer, current, 403, "leader_required")
    reject(start, owner, current | dict(version=current["version"] + 1), 409,
           "raid_preparation_stale")
    confirm(owner, current)
    reject(start, owner, current, 409, "raid_requirements_not_met")
    check(run_count(current) == 0, "Rejected start created a run")
    confirm(peer, current)
    check(request(readiness, owner)["canStart"], "Confirmed preparation must be startable")
    check(request(lobby, owner)["canStart"], "Leader cannot start from lobby")
    request(base + "/leave", peer, 204, dict(membershipId=peer_id))
    check(not request(lobby, owner)["canStart"], "Lobby kept departed confirmation")
    reject(start, owner, current, 409, "raid_requirements_not_met")
    check(run_count(current) == 0, "Start after a participant leaves created a run")
    inv.passed("start-rechecks-authentication-version-confirmation-and-membership")

    peer_id = join()
    current = save(current["version"], current["preparationId"])
    confirm(owner, current)
    confirm(peer, current)
    request(base + "/transfer-leadership", owner, 204, dict(membershipId=peer_id))
    reject(start, owner, current, 403, "leader_required")
    check(run_count(current) == 0, "Former leader created a run")
    preview = request(readiness, peer)["preview"]
    earn_point(peer, item)
    first, second = race(lambda: request(start, peer, 200, current),
                         lambda: request(start, peer, 200, current))
    print("POST raid-preparation/start 200", json.dumps(first))
    check(request("action-points/balance", peer)["balance"] == item["costs"]["attack"],
          "Starting the raid changed the balance earned after preview")
    check(first == second and first == request(start, peer, 200, current),
          "Concurrent or repeated start returned a different run")
    check(run_count(current) == 1, "Repeated start created multiple runs")
    check(first["preparationId"] == current["preparationId"] and first["version"] == current["version"],
          "Run used a different preparation")
    check(first["bossHp"] == first["bossMaxHp"] == preview["bossMaxHp"], "Wrong initial boss health")
    expected_hp = {m["membershipId"]: m["maxHp"] for m in preview["characters"]}
    check(len(first["participants"]) == len(expected_hp) and
          {m["membershipId"] for m in first["participants"]} == set(expected_hp) and
          all(m["contribution"] == 0 and m["currentHp"] == m["maxHp"] == expected_hp[m["membershipId"]]
              for m in first["participants"]), "Run did not initialize the preview roster")
    for actor in (owner, peer):
        read = request(readiness, actor)
        check(read["runId"] == first["runId"] and not read["canStart"], "Run not visible to confirmed member")
    inv.passed("concurrent-idempotent-start-and-stable-participant-initialization")

    reject(base + "/leave", owner, dict(membershipId=owner_id), 409, "raid_roster_locked")
    reject(base + "/remove", peer, dict(membershipId=owner_id), 409, "raid_roster_locked")
    squad_version = request(base, peer)["version"]
    reject(base + "/disband", peer, dict(confirmed=True, expectedVersion=squad_version),
           409, "raid_roster_locked")
    request(base + "/transfer-leadership", peer, 204, dict(membershipId=owner_id))
    check(request(start, owner, 200, current) == first, "Leadership transfer changed the initialized run")
    check(run_count(current) == 1, "Leadership transfer created another run")
    inv.passed("active-raid-roster-locked-but-leadership-transfer-allowed")

    run = first["runId"]
    reject(cancel, owner, current, 409, "raid_roster_locked")
    request(runs + run, expected=401)
    reject(runs + run, outsider, None, 404, "raid_run_not_found")
    request("squad-invitations/join", outsider, 201, dict(code=inv.create(team, owner)["code"], requestId=str(uuid4())))
    check(request(lobby, outsider).get("runId") is None, "Spectator received run ID")
    for key in ("current", run, str(uuid4())):
        reject(runs + key, outsider, None, 404, "raid_run_not_found")

    # Seed a public action, including private references that must never appear in either response.
    ledger, action_request = str(uuid4()), str(uuid4())
    db.sql(f'''
        UPDATE "RaidRuns" SET "StateVersion"=1, "BossHp"="BossHp"-3 WHERE "Id"='{run}';
        UPDATE "RaidRunParticipants" SET "Contribution"=3
          WHERE "RaidRunId"='{run}' AND "AccountId"='{peer_account}';
        INSERT INTO "RaidActions" ("Id","RaidRunId","AccountId","RequestId","Kind","VersionBefore","VersionAfter",
          "BossHpBefore","BossHpAfter","ContributionBefore","ContributionAfter","EffectAmount","PointCost",
          "LedgerEntryId","CreatedAt")
        VALUES ('{uuid4()}','{run}','{peer_account}','{action_request}','attack',0,1,
          {first["bossHp"]},{first["bossHp"]-3},0,3,3,1,'{ledger}',now());
    ''')
    inv.restart_api()
    for token, balance in ((owner, 0), (peer, 1)):
        state = request(lobby, token)
        check(state["phase"] == "active" and state["runId"] == run, "Reentry after restart")
        battle = request(runs + "current", token)
        by_id = request(runs + run, token)
        check(battle_state(battle) == battle_state(by_id) and
              server_clock(battle) <= server_clock(by_id) and
              battle["runId"] == run and battle["version"] == 1 and
              battle["boss"]["currentHp"] == first["bossHp"] - 3 and battle["teamContribution"] == 3 and
              battle["myBalance"] == balance and battle["actions"]["attack"] == bool(balance) and
              battle["recentEvents"][0]["kind"] == "attack", "Current state or caller balance incorrect")
        wire = json.dumps(battle)
        fields = []
        json.loads(wire, object_hook=lambda obj: fields.extend(obj.keys()))
        check(not any(value in wire for value in (ledger, action_request, peer_account)) and
              not {"accountId", "requestId", "ledgerEntryId", "ledger", "habits", "pointCost"}.intersection(fields)
              and [key for key in fields if "balance" in key.lower()] == ["myBalance"], "Private data leaked")
    inv.passed("restart-restores-same-current-version-and-only-personal-balance")

    db.sql(f'''
        ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "TestLobbySettlementHold"
            CHECK ("RaidRunId" <> '{run}') NOT VALID;
        UPDATE "RaidRuns" SET "Status"='Ended',"BossHp"=0 WHERE "Id"='{run}';
        INSERT INTO "RaidSettlements" ("RaidRunId","Reason","EndedAtUtc","FinalBossHp","Phase")
          VALUES ('{run}','Victory',now(),0,'Pending');
        INSERT INTO "RaidSettlementContributions" ("RaidRunId","AccountId","Contribution","FinalHp")
        SELECT p."RaidRunId",p."AccountId",p."Contribution",c."CurrentHp"
        FROM "RaidRunParticipants" p JOIN "RaidCharacters" c
          ON c."RaidRunId"=p."RaidRunId" AND c."AccountId"=p."AccountId"
        WHERE p."RaidRunId"='{run}';
    ''')
    check(request(lobby, owner)["phase"] == "settling", "Pending settlement hidden")
    reject(cancel, owner, current, 409, "raid_roster_locked")
    check(not any(request(runs + run, peer)["actions"].values()), "Settling run allowed actions")
    # Navigation still uses a synthetic completed result. Hold the real worker while checking the intermediate phase.
    db.sql(f'''UPDATE "RaidSettlements" SET "Phase"='Completed',"CompletedAtUtc"=now()
               WHERE "RaidRunId"='{run}';
               ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "TestLobbySettlementHold";''')
    check(request(lobby, owner)["canCreate"] and not request(lobby, peer)["canCreate"], "New raid permissions")
    history = request(runs + run, peer)
    check(history["phase"] == "completed" and history["endReason"] == "Victory", "Missing report")
    data = dict(templateId=item["templateId"], templateVersion=item["templateVersion"],
                participantMembershipIds=[owner_id, peer_id], objective="defeat-boss",
                durationMinutes=1440, difficulty="normal")

    def create_next():
        return request(config, owner, (200, 409), data, method="PUT")

    results = race(create_next, create_next)
    check(sum(x.get("errorCode") == "raid_preparation_stale" for x in results) == 1, "Concurrent creation")
    saved = next(x for x in results if "preparationId" in x)
    check(saved["readyCount"] == 0 and request(lobby, peer)["phase"] == "preparing", "Reused confirmations")
    request(runs + "current", peer, 404)
    next_input = dict(preparationId=saved["preparationId"], version=saved["version"])
    for token in (owner, peer):
        confirm(token, next_input)
    next_run = request(start, owner, 200, next_input)["runId"]
    check(next_run != run and request(runs + "current", peer)["runId"] == next_run and
          battle_state(request(runs + run, peer)) == battle_state(history), "Next run lost previous report")
    inv.passed("settlement-concurrent-next-creation-and-preserved-history")

    exercise_attack(runs, next_run, peer, peer_account, owner, outsider, item, run)


def wait_sql(statement, expected):
    for _ in range(50):
        if db.sql(statement).strip() == expected:
            return
        time.sleep(.4)
    raise AssertionError("Timed out waiting for " + expected)


def exercise_attack(runs, run, peer, peer_account, owner, outsider, item, previous):
    battle = runs + run
    path = battle + "/actions"
    attack = dict(requestId=str(uuid4()), expectedVersion=0, kind="attack")

    def rejected(token, payload, code, status=409):
        check(request(path, token, status, payload)["errorCode"] == code, code)

    def snapshot():
        counts = db.sql(f'''
            SELECT (SELECT count(*) FROM "RaidActions" WHERE "RaidRunId"='{run}'),
                   (SELECT count(*) FROM "ActionPointLedgerEntries" WHERE "RaidRunId"='{run}'),
                   (SELECT count(*) FROM "RaidIncomeAllocations" x JOIN "ActionPointLedgerEntries" e
                    ON x."DebitId"=e."Id" WHERE e."RaidRunId"='{run}'),
                   (SELECT count(*) FROM "RaidNights" WHERE "RaidRunId"='{run}'),
                   (SELECT count(*) FROM "RaidSettlements" WHERE "RaidRunId"='{run}');
        ''')
        return battle_state(request(battle, peer)), counts.strip()

    before = snapshot()
    request(path, expected=401, payload=attack)
    rejected(outsider, attack, "raid_run_not_found", 404)
    rejected(owner, attack, "insufficient_action_points")
    rejected(peer, attack | dict(expectedVersion=1), "raid_version_stale")
    rejected(peer, attack | dict(kind="unknown"), "invalid_raid_action", 400)
    for extra in (dict(damage=100), dict(pointCost=0), dict(accountId=peer_account)):
        request(path, peer, 400, attack | extra)
    check(snapshot() == before, "Unauthorised or invalid attack mutated state")

    db.sql(f'''UPDATE "RaidCharacters" SET "Alive"=false, "CurrentHp"=0
               WHERE "RaidRunId"='{run}' AND "AccountId"='{peer_account}';''')
    rejected(peer, attack, "raid_character_down")
    db.sql(f'''UPDATE "RaidCharacters" SET "Alive"=true, "CurrentHp"="MaxHp"
               WHERE "RaidRunId"='{run}' AND "AccountId"='{peer_account}';''')
    check(snapshot() == before, "Down player changed state")
    inv.passed("attack-authority-frozen-input-and-no-funds")

    listener, other, denied = RaidClient(owner), RaidClient(peer), RaidClient(outsider)
    listener.call(run)
    other.call(previous)
    denied.call(run, error="raid_run_not_found")
    denied.close()
    inv.passed("signalr-authenticated-handshake-and-frozen-membership")

    # The real debit and FIFO allocation execute before this action insert fails.
    db.sql('''ALTER TABLE "RaidActions" ADD CONSTRAINT "CK_AttackFailure" CHECK (false) NOT VALID;''')
    try:
        request(path, peer, 500, attack)
    finally:
        db.sql('''ALTER TABLE "RaidActions" DROP CONSTRAINT "CK_AttackFailure";''')
    check(snapshot() == before, "Failed action retained the debit, allocation or battle changes")
    listener.call(run)
    check(not listener.events, "Rollback emitted an event")
    inv.passed("attack-rollback-after-debit")

    def hit():
        return request(path, peer, 200, attack)

    first, second = race(hit, hit)
    listener.call(run, "Unsubscribe")
    other.call(previous)
    check(listener.events == [dict(runId=run, version=1)] and not other.events, "Incorrect fan-out")
    listener.close()
    other.close()
    inv.passed("signalr-committed-version-once-and-cross-run-isolation")
    check(first == second and first == dict(actionId=first["actionId"], runId=run, **attack_receipt(attack)),
          f"Unexpected attack receipt {first}")
    state, counts = snapshot()
    check(counts == "1|1|1|0|0" and state["boss"]["currentHp"] == 11 and state["version"] == 1
          and state["teamContribution"] == 5 and state["myBalance"] == 0
          and all(m["currentHp"] == m["maxHp"] for m in state["members"]), f"Attack effects {counts}")
    rejected(peer, attack | dict(expectedVersion=1), "raid_request_conflict")
    rejected(peer, attack | dict(requestId=str(uuid4())), "raid_version_stale")
    rejected(peer, dict(requestId=str(uuid4()), expectedVersion=1, kind="attack"), "insufficient_action_points")
    earn_point(peer, item)
    inv.restart_api()
    check(hit() == first and request(battle, peer)["myBalance"] == 1, "Replay changed after new credit")
    inv.passed("one-concurrent-attack-and-stable-receipt-after-restart")

    db.sql(f'''UPDATE "RaidRuns" SET "BossHp"=2 WHERE "Id"='{run}';''')
    last = dict(requestId=str(uuid4()), expectedVersion=1, kind="attack")
    reconnected = RaidClient(owner)
    reconnected.call(run)
    reconnected.call(run, "Unsubscribe")
    report = f"raid-runs/{run}/report"
    request(report, expected=401)
    request(report, outsider, 404)
    check(request(report, peer, 409)["errorCode"] == "raid_not_ended", "Premature report")
    db.sql(f"""ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "HoldReport"
               CHECK ("RaidRunId" <> '{run}') NOT VALID;""")
    win = request(path, peer, 200, last)
    check(win["damage"] == 2 and win["bossHp"] == 0 and win["contribution"] == 7 and win["version"] == 2
          and request(path, peer, 200, last) == win, "Lethal hit or replay failed")
    reconnected.call(run)
    check(not reconnected.events, "Unsubscribed client notified")
    pending = request(report, peer)
    check(pending["phase"] == "settling" and pending.get("reward") is None, "Pending showed zero grant")
    wait_sql(f"""SELECT "Phase" FROM "RaidSettlements" WHERE "RaidRunId"='{run}'""", "Failed")
    db.sql('ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "HoldReport";')
    inbox = "raid-runs/notifications"
    wait_sql(f"""SELECT count(*) FROM "SettlementNotifications" WHERE "RaidRunId"='{run}'
                 AND "Status"='Retry' AND "Attempts">0""", "2")
    notice, = request(inbox, owner)
    for _ in range(20):
        reconnected.call(run)
        if reconnected.notices:
            break
        time.sleep(.2)
    check(reconnected.notices == [notice] and notice["runId"] == run and notice["target"] == "raid-report",
          "SignalR recipient differed from inbox")
    reconnected.close()
    mine = request(report, peer)
    other = request(report + "?accountId=" + peer_account, owner)
    check(mine["reason"] == "Victory" and mine["phase"] == "completed" and mine["finalBossHp"] == 0
          and mine["myFinalHp"] > 0 and mine["teamContribution"] == mine["myContribution"] == 7
          and mine["reward"]["experience"]["amount"] > 0 and mine["reward"]["items"]
          and other["myContribution"] == 0 and other["reward"]["noRewardReason"] == "no_contribution"
          and other["reward"]["experience"]["amount"] == 0 and not other["reward"]["items"],
          "Report wrong or exposed another reward")
    request(report, outsider, 404)
    inv.passed("report-pending-failure-recovery-and-recipient-privacy")
    offline, = request(inbox, peer)
    ack = inbox + "/" + offline["notificationId"] + "/ack"
    request(ack, owner, 404, method="POST")
    db.sql(f"""UPDATE "SettlementNotifications" SET "NextAttemptAtUtc"="LastAttemptAtUtc"+interval '1 millisecond'
               WHERE "Id"='{offline["notificationId"]}';""")
    inv.restart_api()
    wait_sql(f"""SELECT "Attempts" FROM "SettlementNotifications" WHERE "Id"='{offline["notificationId"]}'""", "2")
    check(request(inbox, peer) == [offline] and request(report, peer) == mine, "Lost stable offline result")
    for _ in range(2):
        request(ack, peer, 204, method="POST")
    check(not request(inbox, peer) and request(inbox, owner) == [notice], "Ack scope or replay")
    wait_sql(f"""SELECT "Status","Attempts" FROM "SettlementNotifications"
                 WHERE "Id"='{offline["notificationId"]}'""", "Delivered|2")
    check(db.sql(f"""SELECT count(*) FROM "ExperienceEntries" WHERE "SourceId"='{run}'""").strip() == "1",
          "Retry posted experience again")
    inv.passed("signalr-and-offline-retry-delivered-on-second-attempt-single-grant")
    ended = snapshot()
    check(ended[0]["endReason"] == "Victory" and ended[0]["phase"] in ("settling", "completed") and ended[1] == "2|2|2|0|1",
          "Lethal attack failed to stage exactly one settlement")
    rejected(peer, dict(requestId=str(uuid4()), expectedVersion=2, kind="attack"), "raid_ended")
    after_end, after_counts = snapshot()
    check(after_counts == ended[1] and
          {k: v for k, v in after_end.items() if k != "phase"} == {k: v for k, v in ended[0].items() if k != "phase"} and
          (after_end["phase"] == ended[0]["phase"] or after_end["phase"] == "completed"),
          "Ended battle changed beyond the settlement phase")
    inv.passed("attack-overkill-clamped-and-ended-rejected")


def exercise_team_actions(foreign_id):
    _, leader = inv.account()
    friend_id, friend = inv.account()
    team = inv.team(leader)
    base = f"squads/{team}"
    target = request("squad-invitations/join", friend, 201,
                     dict(code=inv.create(team, leader)["code"], requestId=str(uuid4())))["membershipId"]
    me = next(m["membershipId"] for m in request(base + "/members", leader)["items"] if m["isMe"])
    item, = request(base + "/raid-options", leader)
    config = base + "/raid-preparation"
    saved = request(config, leader, 200, dict(templateId=item["templateId"], templateVersion=item["templateVersion"],
                    participantMembershipIds=[me, target], objective="defeat-boss", durationMinutes=1440,
                    difficulty="normal"), method="PUT")
    version = dict(preparationId=saved["preparationId"], version=saved["version"])
    for actor in (leader, friend):
        request(config + "/participation", actor, 200, version | dict(participating=True), method="PUT")
    run = request(config + "/start", leader, 200, version)["runId"]
    battle = base + "/raid-runs/" + run
    path = battle + "/actions"

    def member():
        return next(m for m in request(battle, leader)["members"] if not m["isMe"])

    def reject(payload, error):
        check(request(path, leader, 409, payload)["errorCode"] == error, error)

    earn_point(leader, item)
    defense = dict(kind="defense", targetMembershipId=target, requestId=str(uuid4()), expectedVersion=0)
    reject(defense | dict(targetMembershipId=foreign_id), "raid_target_invalid")
    check(member()["shield"] == 0, "Initial shield")
    first, replay = race(*[lambda: request(path, leader, 200, defense)] * 2)
    check(first == replay and first["shield"] == 4 and first["balance"] == first["contribution"] == 0
          and first["charged"] == 1 and first["version"] == 1 and first["damage"] == 0
          and member()["shield"] == 4 and request(battle, friend)["myRisk"]["shield"] == 4,
          "Defense did not protect the selected teammate")
    reject(defense | dict(targetMembershipId=me), "raid_request_conflict")
    inv.passed("defense-once-without-premature-contribution")

    earn_point(leader, item)
    support = dict(kind="support", targetMembershipId=target, requestId=str(uuid4()), expectedVersion=1)
    reject(support, "raid_target_full")
    reject(support | dict(targetMembershipId=foreign_id), "raid_target_invalid")
    reject(support | dict(targetMembershipId=me), "raid_target_invalid")

    def set_hp(hp):
        db.sql(f'''UPDATE "RaidCharacters" SET "Alive"={hp > 0}, "CurrentHp"={hp}
                   WHERE "RaidRunId"='{run}' AND "AccountId"='{friend_id}';''')

    set_hp(0)
    reject(support, "raid_target_down")
    reject(defense | dict(requestId=str(uuid4()), expectedVersion=1), "raid_target_down")
    set_hp(14)
    before = request(battle, leader)
    check(before["actions"]["support"] and before["myBalance"] == 1, "Rejected action charged points")
    db.sql('''ALTER TABLE "RaidActions" ADD CONSTRAINT "CK_HealFailure" CHECK (false) NOT VALID;''')
    try:
        request(path, leader, 500, support)
    finally:
        db.sql('''ALTER TABLE "RaidActions" DROP CONSTRAINT "CK_HealFailure";''')
    check(battle_state(request(battle, leader)) == battle_state(before), "Failed support changed HP or points")
    heal = request(path, leader, 200, support)
    check(request(path, leader, 200, support) == heal and heal["healed"] == heal["contribution"] == 2
          and heal["balance"] == 0 and heal["charged"] == 1 and heal["version"] == 2
          and heal["bossHp"] == 16 and member()["currentHp"] == 16, "Support over-healed or double charged")
    inv.passed("support-target-validation-rollback-and-effective-healing")

    earn_point(leader, item)
    guarded = defense | dict(targetMembershipId=me, expectedVersion=2, requestId=str(uuid4()))
    check(request(path, leader, 200, guarded)["shield"] == 4, "Self defense failed")
    earn_point(leader, item)
    observer = RaidClient(friend)
    observer.call(run)
    db.sql(f'''UPDATE "RaidRuns" SET "StartedAt"=now()-interval '1 day',
               "EndsAt"=date_trunc('day',now()+interval '8 hours')+interval '16 hours' WHERE "Id"='{run}';''')
    wait_sql(f"""SELECT count(*) FROM "RaidNights" WHERE "RaidRunId"='{run}'""", "1")
    reject(guarded | dict(requestId=str(uuid4()), expectedVersion=3), "raid_version_stale")
    for _ in range(20):
        observer.call(run)
        if observer.events:
            break
        time.sleep(.2)
    check(observer.events == [dict(runId=run, version=4)], "Night did not emit exactly one update")
    observer.close()
    caught = request(battle, leader)
    report = next(e for e in caught["recentEvents"] if e["kind"] == "night")
    check(report["version"] == caught["version"] == 4 and len(report["team"]) == 2 and
          all(m["hpBefore"] == m["hpAfter"] for m in report["team"]) and
          caught["myBalance"] == 1, "Due night not published before version rejection")
    inv.passed("night-before-action-version-and-no-debit")
    check(caught["actions"]["defense"] and caught.get("myRisk") is None and caught["nextMidnight"]
          and caught["effects"]["defense"] == 4 and caught["shieldCap"] == 20, "Missing final-day defense")
    last = guarded | dict(requestId=str(uuid4()), expectedVersion=4)
    shield = request(path, leader, 200, last)
    check(shield["shield"] == 4 and request(path, leader, 200, last) == shield, "Final defense replay")
    final = request(battle, leader)
    check(not final["actions"]["defense"] and final["myBalance"] == 0 and final["version"] == 5
          and next(m for m in final["members"] if m["isMe"])["shield"] ==
          next(m for m in caught["members"] if m["isMe"])["shield"] + 4, "Final-day shield or debit missing")
    inv.passed("self-defense-without-another-night")

    db.compose("stop", "api")
    db.sql(f"""UPDATE "RaidRuns" SET "EndsAt"=now()+interval '1 second' WHERE "Id"='{run}';""")
    time.sleep(1.2)
    inv.restart_api(recreate=True)
    wait_sql(f"""SELECT "Reason","Phase" FROM "RaidSettlements" WHERE "RaidRunId"='{run}'""", "Timeout|Completed")
    wait_sql(f"""SELECT count(*) FROM "SettlementNotifications" WHERE "RaidRunId"='{run}' AND "Attempts">0""", "2")
    check(request(f"raid-runs/{run}/report", leader)["reward"]["noRewardReason"] == "raid_timeout",
          "Timeout reason missing")
    reject(guarded | dict(requestId=str(uuid4()), expectedVersion=5), "raid_ended")
    expired = request(battle, leader)
    check(expired["version"] == 6 and expired["myBalance"] == 0 and expired["endReason"] == "Timeout",
          "Disconnected readback or timeout debit")
    inv.passed("offline-timeout-and-disconnected-readback")
    request("auth/logout", friend, 204, method="POST")
    try:
        RaidClient(friend)
    except HTTPError as error:
        check(error.code in (401, 403), "Unexpected session error")
    else:
        raise AssertionError("Revoked session reconnected")
    inv.passed("signalr-reconnect-requires-active-session")


def exercise_rescue(foreign_id):
    _, leader = inv.account()
    _, helper = inv.account()
    fallen_id, friend = inv.account()
    team = inv.team(leader)
    base = f"squads/{team}"
    me = next(m["membershipId"] for m in request(base + "/members", leader)["items"] if m["isMe"])

    def join(token):
        return request("squad-invitations/join", token, 201,
                       dict(code=inv.create(team, leader)["code"], requestId=str(uuid4())))["membershipId"]

    other, target = join(helper), join(friend)
    item, = request(base + "/raid-options", leader)
    config = base + "/raid-preparation"
    saved = request(config, leader, 200, dict(templateId=item["templateId"], templateVersion=item["templateVersion"],
                    participantMembershipIds=[me, other, target], objective="defeat-boss", durationMinutes=1440,
                    difficulty="normal"), method="PUT")
    version = dict(preparationId=saved["preparationId"], version=saved["version"])
    for actor in (leader, helper, friend):
        request(config + "/participation", actor, 200, version | dict(participating=True), method="PUT")
    run = request(config + "/start", leader, 200, version)["runId"]
    battle = base + "/raid-runs/" + run
    path = battle + "/actions"

    def rescue(v, member=target):
        return dict(kind="rescue", targetMembershipId=member, requestId=str(uuid4()), expectedVersion=v)

    def reject(token, data, code):
        check(request(path, token, 409, data)["errorCode"] == code, code)

    def ally(token):
        return next(m for m in request(battle, token)["members"] if m["membershipId"] == target)

    reject(leader, rescue(0), "raid_target_alive")
    reject(leader, rescue(0, me), "raid_target_invalid")
    # Eight frozen misses on the previous Beijing date trigger a real lethal night.
    db.sql(f'''
        UPDATE "RaidRuns" SET "StartedAt"=now()-interval '1 day' WHERE "Id"='{run}';
        INSERT INTO "RaidDayTargets" ("AccountId","StartedAtUtc","BusinessDate","Targets")
        SELECT '{fallen_id}', "StartedAt", ("StartedAt" AT TIME ZONE 'Asia/Shanghai')::date,
          (SELECT jsonb_agg(jsonb_build_object('HabitId', gen_random_uuid(), 'PlanVersion',1,'WeeklyTargetDays',7))
           FROM generate_series(1,8))
        FROM "RaidRuns" WHERE "Id"='{run}';
    ''')
    reject(leader, rescue(0), "raid_version_stale")
    check(ally(leader)["rescueBlockedReason"] == "insufficient_action_points", "Missing balance feedback")
    reject(leader, rescue(1), "insufficient_action_points")
    reject(friend, rescue(1, me), "raid_character_down")
    for token in (leader, helper, friend):
        earn_point(token, item)
    reject(leader, rescue(1, foreign_id), "raid_target_invalid")
    check(ally(leader)["down"] and request(battle, leader)["actions"]["rescue"], "Missing rescue option")
    attempts = [rescue(1), rescue(1)]
    db.sql('''ALTER TABLE "RaidActions" ADD CONSTRAINT "CK_RescueFailure" CHECK (false) NOT VALID;''')
    try:
        request(path, leader, 500, attempts[0])
    finally:
        db.sql('''ALTER TABLE "RaidActions" DROP CONSTRAINT "CK_RescueFailure";''')
    check(ally(leader)["rescuesRemaining"] == 1 and ally(leader)["down"] and
          request(battle, leader)["myBalance"] == 1, "Failed rescue consumed funds or chance")
    inv.passed("rescue-after-night-target-eligibility-and-rollback")

    players = [leader, helper]
    outcomes = race(lambda: request(path, leader, (200, 409), attempts[0]),
                    lambda: request(path, helper, (200, 409), attempts[1]))
    winner, = [i for i, row in enumerate(outcomes) if "actionId" in row]
    loser = 1 - winner
    receipt = outcomes[winner]
    check(outcomes[loser]["errorCode"] == "raid_version_stale" and
          receipt["actorMembershipId"] == [me, other][winner] and receipt["targetMembershipId"] == target and
          receipt["charged"] == 1 and receipt["balance"] == 0 and receipt["version"] == 2 and
          receipt["healed"] == receipt["contribution"] == 4 and
          request(path, players[winner], 200, attempts[winner]) == receipt, "Invalid concurrent rescue")
    check(request(battle, players[loser])["myBalance"] == 1 and ally(leader)["currentHp"] == 4 and
          ally(leader)["rescuesRemaining"] == 0, "Duplicate rescue charge")
    request(path, friend, 200, dict(kind="attack", requestId=str(uuid4()), expectedVersion=2))
    after = request(battle, friend)
    check(after["version"] == 3 and ally(friend)["currentHp"] == 4 and
          sum(e["kind"] == "night" for e in after["recentEvents"]) == 1, "Old night hit revived player")
    inv.passed("rescue-race-replay-and-immediate-action")

    db.sql(f'''UPDATE "RaidCharacters" SET "Alive"=false, "CurrentHp"=0
               WHERE "RaidRunId"='{run}' AND "AccountId"='{fallen_id}';''')
    check(ally(leader)["rescueBlockedReason"] == "raid_rescue_exhausted", "Missing limit feedback")
    reject(players[loser], rescue(3), "raid_rescue_exhausted")
    db.sql(f'''UPDATE "RaidRuns" SET "Status"='Ended' WHERE "Id"='{run}';''')
    reject(players[loser], rescue(3), "raid_ended")
    check(request(battle, players[loser])["myBalance"] == 1, "Rejected rescue cost points")
    inv.passed("rescue-limit-and-ended-run")


def attack_receipt(attack):
    return dict(requestId=attack["requestId"], kind="attack", charged=1, balance=0,
                damage=5, bossHp=11, contribution=5, version=1)


if __name__ == "__main__":
    main()
