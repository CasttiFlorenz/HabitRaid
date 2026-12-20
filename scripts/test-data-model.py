"""Exercise migrations and relational constraints in disposable PostgreSQL databases.

Exercises empty, Accounts-only, and existing account/habit/plan databases.
Requires Docker Compose; no test data or volumes are kept after the run.
"""

import base64
from difflib import unified_diff
import hashlib
import json
import os
import struct
import subprocess
import sys
import time
from pathlib import Path
from runpy import run_path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import uuid4


ROOT = Path(__file__).resolve().parents[1]
PROJECT = f"habitraid-data-model-test-{uuid4().hex[:8]}"
BASE_URL = None
ENV = {**os.environ, "POSTGRES_PASSWORD": "data-model-test-only", "RESEND_API_KEY": "data-model-test-only"}
seed_code = run_path(str(Path(__file__).with_name("test-account.py")))["seed_code"]


def compose(*args, check=True, input_text=None):
    return subprocess.run(
        ["docker", "compose", "--project-name", PROJECT,
         "-f", "compose.yaml", "-f", "compose.data-model-test.yaml", *args],
        cwd=ROOT,
        env=ENV,
        input=input_text,
        text=True,
        capture_output=True,
        check=check,
    )


def start_api(*args):
    global BASE_URL
    compose("up", "-d", *args, "db", "api")
    address = compose("port", "api", "8080").stdout.strip()
    if not address.startswith("127.0.0.1:"):
        raise AssertionError(f"Expected loopback API port, got {address!r}")
    port = int(address.rsplit(":", 1)[1])
    if not 1 <= port <= 65535:
        raise AssertionError(f"Invalid API port: {port}")
    BASE_URL = f"http://127.0.0.1:{port}"


def sql(statement, expected_error=None, *, database="habitraid"):
    result = compose(
        "exec", "-T", "db", "psql", "-U", "habitraid", "-d", database,
        "-X", "-q", "-A", "-t", "-v", "ON_ERROR_STOP=1", "-f", "-",
        check=False,
        input_text=statement,
    )
    if expected_error:
        if result.returncode == 0 or expected_error not in result.stderr:
            raise AssertionError(
                f"Expected {expected_error} to reject SQL; "
                f"exit={result.returncode}, stderr={result.stderr}"
            )
        return None
    if result.returncode:
        raise AssertionError(f"SQL failed: {result.stderr}")
    return result.stdout.strip()


def wait_for_database():
    for _ in range(60):
        result = compose("exec", "-T", "db", "pg_isready", "-U", "habitraid", check=False)
        if result.returncode == 0:
            return
        time.sleep(2)
    raise TimeoutError("PostgreSQL was not ready within two minutes")


def wait_for_api():
    for _ in range(90):
        try:
            with urlopen(f"{BASE_URL}/health/ready", timeout=2) as response:
                if response.status == 200:
                    return
        except (HTTPError, URLError, OSError):
            pass
        time.sleep(2)
    raise TimeoutError("API migrations did not finish within three minutes")


def api(path, expected, payload=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    request = Request(
        f"{BASE_URL}/api/v1/auth/{path}",
        data=json.dumps(payload).encode() if payload is not None else None,
        headers=headers,
    )
    try:
        response = urlopen(request, timeout=10)
    except HTTPError as error:
        response = error
    with response:
        if response.status != expected:
            raise AssertionError(f"{path}: expected HTTP {expected}, got {response.status}")
        return json.load(response) if expected in (200, 201) else None


def ef_script(*args):
    result = subprocess.run(
        ["dotnet", "ef", *args, "--project", "server/HabitRaid.Api",
         "--context", "HabitRaidDbContext", "--no-build"],
        cwd=ROOT, env=ENV, text=True, capture_output=True,
    )
    if result.returncode:
        raise AssertionError(f"dotnet ef {' '.join(args)} failed:\n{result.stderr or result.stdout}")
    return result.stdout


def schema_metadata(database):
    return sql("""
        WITH tables AS (
            SELECT c.oid, c.relname FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p')
              AND c.relname <> '__EFMigrationsHistory'
        ), metadata AS (
            SELECT json_build_array('table', relname)::text AS entry FROM tables
            UNION ALL
            SELECT json_build_array('column', t.relname, a.attname,
                format_type(a.atttypid, a.atttypmod), a.attnotnull, a.attidentity,
                a.attgenerated, pg_get_expr(d.adbin, d.adrelid))::text
            FROM tables t JOIN pg_attribute a ON a.attrelid = t.oid
            LEFT JOIN pg_attrdef d ON d.adrelid = t.oid AND d.adnum = a.attnum
            WHERE a.attnum > 0 AND NOT a.attisdropped
            UNION ALL
            SELECT json_build_array('constraint', t.relname, c.conname,
                pg_get_constraintdef(c.oid), c.convalidated)::text
            FROM tables t JOIN pg_constraint c ON c.conrelid = t.oid
            UNION ALL
            SELECT json_build_array('index', t.relname, pg_get_indexdef(i.indexrelid),
                i.indisvalid)::text
            FROM tables t JOIN pg_index i ON i.indrelid = t.oid
        )
        SELECT entry FROM metadata ORDER BY entry COLLATE "C";
        """, database=database).splitlines()


def assert_schema():
    sql("CREATE DATABASE ef_model_reference;")
    sql(ef_script("dbcontext", "script"), database="ef_model_reference")
    # #226 reserves grants before posting XP or items in the same transaction.
    # EF does not express the deferred timing. Still compare both FKs in full.
    sql("""
        ALTER TABLE "SettlementRewards"
            ALTER CONSTRAINT "FK_SettlementRewards_Experience" DEFERRABLE INITIALLY DEFERRED,
            ALTER CONSTRAINT "FK_SettlementRewards_Item" DEFERRABLE INITIALLY DEFERRED;
    """, database="ef_model_reference")
    reference = expected_schema()
    compare_schema(reference)
    return reference


def expected_schema():
    # PostgreSQL exposes deferred constraint triggers in pg_constraint. EF's
    # create script omits custom trigger DDL, so require these exact extra rows.
    reference = schema_metadata("ef_model_reference")
    for table, name in (("Squads", "validate_squad"), ("SquadMemberships", "validate_membership"),
                        ("SquadInvitations", "validate_invitation")):
        reference.append(json.dumps(["constraint", table, name, "TRIGGER DEFERRABLE INITIALLY DEFERRED", True]))
    return sorted(reference)


def compare_schema(reference):
    current = schema_metadata("habitraid")
    if current != reference:
        diff = unified_diff(reference, current, "EF model", "applied migrations", lineterm="")
        raise AssertionError("PostgreSQL schema drift:\n" + "\n".join(diff))


def assert_missing_column_detected(reference):
    sql('ALTER TABLE "CheckInPlans" DROP COLUMN "TargetDurationSeconds";')
    try:
        compare_schema(reference)
    except AssertionError as error:
        if '"TargetDurationSeconds"' not in str(error):
            raise
    else:
        raise AssertionError("Schema comparison accepted a dropped column")
    print("dropped plan column: drift detected")


def test_empty_database():
    print("empty database: migrating and checking account, session, habit and plan constraints")
    start_api("--build")
    wait_for_api()
    reference = assert_schema()

    first = {"email": f"first-{uuid4().hex}@example.test", "password": "ValidPass123", "code": "042731"}
    second = {"email": f"second-{uuid4().hex}@example.test", "password": "ValidPass456", "code": "042731"}
    for account in (first, second):
        seed_code(account["email"], account["code"], write_sql=sql, key=ENV["RESEND_API_KEY"])
    first_id = api("register", 201, first)["id"]
    second_id = api("register", 201, second)["id"]
    api("register", 409, first)
    api("register", 409, {**first, "email": first["email"].upper()})
    assert api("me", 200, token=api("login", 200, first)["accessToken"])["id"] == first_id

    sql(
        f'INSERT INTO "Accounts" ("Id", "Email", "PasswordHash") '
        f"VALUES ('{uuid4()}', '{first['email']}', 'duplicate');",
        expected_error="IX_Accounts_Email",
    )
    habit_a, habit_b = str(uuid4()), str(uuid4())
    sql(
        'INSERT INTO "Habits" ("Id", "AccountId", "Name", "CreatedAtUtc") VALUES '
        f"('{habit_a}', '{first_id}', 'Read daily', now()), "
        f"('{habit_b}', '{first_id}', 'Walk daily', now());"
    )
    assert sql(f'SELECT count(*) FROM "Habits" WHERE "AccountId" = \'{first_id}\';') == "2"
    assert sql(f'SELECT count(*) FROM "Habits" WHERE "Status" = \'Active\';') == "2"
    sql(
        'INSERT INTO "Habits" ("Id", "AccountId", "Name", "CreatedAtUtc") '
        f"VALUES ('{uuid4()}', '{uuid4()}', 'Orphan', now());",
        expected_error="FK_Habits_Accounts_AccountId",
    )

    manual_plan_id = uuid4()
    sql(
        'INSERT INTO "CheckInPlans" '
        '("Id", "HabitId", "Version", "Method", "CreatedAtUtc") '
        f"VALUES ('{manual_plan_id}', '{habit_a}', 1, 'ManualConfirmation', now());"
    )
    assert sql(
        'SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = '
        f"'{habit_a}' AND \"Version\" = 1 AND \"TargetCount\" IS NULL "
        'AND "TargetDurationSeconds" IS NULL;'
    ) == "1"
    assert_weekly_target_days(manual_plan_id)
    sql(
        'INSERT INTO "CheckInPlans" '
        '("Id", "HabitId", "Version", "Method", "TargetDurationSeconds", "CreatedAtUtc") '
        f"VALUES ('{uuid4()}', '{habit_a}', 2, 'Timer', 600, now());"
    )
    sql(
        'INSERT INTO "CheckInPlans" '
        '("Id", "HabitId", "Version", "Method", "CreatedAtUtc") '
        f"VALUES ('{uuid4()}', '{habit_b}', 1, 'ManualConfirmation', now());"
    )
    sql(
        'INSERT INTO "CheckInPlans" '
        '("Id", "HabitId", "Version", "Method", "CreatedAtUtc") '
        f"VALUES ('{uuid4()}', '{habit_a}', 1, 'ManualConfirmation', now());",
        expected_error="IX_CheckInPlans_HabitId_Version",
    )
    sql(
        'INSERT INTO "CheckInPlans" '
        '("Id", "HabitId", "Version", "Method", "CreatedAtUtc") '
        f"VALUES ('{uuid4()}', '{uuid4()}', 1, 'ManualConfirmation', now());",
        expected_error="FK_CheckInPlans_Habits_HabitId",
    )

    first_session, second_session = str(uuid4()), str(uuid4())
    sql(
        'INSERT INTO "LoginSessions" ("Id", "AccountId", "StartedAtUtc") VALUES '
        f"('{first_session}', '{first_id}', now()), "
        f"('{second_session}', '{second_id}', now());"
    )
    sql(
        f'UPDATE "LoginSessions" SET "EndedAtUtc" = now() WHERE "Id" = \'{first_session}\';'
    )
    assert sql(
        f'SELECT count(*) FROM "LoginSessions" WHERE "AccountId" = \'{first_id}\' '
        'AND "EndedAtUtc" IS NOT NULL;'
    ) == "1"
    assert sql(f'SELECT count(*) FROM "Accounts" WHERE "Id" = \'{first_id}\';') == "1"
    assert sql(f'SELECT count(*) FROM "Habits" WHERE "AccountId" = \'{first_id}\';') == "2"
    assert api("me", 200, token=api("login", 200, first)["accessToken"])["id"] == first_id
    sql(
        'INSERT INTO "LoginSessions" ("Id", "AccountId", "StartedAtUtc") '
        f"VALUES ('{uuid4()}', '{uuid4()}', now());",
        expected_error="FK_LoginSessions_Accounts_AccountId",
    )
    print("empty database: passed")
    assert_missing_column_detected(reference)


def password_hash(password):
    """ASP.NET Identity V3 fixture (HMACSHA512, 100000 rounds)."""
    salt = os.urandom(16)
    subkey = hashlib.pbkdf2_hmac("sha512", password.encode(), salt, 100000, dklen=32)
    return base64.b64encode(b"\x01" + struct.pack(">III", 2, 100000, 16) + salt + subkey).decode()


def test_legacy_account_upgrade():
    print("legacy database: seeding original schema and checking migration + login")
    compose("up", "-d", "db")
    wait_for_database()
    account_id = str(uuid4())
    email = f"legacy-{uuid4().hex}@example.test"
    password = "LegacyPass123"
    sql(
        'CREATE TABLE "Accounts" ('
        '"Id" uuid NOT NULL, "Email" character varying(254) NOT NULL, '
        '"PasswordHash" text NOT NULL, CONSTRAINT "PK_Accounts" PRIMARY KEY ("Id"));'
        'CREATE UNIQUE INDEX "IX_Accounts_Email" ON "Accounts" ("Email");'
        'CREATE TABLE "__EFMigrationsHistory" ('
        '"MigrationId" character varying(150) NOT NULL, '
        '"ProductVersion" character varying(32) NOT NULL, '
        'CONSTRAINT "PK___EFMigrationsHistory" PRIMARY KEY ("MigrationId"));'
        'INSERT INTO "__EFMigrationsHistory" VALUES '
        "('20261130000100_CreateAccounts', '10.0.0');"
        f'INSERT INTO "Accounts" ("Id", "Email", "PasswordHash") VALUES '
        f"('{account_id}', '{email}', '{password_hash(password)}');"
    )
    start_api()
    wait_for_api()
    assert_schema()
    assert sql(f'SELECT "Id" FROM "Accounts" WHERE "Email" = \'{email}\';') == account_id
    token = api("login", 200, {"email": email, "password": password})["accessToken"]
    assert api("me", 200, token=token) == {
        "id": account_id, "email": email, "nickname": None, "avatar": None, "timeZone": "Asia/Shanghai",
        "level": 1, "avatarFrame": {"id": "default", "name": "基础头像框", "resource": "frame_default"},
        "medals": [], "experience": 0, "experienceInLevel": 0, "experienceRequiredForLevelUp": 10,
        "experienceRemainingForLevelUp": 10, "isMaxLevel": False,
    }
    session_id = str(uuid4())
    sql(
        'INSERT INTO "LoginSessions" ("Id", "AccountId", "StartedAtUtc") '
        f"VALUES ('{session_id}', '{account_id}', now());"
    )
    sql(f'UPDATE "LoginSessions" SET "EndedAtUtc" = now() WHERE "Id" = \'{session_id}\';')
    assert sql(f'SELECT count(*) FROM "Accounts" WHERE "Id" = \'{account_id}\';') == "1"
    habit_id = str(uuid4())
    sql(
        'INSERT INTO "Habits" ("Id", "AccountId", "Name", "CreatedAtUtc") '
        f"VALUES ('{habit_id}', '{account_id}', 'Preserved owner', now());"
    )
    sql(
        'INSERT INTO "CheckInPlans" '
        '("Id", "HabitId", "Version", "Method", "CreatedAtUtc") '
        f"VALUES ('{uuid4()}', '{habit_id}', 1, 'ManualConfirmation', now());"
    )
    assert sql(f'SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = \'{habit_id}\';') == "1"
    print("legacy database: passed")


def assert_weekly_target_days(plan_id):
    where = f'WHERE "Id" = \'{plan_id}\';'
    assert sql(f'SELECT "WeeklyTargetDays" IS NULL FROM "CheckInPlans" {where}') == "t"
    update = 'UPDATE "CheckInPlans" SET "WeeklyTargetDays" ='
    for days in (1, 3, 7):
        sql(f"{update} {days} {where}")
        assert sql(f'SELECT "WeeklyTargetDays" FROM "CheckInPlans" {where}') == str(days)
    for days in (0, 8):
        sql(f"{update} {days} {where}", expected_error="CK_CheckInPlans_WeeklyTargetDays")
        assert sql(f'SELECT "WeeklyTargetDays" FROM "CheckInPlans" {where}') == "7"


def test_legacy_habit_upgrade(*, with_schedule_residue=False):
    scenario = "legacy habits with #59 residue" if with_schedule_residue else "legacy habits"
    print(f"{scenario}: seeding a database at CreateHabitsAndPlans")
    compose("up", "-d", "db")
    wait_for_database()
    sql(ef_script("migrations", "script", "0", "20261208000300_CreateHabitsAndPlans"))
    account_id, habit_id, plan_id = (str(uuid4()) for _ in range(3))
    email = f"legacy-habit-{uuid4().hex}@example.test"
    password = "LegacyPass123"
    sql(
        'INSERT INTO "Accounts" ("Id", "Email", "PasswordHash") VALUES '
        f"('{account_id}', '{email}', '{password_hash(password)}');"
        'INSERT INTO "Habits" ("Id", "AccountId", "Name", "Status", "CreatedAtUtc") VALUES '
        f"('{habit_id}', '{account_id}', 'Preserved habit', 'Active', now());"
        'INSERT INTO "CheckInPlans" '
        '("Id", "HabitId", "Version", "Method", "TargetDurationSeconds", "CreatedAtUtc") VALUES '
        f"('{plan_id}', '{habit_id}', 1, 'Timer', 600, now());"
    )
    if with_schedule_residue:
        # Reproduce the parts of the reverted migration touched by this upgrade.
        sql("""
            CREATE TABLE "HabitSchedules" (
                "HabitId" uuid NOT NULL REFERENCES "Habits" ("Id") ON DELETE RESTRICT,
                "Version" integer NOT NULL,
                PRIMARY KEY ("HabitId", "Version")
            );
            ALTER TABLE "CheckInPlans" ADD COLUMN "TargetUnit" character varying(40);
            ALTER TABLE "CheckInPlans" ADD CONSTRAINT "CK_CheckInPlans_Configuration" CHECK (
                "Version" > 0 AND "Method" IN ('Timed', 'Timer') AND "TargetDurationSeconds" > 0
                AND "TargetCount" IS NULL AND "TargetUnit" IS NULL
            ) NOT VALID;
            INSERT INTO "__EFMigrationsHistory" VALUES ('20261210000100_ConfigureHabitCreation', '10.0.0');
            """)
        sql(f'INSERT INTO "HabitSchedules" VALUES (\'{habit_id}\', 1);')
    stored_rows = (
        f'SELECT (to_jsonb(a) - ARRAY[\'Nickname\', \'NormalizedNickname\', \'Avatar\', \'TimeZone\'])::text '
        f'FROM "Accounts" a WHERE "Id" = \'{account_id}\';',
        f'SELECT (to_jsonb(h) - ARRAY[$$Visibility$$, $$ReminderEnabled$$, $$ReminderTime$$])::text FROM "Habits" h WHERE "Id" = \'{habit_id}\';',
        f'SELECT (to_jsonb(p) - ARRAY[\'WeeklyTargetDays\', \'RequestId\', \'TargetUnit\'])::text '
        f'FROM "CheckInPlans" p WHERE "Id" = \'{plan_id}\';',
    )
    before = tuple(sql(query) for query in stored_rows)
    assert all(before), "The legacy fixture must contain all three rows"
    start_api()
    wait_for_api()
    if with_schedule_residue:
        assert sql(f'SELECT count(*) FROM "HabitSchedules" WHERE "HabitId" = \'{habit_id}\';') == "1"
    else:
        assert_schema()
    assert sql(f'SELECT "RequestId" IS NULL AND "TargetUnit" IS NULL FROM "CheckInPlans" '
               f'WHERE "Id" = \'{plan_id}\';') == "t"
    assert tuple(sql(query) for query in stored_rows) == before, "Legacy rows changed after migration"
    assert sql(f'SELECT "Visibility" FROM "Habits" WHERE "Id" = \'{habit_id}\';') == "Private"
    assert sql(f'SELECT NOT "ReminderEnabled" AND "ReminderTime" IS NULL FROM "Habits" '
               f'WHERE "Id" = \'{habit_id}\';') == "t"
    assert_weekly_target_days(plan_id)
    token = api("login", 200, {"email": email, "password": password})["accessToken"]
    assert api("me", 200, token=token)["id"] == account_id
    print(f"{scenario}: passed")


def main():
    try:
        test_empty_database()
        compose("down", "-v")
        test_legacy_account_upgrade()
        compose("down", "-v")
        test_legacy_habit_upgrade()
        compose("down", "-v")
        test_legacy_habit_upgrade(with_schedule_residue=True)
    finally:
        if sys.exc_info()[0] is not None:
            logs = compose("logs", "--tail=100", check=False)
            print(logs.stdout or logs.stderr, file=sys.stderr)
        compose("down", "-v", "--remove-orphans", check=False)


if __name__ == "__main__":
    main()
