"""Check the settlement worker, authenticated reports, inventory and history in disposable PostgreSQL."""
import importlib.util
import time
from pathlib import Path
from uuid import uuid4


spec = importlib.util.spec_from_file_location("queries", Path(__file__).with_name("test-checkin-queries.py"))
queries = importlib.util.module_from_spec(spec)
spec.loader.exec_module(queries)
db = queries.db
request = queries.request
db.PROJECT = "habitraid-settlement-test-" + uuid4().hex[:8]


def join(squad_id, leader, member):
    invite = request(f"squads/{squad_id}/invitations", leader, 201, {"requestId": str(uuid4())})
    return request("squad-invitations/join", member, 201,
                   {"code": invite["code"], "requestId": str(uuid4())})["membershipId"]


def stage(squad_id, first, second, outcome, active=False):
    """Fixture for a frozen raid, or an expired active run for the worker to end."""
    preparation, run = uuid4(), uuid4()
    end = "2026-12-01T08:00:00Z"
    boss_hp = 0 if outcome == "Victory" else 20
    status = "Active" if active else "Ended"
    settlement = "" if active else f"""
        INSERT INTO "RaidSettlements" ("RaidRunId","Reason","EndedAtUtc","FinalBossHp","Phase")
        VALUES ('{run}', '{outcome}', '{end}', {boss_hp}, 'Pending');
        INSERT INTO "RaidSettlementContributions" ("RaidRunId","AccountId","Contribution","FinalHp")
        SELECT "RaidRunId","AccountId","Contribution", CASE WHEN "AccountId" = '{first}' THEN 0 ELSE 9 END
        FROM "RaidRunParticipants" WHERE "RaidRunId" = '{run}';
    """
    db.sql(f"""
        BEGIN;
        INSERT INTO "RaidPreparations" ("Id","SquadId","CurrentVersion","IsClosed")
        VALUES ('{preparation}', '{squad_id}', 1, true);
        INSERT INTO "RaidPreparationVersions" ("RaidPreparationId", "Version", "RaidRuleVersionId",
            "CreatedAt", "Objective", "DurationMinutes", "Difficulty")
        SELECT '{preparation}', 1, "Id", '{end}'::timestamptz - interval '1 day', 'defeat-boss', 1440, 'normal'
        FROM "RaidRuleVersions" WHERE "Version" = 1;
        INSERT INTO "RaidRuns" ("Id","RaidPreparationId","PreparationVersion","StartedAt","EndsAt","BossHp","Status","Rules")
        SELECT '{run}', '{preparation}', 1, '{end}'::timestamptz - interval '1 day', '{end}', {boss_hp}, '{status}',
            jsonb_build_object('SquadId', s."Id", 'SquadName', s."Name", 'RaidTemplateId', r."RaidTemplateId",
            'TemplateCode', t."Code", 'TemplateName', t."Name", 'RaidRuleVersionId', r."Id", 'RuleVersion', r."Version",
            'Objective', 'defeat-boss', 'Difficulty', 'normal', 'DurationMinutes', 1440, 'MinimumPlayers', 2,
            'MinimumLevel', 1, 'BossMaxHp', 24, 'BossDefense', 2, 'DamagePerMiss', 2, 'NightDamageCap', 20,
            'AttackCost', 1, 'DefenseCost', 1, 'SupportCost', 1, 'RescueCost', 1,
            'VictoryExperience', r."VictoryExperience", 'VictoryItemId', r."VictoryItemId")
        FROM "Squads" s CROSS JOIN "RaidRuleVersions" r JOIN "RaidTemplates" t ON r."RaidTemplateId" = t."Id"
        WHERE s."Id" = '{squad_id}' AND r."Version" = 1;
        INSERT INTO "RaidRunParticipants" ("RaidRunId","AccountId","MembershipId","Contribution")
        SELECT '{run}', "AccountId", "Id", CASE WHEN "AccountId" = '{first}' THEN 12 ELSE 0 END
        FROM "SquadMemberships" WHERE "SquadId" = '{squad_id}' AND "AccountId" IN ('{first}', '{second}')
        AND "EndedAtUtc" IS NULL;
        INSERT INTO "RaidCharacters" ("RaidRunId","AccountId","DisplayName","GrowthVersion","Level","MaxHp",
            "CurrentHp","Attack","Defense","Alive","RescuesUsed","RescueLimit")
        SELECT "RaidRunId", "AccountId", CASE WHEN "AccountId" = '{first}' THEN '甲' ELSE '乙' END,
            1, 1, 16, CASE WHEN "AccountId" = '{first}' THEN 0 ELSE 9 END, 6, 4, "AccountId" <> '{first}', 0, 1
        FROM "RaidRunParticipants" WHERE "RaidRunId" = '{run}';
        {settlement}
        COMMIT;
    """)
    return str(run)


def wait_complete(path, token):
    run_id = path.split("/")[1]
    for _ in range(60):
        # An expired active fixture acquires its first settlement row in the worker.
        if db.sql(f"""SELECT EXISTS (SELECT 1 FROM "RaidSettlements" WHERE "RaidRunId" = '{run_id}');""") == "t":
            report = request(path, token)
            if report["raid"]["phase"] == "Completed":
                return report
        time.sleep(1)
    raise AssertionError("Settlement worker did not complete the report")


def exercise():
    first, owner = queries.account()
    second, member = queries.account()
    _, late = queries.account()
    inventory = "auth/me/items"
    history = "raids/history"
    request(history, expected=401)
    request(inventory, expected=401)
    assert request(history, owner) == {"items": [], "nextCursor": None}
    assert request(inventory, owner) == {"items": []}

    squad = request("squads", owner, 201, dict(name="Settlement group", description="Fixture",
                    visibility="private", memberLimit=5, requestId=str(uuid4())))["id"]
    second_membership = join(squad, owner, member)
    db.sql(f"""
        INSERT INTO "UserItems" ("AccountId","ItemId") VALUES ('{first}','tide');
        INSERT INTO "UserProgresses" ("AccountId","EquippedFrameId") VALUES ('{first}','tide');
        ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "TestHttpSettlementHold" CHECK (false) NOT VALID;
    """)
    victory = stage(squad, first, second, "Victory")
    timeout = stage(squad, first, second, "Timeout", active=True)
    first_path = f"raids/{victory}/settlement"
    second_path = f"raids/{timeout}/settlement"
    assert request(first_path, owner)["myRewards"] is None
    request(f"squads/{squad}/leave", member, 204, {"membershipId": second_membership})
    join(squad, owner, late)
    assert request(first_path, late, 404)["errorCode"] == "raid_settlement_not_found"
    assert request(history, late) == {"items": [], "nextCursor": None}
    request(first_path, expected=401)
    db.sql('ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "TestHttpSettlementHold";')

    report = wait_complete(first_path, owner)
    lost = wait_complete(second_path, owner)
    personal = report["myRewards"]
    assert report["raid"]["outcome"] == "Victory" and report["finalBossHp"] == 0
    assert any(row["isMe"] and row["displayName"] == "甲" and row["contribution"] == 12 and row["finalHp"] == 0 for row in report["team"])
    assert personal["experience"] == dict(amount=10, experienceBefore=0, experienceAfter=10, levelBefore=1, levelAfter=2)
    assert [item["id"] for item in personal["items"]] == ["leaf"]
    assert request(first_path, member)["myRewards"] == dict(experience=None, items=[], noRewardReason="no_contribution")
    assert lost["raid"]["outcome"] == "Timeout" and lost["finalBossHp"] == 20
    assert lost["myRewards"]["noRewardReason"] == "raid_timeout"
    assert request(first_path, owner) == report

    first_page = request(history + "?pageSize=1", owner)
    cursor = first_page["nextCursor"]
    assert cursor is not None
    assert request(history + "?pageSize=1", owner) == first_page
    last_page = request(f"{history}?pageSize=1&cursor={cursor}", owner)
    assert len(last_page["items"]) == 1 and last_page["nextCursor"] is None
    assert {item["raidRunId"] for item in first_page["items"] + last_page["items"]} == {victory, timeout}
    assert len(request(history, member)["items"]) == 2
    assert request(history + "?cursor=bad", owner, 400)["errorCode"] == "invalid_pagination"

    items = request(inventory, owner)["items"]
    assert [(i["id"], i["equipped"], i["sourceRaidRunIds"]) for i in items] == [
        ("leaf", False, [victory]), ("tide", True, [])]
    assert request(inventory, member) == {"items": []}
    assert request(inventory + "?accountId=" + first, late) == {"items": []}
    assert request("auth/me", owner)["avatarFrame"]["id"] == "tide"
    late_id = request("auth/me", late)["id"]
    additional = stage(squad, first, late_id, "Victory")
    wait_complete(f"raids/{additional}/settlement", owner)
    assert len(request(history, owner)["items"]) == 3 and len(request(history, member)["items"]) == 2
    assert len(request(history, late)["items"]) == 1
    updated = request(inventory, owner)["items"]
    assert len(updated) == 2 and set(updated[0]["sourceRaidRunIds"]) == {victory, additional}
    assert request("auth/me", owner)["experience"] == 20 and request("auth/me", owner)["avatarFrame"]["id"] == "tide"
    assert request(first_path, owner) == report
    print("Settlement HTTP: pending and completed reports, frozen roster, private rewards, cursor and inventory passed")


if __name__ == "__main__":
    try:
        db.start_api("--build")
        db.wait_for_api()
        exercise()
    finally:
        db.compose("down", "-v", "--remove-orphans")
