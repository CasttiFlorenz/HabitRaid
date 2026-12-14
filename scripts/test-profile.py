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


def verify(base, sql):
    alice, token_a = register(base, sql)
    bob, token_b = register(base, sql)
    a, b = alice["id"], bob["id"]
    suffix = uuid4().hex[:8]
    request(base, "auth/me", 401)
    request(base, "auth/me", 401, "invalid")
    assert request(base, "auth/me", 200, token_a)[1] == {
        **alice, "nickname": None, "avatar": None, "timeZone": "UTC", "level": 1,
        "avatarFrame": item("default", "基础头像框", "frame_default"), "medals": []}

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
                  "medals": [item("first", "第一次打卡", "medal_first"), medal]}
    expected_b = {**bob, "nickname": f"Forest{suffix}", "avatar": "avatar_tree", "timeZone": "Europe/Paris",
                  "level": 3, "avatarFrame": item("leaf", "新叶", "frame_leaf"), "medals": [medal]}
    assert request(base, "auth/me", 200, token_a)[1] == expected_a
    assert request(base, f"auth/me?id={a}", 200, token_b)[1] == expected_b
    update = {"nickname": f"  Peak{suffix}  ", "avatar": "avatar_peak", "timeZone": "America/New_York"}
    request(base, "auth/me", 401, data=update, method="PUT")
    request(base, f"auth/me?id={b}", 204, token_a, {**update, "id": b}, method="PUT")
    expected_a.update(nickname=f"Peak{suffix}", avatar="avatar_peak", timeZone="America/New_York")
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
    _, legacy_token = register(base, sql)
    request(base, "auth/me", 204, legacy_token, {"nickname": None, "avatar": None, "timeZone": "Asia/Tokyo"}, method="PUT")
    assert request(base, "auth/me", 200, legacy_token)[1]["timeZone"] == "Asia/Tokyo"
    request(base, "auth/logout", 204, token_a, method="POST")
    request(base, "auth/me", 401, token_a)
    assert request(base, "auth/me", 200, token_b)[1] == expected_b
    print("Profile defaults, nickname collision, IANA zone, display items, ownership and logout passed.")


if __name__ == "__main__":
    verify(test_url, compose_sql)
