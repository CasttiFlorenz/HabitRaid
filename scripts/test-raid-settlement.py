"""Authenticated inventory and settlement worker acceptance in disposable PostgreSQL."""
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


def stage(squad_id, first, second):
    """Seed the exact frozen inputs produced by the combat ending service."""
    preparation, run = uuid4(), uuid4()
    db.sql(f"""
        BEGIN;
        INSERT INTO "RaidPreparations" ("Id","SquadId","CurrentVersion","IsClosed")
        VALUES ('{preparation}', '{squad_id}', 1, true);
        INSERT INTO "RaidPreparationVersions" ("RaidPreparationId","Version","RaidRuleVersionId",
            "CreatedAt","Objective","DurationMinutes","Difficulty")
        SELECT '{preparation}', 1, "Id", now()-interval '1 day', 'defeat-boss', 1440, 'normal'
        FROM "RaidRuleVersions" WHERE "Version"=1;
        INSERT INTO "RaidRuns" ("Id","RaidPreparationId","PreparationVersion","StartedAt","EndsAt","BossHp","Status","Rules")
        SELECT '{run}', '{preparation}', 1, now()-interval '1 day', now(), 0, 'Ended',
            jsonb_build_object('SquadId',s."Id",'SquadName',s."Name",'RaidTemplateId',r."RaidTemplateId",
            'TemplateCode',t."Code",'TemplateName',t."Name",'RaidRuleVersionId',r."Id",'RuleVersion',r."Version",
            'Objective','defeat-boss','Difficulty','normal','DurationMinutes',1440,'MinimumPlayers',2,
            'MinimumLevel',1,'BossMaxHp',24,'BossDefense',2,'DamagePerMiss',2,'NightDamageCap',20,
            'AttackCost',1,'DefenseCost',1,'SupportCost',1,'RescueCost',1,
            'VictoryExperience',r."VictoryExperience",'VictoryItemId',r."VictoryItemId")
        FROM "Squads" s CROSS JOIN "RaidRuleVersions" r JOIN "RaidTemplates" t ON t."Id"=r."RaidTemplateId"
        WHERE s."Id"='{squad_id}' AND r."Version"=1;
        INSERT INTO "RaidRunParticipants" ("RaidRunId","AccountId","MembershipId","Contribution")
        SELECT '{run}', "AccountId", "Id", CASE WHEN "AccountId"='{first}' THEN 12 ELSE 1 END
        FROM "SquadMemberships" WHERE "SquadId"='{squad_id}' AND "EndedAtUtc" IS NULL
            AND "AccountId" IN ('{first}','{second}');
        INSERT INTO "RaidCharacters" ("RaidRunId","AccountId","DisplayName","GrowthVersion","Level","MaxHp",
            "CurrentHp","Attack","Defense","Alive","RescuesUsed","RescueLimit")
        SELECT "RaidRunId","AccountId",'Adventurer',1,1,16,9,6,4,true,0,1
        FROM "RaidRunParticipants" WHERE "RaidRunId"='{run}';
        INSERT INTO "RaidSettlements" ("RaidRunId","Reason","EndedAtUtc","FinalBossHp","Phase")
        VALUES ('{run}','Victory',now(),0,'Pending');
        INSERT INTO "RaidSettlementContributions" ("RaidRunId","AccountId","Contribution","FinalHp")
        SELECT "RaidRunId","AccountId","Contribution",9 FROM "RaidRunParticipants" WHERE "RaidRunId"='{run}';
        COMMIT;
    """)
    return str(run)


def wait_phase(run, phase):
    for _ in range(60):
        row = db.sql(f"""SELECT "Phase" FROM "RaidSettlements" WHERE "RaidRunId"='{run}';""")
        if row == phase:
            return
        time.sleep(1)
    raise AssertionError(f"Settlement did not reach {phase}")


def exercise():
    first, owner = queries.account()
    second, member = queries.account()
    _, outsider = queries.account()
    inventory = "auth/me/items"
    request(inventory, expected=401)
    request(inventory, "invalid-token", 401)
    assert request(inventory, owner) == request(inventory, member) == {"items": []}
    squad = request("squads", owner, 201, dict(name="Settlement group", description="Fixture",
                    visibility="private", memberLimit=5, requestId=str(uuid4())))["id"]
    invite = request(f"squads/{squad}/invitations", owner, 201, {"requestId": str(uuid4())})
    request("squad-invitations/join", member, 201,
            {"code": invite["code"], "requestId": str(uuid4())})

    db.sql(f"""
        INSERT INTO "UserItems" ("AccountId","ItemId") VALUES ('{first}','tide'),('{first}','first');
        INSERT INTO "UserProgresses" ("AccountId","EquippedFrameId") VALUES ('{first}','tide');
        ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "TestSettlementHold" CHECK (false) NOT VALID;
    """)
    initial = request(inventory, owner)["items"]
    assert [i["id"] for i in initial] == ["first", "tide"]
    assert initial[0]["category"] == "medal" and initial[0]["resource"] == "medal_first"
    assert initial[1]["equipped"] and all(i["sourceRaidRunIds"] == [] for i in initial)
    first_run = stage(squad, first, second)
    wait_phase(first_run, "Failed")
    assert request(inventory, owner)["items"] == initial and request(inventory, member) == {"items": []}
    assert request("auth/me", owner)["experience"] == request("auth/me", member)["experience"] == 0
    assert db.sql(f'''SELECT count(*) FROM "SettlementRewards" WHERE "RaidRunId"='{first_run}';''') == "0"
    assert db.sql(f'''SELECT count(*) FROM "SettlementNotifications" WHERE "RaidRunId"='{first_run}';''') == "0"
    db.sql('ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "TestSettlementHold";')
    wait_phase(first_run, "Completed")
    assert request("auth/me", owner)["level"] == request("auth/me", member)["level"] == 2
    assert request(f"squads/{squad}/raid-lobby", owner)["canCreate"]
    first_items = request(inventory, owner)["items"]
    assert [(i["id"], i["equipped"], i["sourceRaidRunIds"]) for i in first_items] == [
        ("first", False, []), ("leaf", False, [first_run]), ("tide", True, [])]

    second_run = stage(squad, first, second)
    wait_phase(second_run, "Completed")
    items = request(inventory, owner)["items"]
    assert len(items) == 3 and set(items[1]["sourceRaidRunIds"]) == {first_run, second_run}
    assert items[2]["equipped"] and request("auth/me", owner)["avatarFrame"]["id"] == "tide"
    assert request("auth/me", owner)["experience"] == request("auth/me", member)["experience"] == 20
    assert request(inventory, member)["items"][0]["id"] == "leaf"
    assert request(inventory + "?accountId=" + first, outsider) == {"items": []}
    assert request(inventory, owner)["items"] == items
    for run in (first_run, second_run):
        assert db.sql(f'''SELECT count(*) FROM "SettlementRewards" WHERE "RaidRunId"='{run}';''') == "4"
        assert db.sql(f'''SELECT count(*) FROM "SettlementNotifications" WHERE "RaidRunId"='{run}';''') == "2"
    print("Settlement HTTP: failure rollback, automatic recovery, historical/new inventory, repeated reward and private access passed")


if __name__ == "__main__":
    try:
        db.start_api("--build")
        db.wait_for_api()
        exercise()
    finally:
        db.compose("down", "-v", "--remove-orphans")
