import json
import os
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from runpy import run_path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import UUID, uuid4


BASE = os.environ.get("HABITRAID_TEST_URL", "http://127.0.0.1:8080")
accounts = run_path(str(Path(__file__).with_name("test-account.py")))


def habits(status, token=None, payload=None, *, habit_id=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(payload).encode() if payload is not None else None
    path = f"/api/v1/habits/{habit_id}" if habit_id is not None else "/api/v1/habits"
    try:
        response = urlopen(Request(f"{BASE}{path}", data, headers), timeout=10)
    except HTTPError as error:
        response = error
    with response:
        assert response.status == status, (status, response.status)
        if status not in (200, 201):
            return None
        body = json.load(response)
        if status == 201:
            assert response.headers["Location"] == f"/api/v1/habits/{body['id']}"
        return body


def create_account():
    data = {"email": f"habits-{uuid4().hex}@example.test", "password": "Valid1234", "code": "042731"}
    accounts["seed_code"](data["email"], data["code"])
    accounts["call"]("register", 201, data)
    return data, accounts["call"]("login", 200, data)["accessToken"]


def assert_atomic_rollback(token, payload):
    sql = accounts["test_db_sql"]
    counts = '''
        SELECT (SELECT count(*) FROM "Habits"), (SELECT count(*) FROM "HabitSchedules"),
               (SELECT count(*) FROM "CheckInPlans");
    '''
    before = sql(counts)
    sql('''
        CREATE FUNCTION reject_test_plan() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN
            IF NEW."TargetUnit" = 'rollback probe' THEN
                RAISE EXCEPTION 'Forced plan insert failure for rollback test';
            END IF;
            RETURN NEW;
        END;
        $$;
        CREATE TRIGGER reject_test_plan BEFORE INSERT ON "CheckInPlans"
            FOR EACH ROW EXECUTE FUNCTION reject_test_plan();
    ''')
    try:
        habits(500, token, {
            **payload, "requestId": str(uuid4()),
            "checkInPlan": {"method": "Count", "targetCount": 5, "targetUnit": "rollback probe"},
        })
        assert sql(counts) == before, "Failed plan insert left a partial creation"
    finally:
        sql('DROP TRIGGER reject_test_plan ON "CheckInPlans"; DROP FUNCTION reject_test_plan();')


if __name__ == "__main__":
    account_a, a = create_account()
    _, b = create_account()
    habits(401)
    assert habits(200, a) == []
    payload = {
        "name": "  Read regularly  ",
        "requestId": str(uuid4()),
        "goal": "Build a reading routine",
        "visibility": "Summary",
        "schedule": {
            "type": "Weekly", "weekdays": [5, 1, 3],
            "timeZone": "Asia/Shanghai", "reminderTime": "20:00:00",
        },
        "checkInPlan": {"method": "Timed", "targetDurationSeconds": 1800},
    }
    for invalid in (" ", "a", "a" * 31):
        habits(400, a, {**payload, "name": invalid})
    habits(400, a, {**payload, "schedule": None})
    habits(400, a, {**payload, "checkInPlan": None})
    habits(400, a, {**payload, "checkInPlan": {"method": "Count", "targetCount": 5}})
    habits(400, a, {"name": "Read regularly", "requestId": str(uuid4())})
    assert habits(200, a) == []
    with ThreadPoolExecutor(max_workers=2) as pool:
        first, replay = pool.map(lambda _: habits(201, a, payload), range(2))
    assert first == replay and first["name"] == "Read regularly"
    assert first["visibility"] == "Summary" and first["goal"] == payload["goal"]
    assert first["schedule"]["weekdays"] == [1, 3, 5]
    assert first["schedule"]["reminderTime"] == "20:00:00"
    assert first["checkInPlan"]["method"] == "Timed"
    assert first["checkInPlan"]["targetDurationSeconds"] == 1800
    habit_id = UUID(first["id"])
    stored = accounts["test_db_sql"](
        'SELECT s."Version", s."Type", p."Version", p."Method", p."TargetDurationSeconds" '
        'FROM "HabitSchedules" s JOIN "CheckInPlans" p ON p."HabitId" = s."HabitId" '
        f'WHERE s."HabitId" = \'{habit_id}\';'
    )
    assert stored == "1|Weekly|1|Timed|1800", stored
    assert habits(200, a, habit_id=habit_id) == first
    habits(404, b, habit_id=habit_id)
    habits(409, a, {**payload, "name": "Walk daily"})
    habits(409, a, {**payload, "checkInPlan": {"method": "ManualConfirmation"}})
    habits(409, a, {**payload, "schedule": {**payload["schedule"], "weekdays": [2, 4]}})
    habits(409, a, {**payload, "goal": "A different goal"})
    assert_atomic_rollback(a, payload)
    summary = {"id": first["id"], "name": first["name"]}
    assert habits(200, a) == [summary]
    assert habits(200, b) == []
    accounts["call"]("logout", 204, token=a, method="POST")
    habits(401, a)
    habits(401, a, {**payload, "requestId": str(uuid4())})
    a = accounts["call"]("login", 200, account_a)["accessToken"]
    assert habits(200, a) == [summary]
    assert habits(200, b) == []
    for plan in (
        {"method": "ManualConfirmation"},
        {"method": "Count", "targetCount": 10, "targetUnit": "pages"},
        {"method": "Evidence", "evidenceType": "Text", "evidenceMaxBytes": 4096},
    ):
        configured = habits(201, b, {
            **payload, "requestId": str(uuid4()),
            "schedule": {
                "type": "Cycle", "startDate": "2026-12-10",
                "cycleLengthDays": 4, "cycleDays": [3, 1], "timeZone": "UTC",
            },
            "checkInPlan": plan,
        })
        assert configured["schedule"]["cycleDays"] == [1, 3]
        assert all(configured["checkInPlan"][key] == value for key, value in plan.items())
        assert habits(200, b, habit_id=configured["id"]) == configured
    print("Habit API integration checks passed.")
