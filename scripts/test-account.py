"""Exercise the account API against a disposable local Compose database."""

import hashlib
import hmac
import json
import os
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4


def call(path, expected, payload=None, token=None, *, method=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(payload).encode() if payload is not None else None
    base = os.environ.get("HABITRAID_TEST_URL", "http://127.0.0.1:8080")
    request = Request(f"{base}/api/v1/auth/{path}", data, headers, method=method)
    try:
        response = urlopen(request, timeout=10)
    except HTTPError as error:
        response = error
    with response:
        if response.status not in ((expected,) if isinstance(expected, int) else expected):
            raise AssertionError(f"{path}: expected HTTP {expected}, got {response.status}")
        print(f"{path}: HTTP {response.status}")
        return json.load(response) if path in ("login", "me", "refresh") and response.status == 200 else response.status


def test_db_sql(statement):
    project = os.environ.get("COMPOSE_PROJECT_NAME", "habitraid-api-test")
    result = subprocess.run(
        ["docker", "compose", "--project-name", project, "exec", "-T", "db", "psql",
         "-X", "-q", "-A", "-t", "-v", "ON_ERROR_STOP=1", "-U", "habitraid", "-d", "habitraid"],
        cwd=Path(__file__).resolve().parents[1], input=statement,
        text=True, check=True, capture_output=True,
    )
    return result.stdout.strip()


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


def active_session_ids(account_id):
    return test_db_sql(
        f'SELECT "Id" FROM "LoginSessions" WHERE "AccountId" = \'{account_id}\' '
        'AND "EndedAtUtc" IS NULL ORDER BY "Id";'
    ).splitlines()


def test_refresh(account, initial, other_token, profile, session_id):
    def refresh(token, request_id, expected=200):
        return call("refresh", expected, {"refreshToken": token, "requestId": str(request_id)})

    assert initial["expiresIn"] == 7200
    assert initial["accessExpiresAt"].endswith("Z") and initial["sessionExpiresAt"].endswith("Z")
    access_expiry = datetime.fromisoformat(initial["accessExpiresAt"][:19])
    deadline = datetime.fromisoformat(initial["sessionExpiresAt"][:19])
    assert timedelta(days=29, hours=21) < deadline - access_expiry <= timedelta(days=29, hours=22)
    old_refresh = initial["refreshToken"]
    call("refresh", 400, {"refreshToken": old_refresh})
    refresh("invalid-refresh-token", uuid4(), 401)

    request_id = uuid4()
    rotated = refresh(old_refresh, request_id)
    assert rotated["refreshToken"] != old_refresh
    assert rotated["sessionExpiresAt"] == initial["sessionExpiresAt"]
    assert call("me", 200, token=rotated["accessToken"]) == profile
    assert refresh(old_refresh, request_id)["refreshToken"] == rotated["refreshToken"]
    refresh(old_refresh, uuid4(), 401)

    with ThreadPoolExecutor(max_workers=2) as pool:
        attempts = list(pool.map(lambda _: refresh(rotated["refreshToken"], uuid4(), (200, 401)), range(2)))
    winners = [attempt for attempt in attempts if isinstance(attempt, dict)]
    assert len(winners) == 1 and attempts.count(401) == 1
    latest = winners[0]
    assert call("me", 200, token=latest["accessToken"]) == profile

    call("logout", 204, token=latest["accessToken"], method="POST")
    assert session_id not in active_session_ids(profile["id"])
    refresh(latest["refreshToken"], uuid4(), 401)
    call("me", 401, token=latest["accessToken"])
    assert call("me", 200, token=other_token) == profile

    before = set(active_session_ids(profile["id"]))
    aged = call("login", 200, account)
    aged_id, = set(active_session_ids(profile["id"])) - before
    test_db_sql(
        f"""UPDATE "LoginSessions" SET "StartedAtUtc" = date_trunc('second', now()) - interval '29 days 23 hours 1 second'
            WHERE "Id" = '{aged_id}';"""
    )
    capped = refresh(aged["refreshToken"], uuid4())
    assert 0 < capped["expiresIn"] < 3600
    assert capped["accessExpiresAt"] == capped["sessionExpiresAt"]
    test_db_sql(
        f"""UPDATE "LoginSessions" SET "StartedAtUtc" = now() - interval '30 days'
            WHERE "Id" = '{aged_id}';"""
    )
    refresh(capped["refreshToken"], uuid4(), 401)
    call("me", 401, token=capped["accessToken"])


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
    call("me", 401, token="invalid-token")
    call("logout", 401, method="POST")
    initial = call("login", 200, account)
    token = initial["accessToken"]
    profile = call("me", 200, token=token)
    if profile["email"] != account["email"]:
        raise AssertionError("Authenticated profile does not match the registered account")
    account_id = profile["id"]
    first = active_session_ids(account_id)
    if len(first) != 1:
        raise AssertionError("Expected only the successful login to persist a session")
    next_token = call("login", 200, account)["accessToken"]
    if len(set(active_session_ids(account_id)) - set(first)) != 1:
        raise AssertionError("Each successful login should open a new session")
    test_refresh(account, initial, next_token, profile, first[0])
    call("me", 401, token=token)
    call("logout", 401, token=token, method="POST")
    assert call("me", 200, token=next_token) == profile
    relogin = call("login", 200, account)["accessToken"]
    assert call("me", 200, token=relogin) == profile


def test_rate_limit_isolation():
    account = {"email": f"rate-{uuid4().hex}@example.test", "password": "Valid123456", "code": "042731"}
    seed_code(account["email"])
    call("register", 201, account)
    refresh = {"refreshToken": "invalid", "requestId": str(uuid4())}
    invalid_email = {"email": "invalid"}

    def exhaust(path, payload, normal_status):
        for _ in range(121):
            if call(path, (normal_status, 429), payload) == 429:
                return
        raise AssertionError(f"{path} did not reach its rate limit")

    exhaust("refresh", refresh, 401)
    call("login", 200, account)
    call("registration-codes", 400, invalid_email)

    # Wait for the refresh window to reset before checking the reverse direction.
    deadline = time.monotonic() + 65
    while call("refresh", (401, 429), refresh) == 429:
        if time.monotonic() >= deadline:
            raise AssertionError("Refresh rate limit did not reset")
        time.sleep(2)
    exhaust("registration-codes", invalid_email, 400)
    call("refresh", 401, refresh)


if __name__ == "__main__":
    if sys.argv[1:] == ["--rate-limits"]:
        test_rate_limit_isolation()
    else:
        main()
