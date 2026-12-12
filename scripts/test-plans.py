import json
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from runpy import run_path
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from uuid import uuid4

habits = run_path(str(Path(__file__).with_name("test-habits.py")))


def plan(path, token, expected, payload=None):
    headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
    data = json.dumps(payload).encode() if payload is not None else None
    method = "PUT" if data is not None else "GET"
    try:
        response = urlopen(Request(path, data, headers, method=method), timeout=10)
    except HTTPError as error:
        response = error
    with response:
        assert response.status in expected, (response.status, expected, response.read())
        return response.status, json.load(response)


def main():
    _, owner = habits["create_account"]()
    _, stranger = habits["create_account"]()
    habit = habits["habits"](201, owner, {"name": "Read daily", "requestId": str(uuid4())})
    path = f'{habits["BASE"]}/api/v1/habits/{habit["id"]}/check-in-plan'
    _, initial = plan(path, owner, (200,))
    assert initial["version"] == 1 and initial["weeklyTargetDays"] is None
    count = {"requestId": str(uuid4()), "expectedVersion": 1, "method": "count",
             "weeklyTargetDays": 3, "targetCount": 10, "unit": " pages "}
    plan(path, stranger, (404,))
    plan(path, stranger, (404,), count)
    plan(path, owner, (400,), {**count, "weeklyTargetDays": 0})
    _, first = plan(path, owner, (200,), count)
    assert (first["version"], first["weeklyTargetDays"], first["unit"]) == (2, 3, "pages")
    assert plan(path, owner, (200,), count)[1] == first
    plan(path, owner, (409,), {**count, "targetCount": 99})

    timed = {"expectedVersion": 2, "method": "timed", "weeklyTargetDays": 4,
             "targetDurationSeconds": 600}
    with ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(lambda _: plan(path, owner, (200, 409),
                                               {**timed, "requestId": str(uuid4())}), range(2)))
    assert sorted(status for status, _ in results) == [200, 409]
    saved = next(body for status, body in results if status == 200)
    assert saved == plan(path, owner, (200,))[1]
    assert (saved["version"], saved["weeklyTargetDays"], saved["targetDurationSeconds"]) == (3, 4, 600)
    time_query = urlencode({"atUtc": first["effectiveAtUtc"]})
    assert plan(f"{path}?{time_query}", owner, (200,))[1] == first
    assert plan(path, owner, (200,), count)[1] == first
    print("Formal plan HTTP integration checks passed.")


if __name__ == "__main__":
    main()
