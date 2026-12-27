"""Real HTTP and PostgreSQL checks for squad creation and management."""
import time
from concurrent.futures import ThreadPoolExecutor
from uuid import uuid4

from profile_squad_checks import compose_sql, register, rejected, request, test_url


def team_row(team, limit=4):
    return f"""INSERT INTO "Squads" ("Id","Name","Description","MemberLimit",
        "Version","Status","CreatedAtUtc") VALUES
        ('{team}','Readers','Evening club',{limit},1,'Active',now());"""


def join(team, actor, role="Member"):
    return f"""INSERT INTO "SquadMemberships" ("Id","SquadId","AccountId","Role","JoinedAtUtc")
        VALUES ('{uuid4()}','{team}','{actor}','{role}',now());"""


def violation(sql, statement):
    rejected(sql, statement.rstrip(";") + "; SET CONSTRAINTS ALL IMMEDIATE", "23514")


def concurrent_join(sql, team, actor, change):
    # Keep the insert uncommitted until the HTTP request can contend for the same squad row.
    marker = "join_" + uuid4().hex
    with ThreadPoolExecutor(max_workers=1) as pool:
        pending = pool.submit(sql, f"""BEGIN; SET LOCAL application_name = '{marker}';
            {join(team, actor)} SELECT pg_sleep(3); COMMIT;""")
        for _ in range(40):
            if sql(f"""SELECT count(*) FROM pg_stat_activity WHERE application_name='{marker}'
                      AND wait_event='PgSleep';""") == "1":
                break
            if pending.done():
                pending.result()
                raise AssertionError("Join finished before the competing request")
            time.sleep(.05)
        else:
            raise AssertionError("Did not observe the in-flight join")
        result = change()
        pending.result()
        return result


def verify(base, sql):
    (a, leader), (b, member), (c, guest), (d, outsider) = [register(base, sql) for _ in range(4)]
    alice, bob, carol, dan = [a["id"], b["id"], c["id"], d["id"]]
    team, other = str(uuid4()), str(uuid4())
    path = f"squads/{team}"
    name = "Reader" + uuid4().hex[:8]
    request(base, "squads", 401)
    assert request(base, "squads", 200, leader)[1]["items"] == []
    request(base, "squads?pageSize=0", 400, leader)
    request(base, path, 404, leader)
    violation(sql, team_row(str(uuid4())))
    sql(f"""BEGIN; {team_row(team)} {join(team, alice, 'Leader')} {join(team, bob)}
        {team_row(other)} {join(other, dan, 'Leader')}
        UPDATE "Accounts" SET "Nickname"='{name}', "Avatar"='avatar_river' WHERE "Id"='{alice}';
        INSERT INTO "SquadInvitations" ("Id","SquadId","CodeHash","ExpiresAtUtc")
            VALUES ('{uuid4()}','{team}','{uuid4().hex + uuid4().hex}',now()+interval '1 day');
        COMMIT;""")
    rejected(sql, join(team, bob), "23505")
    rejected(sql, join(team, carol, "Leader"), "23505")
    rejected(sql, join(team, uuid4()), "23503")
    violation(sql, f"""UPDATE "SquadMemberships" SET "Role"='Member' WHERE "SquadId"='{team}';""")
    violation(sql, f"""UPDATE "Squads" SET "MemberLimit"=51 WHERE "Id"='{team}';""")
    expected = {"id": team, "name": "Readers", "description": "Evening club",
                "memberLimit": 4, "memberCount": 2, "status": "Active", "version": 1, "myRole": "Leader",
                "permissions": {"canViewMembers": True, "canEdit": True, "canDisband": True}}
    assert request(base, path, 200, leader)[1] == expected
    assert request(base, "squads", 200, leader)[1]["items"] == [expected]
    assert request(base, path, 200, member)[1]["myRole"] == "Member"
    request(base, path, 404, outsider)
    request(base, path + "/members", 404, guest)
    request(base, f"squads/{other}", 404, leader)
    request(base, f"squads/{other}/members", 404, leader)
    first = request(base, path + "/members?pageSize=1", 200, member)[1]
    second = request(base, path + "/members?pageSize=1&page=2", 200, member)[1]
    assert first["hasMore"] and not second["hasMore"] and second["items"][0]["isMe"]
    person = first["items"][0]
    assert set(person) == {"membershipId", "role", "nickname", "avatar", "avatarFrame", "isMe", "reviewerRef"}
    assert person["role"] == "Leader" and person["nickname"] == name and person["avatar"] == "avatar_river"
    assert person["avatarFrame"]["id"] == "default"
    sql(f"""INSERT INTO "UserItems" ("AccountId","ItemId") VALUES ('{alice}','tide');""")
    request(base, "auth/me/avatar-frame", 204, leader, {"frameId":"tide"}, "PUT")
    equipped = request(base, path + "/members", 200, member)[1]["items"]
    assert equipped[0]["avatarFrame"]["resource"] == "frame_tide" and equipped[1]["avatarFrame"]["id"] == "default"
    request(base, "auth/me/avatar-frame", 204, leader, {"frameId":None}, "PUT")
    assert request(base, path + "/members", 200, member)[1]["items"][0]["avatarFrame"]["id"] == "default"
    print("Squad migration constraints, pagination and member-only projections passed.")

    edit = {"name": "  Night Owls  ", "description": "Daily",
            "memberLimit": 3, "expectedVersion": 1}
    def put(data, status, token=leader):
        return request(base, path, status, token, data, "PUT")[1]

    put(edit, 403, member)
    put(edit, 404, outsider)
    for bad in ({"name": " "}, {"memberLimit": 1}, {"description": "x" * 301}):
        put({**edit, **bad}, 400)
    saved = put(edit, 200)
    assert saved == {**expected, "name": "Night Owls", "description": "Daily",
                     "memberLimit": 3, "version": 2}
    assert request(base, path, 200, leader)[1] == saved
    assert put(edit, 409)["errorCode"] == "squad_version_conflict"
    small = {**edit, "expectedVersion": 2, "memberLimit": 2}
    conflict = concurrent_join(sql, team, carol, lambda: put(small, 409))
    assert conflict["errorCode"] == "below_member_count"
    violation(sql, join(team, dan))
    assert request(base, path, 200, guest)[1]["memberCount"] == 3
    sql(f"""UPDATE "SquadMemberships" SET "EndedAtUtc"=now(),"EndReason"='Left'
            WHERE "SquadId"='{team}' AND "AccountId"='{carol}';""")
    request(base, path + "/members", 404, guest)
    request(base, path, 404, guest)
    print("Leader settings, optimistic conflict, concurrent capacity and membership exit passed.")

    def disband(token, status, confirm=True):
        return request(base, path + "/disband", status, token,
                       {"confirmed": confirm, "expectedVersion": 2})[1]

    disband(leader, 400, False)
    disband(member, 403)
    disband(outsider, 404)
    history = concurrent_join(sql, team, dan, lambda: disband(leader, 200))
    assert history["memberCount"] == 3 and history["status"] == "Disbanded"
    assert history["version"] == 3 and not history["permissions"]["canEdit"]
    assert request(base, "squads", 200, member)[1]["items"] == []
    assert request(base, path, 200, outsider)[1]["status"] == "Disbanded"
    request(base, path, 404, guest)
    assert sql(f"""SELECT count(*) FROM "SquadInvitations" WHERE "SquadId"='{team}'
               AND "RevokedAtUtc" IS NOT NULL;""") == "1"
    assert sql(f"""SELECT count(*) FROM "SquadMemberships" WHERE "SquadId"='{team}'
               AND "EndedAtUtc" IS NOT NULL;""") == "4"
    roster = request(base, path + "/members", 200, member)[1]["items"]
    assert len(roster) == 3 and all(m["nickname"] is None and m["avatar"] is None and m["avatarFrame"] is None for m in roster)
    violation(sql, join(team, carol))
    violation(sql, f"""UPDATE "SquadInvitations" SET "RevokedAtUtc"=NULL WHERE "SquadId"='{team}';""")
    assert request(base, f"squads/{other}", 200, outsider)[1]["status"] == "Active"
    print("Confirmed disband, overlapping join, invitation revocation and historical access passed.")
    verify_settings_after_transfer(base, sql, leader, member, guest)


def verify_settings_after_transfer(base, sql, original, successor, guest):
    """#119: use the same sessions and a real invitation across the leadership change."""
    settings = dict(name="Day Readers", description="Before transfer", memberLimit=4)
    team = request(base, "squads", 201, original, dict(**settings, requestId=str(uuid4())))[1]["id"]
    path = f"squads/{team}"
    invite = request(base, path + "/invitations", 201, original, {"requestId": str(uuid4())})[1]
    code = {"code": invite["code"]}
    joined = request(base, "squad-invitations/join", 201, successor, {**code, "requestId": str(uuid4())})[1]

    def check_views(actor, role, version, fields):
        detail = request(base, path, 200, actor)[1]
        listing = request(base, "squads", 200, actor)[1]["items"]
        assert [item for item in listing if item["id"] == team] == [detail]
        assert detail == dict(**fields, id=team, memberCount=2, version=version, status="Active",
                              myRole=role, permissions=dict(canViewMembers=True, canEdit=role == "Leader",
                                                          canDisband=role == "Leader"))

    check_views(successor, "Member", 1, settings)
    request(base, path + "/transfer-leadership", 204, original, {"membershipId": joined["membershipId"]})
    check_views(original, "Member", 2, settings)
    check_views(successor, "Leader", 2, settings)

    updated = dict(name="Night Readers", description="After transfer", memberLimit=3)
    for actor, version, status, error in ((original, 2, 403, "leader_required"),
                                          (successor, 1, 409, "squad_version_conflict")):
        edit = dict(**updated, expectedVersion=version)
        confirm = dict(confirmed=True, expectedVersion=version)
        assert request(base, path, status, actor, edit, "PUT")[1]["errorCode"] == error
        assert request(base, path + "/disband", status, actor, confirm)[1]["errorCode"] == error
    request(base, path, 200, successor, dict(**updated, expectedVersion=2), "PUT")
    check_views(original, "Member", 3, updated)
    check_views(successor, "Leader", 3, updated)
    print("#119: list/detail agree after transfer, former leader 403, stale version 409, edits read back at v3.")

    # Reject the final squad write after membership and invitation updates inside the transaction.
    confirm = dict(confirmed=True, expectedVersion=3)
    sql(f"""ALTER TABLE "Squads" ADD CONSTRAINT "TestRejectDisband119"
            CHECK ("Id" <> '{team}' OR "Status" <> 'Disbanded') NOT VALID;""")
    try:
        request(base, path + "/disband", 500, successor, confirm)
        check_views(successor, "Leader", 3, updated)
        assert request(base, "squad-invitations/preview", 200, guest, code)[1]["squadId"] == team
    finally:
        sql('ALTER TABLE "Squads" DROP CONSTRAINT "TestRejectDisband119";')

    result = request(base, path + "/disband", 200, successor, confirm)[1]
    assert result["status"] == "Disbanded" and result["version"] == 4
    for actor in (original, successor):
        assert all(s["id"] != team for s in request(base, "squads", 200, actor)[1]["items"])
        history = request(base, path, 200, actor)[1]
        assert history["status"] == "Disbanded" and history["memberCount"] == 2
        assert history["permissions"] == dict(canViewMembers=True, canEdit=False, canDisband=False)
    request(base, path, 404, guest)
    assert request(base, "squad-invitations/preview", 410, guest, code)[1]["errorCode"] == "invitation_revoked"
    retry = {**code, "requestId": str(uuid4())}
    assert request(base, "squad-invitations/join", 410, guest, retry)[1]["errorCode"] == "invitation_revoked"
    print("#119: failed disband rolled back, retry committed v4, two historical members, old code 410.")


def verify_creation(base, sql):
    actor, token = register(base, sql)
    other, other_token = register(base, sql)
    payload = {"name": "  Morning Readers  ", "description": "  Ten pages  ",
               "memberLimit": 4, "requestId": str(uuid4())}

    def create(expected, changes=None, bearer=token):
        return request(base, "squads", expected, bearer, {**payload, **(changes or {})})[1]

    create(401, bearer=None)
    for invalid in ({"name": ""}, {"description": None}, {"memberLimit": 0},
                    {"requestId": None}, {"requestId": str(uuid4()), "memberLimit": 51}):
        create(400, invalid)
    assert request(base, "squads", 200, token)[1]["items"] == []

    with ThreadPoolExecutor(max_workers=2) as pool:
        first, replay = pool.map(lambda _: create(201), range(2))
    assert first == replay
    team = first["id"]
    assert first == {"id": team, "name": "Morning Readers", "description": "Ten pages",
                     "memberLimit": 4, "memberCount": 1, "status": "Active",
                     "version": 1, "myRole": "Leader", "permissions": {
                         "canViewMembers": True, "canEdit": True, "canDisband": True}}
    assert request(base, f"squads/{team}", 200, token)[1] == first
    assert request(base, "squads", 200, token)[1]["items"] == [first]
    assert sql(f"""SELECT count(*) FROM "SquadMemberships" WHERE "SquadId"='{team}'
        AND "AccountId"='{actor["id"]}' AND "Role"='Leader' AND "EndedAtUtc" IS NULL;""") == "1"
    assert create(409, {"name": "Different Name"})["errorCode"] == "squad_request_conflict"
    assert create(201, bearer=other_token)["id"] != team
    request(base, f"squads/{team}", 200, token, {"name": "New Team Name", "description": "Updated",
            "memberLimit": 2, "expectedVersion": 1}, "PUT")
    assert create(201) == first
    request(base, f"squads/{team}/disband", 200, token, {"confirmed": True, "expectedVersion": 2})
    assert create(201) == first

    retry = {"name": "Rollback Squad", "requestId": str(uuid4())}
    sql(f"""ALTER TABLE "SquadMemberships" ADD CONSTRAINT "TestRejectNewLeader"
        CHECK ("AccountId" <> '{other["id"]}') NOT VALID;""")
    try:
        create(500, retry, other_token)
        assert sql("""SELECT count(*) FROM "Squads" WHERE "Name"='Rollback Squad';""") == "0"
        assert sql(f"""SELECT count(*) FROM "SquadCreationRequests"
            WHERE "AccountId"='{other["id"]}' AND "RequestId"='{retry["requestId"]}';""") == "0"
    finally:
        sql('ALTER TABLE "SquadMemberships" DROP CONSTRAINT "TestRejectNewLeader";')
    assert create(201, retry, other_token)["name"] == retry["name"]
    print("Atomic squad creation, full configuration, rollback and replay passed.")


if __name__ == "__main__":
    verify(test_url, compose_sql)
    verify_creation(test_url, compose_sql)
