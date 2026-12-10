"""Exercise the account API against a disposable local Compose database."""

import json
import os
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
        if response.status != expected:
            raise AssertionError(f"{path}: expected HTTP {expected}, got {response.status}")
        print(f"{path}: HTTP {response.status}")
        return json.load(response) if path in ("login", "me") and expected == 200 else None


def main():
    account = {"email": f"ci-{uuid4().hex}@example.test", "password": uuid4().hex}
    call("register", 201, account)
    call("register", 409, account)
    call("login", 401, {**account, "password": "incorrect-password"})
    call("me", 401)
    token = call("login", 200, account)["accessToken"]
    if call("me", 200, token=token)["email"] != account["email"]:
        raise AssertionError("Authenticated profile does not match the registered account")


if __name__ == "__main__":
    main()
