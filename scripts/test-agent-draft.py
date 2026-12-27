"""Exercise Agent draft generation against disposable PostgreSQL and a fake model.

No external model API is called. Docker Desktop must be running.
"""

import json
import os
import subprocess
import sys
import tempfile
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from runpy import run_path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import uuid4


ROOT = Path(__file__).resolve().parents[1]
PROJECT = f"habitraid-agent-test-{uuid4().hex[:8]}"
ENV = {**os.environ, "POSTGRES_PASSWORD": "agent-test-only", "RESEND_API_KEY": "agent-test-only"}
seed_code = run_path(str(Path(__file__).with_name("test-account.py")))["seed_code"]
RATIONALE = "晚间时间较集中，每次读一小段，每周安排三晚，给临时加班留出调整空间。"


def gateway(model):
    return f"http://host.docker.internal:{model.server_port}/v1"


def configure(base, token, model):
    settings = {"baseUrl": gateway(model), "apiKey": "fake-test-key", "model": "fake-model"}
    saved = call(base, "agent-settings", 200, settings, token, "PUT")
    assert settings["apiKey"] not in json.dumps(saved)


class FakeModel(BaseHTTPRequestHandler):
    def reply(self, output):
        body = json.dumps({"status": "completed", "output": [{"type": "message",
            "content": [{"type": "output_text", "text": json.dumps(output)}]}],
        }).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        if self.path != "/v1/responses":
            self.send_error(404)
            return
        assert self.headers.get("Authorization") == "Bearer fake-test-key"
        payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        assert payload["model"] == "fake-model"
        assert "tools" not in payload and payload["text"]["format"]["strict"] is True
        instructions = payload["instructions"]
        model_input = json.loads(payload["input"])
        schema = payload["text"]["format"]["name"]
        if schema == "habitraid_weekly_advice":
            assert model_input == {"habits": [{"code": "h1", "target": 3, "completed": 0, "unit": "天"}]}
            items = payload["text"]["format"]["schema"]["properties"]["advice"]["items"]
            assert "suggestedTarget" in items["required"]
            weekly = self.server.weekly
            with weekly["lock"]:
                weekly["calls"] += 1
                call = weekly["calls"]
            if call == 1:
                assert weekly["release_first"].wait(30)
            if call == 3:
                assert weekly["release_interrupted"].wait(40)
            try:
                self.reply({"advice": [{"code": "unknown" if call == 1 else "h1",
                                         "text": "安排固定提醒。", "suggestedTarget": 2}]})
            except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
                if call != 3:
                    raise
            return
        if schema == "habitraid_search_topic":
            assert instructions.startswith("【检索主题】")
            assert set(model_input) == {"goal"}
            # Empty topics exercise offline fallback and keep CI away from external search.
            self.reply({"topic": ""})
            return
        assert "【不可信公开资料】" not in instructions
        for section in ("角色", "依据与安全", "方案设计", "推荐理由", "输出格式"):
            assert f"【{section}】" in instructions
        assert set(model_input) == {"goal", "preferences", "preferredMethod", "unit"}
        assert model_input["unit"] is None
        assert "history" not in payload["input"].lower()
        if model_input["preferences"] == "timeout":
            time.sleep(58)
        elif model_input["preferences"] == "slow":
            time.sleep(10)
        candidate = {
            "method": "count", "weeklyTargetDays": 8 if model_input["preferences"] == "invalid" else 3,
            "targetCount": 20, "targetDurationSeconds": None, "unit": "页",
            "completionCriteria": "完成 20 次阅读练习", "evidenceRequirements": "无需证据",
            "reminderRecommendation": "晚上提醒", "riskNotice": "可按情况调整",
            "rationale": RATIONALE,
        }
        if model_input["preferredMethod"] == "review":
            assert "weeklyTargetCount" in payload["text"]["format"]["schema"]["required"]
            candidate.update(method="review", weeklyTargetCount=3, weeklyTargetDays=None,
                             targetCount=None, unit=None, completionCriteria="完成一张速写",
                             evidenceRequirements="拍摄作品并交给队友审核",
                             rationale="每周三次，隔天画一幅，预留审核时间。")
        try:
            self.reply(candidate)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            if model_input["preferences"] != "timeout":
                raise

    def log_message(self, format, *args):
        pass


def compose(override, *args, check=True, input_text=None):
    result = subprocess.run(["docker", "compose", "--project-name", PROJECT,
        "-f", "compose.yaml", "-f", str(override), *args], cwd=ROOT, env=ENV,
        input=input_text, text=True, capture_output=True)
    if check and result.returncode:
        raise RuntimeError(result.stderr or result.stdout)
    return result


def sql(override, statement):
    return compose(override, "exec", "-T", "db", "psql", "-U", "habitraid",
        "-d", "habitraid", "-X", "-q", "-A", "-t", "-v", "ON_ERROR_STOP=1",
        "-f", "-", input_text=statement).stdout.strip()


def call(base, path, expected, payload=None, token=None, method=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    request = Request(f"{base}/api/v1/{path}",
        data=json.dumps(payload).encode() if payload is not None else None, headers=headers, method=method)
    try:
        response = urlopen(request, timeout=65 if path.endswith(("/agent-drafts", "/preview")) else 15)
    except HTTPError as error:
        response = error
    with response:
        body = response.read()
        assert response.status == expected, (path, expected, response.status, body[:250])
        if token and path.startswith("weekly-reports/"):
            assert response.headers.get("Cache-Control") == "private, no-store"
        return json.loads(body) if body else None


def wait_for_api(base):
    for _ in range(90):
        try:
            with urlopen(f"{base}/health/ready", timeout=2) as response:
                if response.status == 200:
                    break
        except (HTTPError, URLError, OSError):
            time.sleep(2)
    else:
        raise RuntimeError("API did not become ready")


def run(override, model):
    compose(override, "up", "-d", "--build", "db", "api")
    def api_base():
        port = compose(override, "port", "api", "8080").stdout.strip().rsplit(":", 1)[1]
        return f"http://127.0.0.1:{port}"

    base = api_base()
    wait_for_api(base)
    query = lambda statement: sql(override, statement)
    if "--preview-only" in sys.argv:
        verify_preview(base, query, model)
    elif "--weekly-only" not in sys.argv:
        verify(base, query, model)
        verify_preview(base, query, model)

    if "--preview-only" not in sys.argv:
        def restart():
            compose(override, "restart", "api")
            # Docker may reassign the ephemeral host port when the API restarts.
            return api_base()

        verify_weekly(base, query, model, restart)


def verify_weekly(base, query, model, restart):
    model.weekly = dict(calls=0, lock=threading.Lock(), release_first=threading.Event(),
                        release_interrupted=threading.Event())

    def register():
        credentials = {"email": f"weekly-{uuid4().hex}@example.test", "password": "ValidPass123", "code": "042731"}
        seed_code(credentials["email"], credentials["code"], write_sql=query, key=ENV["RESEND_API_KEY"])
        aid = call(base, "auth/register", 201, credentials)["id"]
        return aid, call(base, "auth/login", 200, credentials)["accessToken"]

    account, owner = register()
    _, other = register()
    current = date.fromisoformat(query("SELECT date_trunc('week', now() AT TIME ZONE 'Asia/Shanghai')::date"))
    ended = current - timedelta(days=7)
    previous = ended - timedelta(days=7)
    report = f"weekly-reports/{ended}"
    recovered = f"weekly-reports/{previous}"
    call(base, report, 401)
    call(base, report, 404, token=other)
    assert call(base, report, 200, token=other, method="POST")["status"] == "Empty"
    assert call(base, report, 200, token=other)["statistics"]["habits"] == [] and model.weekly["calls"] == 0
    call(base, report, 404, token=owner)
    live = f"weekly-reports/{current}"
    for invalid in (str(current), str(current + timedelta(days=7)), str(ended + timedelta(days=1)), "bad-date"):
        assert call(base, f"weekly-reports/{invalid}", 400, token=owner, method="POST") == {
            "errorCode": "invalid_report_week"}

    name = "Private weekly habit"
    habit = call(base, "habits", 201, {"name": name, "requestId": str(uuid4())}, owner)["id"]
    call(base, f"habits/{habit}/check-in-plan", 200,
         {"requestId": str(uuid4()), "expectedVersion": 1, "method": "count", "targetCount": 1,
          "weeklyTargetDays": 3}, owner, "PUT")
    query(f"""UPDATE "Habits" SET "CreatedAtUtc" = '{previous}T00:00:00Z' WHERE "Id" = '{habit}';
              UPDATE "CheckInPlans" SET "CreatedAtUtc" = '{previous}T00:00:00Z' WHERE "HabitId" = '{habit}';""")

    missing = call(base, report, 400, token=owner, method="POST")
    assert missing["errorCode"] == "agent_settings_required" and model.weekly["calls"] == 0
    unread = call(base, report, 404, token=owner)
    assert unread["errorCode"] == "weekly_report_not_found" and unread["statistics"] == missing["statistics"]
    configure(base, owner, model)

    def wait_until(predicate):
        deadline = time.monotonic() + 40
        while time.monotonic() < deadline:
            if result := predicate():
                return result
            time.sleep(.25)
        raise AssertionError("Timed out waiting for weekly report")

    def wait_status(path, status):
        def poll():
            value = call(base, path, 200, token=owner)
            return value if value["status"] == status else None
        return wait_until(poll)

    try:
        with ThreadPoolExecutor(max_workers=2) as pool:
            posts = list(pool.map(lambda _: call(base, report, 202, token=owner, method="POST"), range(2)))
        assert posts[0] == posts[1] and posts[0]["status"] == "Generating"
        assert posts[0]["statistics"]["habits"] == [
            dict(habitId=habit, name=name, target=3, unit="天", completed=0)]
        wait_until(lambda: model.weekly["calls"] == 1)
        assert call(base, report, 200, token=owner) == posts[0]
        assert call(base, report, 200, token=other)["status"] == "Empty"
        model.weekly["release_first"].set()
        failed = wait_status(report, "Failed")
        assert failed["canRetry"] and failed["statistics"] == posts[0]["statistics"] and failed["advice"] == []
        call(base, report, 202, token=owner, method="POST")
        complete = wait_status(report, "Completed")
        assert complete["advice"] == [dict(habitId=habit, text="安排固定提醒。", suggestedTarget=2)] and not complete["canRetry"]
        assert call(base, report, 200, token=owner, method="POST") == complete and model.weekly["calls"] == 2

        call(base, recovered, 202, token=owner, method="POST")
        wait_until(lambda: model.weekly["calls"] == 3)
        base = restart()
        model.weekly["release_interrupted"].set()
        wait_for_api(base)
        query(f"""UPDATE "WeeklyReports" SET "UpdatedAt" = now() - interval '2 minutes'
                  WHERE "AccountId" = '{account}' AND "WeekStart" = '{previous}' AND "Status" = 'Generating';""")
        assert wait_status(recovered, "Completed")["advice"] == complete["advice"] and model.weekly["calls"] == 4
        call(base, recovered, 404, token=other)
        assert call(base, live, 400, token=owner, method="POST")["errorCode"] == "invalid_report_week"
        latest = call(base, live, 200, token=owner)
        assert latest["status"] == "Live" and not latest["advice"] and model.weekly["calls"] == 4
        print("PASS weekly report authorization, empty and completed reuse, concurrent POST, retry and restart recovery")
    finally:
        model.weekly["release_first"].set()
        model.weekly["release_interrupted"].set()


def verify_preview(base, query, model):
    account = {"email": f"preview-{uuid4().hex}@example.test", "password": "ValidPass123", "code": "042731"}
    seed_code(account["email"], account["code"], write_sql=query, key=ENV["RESEND_API_KEY"])
    call(base, "auth/register", 201, account)
    token = call(base, "auth/login", 200, account)["accessToken"]
    payload = {"requestId": str(uuid4()), "goal": "Read every day"}
    snapshot = lambda: query('''SELECT json_build_array((SELECT count(*) FROM "Habits"),
        (SELECT count(*) FROM "CheckInPlans"),(SELECT count(*) FROM "AgentTasks"),
        (SELECT count(*) FROM "AgentDrafts"));''')
    before = snapshot()
    call(base, "agent-drafts/preview", 401, payload)
    missing = call(base, "agent-drafts/preview", 400, payload, token)
    assert missing["errorCode"] == "agent_settings_required"
    configure(base, token, model)
    preview = call(base, "agent-drafts/preview", 200, {**payload, "preferences": "slow"}, token)
    assert preview["recommendation"]["method"] == "count"
    assert preview["recommendation"]["targetCount"] == 20
    assert preview["recommendation"]["unit"] == "次"
    assert preview["recommendation"]["rationale"] == RATIONALE
    assert snapshot() == before, "Preview persisted an unconfirmed habit/plan/task/draft"
    invalid = call(base, "agent-drafts/preview", 503, {**payload, "preferences": "invalid"}, token)
    assert invalid["errorCode"] == "invalid_weekly_target"
    call(base, "agent-drafts/preview", 400, {**payload, "goal": " "}, token)
    assert snapshot() == before, "Failed or abandoned previews persisted data"
    photo = {"requestId": str(uuid4()), "goal": "速写练习", "preferredMethod": "review"}
    proposed = call(base, "agent-drafts/preview", 200, photo, token)["recommendation"]
    assert proposed["method"] == "review" and proposed["weeklyTargetCount"] == 3
    assert proposed["weeklyTargetDays"] is None and "审核" in proposed["rationale"]
    assert snapshot() == before
    sketch = call(base, "habits", 201, {"name": photo["goal"], "requestId": str(uuid4())}, token)
    route = f"habits/{sketch['id']}/check-in-plan"
    config = dict(requestId=str(uuid4()), expectedVersion=1, method=proposed["method"],
                  weeklyTargetCount=proposed["weeklyTargetCount"])
    call(base, route, 200, config, token, "PUT")
    assert call(base, route, 200, token=token)["weeklyTargetCount"] == 3
    print("Photo review preview and weekly plan save passed.", flush=True)
    # Persist the final edited fields only after the user saves the preview.
    habit = call(base, "habits", 201, {"name": payload["goal"], "requestId": str(uuid4())}, token)
    plan = f"habits/{habit['id']}/check-in-plan"
    candidate = preview["recommendation"]
    edited = {"requestId": str(uuid4()), "expectedVersion": 1, "method": candidate["method"],
              "weeklyTargetDays": 5, "targetCount": 12, "unit": candidate["unit"]}
    saved = call(base, plan, 200, edited, token, "PUT")
    assert (saved["weeklyTargetDays"], saved["targetCount"], saved["unit"]) == (5, 12, "次")
    assert call(base, plan, 200, token=token) == saved
    entry = {"requestId": str(uuid4()), "planVersion": saved["version"], "count": 12}
    receipt = call(base, f"habits/{habit['id']}/check-ins", 201, entry, token)
    assert receipt["unit"] == "次" and receipt["pointsAwarded"] == 1
    print("Preview HTTP auth, validation, success, failure and zero persistence passed.", flush=True)


def verify(base, query, model):
    def register():
        account = {"email": f"agent-{uuid4().hex}@example.test",
            "password": "ValidPass123", "code": "042731"}
        seed_code(account["email"], account["code"],
            write_sql=query, key=ENV["RESEND_API_KEY"])
        call(base, "auth/register", 201, account)
        return call(base, "auth/login", 200, account)["accessToken"]

    owner, other = register(), register()
    configure(base, owner, model)
    habit = call(base, "habits", 201,
        {"name": "每天读书", "requestId": str(uuid4())}, owner)["id"]
    versions = f"""SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = '{habit}';"""
    assert query(versions) == "1"
    request_id = str(uuid4())
    draft = call(base, f"habits/{habit}/agent-drafts", 201,
        {"requestId": request_id, "preferences": "晚上", "unit": "页"}, owner)
    assert draft["status"] == "PendingConfirmation" and draft["habitVersion"] == 1
    assert draft["recommendation"]["unit"] == "次"
    assert draft["recommendation"]["rationale"] == RATIONALE
    assert call(base, f"habits/{habit}/agent-drafts", 200,
        {"requestId": request_id, "preferences": "晚上", "unit": "页"}, owner)["id"] == draft["id"]
    pending = call(base, f"habits/{habit}/agent-drafts/pending", 200, token=owner)
    assert pending["id"] == draft["id"] and pending["recommendation"] == draft["recommendation"]
    call(base, f"agent-drafts/{draft['id']}", 404, token=other)
    assert query(versions) == "1"

    invalid = call(base, f"habits/{habit}/agent-drafts", 503,
        {"requestId": str(uuid4()), "preferences": "invalid"}, owner)
    assert invalid["errorCode"] == "invalid_weekly_target"
    assert invalid["fallback"] == "manual_or_template"
    assert query(versions) == "1"

    started = time.monotonic()
    timeout = call(base, f"habits/{habit}/agent-drafts", 503,
        {"requestId": str(uuid4()), "preferences": "timeout"}, owner)
    assert time.monotonic() - started >= 54, "Model request timed out before its 55-second budget"
    assert timeout["errorCode"] == "model_timeout" and timeout["fallback"] == "manual_or_template"

    assert query(versions) == "1"
    print("Agent draft, invalid output, timeout, replay, account isolation and formal-plan isolation passed.")

    decision = {"requestId": str(uuid4()), "expectedPlanVersion": 1}
    path = f"agent-drafts/{draft['id']}"
    call(base, path + "/confirm", 401, decision)
    for action in ("confirm", "reject"):
        call(base, f"{path}/{action}", 404, decision, other)
    call(base, path + "/confirm", 409, {**decision, "expectedPlanVersion": 2}, owner)
    # Copy the real candidate to exercise additional states without bypassing the generation rate limit.
    def clone(version, age="0 hours"):
        clone_id = str(uuid4())
        query(f"""INSERT INTO "AgentDrafts" ("Id","AccountId","HabitId","RequestId","Version","Status",
                   "HabitVersion","RuleVersion","RecommendationJson","CreatedAtUtc")
            SELECT '{clone_id}',"AccountId","HabitId",'{uuid4()}',{version},"Status","HabitVersion",
                   "RuleVersion","RecommendationJson",now()-interval '{age}'
            FROM "AgentDrafts" WHERE "Id"='{draft['id']}';""")
        return f"agent-drafts/{clone_id}"

    expired = clone(2, "25 hours")
    assert call(base, expired, 200, token=owner)["status"] == "Expired"
    assert call(base, expired + "/confirm", 409, decision, owner)["errorCode"] == "draft_expired"
    rejected = clone(3)
    decline = {**decision, "requestId": str(uuid4())}
    for _ in range(2):
        assert call(base, rejected + "/reject", 200, decline, owner)["status"] == "Rejected"
    call(base, rejected + "/confirm", 409, decision, owner)
    stale = clone(4)
    assert query(versions) == "1"
    with ThreadPoolExecutor(max_workers=8) as pool:
        replies = list(pool.map(lambda _: call(base, path + "/confirm", 200, decision, owner), range(100)))
    assert all(r == {"draftId": draft["id"], "status": "Confirmed", "planVersion": 2} for r in replies)
    assert query(versions) == "2"
    plan = f"habits/{habit}/check-in-plan"
    active = call(base, plan, 200, token=owner)
    assert (active["version"], active["targetCount"], active["unit"]) == (2, 20, "次")
    submits = f"habits/{habit}/check-ins"
    entry = {"requestId": str(uuid4()), "planVersion": 2, "count": 20}
    call(base, submits, 400, {**entry, "unit": "本"}, owner)
    receipt = call(base, submits, 201, entry, owner)
    assert receipt["unit"] == "次" and receipt["pointsAwarded"] == 1
    assert call(base, submits, 200, {**entry, "unit": "次"}, owner) == receipt
    call(base, submits, 409, {**entry, "unit": "本"}, owner)
    call(base, stale + "/confirm", 409, decision, owner)
    call(base, path + "/reject", 409, decline, owner)
    call(base, f"habits/{habit}/agent-drafts/pending", 404, token=owner)
    next_draft = call(base, f"habits/{habit}/agent-drafts", 201, {"requestId": str(uuid4())}, owner)
    edited = {"requestId": str(uuid4()), "expectedVersion": next_draft["habitVersion"],
              "method": "timed", "weeklyTargetDays": 2, "targetDurationSeconds": 90}
    call(base, plan, 400, {**edited, "targetDurationSeconds": 86401}, owner, "PUT")
    assert call(base, f"habits/{habit}/agent-drafts/pending", 200, token=owner)["id"] == next_draft["id"]
    final = call(base, plan, 200, edited, owner, "PUT")
    assert final["targetDurationSeconds"] == 90 and final["unit"] is None
    assert call(base, plan, 200, token=owner) == final
    assert call(base, f"agent-drafts/{next_draft['id']}", 200, token=owner)["status"] == "Superseded"
    call(base, f"agent-drafts/{next_draft['id']}/confirm", 409,
         {"requestId": str(uuid4()), "expectedPlanVersion": 2}, owner)
    assert call(base, path + "/confirm", 200, decision, owner) == replies[0]
    assert call(base, path, 200, token=owner)["status"] == "Confirmed"
    assert call(base, rejected, 200, token=owner)["status"] == "Rejected"
    assert query(versions) == "3"
    count = {"requestId": str(uuid4()), "expectedVersion": 3, "method": "count",
             "weeklyTargetDays": 5, "targetCount": 8}
    saved = call(base, plan, 200, count, owner, "PUT")
    assert (saved["version"], saved["unit"], saved["targetCount"]) == (4, "次", 8)
    assert call(base, plan, 200, {**count, "unit": "次"}, owner, "PUT") == saved
    assert call(base, plan, 200, {**count, "unit": "页"}, owner, "PUT") == saved
    assert query(versions) == "4"
    assert call(base, submits, 200, entry, owner) == receipt
    assert query(f"""SELECT "TargetUnit" FROM "CheckInPlans" WHERE "HabitId"='{habit}' AND "Version"=2;""") == "次"
    print("Draft expiry, rejection, ownership, manual edits and 100 concurrent retries passed.")

    # Before #106 a manual save did not change the status of an existing draft.
    legacy = call(base, "habits", 201, {"name": "旧版习惯", "requestId": str(uuid4())}, other)["id"]
    generate = f"habits/{legacy}/agent-drafts"
    payload = {"requestId": str(uuid4())}
    missing = call(base, generate, 400, {"requestId": str(uuid4())}, other)
    assert missing["errorCode"] == "agent_settings_required", "Owner credentials leaked to a second account"
    configure(base, other, model)
    old = call(base, generate, 201, payload, other)
    old_path = f"agent-drafts/{old['id']}"
    legacy_request = str(uuid4())
    query(f"""INSERT INTO "CheckInPlans" ("Id","HabitId","Version","Method","WeeklyTargetDays",
        "TargetCount","TargetUnit","CreatedAtUtc","RequestId")
        VALUES ('{uuid4()}','{legacy}',2,'Count',3,12,'页',now(),'{legacy_request}');""")
    call(base, generate + "/pending", 404, token=other)
    superseded = call(base, old_path, 200, token=other)
    assert superseded["status"] == "Superseded"
    assert call(base, generate, 200, payload, other) == superseded
    for action in ("confirm", "reject"):
        result = call(base, f"{old_path}/{action}", 409,
                      {"requestId": str(uuid4()), "expectedPlanVersion": 1}, other)
        assert result["errorCode"] == "plan_version_conflict"
    assert call(base, old_path, 200, token=other)["status"] == "Superseded"
    assert query(f"""SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = '{legacy}';""") == "2"
    legacy_submits = f"habits/{legacy}/check-ins"
    legacy_entry = {"requestId": str(uuid4()), "planVersion": 2, "count": 12}
    legacy_result = call(base, legacy_submits, 201, legacy_entry, other)
    assert legacy_result["unit"] == "页"
    updated = call(base, f"habits/{legacy}/check-in-plan", 200,
                   {**count, "expectedVersion": 2, "requestId": str(uuid4()), "unit": "页"}, other, "PUT")
    assert updated["unit"] == "次"
    replay = call(base, f"habits/{legacy}/check-in-plan", 200,
                  {"requestId": legacy_request, "expectedVersion": 1, "method": "count",
                   "weeklyTargetDays": 3, "targetCount": 12, "unit": "页"}, other, "PUT")
    assert replay["version"] == 2 and replay["unit"] == "页"
    assert call(base, legacy_submits, 200, {**legacy_entry, "unit": "页"}, other) == legacy_result
    assert call(base, legacy_submits, 200, legacy_entry, other) == legacy_result
    assert call(base, f"check-ins/{legacy_result['id']}", 200, token=other)["plan"]["unit"] == "页"
    print("Pre-upgrade draft reads, generation replay and both decisions agree on supersession.")


def main():
    model = ThreadingHTTPServer(("0.0.0.0", 0), FakeModel)
    threading.Thread(target=model.serve_forever, daemon=True).start()
    override = Path(tempfile.gettempdir()) / f"{PROJECT}.yaml"
    host_mapping = ("    extra_hosts:\n      - host.docker.internal:host-gateway\n"
                    if sys.platform.startswith("linux") else "")
    override.write_text(f"""
services:
  api:
{host_mapping}    ports:
      - target: 8080
        host_ip: 127.0.0.1
    environment:
      ASPNETCORE_ENVIRONMENT: Testing
      Testing__DisableWeeklyReportSchedule: "true"
      Testing__AgentGateway: {gateway(model)}
      Testing__AgentProtocol: responses
""", encoding="utf-8")
    try:
        run(override, model)
    finally:
        if sys.exc_info()[0] is not None:
            logs = compose(override, "logs", "--tail=80", check=False)
            print(logs.stdout or logs.stderr, file=sys.stderr)
        compose(override, "down", "-v", "--remove-orphans", check=False)
        override.unlink(missing_ok=True)
        model.shutdown()


if __name__ == "__main__":
    main()
