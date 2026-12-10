import json
import os
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from runpy import run_path
from urllib.error import HTTPError
from urllib.request import Request, urlopen
from uuid import uuid4


BASE = os.environ.get("HABITRAID_TEST_URL", "http://127.0.0.1:8080")
accounts = run_path(str(Path(__file__).with_name("test-account.py")))


def habits(status, token=None, payload=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = json.dumps(payload).encode() if payload is not None else None
    try:
        response = urlopen(Request(f"{BASE}/api/v1/habits", data, headers), timeout=10)
    except HTTPError as error:
        response = error
    with response:
        assert response.status == status, (status, response.status)
        return json.load(response) if status in (200, 201) else None


def create_account():
    data = {"email": f"habits-{uuid4().hex}@example.test", "password": "Valid1234", "code": "042731"}
    accounts["seed_code"](data["email"], data["code"])
    accounts["call"]("register", 201, data)
    return accounts["call"]("login", 200, data)["accessToken"]


if __name__ == "__main__":
    a, b = create_account(), create_account()
    habits(401)
    assert habits(200, a) == []
    payload = {"name": "  Read daily  ", "requestId": str(uuid4())}
    for invalid in (" ", "a", "a" * 31):
        habits(400, a, {**payload, "name": invalid})
    assert habits(200, a) == []
    with ThreadPoolExecutor(max_workers=2) as pool:
        first, replay = pool.map(lambda _: habits(201, a, payload), range(2))
    assert first == replay and first["name"] == "Read daily"
    habits(409, a, {**payload, "name": "Walk daily"})
    assert habits(200, a) == [first]
    assert habits(200, b) == []
    print("Habit API integration checks passed.")
