"""Test password recovery and account deletion with PostgreSQL and a fake Resend endpoint."""

import json
import os
import subprocess
import sys
import tempfile
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from queue import Queue
from runpy import run_path
from urllib.error import HTTPError, URLError
from urllib.parse import parse_qs, urlsplit
from urllib.request import Request, urlopen
from uuid import uuid4


ROOT = Path(__file__).resolve().parents[1]
PROJECT = f"habitraid-recovery-test-{uuid4().hex[:8]}"
ENV = {**os.environ, "POSTGRES_PASSWORD": "recovery-test-only", "RESEND_API_KEY": "recovery-test-only"}
SEED_CODE = run_path(str(Path(__file__).with_name("test-account.py")))["seed_code"]
EMAILS = Queue()


class FakeResend(BaseHTTPRequestHandler):
    def do_POST(self):
        if self.path != "/emails" or self.headers.get("Authorization") != "Bearer recovery-test-only":
            self.send_error(404)
            return
        if self.headers.get("Transfer-Encoding") == "chunked":
            chunks = []
            while size := int(self.rfile.readline(), 16):
                chunks.append(self.rfile.read(size))
                self.rfile.read(2)
            self.rfile.readline()
            body = b"".join(chunks)
        else:
            body = self.rfile.read(int(self.headers["Content-Length"]))
        payload = json.loads(body)
        EMAILS.put(payload)
        self.send_response(200)
        self.end_headers()

    def log_message(self, format, *args):
        pass


def compose(override, *args, check=True, input_text=None):
    result = subprocess.run(
        ["docker", "compose", "--project-name", PROJECT, "-f", "compose.yaml", "-f", str(override), *args],
        cwd=ROOT, env=ENV, input=input_text, text=True, capture_output=True,
    )
    if check and result.returncode:
        raise RuntimeError(result.stderr or result.stdout)
    return result


def eventually(check, message, attempts=40):
    for _ in range(attempts):
        if check():
            return
        time.sleep(1)
    raise AssertionError(message)


def run(override):
    compose(override, "up", "-d", "--build", "db", "api")
    port = compose(override, "port", "api", "8080").stdout.strip().rsplit(":", 1)[-1]
    base = f"http://127.0.0.1:{port}"

    def ready():
        try:
            with urlopen(f"{base}/health/ready", timeout=2) as response:
                return response.status == 200
        except (URLError, OSError):
            return False

    eventually(ready, "API did not become ready", attempts=120)

    def sql(statement):
        return compose(override, "exec", "-T", "db", "psql", "-U", "habitraid", "-d", "habitraid",
            "-X", "-q", "-A", "-t", "-v", "ON_ERROR_STOP=1", "-f", "-",
            input_text=statement).stdout.strip()

    def call(path, expected, payload=None, token=None, *, method=None):
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        request = Request(f"{base}/api/v1/{path}",
            data=json.dumps(payload).encode() if payload is not None else None, headers=headers, method=method)
        try:
            response = urlopen(request, timeout=10)
        except HTTPError as error:
            response = error
        with response:
            code = response.status
            assert code in (expected if isinstance(expected, tuple) else (expected,)), (path, code, expected)
            body = response.read()
            return code, json.loads(body) if body else None

    def register():
        credentials = {"email": f"recovery-{uuid4().hex}@example.test", "password": "OriginalPass123"}
        SEED_CODE(credentials["email"], write_sql=sql, key=ENV["RESEND_API_KEY"])
        _, profile = call("auth/register", 201, {**credentials, "code": "042731"})
        return credentials, profile["id"]

    def login(credentials):
        return call("auth/login", 200, credentials)[1]

    def reset_token(email):
        call("auth/password-reset-requests", 202, {"email": email})
        mail = EMAILS.get(timeout=12)
        assert mail["to"] == [email]
        link = urlsplit(mail["text"].splitlines()[-1])
        assert (link.scheme, link.netloc, link.path, link.query) == (
            "https", "habitraid.example.test", "/reset-password", "")
        token, = parse_qs(link.fragment)["token"]
        assert len(token) == 64
        return token

    credentials, account_id = register()
    other_credentials, other_id = register()
    original = login(credentials)
    second = login(credentials)
    other = login(other_credentials)["accessToken"]
    call("auth/password-reset-requests", 202, {"email": "unknown@example.test"})
    call("auth/password-reset-requests", 202, {"email": "invalid"})
    old_token = reset_token(credentials["email"])
    assert sql(f"""SELECT "TokenDigest" <> '{old_token}' FROM "PasswordResets"
        WHERE "AccountId" = '{account_id}';""") == "t"
    sql(f"""UPDATE "PasswordResets" SET "IssuedAtUtc" = now() - INTERVAL '11 minutes'
        WHERE "AccountId" = '{account_id}';""")
    reset = {"token": old_token, "newPassword": "ChangedPass456"}
    call("auth/password-resets", 400, reset)
    reset["token"] = reset_token(credentials["email"])
    call("auth/password-resets", 400, {**reset, "newPassword": "bad"})
    with ThreadPoolExecutor(max_workers=2) as pool:
        statuses = list(pool.map(lambda _: call("auth/password-resets", (204, 400), reset)[0], range(2)))
    assert sorted(statuses) == [204, 400]
    call("auth/password-resets", 400, reset)
    for device in (original, second):
        call("auth/me", 401, token=device["accessToken"])
        call("auth/refresh", 401, {"refreshToken": device["refreshToken"], "requestId": str(uuid4())})
    call("auth/login", 401, credentials)
    credentials["password"] = reset["newPassword"]
    token = login(credentials)["accessToken"]
    assert call("auth/me", 200, token=other)[1]["id"] == other_id

    deletion = "auth/account-deletion"
    call(deletion, 401)
    call(deletion, 401, {"password": "WrongPassword111"}, token)
    call(deletion, 401, {"password": credentials["password"]})
    assert call(deletion, 200, token=token)[1]["status"] == "none"
    confirmation = {"password": credentials["password"]}
    pending = call(deletion, 200, confirmation, token)[1]
    assert pending["status"] == "pending" and pending["canCancel"]
    deadline = datetime.fromisoformat(pending["deadlineUtc"].replace("Z", "+00:00"))
    assert timedelta(days=29) < deadline - datetime.now(deadline.tzinfo) <= timedelta(days=30)
    assert call(deletion, 200, confirmation, token)[1] == pending
    assert call(deletion, 200, token=token)[1] == pending
    assert call(deletion, 200, token=other)[1]["status"] == "none"
    assert call(f"{deletion}/cancel", 200, confirmation, token)[1]["status"] == "cancelled"
    sql(f"""UPDATE "AccountDeletionRequests" SET "DeadlineUtc" = now() - INTERVAL '1 minute'
        WHERE "AccountId" = '{account_id}';""")
    assert call(deletion, 200, token=token)[1]["status"] == "cancelled"
    assert call(deletion, 200, confirmation, token)[1]["status"] == "pending"

    habit = call("habits", 201, {"name": "Read", "requestId": str(uuid4())}, token)[1]["id"]
    plan = f"habits/{habit}/check-in-plan"
    count = call(plan, 200, {"requestId": str(uuid4()), "expectedVersion": 1,
        "method": "count", "weeklyTargetDays": 3, "targetCount": 10, "unit": "pages"}, token, method="PUT")[1]
    call(f"habits/{habit}/check-ins", 201, {"requestId": str(uuid4()),
        "planVersion": count["version"], "count": 10, "unit": "pages"}, token)
    timer_habit = call("habits", 201, {"name": "Walk", "requestId": str(uuid4())}, token)[1]["id"]
    timed = call(f"habits/{timer_habit}/check-in-plan", 200, {"requestId": str(uuid4()), "expectedVersion": 1,
        "method": "timed", "weeklyTargetDays": 3, "targetDurationSeconds": 60}, token, method="PUT")[1]
    call(f"habits/{timer_habit}/check-in-timers", 201, {"requestId": str(uuid4()),
        "planVersion": timed["version"]}, token)
    owned_tables = ("DailyCheckIns", "CheckInTimers", "ActionPointLedgerEntries", "ActionPointAccounts")

    # A deleted leader cannot strand an active squad or leave an invitation to an empty squad.
    solo = call("squads", 201, {"name": "Solo", "description": "", "visibility": "public",
        "memberLimit": 2, "requestId": str(uuid4())}, token)[1]["id"]
    owned_tables += ("SquadCreationRequests",)
    shared = str(uuid4())
    sql(f"""BEGIN;
        INSERT INTO "Squads" ("Id","Name","Description","Visibility","MemberLimit","Version","Status","CreatedAtUtc")
        VALUES ('{shared}','Shared','','private',3,1,'Active',now());
        INSERT INTO "SquadMemberships" ("Id","SquadId","AccountId","Role","JoinedAtUtc") VALUES
            ('{uuid4()}','{shared}','{account_id}','Leader',now()),
            ('{uuid4()}','{shared}','{other_id}','Member',now());
        INSERT INTO "SquadInvitations" ("Id","SquadId","CodeHash","ExpiresAtUtc")
            VALUES ('{uuid4()}','{solo}','{uuid4().hex + uuid4().hex}',now()+interval '1 day');
        COMMIT;""")

    def owned_count(table):
        return sql(f"""SELECT count(*) FROM "{table}" WHERE "AccountId" = '{account_id}';""")

    assert all(owned_count(table) == "1" for table in owned_tables)
    sql(f"""CREATE TABLE "DeletionTestGuard" ("AccountId" uuid REFERENCES "Accounts" ("Id"));
        INSERT INTO "DeletionTestGuard" VALUES ('{account_id}');
        UPDATE "AccountDeletionRequests" SET "DeadlineUtc" = now() - INTERVAL '1 minute'
            WHERE "AccountId" = '{account_id}';""")
    call(f"{deletion}/cancel", 409, confirmation, token)
    eventually(lambda: "could not complete and will retry" in compose(override, "logs", "api").stdout,
        "The temporary foreign key did not cause a retry")
    assert sql(f"""SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = '{habit}';""") == "2"
    assert all(owned_count(table) == "1" for table in owned_tables)
    assert sql('SELECT count(*) FROM "AccountDeletionAudits";') == "0"
    assert sql(f"""SELECT count(*) FROM "SquadMemberships" WHERE "AccountId"='{account_id}'
                    AND "Role"='Leader' AND "EndedAtUtc" IS NULL;""") == "2"
    # Dropping the FK table can deadlock with the worker deleting its parent.
    # Release only the blocking row. Compose teardown removes the isolated DB.
    released = sql(f"""DELETE FROM "DeletionTestGuard" WHERE "AccountId" = '{account_id}'
                       RETURNING "AccountId";""")
    assert released == account_id
    eventually(lambda: sql(f"""SELECT count(*) FROM "Accounts" WHERE "Id" = '{account_id}';""") == "0",
        "The account deletion worker did not retry")
    assert sql(f"""SELECT count(*) FROM "CheckInPlans" WHERE "HabitId" = '{habit}';""") == "0"
    assert all(owned_count(table) == "0" for table in owned_tables)
    assert sql('SELECT count(*) FROM "AccountDeletionAudits";') == "1"
    assert sql(f"""SELECT count(*) FROM "SquadMemberships" WHERE "AccountId" IS NULL
                    AND "EndReason"='AccountDeleted' AND "SquadId" IN ('{shared}','{solo}');""") == "2"
    assert sql(f"""SELECT "Role" FROM "SquadMemberships" WHERE "SquadId"='{shared}'
                    AND "AccountId"='{other_id}' AND "EndedAtUtc" IS NULL;""") == "Leader"
    assert sql(f"""SELECT "Status" FROM "Squads" WHERE "Id"='{solo}';""") == "Disbanded"
    assert sql(f"""SELECT "RevokedAtUtc" IS NOT NULL FROM "SquadInvitations" WHERE "SquadId"='{solo}';""") == "t"
    call("auth/me", 401, token=token)
    assert call("auth/me", 200, token=other)[1]["id"] == other_id
    print("Password reset, concurrent reuse, session revocation, cancellation and deletion retry passed.")


def main():
    with ThreadingHTTPServer(("0.0.0.0", 0), FakeResend) as resend:
        threading.Thread(target=resend.serve_forever, daemon=True).start()
        with tempfile.TemporaryDirectory(prefix=PROJECT) as temporary:
            override = Path(temporary) / "compose.override.yaml"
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
      Resend__TestBaseUrl: http://host.docker.internal:{resend.server_port}
      Resend__From: HabitRaid test <no-reply@example.test>
      AccountRecovery__ResetLinkBaseUrl: https://habitraid.example.test/reset-password
      AccountRecovery__DeletionSweepSeconds: 1
""", encoding="utf-8")
            try:
                run(override)
            finally:
                if sys.exc_info()[0] is not None:
                    logs = compose(override, "logs", "--tail=80", check=False)
                    print(logs.stdout or logs.stderr, file=sys.stderr)
                compose(override, "down", "-v", "--remove-orphans", check=False)
                resend.shutdown()


if __name__ == "__main__":
    main()
