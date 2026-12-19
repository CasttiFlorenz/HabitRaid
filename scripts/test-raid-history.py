"""Exercise private frozen-roster history and cursor pagination in disposable PostgreSQL."""
import importlib.util
from pathlib import Path
from uuid import UUID, uuid4

spec = importlib.util.spec_from_file_location("settlement", Path(__file__).with_name("test-raid-settlement.py"))
settlement = importlib.util.module_from_spec(spec)
spec.loader.exec_module(settlement)
db, request, queries = settlement.db, settlement.request, settlement.queries
db.PROJECT = "habitraid-history-test-" + uuid4().hex[:8]


def exercise():
    first, owner = queries.account()
    second, member = queries.account()
    _, newcomer = queries.account()
    route = "raid-runs/history"
    request(route, expected=401)
    request(route, "invalid-token", 401)
    assert request(route, owner) == {"items": [], "nextCursor": None}
    squad = request("squads", owner, 201, dict(name="Historical team", description="Fixture",
                    visibility="private", memberLimit=5, requestId=str(uuid4())))["id"]
    invite = request(f"squads/{squad}/invitations", owner, 201, {"requestId": str(uuid4())})
    membership = request("squad-invitations/join", member, 201,
                         {"code": invite["code"], "requestId": str(uuid4())})["membershipId"]
    runs = [settlement.stage(squad, first, second) for _ in range(2)]
    for run in runs:
        settlement.wait_phase(run, "Completed")
    db.sql(f"""
        UPDATE "RaidSettlements" SET "EndedAtUtc"='2026-12-01T08:00:00Z'
        WHERE "RaidRunId" IN ('{runs[0]}','{runs[1]}');
    """)
    page = request(route + "?pageSize=1", owner)
    assert page == request(route + "?pageSize=1", owner)
    cursor = page["nextCursor"]
    assert cursor
    following = request(route + "?pageSize=1&cursor=" + cursor, owner)
    assert following["nextCursor"] is None
    collected = page["items"] + following["items"]
    expected = sorted(runs, key=lambda value: UUID(value).int, reverse=True)
    assert [row["raidRunId"] for row in collected] == expected
    assert all(set(row) == {"raidRunId", "squadId", "squadName", "endedAtUtc", "outcome", "phase"}
               for row in collected)
    assert all(row["squadName"] == "Historical team" and row["squadId"] == squad
               and row["phase"] == "Completed" and row["outcome"] == "Victory" for row in collected)

    request(f"squads/{squad}/leave", member, 204, {"membershipId": membership})
    invitation = request(f"squads/{squad}/invitations", owner, 201, {"requestId": str(uuid4())})
    request("squad-invitations/join", newcomer, 201,
            {"code": invitation["code"], "requestId": str(uuid4())})
    assert len(request(route, member)["items"]) == 2
    assert request(route, newcomer) == {"items": [], "nextCursor": None}
    assert request(route + "?accountId=" + first, newcomer) == {"items": [], "nextCursor": None}

    # A newer completed raid must not cause an older cursor to repeat an entry.
    fresh_id = request("auth/me", newcomer)["id"]
    newest = settlement.stage(squad, first, fresh_id)
    settlement.wait_phase(newest, "Completed")
    assert request(route + "?pageSize=1&cursor=" + cursor, owner) == following
    assert len(request(route, owner)["items"]) == 3
    assert len(request(route, member)["items"]) == 2
    assert [row["raidRunId"] for row in request(route, newcomer)["items"]] == [newest]
    for query in ("pageSize=0", "pageSize=101", "cursor=bad", "cursor=-1.bad", "cursor=9999999999999999999.bad"):
        assert request(route + "?" + query, owner, 400)["errorCode"] == "invalid_pagination"
    last = following["items"][-1]
    from datetime import datetime
    # Reuse the last item's existing cursor representation from its known date and UUID.
    ticks = (datetime(2026, 12, 1, 8) - datetime(1, 1, 1)).days * 864000000000 + 8 * 36000000000
    assert request(f"{route}?cursor={ticks}.{UUID(last['raidRunId']).hex}", owner) == {
        "items": [], "nextCursor": None}
    print("Raid history HTTP: tied timestamps, stable cursor, new raid, frozen roster, privacy and empty pages passed")


if __name__ == "__main__":
    try:
        db.start_api("--build")
        db.wait_for_api()
        exercise()
    finally:
        db.compose("down", "-v", "--remove-orphans")
