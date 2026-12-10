"""Exercise the account API against a disposable local Compose database."""

import hashlib
import hmac
import json
import os
import subprocess
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4


def call(path, expected, payload=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(payload).encode() if payload is not None else None
    base = os.environ.get("HABITRAID_TEST_URL", "http://127.0.0.1:8080")
    request = Request(f"{base}/api/v1/auth/{path}", data, headers)
    try:
        response = urlopen(request, timeout=10)
    except HTTPError as error:
        response = error
    with response:
        if response.status not in ((expected,) if isinstance(expected, int) else expected):
            raise AssertionError(f"{path}: expected HTTP {expected}, got {response.status}")
        print(f"{path}: HTTP {response.status}")
        return json.load(response) if path in ("login", "me") and expected == 200 else response.status


def test_db_sql(statement):
    project = os.environ.get("COMPOSE_PROJECT_NAME", "habitraid-api-test")
    subprocess.run(
        ["docker", "compose", "--project-name", project, "exec", "-T", "db", "psql",
         "-X", "-v", "ON_ERROR_STOP=1", "-U", "habitraid", "-d", "habitraid"],
        cwd=Path(__file__).resolve().parents[1], input=statement,
        text=True, check=True, capture_output=True,
    )


def seed_code(email, code="042731", age_minutes=0, *, write_sql=test_db_sql, key=None):
    """Seed a challenge directly in the isolated database without sending mail."""
    challenge = uuid4()
    digest = hmac.new(
        (key or os.environ["RESEND_API_KEY"]).encode(),
        f"{challenge}:{code}".encode(),
        hashlib.sha256,
    ).hexdigest().upper()
    sql = f'''INSERT INTO "RegistrationCodes" ("Email", "Id", "Digest", "IssuedAt", "AttemptsLeft") VALUES
        ('{email}', '{challenge}', '{digest}', now() - interval '{age_minutes} minutes', 5)
        ON CONFLICT ("Email") DO UPDATE SET "Id" = EXCLUDED."Id", "Digest" = EXCLUDED."Digest",
        "IssuedAt" = EXCLUDED."IssuedAt", "AttemptsLeft" = EXCLUDED."AttemptsLeft";'''
    write_sql(sql)


def main():
    account = {"email": f"ci-{uuid4().hex}@example.test", "password": "Valid123456", "code": "042731"}
    call("registration-codes", 400, {"email": "invalid"})
    call("register", 400, {**account, "code": None})
    seed_code(account["email"])
    call("register", 400, {**account, "password": "Short1"})
    call("register", 400, {**account, "password": "letters-only"})
    call("register", 400, {**account, "password": "123456789"})
    call("login", 401, account)

    seed_code(account["email"], age_minutes=11)
    call("register", 400, account)
    seed_code(account["email"], code="123456")
    seed_code(account["email"])
    call("register", 400, {**account, "code": "123456"})
    for _ in range(4):
        call("register", 400, {**account, "code": "999999"})
    call("register", 400, account)
    seed_code(account["email"])

    with ThreadPoolExecutor(max_workers=2) as pool:
        statuses = list(pool.map(lambda _: call("register", (201, 400, 409), account), range(2)))
    if statuses.count(201) != 1:
        raise AssertionError(f"Expected exactly one account creation, got {statuses}")
    call("register", 409, account)
    call("login", 401, {**account, "password": "incorrect-password"})
    call("me", 401)
    token = call("login", 200, account)["accessToken"]
    if call("me", 200, token=token)["email"] != account["email"]:
        raise AssertionError("Authenticated profile does not match the registered account")


if __name__ == "__main__":
    main()
