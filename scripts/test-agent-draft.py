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


class FakeModel(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.path != "/v1/responses":
            self.send_error(404)
            return
        payload = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        model_input = json.loads(payload["input"])
        assert set(model_input) == {"goal", "preferences", "preferredMethod", "unit"}
        assert "history" not in payload["input"].lower()
        if model_input["preferences"] == "timeout":
            time.sleep(9)
        candidate = {
            "method": "count", "weeklyTargetDays": 8 if model_input["preferences"] == "invalid" else 3,
            "targetCount": 20, "targetDurationSeconds": None, "unit": "页",
            "completionCriteria": "每天读 20 页", "evidenceRequirements": "无需证据",
            "reminderRecommendation": "晚上提醒", "riskNotice": "可按情况调整",
            "rationale": "符合阅读目标",
        }
        body = json.dumps({"status": "completed", "output": [{"type": "message",
            "content": [{"type": "output_text", "text": json.dumps(candidate)}]}],
        }).encode()
        try:
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass  # The timed-out client has already closed its connection.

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


def call(base, path, expected, payload=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    request = Request(f"{base}/api/v1/{path}",
        data=json.dumps(payload).encode() if payload is not None else None, headers=headers)
    try:
        response = urlopen(request, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        body = response.read()
        assert response.status == expected, (path, expected, response.status, body[:250])
        return json.loads(body) if body else None


def run(override):
    compose(override, "up", "-d", "--build", "db", "api")
    port = compose(override, "port", "api", "8080").stdout.strip().rsplit(":", 1)[1]
    base = f"http://127.0.0.1:{port}"
    for _ in range(90):
        try:
            with urlopen(f"{base}/health/ready", timeout=2) as response:
                if response.status == 200:
                    break
        except (HTTPError, URLError, OSError):
            time.sleep(2)
    else:
        raise RuntimeError("API did not become ready")

    def register():
        account = {"email": f"agent-{uuid4().hex}@example.test",
            "password": "ValidPass123", "code": "042731"}
        seed_code(account["email"], account["code"],
            write_sql=lambda statement: sql(override, statement), key=ENV["RESEND_API_KEY"])
        call(base, "auth/register", 201, account)
        return call(base, "auth/login", 200, account)["accessToken"]

    owner, other = register(), register()
    habit = call(base, "habits", 201,
        {"name": "每天读书", "requestId": str(uuid4())}, owner)["id"]
    assert sql(override, f'SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = \'{habit}\';') == "1"
    request_id = str(uuid4())
    draft = call(base, f"habits/{habit}/agent-drafts", 201,
        {"requestId": request_id, "preferences": "晚上"}, owner)
    assert draft["status"] == "PendingConfirmation" and draft["habitVersion"] == 1
    assert call(base, f"habits/{habit}/agent-drafts", 200,
        {"requestId": request_id, "preferences": "晚上"}, owner)["id"] == draft["id"]
    assert call(base, f"habits/{habit}/agent-drafts/pending", 200, token=owner)["id"] == draft["id"]
    call(base, f"agent-drafts/{draft['id']}", 404, token=other)
    assert sql(override, f'SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = \'{habit}\';') == "1"

    invalid = call(base, f"habits/{habit}/agent-drafts", 503,
        {"requestId": str(uuid4()), "preferences": "invalid"}, owner)
    assert invalid["errorCode"] == "invalid_weekly_target"
    assert invalid["fallback"] == "manual_or_template"
    assert sql(override, f'SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = \'{habit}\';') == "1"

    timeout = call(base, f"habits/{habit}/agent-drafts", 503,
        {"requestId": str(uuid4()), "preferences": "timeout"}, owner)
    assert timeout["errorCode"] == "model_timeout" and timeout["fallback"] == "manual_or_template"

    assert sql(override, f'SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = \'{habit}\';') == "1"
    print("Agent draft, invalid output, timeout, replay, account isolation and formal-plan isolation passed.")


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
      Agent__BaseUrl: http://host.docker.internal:{model.server_port}/v1
      Agent__Protocol: responses
      Agent__ApiKey: fake-test-key
      Agent__Model: fake-model
""", encoding="utf-8")
    try:
        run(override)
    finally:
        if sys.exc_info()[0] is not None:
            logs = compose(override, "logs", "--tail=80", check=False)
            print(logs.stdout or logs.stderr, file=sys.stderr)
        compose(override, "down", "-v", "--remove-orphans", check=False)
        override.unlink(missing_ok=True)
        model.shutdown()


if __name__ == "__main__":
    main()
