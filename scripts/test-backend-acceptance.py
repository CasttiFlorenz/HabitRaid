"""Issues #121/#124: profile/session acceptance and POC-07 in disposable PostgreSQL.

Run: python scripts/test-backend-acceptance.py
Only synthetic accounts are used. No mail is sent; containers and volumes are removed.
"""
import argparse
import hashlib
import importlib.util
import json
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
ARTIFACTS = ROOT / "artifacts/backend-acceptance"
CASES = {121: [], 124: []}
EVIDENCE = {121: [], 124: []}


def load(name, filename):
    spec = importlib.util.spec_from_file_location(name, ROOT / "scripts" / filename)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


db = load("acceptance_database", "test-data-model.py")
queries = load("acceptance_query_mapping", "test-checkin-queries.py")
db.PROJECT = "habitraid-acceptance-" + uuid4().hex[:8]


def check(condition, message):
    if not condition:
        raise AssertionError(message)


def passed(issue, name):
    CASES[issue].append(name)
    print(f"PASS #{issue} {name}", flush=True)


def request(path, token=None, expected=200, payload=None, method=None):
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
        content = response.read()
        allowed = (expected,) if isinstance(expected, int) else expected
        # Never include an authentication response (which could contain credentials) in failures.
        check(response.status in allowed, f"{req.get_method()} {path.split('?')[0]}: HTTP {response.status}, expected {allowed}")
        if response.status == 401 and path.split('?')[0] != "auth/refresh":
            check(not content, "Unauthorized response exposed data")
        return response.status, json.loads(content) if content else None


def get(path, token):
    return request(path, token)[1]


def rows(table, aid=None, order='"Id"'):
    where = f'''WHERE "AccountId" = '{aid}' ''' if aid else ""
    return json.loads(db.sql(f'''SELECT COALESCE(json_agg(t), '[]') FROM
        (SELECT * FROM "{table}" {where} ORDER BY {order}) t;'''))


def redact(value):
    if isinstance(value, dict):
        return {key: ("<redacted>@example.test" if key.lower() == "email" else redact(item))
                for key, item in value.items()}
    if isinstance(value, list):
        return [redact(item) for item in value]
    return value


def evidence(issue, name, **values):
    EVIDENCE[issue].append(redact(dict(case=name, **values)))


def seed_legacy():
    """Create an account in the original Accounts-only schema, before startup migrations."""
    db.compose("up", "-d", "db")
    db.wait_for_database()
    account = dict(id=str(uuid4()), email=f"legacy-{uuid4().hex}@example.test", password="LegacyPass123")
    db.sql('''CREATE TABLE "Accounts" ("Id" uuid NOT NULL, "Email" varchar(254) NOT NULL,
        "PasswordHash" text NOT NULL, CONSTRAINT "PK_Accounts" PRIMARY KEY ("Id"));
        CREATE UNIQUE INDEX "IX_Accounts_Email" ON "Accounts" ("Email");
        CREATE TABLE "__EFMigrationsHistory" ("MigrationId" varchar(150) NOT NULL,
        "ProductVersion" varchar(32) NOT NULL, CONSTRAINT "PK___EFMigrationsHistory" PRIMARY KEY ("MigrationId"));
        INSERT INTO "__EFMigrationsHistory" VALUES ('20261130000100_CreateAccounts', '10.0.0');''')
    db.sql(f'''INSERT INTO "Accounts" ("Id","Email","PasswordHash") VALUES
        ('{account["id"]}','{account["email"]}','{db.password_hash(account["password"])}');''')
    return account


CATALOG = {
    "default": dict(id="default", name="基础头像框", resource="frame_default"),
    "tide": dict(id="tide", name="潮汐", resource="frame_tide"),
    "leaf": dict(id="leaf", name="新叶", resource="frame_leaf"),
    "first": dict(id="first", name="第一次打卡", resource="medal_first"),
    "streak": dict(id="streak", name="七日坚持", resource="medal_streak"),
}


def verify_profile(account, token, label, query=""):
    aid = account["id"]
    stored = json.loads(db.sql(f'''SELECT json_build_object('id', a."Id", 'email', a."Email",
        'nickname', a."Nickname", 'avatar', a."Avatar", 'timeZone', a."TimeZone",
        'level', COALESCE(p."Level",1), 'frame', COALESCE(p."EquippedFrameId",'default'),
        'items', (SELECT COALESCE(json_agg(i."ItemId" ORDER BY i."ItemId"),'[]')
        FROM "UserItems" i WHERE i."AccountId"=a."Id")) FROM "Accounts" a
        LEFT JOIN "UserProgresses" p ON p."AccountId"=a."Id" WHERE a."Id"='{aid}';'''))
    expected = {key: stored[key] for key in ("id", "email", "nickname", "avatar", "timeZone", "level")}
    expected.update(avatarFrame=CATALOG[stored["frame"]],
                    medals=[CATALOG[key] for key in stored["items"] if key in ("first", "streak")])
    actual = get("auth/me" + query, token)
    check({key: actual[key] for key in expected} == expected, f"Profile fields differ from database: {label}")
    evidence(121, label, response=actual, expectedFromDatabase=expected, database=stored)
    return actual


def login(account):
    return request("auth/login", payload={key: account[key] for key in ("email", "password")})[1]


def profiles(legacy):
    a = legacy
    session_a = login(a)
    defaults = verify_profile(a, session_a["accessToken"], "legacy-after-migration")
    check(defaults == dict(id=a["id"], email=a["email"], nickname=None, avatar=None, timeZone="UTC",
                          level=1, avatarFrame=CATALOG["default"], medals=[], experience=0, experienceInLevel=0,
                          experienceRequiredForLevelUp=10, experienceRemainingForLevelUp=10,
                          isMaxLevel=False), "Legacy defaults changed")
    check(rows("UserProgresses", a["id"], '"AccountId"') == [], "Legacy fixture gained progress")
    passed(121, "legacy-schema-upgrade-preserves-id-and-profile-defaults")

    b = dict(email=f"new-{uuid4().hex}@example.test", password="NewAccount123", code="042731")
    db.seed_code(b["email"], b["code"], write_sql=db.sql, key=db.ENV["RESEND_API_KEY"])
    created = request("auth/register", expected=201, payload=b)[1]
    check(set(created) == {"id", "email"} and created["email"] == b["email"], "Registration compatibility fields")
    b["id"] = created["id"]
    session_b = login(b)
    profile = dict(nickname="NewRiver" + uuid4().hex[:6], avatar="avatar_river", timeZone="Asia/Shanghai")
    request("auth/me", session_b["accessToken"], 204, profile, "PUT")
    # Inventory/grants have no acceptance API; seed owned, equipped and unequipped items in the isolated DB.
    db.sql(f'''INSERT INTO "UserItems" ("AccountId","ItemId") VALUES
        ('{b["id"]}','tide'),('{b["id"]}','leaf'),('{b["id"]}','first'),('{b["id"]}','streak');
        INSERT INTO "UserProgresses" ("AccountId","Level","Experience","EquippedFrameId")
        VALUES ('{b["id"]}',7,310,'tide');''')
    full = verify_profile(b, session_b["accessToken"], "new-full-profile")
    check(all(full[key] == value for key, value in profile.items()) and full["level"] == 7
          and len(full["medals"]) == 2 and full["avatarFrame"] == CATALOG["tide"], "Full profile fixture")
    passed(121, "new-account-complete-profile-and-inventory-field-mapping")

    request("auth/me", expected=401)
    request("auth/me", "invalid-token", 401)
    verify_profile(a, session_a["accessToken"], "legacy-ignores-other-account-id", f'?id={b["id"]}')
    verify_profile(b, session_b["accessToken"], "new-ignores-other-account-id", f'?id={a["id"]}')
    passed(121, "missing-invalid-credentials-and-cross-account-query-isolation")
    for changes, status, code in (({"nickname": "x"}, 400, "invalid_nickname"),
                                 ({"avatar": "../private"}, 400, "invalid_avatar"),
                                 ({"timeZone": "Invalid/Zone"}, 400, "invalid_time_zone")):
        error = request("auth/me", session_b["accessToken"], status, {**profile, **changes}, "PUT")[1]
        check(error["errorCode"] == code, "Unexpected profile validation error")
        check(get("auth/me", session_b["accessToken"]) == full, "Rejected update partially changed profile")
        evidence(121, code, status=status, response=error)
    passed(121, "invalid-fields-rejected-without-partial-update")

    sessions = [(a, session_a), (b, session_b)]
    for account, original in sessions:
        rid = str(uuid4())
        refresh = dict(refreshToken=original["refreshToken"], requestId=rid)
        rotated = request("auth/refresh", payload=refresh)[1]
        check(rotated["refreshToken"] != original["refreshToken"]
              and rotated["sessionExpiresAt"] == original["sessionExpiresAt"], "Refresh session boundary")
        replayed = request("auth/refresh", payload=refresh)[1]
        stable = ("tokenType", "refreshToken", "sessionExpiresAt")
        check(all(replayed[key] == rotated[key] for key in stable), "Same refresh retry changed credentials")
        check(0 < replayed["expiresIn"] <= 7200, "Refresh replay exceeded access lifetime")
        verify_profile(account, replayed["accessToken"], "profile-after-refresh-retry-" + ("A" if account is a else "B"))
        request("auth/refresh", expected=401,
                payload=dict(refreshToken=original["refreshToken"], requestId=str(uuid4())))
        verify_profile(account, rotated["accessToken"], "profile-after-refresh-" + ("A" if account is a else "B"))
        request("auth/logout", rotated["accessToken"], 204, method="POST")
        for access in (original["accessToken"], rotated["accessToken"], replayed["accessToken"]):
            request("auth/me", access, 401)
        # Logout must also reject the same-request cached refresh response.
        request("auth/refresh", expected=401, payload=refresh)
        request("auth/refresh", expected=401,
                payload=dict(refreshToken=rotated["refreshToken"], requestId=str(uuid4())))
        active = int(db.sql(f'''SELECT count(*) FROM "LoginSessions" WHERE "AccountId"='{account["id"]}'
            AND "EndedAtUtc" IS NULL;'''))
        check(active == 0, "Logout left active session")
        if account is a:
            check(get("auth/me", session_b["accessToken"]) == full, "A logout affected B")
        account["token"] = login(account)["accessToken"]
        verify_profile(account, account["token"], "profile-after-relogin-" + ("A" if account is a else "B"))
        evidence(121, "refresh-and-logout-" + ("A" if account is a else "B"),
                 refreshStatus=200, refreshReplayStatus=200, oldRefreshDifferentRequestStatus=401,
                 logoutStatus=204, oldAndRotatedAccessStatus=401, oldAndRotatedRefreshStatus=401,
                 activeSessionsImmediatelyAfterLogout=active, reloginStatus=200)
    passed(121, "both-accounts-refresh-retry-logout-revocation-and-relogin")
    return a, b


def habit(account, name, timed=False, version=1, hid=None, target_days=3):
    token = account["token"]
    if hid is None:
        hid = request("habits", token, 201, dict(name=name, requestId=str(uuid4())))[1]["id"]
    body = dict(requestId=str(uuid4()), expectedVersion=version, weeklyTargetDays=target_days,
                method="timed" if timed else "count")
    body.update(dict(targetDurationSeconds=60) if timed else dict(targetCount=10, unit="pages"))
    plan = request(f"habits/{hid}/check-in-plan", token, payload=body, method="PUT")[1]
    return hid, plan["version"]


def submission(version, timer=None):
    return dict(requestId=str(uuid4()), planVersion=version,
                **(dict(timerId=timer) if timer else dict(count=12, unit="pages")))


def submit(account, hid, body, expected=201):
    return request(f"habits/{hid}/check-ins", account["token"], expected, body)


def timer(account, hid, version, age=False):
    result = request(f"habits/{hid}/check-in-timers", account["token"], 201,
                     dict(requestId=str(uuid4()), planVersion=version))[1]
    if age:
        db.sql(f'''UPDATE "CheckInTimers" SET "StartedAtUtc"=now()-interval '70 seconds',
            "RunningSinceUtc"=now()-interval '61 seconds' WHERE "Id"='{result["id"]}';''')
    return result["id"]


def financial_state(account):
    aid = account["id"]
    return dict(records=rows("DailyCheckIns", aid), ledger=rows("ActionPointLedgerEntries", aid),
                balances=rows("ActionPointAccounts", aid, '"AccountId"'), timers=rows("CheckInTimers", aid))


def verify_finances(account, label):
    aid, token = account["id"], account["token"]
    state = financial_state(account)
    plans = rows("CheckInPlans")
    ordered = sorted(state["records"], key=lambda row: (row["SubmittedAtUtc"], row["Id"]), reverse=True)
    expected = [queries.expected_detail(row, plans) for row in ordered]
    for detail in expected:
        actual = get('check-ins/' + detail["checkIn"]["id"], token)
        check(queries.normalize(actual) == queries.normalize(detail), "Detail/SQL field mismatch")
    # Query every page, including an empty page. Account ownership and ordering are checked against SQL.
    ordered_sql = json.loads(db.sql(f'''SELECT COALESCE(json_agg(t),'[]') FROM (SELECT * FROM "DailyCheckIns"
        WHERE "AccountId"='{aid}' ORDER BY "SubmittedAtUtc" DESC,"Id" DESC) t;'''))
    expected = [queries.expected_detail(row, plans) for row in ordered_sql]
    def paged(path, entries):
        for page in range(1, (len(entries) + 1) // 2 + 2):
            offset = (page - 1) * 2
            actual = get(f"{path}?page={page}&pageSize=2", token)
            wanted = dict(items=entries[offset:offset+2], page=page, pageSize=2,
                          totalCount=len(entries), hasMore=offset+2 < len(entries))
            check(queries.normalize(actual) == queries.normalize(wanted), "Paged response/SQL mismatch: " + path)
    paged("check-ins", expected)
    ledger = json.loads(db.sql(f'''SELECT COALESCE(json_agg(t),'[]') FROM (SELECT * FROM "ActionPointLedgerEntries"
        WHERE "AccountId"='{aid}' ORDER BY "PostedAtUtc" DESC,"Id" DESC) t;'''))
    entries = [{key[0].lower()+key[1:]: row[key] for key in
                ("Id", "CheckInId", "Direction", "Amount", "RuleVersion", "Reason", "PostedAtUtc")} for row in ledger]
    paged("action-points/ledger", entries)
    balance = state["balances"][0]["Balance"] if state["balances"] else 0
    check(get("action-points/balance", token) == dict(balance=balance), "Balance/SQL mismatch")
    check(balance == sum(row["Amount"] * (1 if row["Direction"] == "Credit" else -1) for row in ledger),
          "Ledger does not sum to stored balance")
    for row in state["records"]:
        postings = [entry for entry in ledger if entry["CheckInId"] == row["Id"]]
        credits = [entry for entry in postings if entry["Direction"] == "Credit"]
        debits = [entry for entry in postings if entry["Direction"] == "Debit"]
        check(len(credits) == 1 and credits[0]["Amount"] == row["PointsAwarded"]
              and credits[0]["RuleVersion"] == row["RuleVersion"], "Missing or duplicated credit")
        check(len(debits) == (1 if row["Status"] == "Withdrawn" else 0), "Status/debit mismatch")
        if debits:
            check(debits[0]["Amount"] == credits[0]["Amount"] and
                  debits[0]["RuleVersion"] == credits[0]["RuleVersion"], "Withdrawal debit mismatch")
    evidence(124, label, accountId=aid, history=expected, ledger=entries, balance=balance,
             statistics=dict(records=len(state["records"]), valid=sum(r["Status"] == "Valid" for r in state["records"]),
                             credits=sum(r["Direction"] == "Credit" for r in ledger),
                             debits=sum(r["Direction"] == "Debit" for r in ledger)))
    return state


def verify_week(account, hid, label, anchor=None):
    result = get(f"habits/{hid}/weekly-progress" + (f"?date={anchor}" if anchor else ""), account["token"])
    today = date.fromisoformat(result["today"])
    check(today == datetime.now(timezone(timedelta(hours=8))).date(), "Weekly today differs from Beijing date")
    day = anchor or today
    start = day - timedelta(days=day.weekday())
    end = start + timedelta(days=7)
    cutoff = '"CreatedAtUtc" <= now()' if start == today - timedelta(days=today.weekday()) else f'''"CreatedAtUtc" < '{end}T00:00:00+08:00'::timestamptz'''
    plan = json.loads(db.sql(f'''SELECT COALESCE((SELECT json_build_object('version',"Version",'target',"WeeklyTargetDays")
        FROM "CheckInPlans" WHERE "HabitId"='{hid}' AND {cutoff} ORDER BY "Version" DESC LIMIT 1),'null');'''))
    dates = json.loads(db.sql(f'''SELECT COALESCE(json_agg(d),'[]') FROM (SELECT DISTINCT "CheckInDate" AS date
        FROM "DailyCheckIns" WHERE "AccountId"='{account["id"]}' AND "HabitId"='{hid}' AND "Status"='Valid'
        AND "CheckInDate">='{start}' AND "CheckInDate"<'{end}' AND "CheckInDate"<='{today}' ORDER BY date) d;'''))
    target = plan["target"] if plan else None
    wanted = dict(habitId=hid, start=str(start), endExclusive=str(end), timeZone="Asia/Shanghai",
                  planVersion=plan["version"] if plan else None, targetDays=target, achievedDays=len(dates),
                  targetMet=target is not None and len(dates)>=target, today=str(today),
                  todayAchieved=any(row["date"] == str(today) for row in dates))
    check(result == wanted, "Weekly response/SQL mismatch")
    evidence(124, label, response=result, databaseDates=dates, databasePlan=plan)
    return result


def overlap(table, field, value, first_call, second_call, direction=None):
    """Prove the first transaction reached its write while holding the habit lock."""
    gate = "acceptance_gate_" + uuid4().hex
    condition = f'''NEW."{field}"='{value}' '''
    if direction:
        condition += f'''AND NEW."Direction"='{direction}' '''
    db.sql(f'''CREATE SEQUENCE {gate};
        CREATE FUNCTION {gate}() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
        IF {condition} THEN PERFORM nextval('{gate}'); PERFORM pg_sleep(3); END IF;
        RETURN NEW; END $$;
        CREATE TRIGGER {gate} BEFORE INSERT ON "{table}" FOR EACH ROW EXECUTE FUNCTION {gate}();''')
    try:
        with ThreadPoolExecutor(max_workers=2) as pool:
            first = pool.submit(first_call)
            for _ in range(80):
                if db.sql(f"SELECT is_called FROM {gate};") == "t":
                    break
                check(not first.done(), "First request completed before concurrency gate")
                time.sleep(.025)
            else:
                raise AssertionError("Concurrency gate was not reached")
            second = pool.submit(second_call)
            results = [first.result(), second.result()]
        return results
    finally:
        db.sql(f'''DROP TRIGGER {gate} ON "{table}"; DROP FUNCTION {gate}(); DROP SEQUENCE {gate};''')


def fail_ledger(account, direction, call, label):
    name = "acceptance_fail_" + uuid4().hex
    before = financial_state(account)
    db.sql(f'''CREATE FUNCTION {name}() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
        IF NEW."AccountId"='{account["id"]}' AND NEW."Direction"='{direction}' THEN
        RAISE EXCEPTION 'Intentional acceptance ledger failure'; END IF; RETURN NEW; END $$;
        CREATE TRIGGER {name} BEFORE INSERT ON "ActionPointLedgerEntries"
        FOR EACH ROW EXECUTE FUNCTION {name}();''')
    try:
        status, _ = call()
        check(status == 500, "Injected failure did not return 500")
        after = financial_state(account)
        check(after == before, "Failed transaction left partial financial or timer data")
        evidence(124, label, injectedDirection=direction, status=status, before=before, after=after,
                 unchanged=True)
    finally:
        db.sql(f'''DROP TRIGGER {name} ON "ActionPointLedgerEntries"; DROP FUNCTION {name}();''')


def checkins(a, b):
    for account in (a, b):
        verify_finances(account, "initial-empty-" + ("A" if account is a else "B"))
    count_hid, count_version = habit(a, "Read twelve pages", target_days=3)
    timer_hid, timer_version = habit(b, "Focus sixty seconds", timed=True, target_days=2)
    verify_week(a, count_hid, "count-configured-empty")
    verify_week(b, timer_hid, "timer-configured-empty")
    passed(124, "two-accounts-count-timer-goals-and-zero-balances")

    for account, hid, version in ((a, count_hid, count_version), (b, timer_hid, timer_version)):
        request(f"habits/{hid}/check-ins", expected=401, payload=submission(version))
        request(f"habits/{hid}/weekly-progress", "invalid-token", 401)
    before = [financial_state(a), financial_state(b)]
    low = submit(a, count_hid, {**submission(count_version), "count": 9}, 422)[1]
    check(low == dict(errorCode="check_in_target_not_met", actualValue=9, targetValue=10, completionRatio=.9),
          "Below-target response changed")
    request(f"habits/{count_hid}/check-ins", b["token"], 404, submission(count_version))
    tid = timer(b, timer_hid, timer_version)
    timer_before = financial_state(b)
    timed_body = submission(timer_version, tid)
    submit(b, timer_hid, timed_body, 422)
    check(financial_state(a) == before[0] and financial_state(b) == timer_before, "Rejected submission wrote data")
    evidence(124, "below-target-count", status=422, response=low, noWrites=True)
    passed(124, "anonymous-foreign-and-below-target-submissions-write-nothing")

    count_body = submission(count_version)
    count_record = submit(a, count_hid, count_body)[1]
    replay = submit(a, count_hid, count_body, 200)[1]
    duplicate = submit(a, count_hid, submission(count_version), 409)[1]
    conflict = submit(a, count_hid, {**count_body, "count": 13}, 409)[1]
    check(replay == count_record and duplicate["errorCode"] == "daily_check_in_exists"
          and conflict["errorCode"] == "check_in_request_conflict", "Serial idempotency")
    check(count_record["actualValue"] == 12 and count_record["targetValue"] == 10
          and count_record["completionRatio"] == 1.2 and count_record["pointsAwarded"] == 1, "Count sample")
    verify_finances(a, "count-after-serial-retries")
    check(verify_week(a, count_hid, "count-after-submit")["achievedDays"] == 1, "Count day not credited")
    evidence(124, "count-serial-retries", submission=count_body, response=count_record,
             statuses=[201,200,409,409])
    passed(124, "count-serial-retries-one-valid-record-one-credit")

    # Move only this test timer's server timestamps; no client elapsed-time input is trusted.
    db.sql(f'''UPDATE "CheckInTimers" SET "StartedAtUtc"=now()-interval '70 seconds',
        "RunningSinceUtc"=now()-interval '61 seconds' WHERE "Id"='{tid}';''')
    results = overlap("DailyCheckIns", "HabitId", timer_hid,
                      lambda: submit(b, timer_hid, timed_body, (200,201)),
                      lambda: submit(b, timer_hid, timed_body, (200,201)))
    check(sorted(status for status, _ in results) == [200,201] and results[0][1] == results[1][1],
          "Concurrent same-request timer replay changed result")
    timer_record = next(body for status, body in results if status == 201)
    check(timer_record["method"] == "Timer" and timer_record["actualValue"] >= 60
          and timer_record["timerId"] == tid and timer_record["pointsAwarded"] == 1, "Timer sample")
    submit(b, timer_hid, submission(timer_version, tid), 409)
    check(rows("CheckInTimers", b["id"])[0]["Status"] == "Completed", "Timer not completed")
    verify_finances(b, "timer-after-concurrent-replay")
    check(verify_week(b, timer_hid, "timer-after-submit")["achievedDays"] == 1, "Timer day not credited")
    evidence(124, "timer-concurrent-same-request", request=timed_body, response=timer_record,
             statuses=[status for status, _ in results], gateReached=True)
    passed(124, "timer-concurrent-same-request-one-record-one-credit")

    race_hid, race_version = habit(a, "Concurrent reading")
    contenders = [submission(race_version), submission(race_version)]
    results = overlap("DailyCheckIns", "HabitId", race_hid,
                      lambda: submit(a, race_hid, contenders[0], (201,409)),
                      lambda: submit(a, race_hid, contenders[1], (201,409)))
    check(sorted(status for status, _ in results) == [201,409], "Concurrent distinct requests both succeeded")
    check(next(body for status, body in results if status == 409)["errorCode"] == "daily_check_in_exists",
          "Wrong same-day conflict")
    state = verify_finances(a, "count-after-distinct-concurrent-requests")
    check(sum(row["HabitId"] == race_hid for row in state["records"]) == 1, "Duplicate same-day records")
    evidence(124, "count-concurrent-distinct-requests", statuses=[status for status, _ in results],
             gateReached=True, requests=contenders)
    passed(124, "count-concurrent-distinct-requests-one-record-one-credit")

    old_detail = get('check-ins/' + count_record["id"], a["token"])
    _, new_version = habit(a, "unused", timed=True, version=count_version, hid=count_hid, target_days=4)
    check(get('check-ins/' + count_record["id"], a["token"]) == old_detail, "New plan overwrote old record")
    check(old_detail["plan"]["version"] == count_version and old_detail["plan"]["method"] == "Count"
          and old_detail["plan"]["targetCount"] == 10, "Old plan missing")
    check(submit(a, count_hid, submission(count_version), 409)[1]["errorCode"] == "plan_version_conflict",
          "Old version accepted a fresh submission")
    new_week = verify_week(a, count_hid, "current-week-after-count-to-timer-edit")
    check(new_week["planVersion"] == new_version and new_week["targetDays"] == 4
          and new_week["achievedDays"] == 1, "Current plan week mismatch")
    evidence(124, "old-count-snapshot-after-timer-plan-edit", oldDetail=old_detail, currentWeek=new_week)
    passed(124, "old-plan-detail-preserved-current-goal-updated-stale-version-rejected")

    # Seed an earlier date from a genuine API submission without cloning records or credits.
    hist_hid, hist_version = habit(a, "Historical reading", target_days=1)
    historical = submit(a, hist_hid, submission(hist_version))[1]
    today = date.fromisoformat(historical["checkInDate"])
    previous = today - timedelta(days=today.weekday()+7)
    db.sql(f'''UPDATE "Habits" SET "CreatedAtUtc"='{previous - timedelta(days=2)}T00:00:00Z' WHERE "Id"='{hist_hid}';
        UPDATE "CheckInPlans" SET "CreatedAtUtc"='{previous - timedelta(days=1)}T00:00:00Z' WHERE "HabitId"='{hist_hid}';
        UPDATE "DailyCheckIns" SET "CheckInDate"='{previous}', "SubmittedAtUtc"='{previous}T12:00:00Z'
        WHERE "Id"='{historical["id"]}';
        UPDATE "ActionPointLedgerEntries" SET "PostedAtUtc"='{previous}T12:00:00Z' WHERE "CheckInId"='{historical["id"]}';''')
    habit(a, "unused", version=hist_version, hid=hist_hid, target_days=4)
    old_week = verify_week(a, hist_hid, "historical-week-after-goal-edit", previous)
    current_week = verify_week(a, hist_hid, "historical-habit-current-week")
    check(old_week["targetDays"] == 1 and old_week["achievedDays"] == 1 and old_week["targetMet"]
          and old_week["planVersion"] == hist_version and current_week["achievedDays"] == 0
          and current_week["targetDays"] == 4, "Historical week mixed with current goal")
    passed(124, "historical-week-keeps-old-goal-and-current-week-resets")

    for account, timed in ((a, False), (b, True)):
        hid, version = habit(account, "Rollback timer" if timed else "Rollback count", timed=timed)
        timer_id = timer(account, hid, version, age=True) if timed else None
        body = submission(version, timer_id)
        label = "timer-credit-rollback" if timed else "count-credit-rollback"
        fail_ledger(account, "Credit", lambda: submit(account, hid, body, 500), label)
        check(verify_week(account, hid, label+"-week")["achievedDays"] == 0, "Failed submission increased week")
        recovered = submit(account, hid, body)[1]
        check(recovered["pointsAwarded"] == 1, "Recovery retry credit")
        verify_finances(account, label+"-retest")
        evidence(124, label+"-recovery", status=201, response=recovered, sameRequestId=body["requestId"])
        passed(124, label+"-no-partial-record-ledger-balance-or-timer-and-retry-passes")

    path = 'check-ins/' + count_record["id"] + '/withdraw'
    request(path, b["token"], 404, method="POST")
    record_id = count_record["id"]
    db.sql(f'''UPDATE "DailyCheckIns" SET "SettledAtUtc"=now() WHERE "Id"='{record_id}';''')
    locked = financial_state(a)
    _, error = request(path, a["token"], 409, method="POST")
    check(error["errorCode"] == "check_in_already_settled" and financial_state(a) == locked,
          "Settled withdrawal error or state")
    db.sql(f'''UPDATE "DailyCheckIns" SET "SettledAtUtc"=NULL WHERE "Id"='{record_id}';''')
    before = verify_finances(a, "before-withdrawal")
    db.sql(f'''UPDATE "ActionPointAccounts" SET "Balance"=0 WHERE "AccountId"='{a["id"]}';''')
    underfunded = financial_state(a)
    _, error = request(path, a["token"], 409, method="POST")
    check(error["errorCode"] == "insufficient_action_point_balance" and financial_state(a) == underfunded,
          "Underfunded withdrawal error or state")
    db.sql(f'''UPDATE "ActionPointAccounts" SET "Balance"={before["balances"][0]["Balance"]}
              WHERE "AccountId"='{a["id"]}';''')
    check(financial_state(a) == before, "Withdrawal rejection changed restored fixture")
    passed(124, "settled-and-insufficient-withdrawals-return-409-without-writes")
    fail_ledger(a, "Debit", lambda: request(path, a["token"], 500, method="POST"), "withdrawal-debit-rollback")
    check(verify_week(a, count_hid, "week-after-failed-withdrawal")["achievedDays"] == 1,
          "Failed withdrawal reduced week")
    passed(124, "withdrawal-failure-rolls-back-status-balance-and-debit")
    results = overlap("ActionPointLedgerEntries", "CheckInId", count_record["id"],
                      lambda: request(path, a["token"], method="POST"),
                      lambda: request(path, a["token"], method="POST"), direction="Debit")
    check(results[0] == results[1], "Repeated withdrawal changed result")
    withdrawn = results[0][1]
    check(withdrawn["status"] == "Withdrawn" and withdrawn["pointsReversed"] == 1, "Withdrawal response")
    check(request(path, a["token"], method="POST")[1] == withdrawn, "Serial withdrawal deducted twice")
    after = verify_finances(a, "after-concurrent-and-serial-withdrawal")
    week = verify_week(a, count_hid, "week-after-successful-withdrawal")
    check(week["achievedDays"] == 0 and not week["todayAchieved"], "Withdrawn day still counted")
    check(after["balances"][0]["Balance"] == before["balances"][0]["Balance"]-1, "Withdrawal balance delta")
    detail = get('check-ins/' + count_record["id"], a["token"])
    check(detail["checkIn"] == {**old_detail["checkIn"], "status": "Withdrawn"}
          and detail["plan"] == old_detail["plan"], "Withdrawal rewrote historical snapshot")
    check(submit(a, count_hid, count_body, 200)[1] == count_record, "Submit replay changed after withdrawal")
    evidence(124, "withdrawal-end-to-end", response=withdrawn, statuses=[200,200,200], gateReached=True,
             recordDetail=detail, week=week,
             beforeBalance=before["balances"][0]["Balance"], afterBalance=after["balances"][0]["Balance"])
    passed(124, "withdrawal-once-history-status-week-and-points-retreat-together")

    before = [financial_state(a), financial_state(b)]
    for account, other, hid, record in ((a,b,timer_hid,timer_record), (b,a,count_hid,count_record)):
        request('check-ins/' + record["id"], account["token"], 404)
        request('check-ins?habitId=' + hid, account["token"], 404)
        request(f'habits/{hid}/weekly-progress', account["token"], 404)
        # Unrecognized accountId cannot change identity on collection queries.
        own = get('check-ins', account["token"])
        check(get('check-ins?accountId=' + other["id"], account["token"]) == own, "Collection identity overridden")
        verify_finances(account, "final-two-account-reconciliation-" + ("A" if account is a else "B"))
    check([financial_state(a), financial_state(b)] == before, "Read or rejected access mutated data")
    passed(124, "two-account-isolation-full-history-ledger-balance-and-read-only-reconciliation")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image", help="Use an API image compiled from the candidate instead of deploy/Dockerfile")
    args = parser.parse_args()
    ARTIFACTS.mkdir(parents=True, exist_ok=True)
    if args.api_image:
        override = ARTIFACTS / "local-image.json"
        override.write_text(json.dumps({"services": {"api": {"image": args.api_image}}}))
        def compose(*items, check=True, input_text=None):
            items = [item for item in items if item != "--build"]
            if items and items[0] == "up":
                items.insert(1, "--no-build")
            return subprocess.run(["docker", "compose", "--project-name", db.PROJECT,
                "-f", "compose.yaml", "-f", "compose.data-model-test.yaml", "-f", str(override), *items],
                cwd=ROOT, env=db.ENV, input=input_text, text=True, capture_output=True, check=check)
        db.compose = compose
    candidate = subprocess.run(["git", "rev-parse", "HEAD"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.strip()
    report = dict(issues=[121,124], candidateSha=candidate, scriptSha256=hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
                  project=db.PROJECT, status="failed", cases=CASES, apiImage=args.api_image,
                  startedAtUtc=datetime.now(timezone.utc).isoformat())
    try:
        legacy = seed_legacy()
        db.start_api("--build")
        db.wait_for_api()
        a, b = profiles(legacy)
        checkins(a, b)
        report["status"] = "passed"
    except Exception as error:
        report["error"] = str(error)
        if getattr(error, "stdout", None):
            (ARTIFACTS / "build.log").write_text(error.stdout, encoding="utf-8")
        raise
    finally:
        logs = db.compose("logs", "--no-color", check=False)
        (ARTIFACTS / "compose.log").write_text(logs.stdout+logs.stderr, encoding="utf-8")
        cleanup = db.compose("down", "-v", "--remove-orphans", check=False)
        report["cleanupExitCode"] = cleanup.returncode
        report["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
        if cleanup.returncode:
            report["status"] = "failed"
        (ARTIFACTS / "results.json").write_text(json.dumps(report, indent=2)+"\n", encoding="utf-8")
        for issue in (121,124):
            (ARTIFACTS / f"issue-{issue}-evidence.json").write_text(
                json.dumps(EVIDENCE[issue], ensure_ascii=False, indent=2)+"\n", encoding="utf-8")
        check(cleanup.returncode == 0, "Acceptance resource cleanup failed")
    print(f"Backend acceptance: {sum(len(value) for value in CASES.values())} groups passed.", flush=True)


if __name__ == "__main__":
    main()
