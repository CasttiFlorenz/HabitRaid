"""Exercise migrations and relational constraints in disposable PostgreSQL databases.

Runs once from an empty database and once from the original Accounts-only schema.
Requires Docker Compose; no test data or volumes are kept after the run.
"""

import base64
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


def sql(statement, expected_error=None):
    result = compose(
        "exec", "-T", "db", "psql", "-U", "habitraid", "-d", "habitraid",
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


def api(path, expected, payload=None, token=None, *, group="auth"):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    request = Request(
        f"{BASE_URL}/api/v1/{group}/{path}",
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


def assert_schema():
    tables = sql(
        "SELECT count(*) FROM information_schema.tables "
        "WHERE table_schema = 'public' AND table_name IN "
        "('Accounts', 'LoginSessions', 'Habits', 'HabitSchedules', 'CheckInPlans', 'RegistrationCodes');"
    )
    assert tables == "6", f"Expected six data tables, found {tables}"
    constraints = sql(
        "SELECT count(*) FROM pg_constraint WHERE conname IN "
        "('FK_LoginSessions_Accounts_AccountId', "
        "'FK_Habits_Accounts_AccountId', "
        "'FK_HabitSchedules_Habits_HabitId', "
        "'FK_CheckInPlans_Habits_HabitId');"
    )
    assert constraints == "4", f"Expected four ownership FKs, found {constraints}"


def test_empty_database():
    print("empty database: migrating and checking account, session, habit and plan constraints")
    start_api("--build")
    wait_for_api()
    assert_schema()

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

    sql(
        'INSERT INTO "CheckInPlans" '
        '("Id", "HabitId", "Version", "Method", "CreatedAtUtc") '
        f"VALUES ('{uuid4()}', '{habit_a}', 1, 'ManualConfirmation', now());"
    )
    assert sql(
        'SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = '
        f"'{habit_a}' AND \"Version\" = 1 AND \"TargetCount\" IS NULL "
        'AND "TargetDurationSeconds" IS NULL;'
    ) == "1"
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


def password_hash(password):
    """ASP.NET Identity V3 fixture (HMACSHA512, 100000 rounds)."""
    salt = os.urandom(16)
    subkey = hashlib.pbkdf2_hmac("sha512", password.encode(), salt, 100000, dklen=32)
    return base64.b64encode(b"\x01" + struct.pack(">III", 2, 100000, 16) + salt + subkey).decode()


def test_legacy_account_upgrade():
    print("legacy database: checking account and habit preservation during upgrade")
    compose("up", "-d", "db")
    wait_for_database()
    account_id = str(uuid4())
    habit_id = str(uuid4())
    plan_id = str(uuid4())
    timer_plan_id = str(uuid4())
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
    # Schema created by the original Habits/CheckInPlans migration before #59.
    sql(f'''
        CREATE TABLE "Habits" (
            "Id" uuid PRIMARY KEY, "AccountId" uuid NOT NULL,
            "Name" text NOT NULL, "Status" varchar(24) NOT NULL DEFAULT 'Active',
            "CreatedAtUtc" timestamptz NOT NULL,
            CONSTRAINT "FK_Habits_Accounts_AccountId" FOREIGN KEY ("AccountId")
                REFERENCES "Accounts" ("Id") ON DELETE RESTRICT
        );
        CREATE INDEX "IX_Habits_AccountId" ON "Habits" ("AccountId");
        CREATE TABLE "CheckInPlans" (
            "Id" uuid PRIMARY KEY, "HabitId" uuid NOT NULL, "Version" integer NOT NULL,
            "Method" varchar(40) NOT NULL, "TargetCount" integer, "TargetDurationSeconds" integer,
            "CreatedAtUtc" timestamptz NOT NULL,
            CONSTRAINT "FK_CheckInPlans_Habits_HabitId" FOREIGN KEY ("HabitId")
                REFERENCES "Habits" ("Id") ON DELETE RESTRICT
        );
        CREATE UNIQUE INDEX "IX_CheckInPlans_HabitId_Version" ON "CheckInPlans" ("HabitId", "Version");
        INSERT INTO "Habits" ("Id", "AccountId", "Name", "CreatedAtUtc")
            VALUES ('{habit_id}', '{account_id}', 'Original habit', now());
        INSERT INTO "CheckInPlans" ("Id", "HabitId", "Version", "Method", "CreatedAtUtc")
            VALUES ('{plan_id}', '{habit_id}', 1, 'ManualConfirmation', now());
        INSERT INTO "CheckInPlans" ("Id", "HabitId", "Version", "Method", "TargetDurationSeconds", "CreatedAtUtc")
            VALUES ('{timer_plan_id}', '{habit_id}', 2, 'Timer', 600, now());
        INSERT INTO "__EFMigrationsHistory" VALUES ('20261208000300_CreateHabitsAndPlans', '10.0.0');
    ''')
    start_api()
    wait_for_api()
    assert_schema()
    assert sql(f'SELECT "Id" FROM "Accounts" WHERE "Email" = \'{email}\';') == account_id
    token = api("login", 200, {"email": email, "password": password})["accessToken"]
    assert api("me", 200, token=token)["id"] == account_id
    habit = api(habit_id, 200, token=token, group="habits")
    assert habit["name"] == "Original habit" and habit["visibility"] == "Private"
    assert habit["schedule"] is None and habit["goal"] is None
    assert habit["checkInPlan"]["id"] == plan_id and habit["checkInPlan"]["method"] == "ManualConfirmation"
    assert sql(f'SELECT "Method" FROM "CheckInPlans" WHERE "Id" = \'{timer_plan_id}\';') == "Timer"
    session_id = str(uuid4())
    sql(
        'INSERT INTO "LoginSessions" ("Id", "AccountId", "StartedAtUtc") '
        f"VALUES ('{session_id}', '{account_id}', now());"
    )
    sql(f'UPDATE "LoginSessions" SET "EndedAtUtc" = now() WHERE "Id" = \'{session_id}\';')
    assert sql(f'SELECT count(*) FROM "Accounts" WHERE "Id" = \'{account_id}\';') == "1"
    sql(
        f'UPDATE "CheckInPlans" SET "Method" = \'Timed\' WHERE "Id" = \'{plan_id}\';',
        expected_error="CK_CheckInPlans_Configuration",
    )
    assert sql(f'SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = \'{habit_id}\';') == "2"
    print("legacy database: passed")


def main():
    try:
        test_empty_database()
        compose("down", "-v")
        test_legacy_account_upgrade()
    finally:
        if sys.exc_info()[0] is not None:
            logs = compose("logs", "--tail=100", check=False)
            print(logs.stdout or logs.stderr, file=sys.stderr)
        compose("down", "-v", "--remove-orphans", check=False)


if __name__ == "__main__":
    main()
