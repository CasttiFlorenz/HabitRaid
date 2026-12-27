"""Run real authenticated challenge and review requests in the disposable raid test project."""
import base64
import importlib.util
import sys
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4
import json
import time

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("raid", Path(__file__).with_name("test-raid-preparation.py"))
raid = importlib.util.module_from_spec(spec)
spec.loader.exec_module(raid)
inv, db, request = raid.inv, raid.db, raid.request


def upload(token):
    png = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
    body = (b'--test\r\nContent-Disposition: form-data; name="file"; filename="one.png"\r\n'
            b'Content-Type: image/png\r\n\r\n' + png + b'\r\n--test--\r\n')
    req = Request(db.BASE_URL + "/api/v1/evidence-images", body,
                  {"Authorization": "Bearer " + token, "Content-Type": "multipart/form-data; boundary=test"})
    with build_opener(ProxyHandler({})).open(req, timeout=15) as res:
        return json.load(res)["imageId"]


def read_image(image_id, token=None, expected=200):
    headers = {"Authorization": "Bearer " + token} if token else {}
    req = Request(db.BASE_URL + "/api/v1/evidence-images/" + image_id, headers=headers)
    try:
        response = build_opener(ProxyHandler({})).open(req, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        assert response.status == expected
        if expected != 200:
            assert not response.read()
            return None
        assert response.headers.get("Cache-Control") == "private, no-store"
        assert response.headers.get_content_type() == "image/png"
        data = response.read()
        assert data.startswith(b"\x89PNG\r\n\x1a\n")
        return data


def exercise():
    author, owner = inv.account()
    bid, b = inv.account()
    cid, c = inv.account()
    outsider, other = inv.account()
    team = inv.team(owner)
    for token in (b, c):
        request("squad-invitations/join", token, 201, dict(code=inv.create(team, owner)["code"], requestId=str(uuid4())))
    squad = f"squads/{team}"
    option, = request(squad + "/raid-options", owner)
    normal, hard = option["challenges"]
    assert normal["nightDamage"] == 3 and hard["nightDamage"] == 8 and hard["experiencePercent"] == 200
    config = squad + "/raid-preparation"
    body = dict(templateId=option["templateId"], templateVersion=option["templateVersion"],
                participantMembershipIds=[x["membershipId"] for x in request(squad + "/members", owner)["items"]],
                objective="timed-contribution", durationMinutes=1440, difficulty="hard")
    request(config, owner, 400, body | dict(experiencePercent=900), "PUT")
    request(config, owner, 400, body | dict(difficulty="fake"), "PUT")
    row = request(config, owner, 200, body, "PUT")
    assert row["challenge"] == request(config, b)["challenge"] == hard
    key = dict(preparationId=row["preparationId"], version=row["version"])
    for token in (owner, b, c):
        request(config + "/participation", token, 200, key | dict(participating=True), "PUT")
    request(config + "/start", b, 403, key)
    run = request(config + "/start", owner, 200, key)["runId"]
    request(config, owner, 409, body | dict(difficulty="normal"), "PUT")
    assert db.sql(f"""SELECT "Rules"->>'NightDamage',"Rules"->>'ExperiencePercent' FROM "RaidRuns"
                      WHERE "Id"='{run}'""").strip() == "8|200"
    path = squad + "/raid-runs/" + run
    live = request(path, owner)
    assert live["challenge"]["nightDamage"] == 8 and live["challenge"]["experiencePercent"] == 200
    assert live["challenge"]["expectedAttack"] == live["effects"]["attack"]
    assert 0 < live["challenge"]["remainingSeconds"] <= 86400
    db.sql(f"""UPDATE "RaidRuns" SET "StartedAt"=now()-interval '24 hours 1 second',
               "EndsAt"=now()-interval '1 second' WHERE "Id"='{run}'""")
    for _ in range(60):
        lobby = request(squad + "/raid-lobby", owner)
        if lobby["phase"] == "none":
            break
        time.sleep(0.5)
    assert lobby["phase"] == "none" and lobby["canCreate"]
    history = request(path, owner)
    assert history["phase"] == "completed" and history["challenge"]["remainingSeconds"] == 0
    report = request(f"raid-runs/{run}/report", owner)
    assert report["reason"] == "Timeout" and report["experiencePercent"] == 200
    assert len(report["ranking"]) == 3 and report["reward"]["experience"]["amount"] == 0
    print("PASS frozen hard challenge, timeout, lobby and history", flush=True)

    hid = request("habits", owner, 201, dict(name="Practice", requestId=str(uuid4())))["id"]
    habit = "habits/" + hid
    plan = habit + "/check-in-plan"
    cfg = dict(requestId=str(uuid4()), expectedVersion=1, method="review", weeklyTargetCount=10)
    request(plan, owner, 200, cfg, "PUT")
    assert request(plan, owner)["weeklyTargetCount"] == 10 and request(plan, owner)["unit"] == "次"
    attempt = dict(requestId=str(uuid4()), planVersion=2)
    request(habit + "/check-ins", owner, 409, attempt | dict(count=1))
    request(habit + "/check-in-timers", owner, 409, attempt)
    future = request(plan, owner, 200, cfg | dict(expectedVersion=2, requestId=str(uuid4()), weeklyTargetCount=11), "PUT")
    assert request(plan, owner)["version"] == 2 and future["version"] == 3
    assert request(plan + "?atUtc=" + future["effectiveAtUtc"].replace("+", "%2B"), owner)["weeklyTargetCount"] == 11
    print("PASS weekly counts, scheduling and bypass guards", flush=True)

    path = habit + "/review-submissions"
    payload = dict(requestId=str(uuid4()), squadId=team, reviewerIds=[bid, cid], imageIds=[upload(owner)],
                   note="e\u0301" * 200)
    image = payload["imageIds"][0]
    original = read_image(image, owner)
    read_image(image, expected=401)
    read_image(image, b, 404)
    for extra, status in [(dict(imageIds=[]), 400), (dict(imageIds=[str(uuid4()) for _ in range(6)]), 400),
                          (dict(note="字"*201), 400), (dict(reviewerIds=[]), 400), (dict(reviewerIds=[author]), 400),
                          (dict(reviewerIds=[outsider]), 403), (dict(status="Approved"), 400),
                          (dict(imageIds=[upload(other)]), 400)]:
        request(path, owner, status, payload | extra)
    assert db.sql('SELECT count(*) FROM "ReviewSubmissions"').strip() == "0"
    first = request(path, owner, 201, payload)
    detail = request('review-submissions/' + first['id'], owner)
    assert detail['habitName'] == 'Practice' and detail['authorName']
    assert read_image(image, b) == read_image(image, c) == original
    read_image(image, other, 404)
    assert request(path, owner, 200, payload) == first and first["status"] == "Pending"
    # Native clients select membership IDs from the protected roster, without obtaining account IDs.
    member_b = next(m['membershipId'] for m in request(squad + '/members', b)['items'] if m['isMe'])
    member_c = next(m['membershipId'] for m in request(squad + '/members', c)['items'] if m['isMe'])
    member_me = next(m['membershipId'] for m in request(squad + '/members', owner)['items'] if m['isMe'])
    native_payload = {key: value for key, value in payload.items() if key != 'reviewerIds'}
    native_payload['reviewerMembershipIds'] = [member_b, member_c]
    assert request(path, owner, 200, native_payload) == first
    for selection, status in [([], 400), ([member_b, member_b], 400), ([member_me], 403), ([str(uuid4())], 403)]:
        request(path, owner, status, native_payload | dict(requestId=str(uuid4()), reviewerMembershipIds=selection))
    request(path, owner, 400, native_payload | dict(reviewerIds=[bid]))
    assert request("action-points/balance", owner)["balance"] == 0
    request("reviews/inbox", expected=401)
    request("review-submissions/" + first["id"], expected=401)
    request("review-submissions/" + first["id"], other, 404)
    request("review-submissions/" + str(uuid4()), b, 404)
    assert request("reviews/inbox", other) == []
    entry, = request("reviews/inbox", b)
    assert entry["id"] == first["id"] and entry["imageIds"] == payload["imageIds"]
    assert entry["canDecide"] and entry["status"] == "Pending"

    def decide(row, token, decision="approve", status=200):
        return request("review-submissions/" + row["id"] + "/decisions", token, status, dict(decision=decision))

    decide(first, other, status=404)
    db.sql("""ALTER TABLE "ActionPointLedgerEntries" ADD CONSTRAINT "TestCredit" CHECK(false) NOT VALID""")
    decide(first, b, status=500)
    db.sql('ALTER TABLE "ActionPointLedgerEntries" DROP CONSTRAINT "TestCredit"')
    assert db.sql('SELECT "Status" FROM "ReviewSubmissions"').strip() == "Pending"
    assert db.sql('SELECT count(*) FROM "DailyCheckIns"').strip() == "0"
    results = raid.race(lambda: decide(first, b), lambda: decide(first, c))
    assert sorted(x["pointsAwarded"] for x in results) == [0, 1]
    winner, other_reviewer = (b, c) if results[0]["pointsAwarded"] else (c, b)
    assert read_image(image, winner) == original
    read_image(image, other_reviewer, 404)
    assert read_image(image, owner) == original
    approved = request("review-submissions/" + first["id"], winner)
    assert approved["status"] == "Approved" and not approved["canDecide"]
    request("review-submissions/" + first["id"], other_reviewer, 404)
    assert request("reviews/inbox", c) == []
    assert decide(first, b)["pointsAwarded"] == 0
    request("check-ins/" + first["id"] + "/withdraw", owner, 404, method="POST")
    second = request(path, owner, 201, payload | dict(requestId=str(uuid4()), imageIds=[upload(owner) for _ in range(5)]))
    assert decide(second, b, "reject")["status"] == "Pending"
    assert request("reviews/inbox", b) == []
    request("review-submissions/" + second["id"], b, 404)
    assert request("reviews/inbox", c)[0]["id"] == second["id"]
    assert decide(second, c)["pointsAwarded"] == 0
    third = request(path, owner, 201, payload | dict(requestId=str(uuid4()), imageIds=[upload(owner)]))
    decide(third, b, "reject")
    assert decide(third, c, "reject")["status"] == "Rejected"
    assert request("check-ins/today", owner)[0]["actualValue"] == 2
    progress = request(habit + "/weekly-progress", owner)
    assert progress["achievedCount"] == 2 and progress["targetCount"] == 10
    assert request("action-points/balance", owner)["balance"] == 1
    assert db.sql('SELECT count(*) FROM "DailyCheckIns"').strip() == "2"
    native_new = request(path, owner, 201, native_payload | dict(requestId=str(uuid4()), imageIds=[upload(owner)]))
    assert native_new['status'] == 'Pending' and native_new['pointsAwarded'] == 0
    assert request('action-points/balance', owner)['balance'] == 1
    assert db.sql('SELECT count(*) FROM "DailyCheckIns"').strip() == '2'
    print("PASS native membership selection, idempotent replay, and no credit before approval")
    print("PASS evidence boundaries, authorization, rollback, concurrent votes, two approvals and one credit")

    archive = request("review-submissions/mine", owner)
    assert {x["id"]: x["status"] for x in archive} == {
        first["id"]: "Approved", second["id"]: "Approved",
        third["id"]: "Rejected", native_new["id"]: "Pending"}
    assert all(not x["canDecide"] for x in archive) and request("review-submissions/mine", c) == []
    current_week = archive[0]["weekStart"]
    assert request(f"review-submissions/mine?weekStart={current_week}", owner) == archive
    request("review-submissions/mine?weekStart=2026-12-22", owner, 400)
    stale_image = upload(owner)
    stale_payload = payload | dict(requestId=str(uuid4()), imageIds=[stale_image])
    stale = request(path, owner, 201, stale_payload)
    before = read_image(stale_image, c)
    earlier = db.sql(f"""UPDATE "ReviewSubmissions" SET "WeekStart"="WeekStart"-7,
                            "EndExclusive"="EndExclusive"-7, "SubmittedAt"="SubmittedAt"-interval '7 days'
                        WHERE "Id"='{stale["id"]}' RETURNING "WeekStart" """).splitlines()[0].strip()
    stale_path = "review-submissions/" + stale["id"]
    request(stale_path, c, 404)
    read_image(stale_image, c, 404)
    assert read_image(stale_image, owner) == before
    # Expiring one submission must leave the current week's native request actionable.
    current, = request("reviews/inbox", c)
    assert current["id"] == native_new["id"] and current["canDecide"]
    detail = request(stale_path, owner)
    assert detail["status"] == "Expired" and not detail["canDecide"]
    replay = request(path, owner, 200, stale_payload)
    assert replay == dict(id=stale["id"], status="Expired", pointsAwarded=0)
    assert request(f"review-submissions/mine?weekStart={earlier}", owner) == [detail]
    assert db.sql(f"""SELECT "Status" FROM "ReviewSubmissions" WHERE "Id"='{stale["id"]}'""").strip() == "Pending"
    print("PASS pending inbox, private archive and expiration on read")

    native_image, = request("review-submissions/" + native_new["id"], c)["imageIds"]
    read_image(native_image, c)
    restricted_image = upload(owner)
    request(path, owner, 201, payload | dict(requestId=str(uuid4()), reviewerIds=[bid], imageIds=[restricted_image]))
    read_image(restricted_image, b)
    read_image(restricted_image, c, 404)
    # Release the active raid's roster before exercising the normal leave endpoint.
    db.sql(f"""UPDATE "RaidRuns" SET "Status" = 'Ended' WHERE "Id" = '{run}'""")
    request(squad + "/leave", c, 204, dict(membershipId=member_c))
    read_image(native_image, c, 404)
    read_image(native_image, owner)
    # C approved the second submission. A previous approval no longer grants content access
    # after leaving, even inside the same calendar week.
    request("review-submissions/" + second["id"], c, 404)
    read_image(next(x for x in archive if x["id"] == second["id"])["imageIds"][0], c, 404)
    former = next(x for x in request("check-ins/records", c) if x["id"] == second["id"])
    assert former["reviewedByMe"] and not former["imageIds"] and not former.get("note")
    assert not former.get("submitterName") and former["habitName"] == "图文审核"
    print("PASS private image bytes and immediate revocation of previously shared links")

    # B belongs to both squads. The second leader is a valid reviewer only after the author joins.
    second_team = inv.team(other)
    second_path = f"squads/{second_team}"
    def membership(route, token):
        return next(x["membershipId"] for x in request(route + "/members", token)["items"] if x["isMe"])
    def reviewer_ref(route, token, member):
        return next(x["reviewerRef"] for x in request(route + "/members", token)["items"]
                    if x["membershipId"] == member)
    leader_id = membership(second_path, other)
    cross_habit = request("habits", owner, 201, dict(name="Teamwork", requestId=str(uuid4())))["id"]
    request(f"habits/{cross_habit}/check-in-plan", owner, 200, cfg | dict(requestId=str(uuid4())), "PUT")
    cross_path = f"habits/{cross_habit}/review-submissions"
    cross = dict(requestId=str(uuid4()), imageIds=[upload(owner)], reviewerMembershipIds=[member_b, leader_id])
    request(cross_path, owner, 403, cross)
    for token in (owner, b):
        request("squad-invitations/join", token, 201,
                dict(code=inv.create(second_team, other)["code"], requestId=str(uuid4())))
    shared_b = membership(second_path, b)
    owner_in_second = membership(second_path, owner)
    identity = reviewer_ref(squad, owner, member_b)
    assert identity and identity == reviewer_ref(second_path, owner, shared_b)
    assert identity != reviewer_ref(second_path, other, shared_b)
    request(cross_path, owner, 403, cross | dict(reviewerMembershipIds=[member_b, shared_b]))
    request(cross_path, owner, 403, cross | dict(squadId=team))
    submitted = request(cross_path, owner, 201, cross)
    assert request(cross_path, owner, 200, cross | dict(reviewerMembershipIds=[leader_id, member_b])) == submitted
    request(cross_path, owner, 409, cross | dict(reviewerMembershipIds=[member_b]))
    for token, expected_team in [(b, team), (other, second_team)]:
        inbox = request("reviews/inbox", token)
        match, = [x for x in inbox if x["id"] == submitted["id"]]
        assert match["squadId"] == expected_team and match["canDecide"]
        read_image(cross["imageIds"][0], token)
    results = raid.race(lambda: decide(submitted, b), lambda: decide(submitted, other))
    assert sorted(r["pointsAwarded"] for r in results) == [0, 1]
    assert db.sql(f"""SELECT count(*) FROM "DailyCheckIns" WHERE "Id"='{submitted["id"]}'""").strip() == "1"
    followup = cross | dict(requestId=str(uuid4()), imageIds=[upload(owner)])
    pending = request(cross_path, owner, 201, followup)
    request(second_path + "/leave", owner, 204, dict(membershipId=owner_in_second))
    read_image(followup["imageIds"][0], other, 404)
    decide(pending, other, status=404)
    # Ending only one original author membership must not affect invitations in the other squad.
    read_image(followup["imageIds"][0], b)
    assert decide(pending, b)["status"] == "Approved"
    print("PASS cross-squad selection, scoped identity, shared vote, one award and per-invitation revocation")


if __name__ == "__main__":
    raid.exercise = exercise
    raid.main()
