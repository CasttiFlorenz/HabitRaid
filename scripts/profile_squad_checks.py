"""Shared HTTP and database fixtures for isolated profile and squad tests."""
import json
import os
from pathlib import Path
from runpy import run_path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4

accounts = run_path(str(Path(__file__).with_name("test-account.py")))
compose_sql = accounts["test_db_sql"]
test_url = os.environ.get("HABITRAID_TEST_URL", "http://127.0.0.1:8080")


def request(base, path, expected, token=None, data=None, method=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = Request(f"{base}/api/v1/{path}", headers=headers, method=method,
                  data=None if data is None else json.dumps(data).encode())
    try:
        response = urlopen(req, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        allowed = (expected,) if isinstance(expected, int) else expected
        assert response.status in allowed, (path, allowed, response.status)
        content = response.read()
        return response.status, json.loads(content) if content else None


def register(base, sql):
    account = {"email": f"demo-{uuid4().hex}@example.test", "password": "SamplePass123", "code": "042731"}
    accounts["seed_code"](account["email"], write_sql=sql)
    _, created = request(base, "auth/register", 201, data=account)
    _, login = request(base, "auth/login", 200, data=account)
    return created, login["accessToken"]


def rejected(sql, statement, state):
    # Catch only the expected SQLSTATE. Successful writes must fail the test.
    sql(f"""DO $test$ BEGIN
        {statement.rstrip(';')};
        RAISE EXCEPTION 'Invalid database write succeeded';
    EXCEPTION WHEN SQLSTATE '{state}' THEN NULL;
    END $test$;""")
