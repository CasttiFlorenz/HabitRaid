"""Profile and inventory acceptance. Use the disposable API integration database."""
from pathlib import Path
from uuid import uuid4
from xml.etree import ElementTree

from profile_squad_checks import compose_sql, register, rejected, request, test_url


def item(key, name, resource):
    drawable = Path(__file__).resolve().parents[1] / "android/app/src/main/res/drawable" / f"{resource}.xml"
    vector = ElementTree.parse(drawable).getroot()
    assert vector.tag == "vector" and vector.findall("path"), resource
    return {"id": key, "name": name, "resource": resource}


def progress(total, earned, required):
    return dict(experience=total, experienceInLevel=earned, experienceRequiredForLevelUp=required,
                experienceRemainingForLevelUp=None if required is None else required - earned,
                isMaxLevel=required is None)


def verify(base, sql):
    alice, token_a = register(base, sql)
    bob, token_b = register(base, sql)
    a, b = alice["id"], bob["id"]
    def assert_zone(account_id, zone):
        sql(f'''DO $test$ BEGIN
            IF NOT EXISTS (SELECT FROM "Accounts" WHERE "Id"='{account_id}' AND "TimeZone"='{zone}')
            THEN RAISE EXCEPTION 'Unexpected persisted account zone'; END IF;
            END $test$;''')
    assert_zone(a, "Asia/Shanghai")
    suffix = uuid4().hex[:8]
    request(base, "auth/me", 401)
    request(base, "auth/me", 401, "invalid")
    assert request(base, "auth/me", 200, token_a)[1] == {
        **alice, "nickname": None, "avatar": None, "timeZone": "Asia/Shanghai", "level": 1,
        "avatarFrame": item("default", "基础头像框", "frame_default"), "medals": [], **progress(0, 0, 10)}

    # Two reusable fixtures. The API must not expose an unequipped item or another account's medals.
    sql(f"""BEGIN;
        UPDATE "Accounts" SET "Nickname"='River{suffix}', "Avatar"='avatar_river',
            "TimeZone"='Asia/Shanghai' WHERE "Id"='{a}';
        UPDATE "Accounts" SET "Nickname"='Forest{suffix}', "Avatar"='avatar_tree',
            "TimeZone"='Europe/Paris' WHERE "Id"='{b}';
        INSERT INTO "UserItems" ("AccountId","ItemId") VALUES
            ('{a}','tide'), ('{a}','first'), ('{a}','streak'), ('{b}','leaf'), ('{b}','streak');
        INSERT INTO "UserProgresses" ("AccountId","Level","Experience","EquippedFrameId") VALUES
            ('{a}',7,310,'tide'), ('{b}',3,75,'leaf');
        COMMIT;""")
    for field, value, state in (
        ("Nickname", f"river{suffix}", "23505"), ("Nickname", "短", "23514"),
        ("Nickname", "x" * 21, "22001"), ("Nickname", " withspace", "23514"),
        ("Avatar", "../private", "23514"), ("TimeZone", "Invalid/Zone", "23514"),
        ("TimeZone", "CST", "23514")):
        rejected(sql, f"""UPDATE "Accounts" SET "{field}"='{value}' WHERE "Id"='{b}'""", state)
    for key, state in (("tide", "23503"), ("streak", "23514")):
        rejected(sql, f"""UPDATE "UserProgresses" SET "EquippedFrameId"='{key}'
                          WHERE "AccountId"='{b}'""", state)
    medal = item("streak", "七日坚持", "medal_streak")
    expected_a = {**alice, "nickname": f"River{suffix}", "avatar": "avatar_river",
                  "timeZone": "Asia/Shanghai", "level": 7, "avatarFrame": item("tide", "潮汐", "frame_tide"),
                  "medals": [item("first", "第一次打卡", "medal_first"), medal], **progress(310, 210, None)}
    expected_b = {**bob, "nickname": f"Forest{suffix}", "avatar": "avatar_tree", "timeZone": "Asia/Shanghai",
                  "level": 3, "avatarFrame": item("leaf", "新叶", "frame_leaf"), "medals": [medal],
                  **progress(75, 30, 30)}
    assert request(base, "auth/me", 200, token_a)[1] == expected_a
    assert request(base, f"auth/me?id={a}", 200, token_b)[1] == expected_b
    frame = "auth/me/avatar-frame"
    request(base, frame, 401, data={"frameId": None}, method="PUT")
    for bad in ({}, {"frameId": "first"}, {"frameId": ""}, {"frameId": 2}, {"frameId": "unknown"}):
        assert request(base, frame, 400, token_a, bad, "PUT")[1]["errorCode"] == "invalid_avatar_frame"
    assert request(base, frame, 403, token_a, {"frameId": "leaf", "accountId": b}, "PUT")[1]["errorCode"] == "avatar_frame_not_owned"
    assert request(base, "auth/me", 200, token_a)[1] == expected_a
    for _ in range(2):
        request(base, frame, 204, token_a, {"frameId": None}, "PUT")
        assert request(base, "auth/me", 200, token_a)[1] == dict(expected_a, avatarFrame=item("default", "基础头像框", "frame_default"))
        assert not any(x["equipped"] for x in request(base, "auth/me/items", 200, token_a)[1]["items"])
    for _ in range(2):
        request(base, frame, 204, token_a, {"frameId": "tide"}, "PUT")
        assert request(base, "auth/me", 200, token_a)[1] == expected_a
        assert [x["id"] for x in request(base, "auth/me/items", 200, token_a)[1]["items"] if x["equipped"]] == ["tide"]
    assert request(base, "auth/me", 200, token_b)[1] == expected_b
    assert_zone(b, "Europe/Paris")  # Legacy GET never modifies a stored preference.
    update = {"nickname": f"  Peak{suffix}  ", "avatar": "avatar_peak", "timeZone": "America/New_York"}
    request(base, "auth/me", 401, data=update, method="PUT")
    request(base, f"auth/me?id={b}", 204, token_a, {**update, "id": b}, method="PUT")
    expected_a.update(nickname=f"Peak{suffix}", avatar="avatar_peak")
    assert_zone(a, "Asia/Shanghai")
    assert request(base, "auth/me", 200, token_a)[1] == expected_a
    for changes, status, code in (
        ({"nickname": f" forest{suffix} "}, 409, "nickname_taken"),
        ({"nickname": "a"}, 400, "invalid_nickname"),
        ({"avatar": "../private"}, 400, "invalid_avatar"),
        ({"timeZone": "Invalid/Zone"}, 400, "invalid_time_zone"),
        ({"timeZone": "CST"}, 400, "invalid_time_zone"),
    ):
        _, error = request(base, "auth/me", status, token_a, {**update, **changes}, method="PUT")
        assert error["errorCode"] == code
        assert request(base, "auth/me", 200, token_a)[1] == expected_a
    legacy, legacy_token = register(base, sql)
    request(base, "auth/me", 204, legacy_token, {"nickname": None, "avatar": None, "timeZone": "Asia/Tokyo"}, method="PUT")
    assert request(base, "auth/me", 200, legacy_token)[1]["timeZone"] == "Asia/Shanghai"
    assert_zone(legacy["id"], "Asia/Shanghai")
    request(base, "auth/me", 204, token_b, {"nickname": expected_b["nickname"], "avatar": expected_b["avatar"]}, method="PUT")
    assert_zone(b, "Asia/Shanghai")
    request(base, "auth/logout", 204, token_a, method="POST")
    request(base, "auth/me", 401, token_a)
    assert request(base, "auth/me", 200, token_b)[1] == expected_b
    print("Fixed Beijing zone, legacy clients, nickname collision, display items, ownership and logout passed.")


def verify_level_up(base, sql):
    alice, token_a = register(base, sql)
    bob, token_b = register(base, sql)
    account = alice["id"]
    version = int(sql('SELECT MAX("Version") + 1 FROM "ExperienceRuleSets";'))
    sql(f'''BEGIN;
        INSERT INTO "ExperienceRuleSets" ("Version") VALUES ({version});
        INSERT INTO "LevelThresholds" ("RuleVersion", "Level", "MinimumExperience")
            VALUES ({version}, 1, 0), ({version}, 2, 100), ({version}, 3, 250);
        INSERT INTO "UserProgresses" ("AccountId", "Level", "Experience") VALUES ('{account}', 2, 140);
        COMMIT;''')
    try:
        path = "auth/me"
        _, midway = request(base, path, 200, token_a)
        assert midway["level"] == 2 and all(midway[key] == value for key, value in progress(140, 40, 150).items())
        _, new = request(base, f"{path}?id={account}", 200, token_b)
        assert new == {**bob, "nickname": None, "avatar": None, "timeZone": "Asia/Shanghai", "level": 1,
                       "avatarFrame": item("default", "基础头像框", "frame_default"), "medals": [],
                       **progress(0, 0, 100)}
        sql(f'''INSERT INTO "UserProgresses" ("AccountId", "Level", "Experience")
                VALUES ('{bob["id"]}', 2, 80);''')
        assert request(base, path, 200, token_b)[1] == {
            **new, "level": 2, **progress(80, 0, 150), "experienceRemainingForLevelUp": 170}
        request(base, path, 204, token_a, {"nickname": None, "avatar": None, "timeZone": "UTC",
                                          "level": 99, "experience": 9999}, method="PUT")
        assert request(base, path, 200, token_a)[1] == midway
        sql(f'''UPDATE "UserProgresses" SET "Level"=3, "Experience"="Experience"+110
                WHERE "AccountId"='{account}';''')
        assert request(base, path, 200, token_a)[1] == {**midway, "level": 3, **progress(250, 0, None)}
        request(base, path, 401)
    finally:
        sql(f'''BEGIN;
            DELETE FROM "LevelThresholds" WHERE "RuleVersion"={version};
            DELETE FROM "ExperienceRuleSets" WHERE "Version"={version};
            COMMIT;''')
    print("Profile progression: new L1/0, L2/140 (40/150, 110 remaining), L3/250 capped, isolation and 401 passed.")


if __name__ == "__main__":
    verify(test_url, compose_sql)
    verify_level_up(test_url, compose_sql)
