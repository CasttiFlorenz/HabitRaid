"""Exercise check-in transactions and timer state against a disposable API/PostgreSQL stack."""

import json
from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta
from pathlib import Path
from runpy import run_path
from subprocess import CalledProcessError
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4


habits = run_path(str(Path(__file__).with_name("test-habits.py")))
accounts = habits["accounts"]
sql = accounts["test_db_sql"]


def request(path, token, expected, payload=None, method="POST"):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(payload).encode() if payload is not None else None
    try:
        response = urlopen(Request(f'{habits["BASE"]}/api/v1/{path}', data, headers, method=method), timeout=10)
    except HTTPError as error:
        response = error
    with response:
        content = response.read()
        statuses = (expected,) if isinstance(expected, int) else expected
        assert response.status in statuses, (path, response.status, expected, content)
        return response.status, json.loads(content) if content else None


def new_habit(token, name):
    habit = habits["habits"](201, token, {"name": name, "requestId": str(uuid4())})
    return f'habits/{habit["id"]}'


def plan(path, token, method, **fields):
    _, body = request(f"{path}/check-in-plan", token, 200, {
        "requestId": str(uuid4()), "expectedVersion": 1, "weeklyTargetDays": 3,
        "method": method, **fields
    }, method="PUT")
    return body["version"]


def count_input(version, **fields):
    return {"requestId": str(uuid4()), "planVersion": version, "count": 10, **fields}


def assert_db_rejects(statement, constraint):
    try:
        sql(statement)
    except CalledProcessError as error:
        assert constraint in error.stderr, error.stderr
    else:
        raise AssertionError(f"Database accepted a write violating {constraint}")


def test_count_and_constraints(owner, other, owner_id, other_id):
    path = new_habit(owner, "Read ten pages")
    submits = f"{path}/check-ins"
    request(submits, None, 401, count_input(1))
    assert request(submits, owner, 409, count_input(1))[1]["errorCode"] == "check_in_unavailable"
    version = plan(path, owner, "count", targetCount=10)
    request(submits, other, 404, count_input(version))
    assert request(submits, owner, 409, count_input(1))[1]["errorCode"] == "plan_version_conflict"
    for count in (0, -1, 100001):
        assert request(submits, owner, 400, count_input(version, count=count))[1]["errorCode"] == "invalid_count_input"
    assert request(submits, owner, 400, count_input(version, unit="minutes"))[1]["errorCode"] == "check_in_unit_mismatch"
    insufficient = request(submits, owner, 422, count_input(version, count=9))[1]
    assert insufficient == {"errorCode": "check_in_target_not_met", "actualValue": 9,
                            "targetValue": 10, "completionRatio": 0.9}
    assert sql(f"""SELECT count(*) FROM "ActionPointAccounts" WHERE "AccountId" = '{owner_id}';""") == "0"

    requests = [count_input(version, count=count) for count in (10, 12)]
    with ThreadPoolExecutor(max_workers=2) as workers:
        responses = list(workers.map(lambda body: request(submits, owner, (201, 409), body), requests))
    assert sorted(code for code, _ in responses) == [201, 409]
    winner = next(index for index, (code, _) in enumerate(responses) if code == 201)
    accepted = responses[winner][1]
    original = requests[winner]
    assert accepted["completionRatio"] == original["count"] / 10 and accepted["planVersion"] == version
    assert accepted["week"]["achievedDays"] == 1 and accepted["week"]["targetDays"] == 3
    assert accepted["pointsAwarded"] == 1 and accepted["actionPointBalance"] == 1 and accepted["ruleVersion"] == 1
    assert request(submits, owner, 200, original)[1] == accepted
    assert request(submits, owner, 409, {**original, "count": 15})[1]["errorCode"] == "check_in_request_conflict"
    assert request(submits, owner, 409, count_input(version))[1]["errorCode"] == "daily_check_in_exists"
    assert sql(f'SELECT "Amount", "RuleVersion", "Direction" FROM "ActionPointLedgerEntries" '
               f'WHERE "CheckInId" = \'{accepted["id"]}\';') == "1|1|Credit"

    clone = f'''
        INSERT INTO "DailyCheckIns"
        SELECT (jsonb_populate_record(NULL::"DailyCheckIns",
            to_jsonb(d) || jsonb_build_object('Id', '{uuid4()}', 'RequestId', '{uuid4()}' {{extra}}))).*
        FROM "DailyCheckIns" d WHERE "Id" = '{accepted["id"]}';
    '''
    assert_db_rejects(clone.replace("{extra}", ""), "IX_DailyCheckIns_HabitId_CheckInDate")
    wrong_owner = f", 'AccountId', '{other_id}', 'CheckInDate', '2000-01-01'"
    assert_db_rejects(clone.replace("{extra}", wrong_owner), "FK_DailyCheckIns_Habits_HabitId_AccountId")
    return accepted, submits, original


def test_roll_back_points(owner, owner_id):
    path = new_habit(owner, "Rollback on ledger failure")
    version = plan(path, owner, "count", targetCount=2)
    request(f"{path}/check-ins", owner, 201, count_input(version, count=1, increment=True))
    function_name = f"test_fail_points_{uuid4().hex}"
    trigger_name = f"test_fail_points_{uuid4().hex}"
    sql(f"""
        CREATE FUNCTION {function_name}() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN
            IF NEW."AccountId" = '{owner_id}' THEN RAISE EXCEPTION 'Intentional test rollback'; END IF;
            RETURN NEW;
        END
        $$;
        CREATE TRIGGER {trigger_name} BEFORE INSERT ON "ActionPointLedgerEntries"
        FOR EACH ROW EXECUTE FUNCTION {function_name}();
    """)
    payload = count_input(version, count=1, increment=True)
    try:
        request(f"{path}/check-ins", owner, 500, payload)
        assert sql(f"""SELECT "Balance" FROM "ActionPointAccounts" WHERE "AccountId" = '{owner_id}';""") == "1"
        assert sql(f"""SELECT count(*) FROM "DailyCheckIns" WHERE "RequestId" = '{payload["requestId"]}';""") == "0"
        assert sql(f"""SELECT count(*) FROM "CountIncrements" WHERE "RequestId" = '{payload["requestId"]}';""") == "0"
        today = request("check-ins/today", owner, 200, method="GET")[1]
        assert next(p for p in today if p["habitId"] == path.split("/")[1])["actualValue"] == 1
    finally:
        sql(f'DROP TRIGGER {trigger_name} ON "ActionPointLedgerEntries"; DROP FUNCTION {function_name}();')
    assert request(f"{path}/check-ins", owner, 201, payload)[1]["actionPointBalance"] == 2


def test_timer(owner, other):
    path = new_habit(owner, "Focus sixty seconds")
    version = plan(path, owner, "timed", targetDurationSeconds=60)
    start = {"requestId": str(uuid4()), "planVersion": version}
    timers = f"{path}/check-in-timers"
    request(timers, other, 404, start)
    timer = request(timers, owner, 201, start)[1]
    timer_id = timer["id"]
    assert (timer["status"], timer["stateVersion"]) == ("Running", 1)
    assert request(timers, owner, 200, start)[1]["id"] == timer_id
    assert request(timers, owner, 200, method="GET")[1]["id"] == timer_id
    assert request(timers, owner, 409, {**start, "requestId": str(uuid4())})[1]["errorCode"] == "active_timer_exists"
    request(timers, other, 404, method="GET")
    submission = {"requestId": str(uuid4()), "planVersion": version, "timerId": timer_id}
    request(f"{path}/check-ins", owner, 422, submission)
    paused = request(f"{timers}/{timer_id}", owner, 200, {"action": "pause", "stateVersion": 1}, "PATCH")[1]
    assert (paused["status"], paused["stateVersion"]) == ("Paused", 2)
    request(f"{timers}/{timer_id}", owner, 409, {"action": "pause", "stateVersion": 1}, "PATCH")
    request(f"{timers}/{timer_id}", other, 404, {"action": "resume", "stateVersion": 2}, "PATCH")
    assert request(timers, owner, 200, method="GET")[1]["elapsedSeconds"] == paused["elapsedSeconds"]
    resumed = request(f"{timers}/{timer_id}", owner, 200, {"action": "resume", "stateVersion": 2}, "PATCH")[1]
    assert (resumed["status"], resumed["stateVersion"]) == ("Running", 3)

    # Adjust the stored server clock fixture to verify a full target without waiting in CI.
    sql(f"""
        UPDATE "CheckInTimers" SET "StartedAtUtc" = now() - interval '70 seconds',
            "RunningSinceUtc" = now() - interval '61 seconds' WHERE "Id" = '{timer_id}';
    """)
    accepted = request(f"{path}/check-ins", owner, 201, submission)[1]
    assert accepted["actualValue"] >= 60 and accepted["method"] == "Timer"
    assert accepted["actionPointBalance"] == 3 and accepted["timerId"] == timer_id
    assert sql(f'SELECT "Status" FROM "CheckInTimers" WHERE "Id" = \'{timer_id}\';') == "Completed"
    assert request(f"{path}/check-ins", owner, 200, submission)[1] == accepted
    request(timers, owner, 404, method="GET")

    expired_path = new_habit(owner, "Expired timer")
    version = plan(expired_path, owner, "timed", targetDurationSeconds=60)
    timers = f"{expired_path}/check-in-timers"
    expired_id = request(timers, owner, 201, {"requestId": str(uuid4()), "planVersion": version})[1]["id"]
    sql(f"""
        UPDATE "CheckInTimers" SET "StartedAtUtc" = now() - interval '26 hours',
            "RunningSinceUtc" = now() - interval '26 hours' WHERE "Id" = '{expired_id}';
    """)
    expired_submission = {"requestId": str(uuid4()), "planVersion": version, "timerId": expired_id}
    assert request(f"{expired_path}/check-ins", owner, 409, expired_submission)[1]["errorCode"] == "timer_unavailable"
    request(timers, owner, 404, method="GET")
    assert request(timers, owner, 201, {"requestId": str(uuid4()), "planVersion": version})[1]["id"] != expired_id


def test_concurrent_credits_and_week(owner, accepted, submits, version):
    paths = [new_habit(owner, "Concurrent check-in one"), new_habit(owner, "Concurrent check-in two")]
    payloads = [(path, count_input(plan(path, owner, "count", targetCount=10))) for path in paths]
    with ThreadPoolExecutor(max_workers=2) as workers:
        results = list(workers.map(lambda pair: request(f"{pair[0]}/check-ins", owner, 201, pair[1])[1], payloads))
    assert sorted(entry["actionPointBalance"] for entry in results) == [4, 5]

    # Shift the fixture to yesterday and compare the new result against its actual Beijing calendar week.
    previous_day = date.fromisoformat(accepted["checkInDate"]) - timedelta(days=1)
    sql(f"""UPDATE "DailyCheckIns" SET "CheckInDate" = '{previous_day}' WHERE "Id" = '{accepted["id"]}';""")
    result = request(submits, owner, 201, count_input(version))[1]
    expected_days = 1 + (previous_day >= date.fromisoformat(result["week"]["start"]))
    assert result["week"]["achievedDays"] == expected_days and result["actionPointBalance"] == 6


def test_retired_withdrawal(owner, other, owner_id, accepted, submits, original):
    record_id = accepted["id"]
    detail = f"check-ins/{record_id}"
    withdraw = f"{detail}/withdraw"
    # The caller shifts this check-in to yesterday before the withdrawal test.
    check_in_date = request(detail, owner, 200, method="GET")[1]["checkIn"]["checkInDate"]
    progress = f'{submits.removesuffix("/check-ins")}/weekly-progress?date={check_in_date}'
    before_days = request(progress, owner, 200, method="GET")[1]["achievedDays"]
    request(withdraw, other, 404, method="POST")
    with ThreadPoolExecutor(max_workers=2) as workers:
        list(workers.map(lambda _: request(withdraw, owner, 404, method="POST"), range(2)))
    assert request("action-points/balance", owner, 200, method="GET")[1]["balance"] == 6
    assert request(detail, owner, 200, method="GET")[1]["checkIn"]["status"] == "Valid"
    assert request(progress, owner, 200, method="GET")[1]["achievedDays"] == before_days
    replay = request(submits, owner, 200, original)[1]
    assert replay["id"] == record_id and replay["status"] == "Valid"
    assert replay["actionPointBalance"] == accepted["actionPointBalance"]
    assert sql(f"""SELECT "Direction" || ':' || "Amount" FROM "ActionPointLedgerEntries"
        WHERE "CheckInId" = '{record_id}' ORDER BY "Direction";""").splitlines() == ["Credit:1"]


def test_increment(owner, other):
    path = new_habit(owner, "Instrument practice")
    habit = path.split("/")[1]
    version = plan(path, owner, "count", targetCount=3)
    def submit(body, expected=201):
        return request(f"{path}/check-ins", owner, expected, body)
    def tap():
        return count_input(version, count=1, increment=True)
    def progress():
        return next(p for p in request("check-ins/today", owner, 200, method="GET")[1] if p["habitId"] == habit)
    request("check-ins/today", None, 401, method="GET")
    assert not any(p["habitId"] == habit for p in request("check-ins/today", other, 200, method="GET")[1])
    assert progress()["actualValue"] == 0
    yesterday = tap()
    submit(yesterday)
    sql(f"""UPDATE "CountIncrements" SET "CheckInDate" = "CheckInDate" - 1
        WHERE "RequestId" = '{yesterday["requestId"]}';""")
    assert progress()["actualValue"] == 0
    submit(tap())
    _, revised = request(path + "/check-in-plan", owner, 200, dict(requestId=str(uuid4()),
        expectedVersion=version, weeklyTargetDays=4, method="count", targetCount=3), method="PUT")
    submit(tap(), 409)
    version = revised["version"]
    assert progress()["actualValue"] == 0
    submit({**tap(), "count": 3}, 400)
    first = tap()
    with ThreadPoolExecutor(max_workers=3) as pool:
        results = list(pool.map(lambda _: submit(first, (200, 201)), range(3)))
    assert sorted(status for status, _ in results) == [200, 200, 201]
    first_response = results[0][1]
    assert all(body == first_response for _, body in results)
    assert first_response["status"] == "InProgress" and first_response["pointsAwarded"] == 0
    assert first_response["week"]["achievedDays"] == 0 and progress()["actualValue"] == 1
    submit({**first, "increment": False}, 409)
    second = submit(tap())[1]
    assert second["actualValue"] == 2 and not progress()["completed"]
    assert request(f"check-ins?habitId={habit}", owner, 200, method="GET")[1]["totalCount"] == 0
    last = tap()
    with ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(lambda _: submit(last, (200, 201)), range(2)))
    assert sorted(status for status, _ in results) == [200, 201]
    valid = results[0][1]
    assert valid == results[1][1] and valid["status"] == "Valid" and valid["pointsAwarded"] == 1
    assert valid["actualValue"] == 3 and valid["week"]["achievedDays"] == 1 and progress()["completed"]
    assert valid["actionPointBalance"] == second["actionPointBalance"] + 1
    assert submit(first, 200)[1] == first_response
    submit(tap(), 409)
    request(f'check-ins/{valid["id"]}/withdraw', owner, 404)
    assert progress()["actualValue"] == 3 and progress()["completed"]
    submit(tap(), 409)
    request(path, owner, 200, {"name":"Changed"}, method="PATCH")
    request(path+"?confirm=true", owner, 204, method="DELETE")
    request(path+"/restore", owner, 404)
    request(path, owner, 404, method="GET")
    submit(tap(), 404)
    detail = request(f'check-ins/{valid["id"]}', owner, 200, method="GET")[1]
    assert detail["habitName"] == "Instrument practice" and detail["checkIn"] == valid
    assert request("action-points/balance", owner, 200, method="GET")[1]["balance"] == valid["actionPointBalance"]
    request("raid-runs/records", None, 401, method="GET")
    request("raid-runs/records?page=0", owner, 400, method="GET")
    assert request("raid-runs/records", owner, 200, method="GET")[1]["items"] == []


def main():
    _, owner = habits["create_account"]()
    _, other = habits["create_account"]()
    owner_id = accounts["call"]("me", 200, token=owner)["id"]
    other_id = accounts["call"]("me", 200, token=other)["id"]
    accepted, submits, original = test_count_and_constraints(owner, other, owner_id, other_id)
    test_roll_back_points(owner, owner_id)
    test_timer(owner, other)
    assert request(submits, owner, 200, original)[1] == accepted
    test_concurrent_credits_and_week(owner, accepted, submits, original["planVersion"])
    assert sql(f'SELECT sum("Amount") FROM "ActionPointLedgerEntries" WHERE "AccountId" = \'{owner_id}\';') == "6"
    test_retired_withdrawal(owner, other, owner_id, accepted, submits, original)
    test_increment(owner, other)
    print("Check-in HTTP, timer, retired withdrawal route and PostgreSQL transaction tests passed.")


if __name__ == "__main__":
    main()
