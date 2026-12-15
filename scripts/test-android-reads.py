"""#129: real Android reads after process/API restart; reuse existing fixture helpers.

Build the private acceptance APKs first (commands in the acceptance report).
Requires Docker and one running emulator. No user app or development DB is changed.
"""
import argparse
import hashlib
import importlib.util
import json
from pathlib import Path
import shlex
import subprocess
import sys
import tempfile
import threading
from datetime import datetime, timedelta, timezone
from http.server import ThreadingHTTPServer
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]


def load(name, filename):
    spec = importlib.util.spec_from_file_location(name, ROOT / "scripts" / filename)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


queries = load("queries129", "test-checkin-queries.py")
agent = load("agent129", "test-agent-draft.py")
db = queries.db
db.PROJECT = f"habitraid-read129-{uuid4().hex[:8]}"
ARTIFACTS = ROOT / "artifacts/android-reads"
PACKAGE = "com.habitraid.app.evidence129"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--device", required=True, help="adb serial of an already running emulator")
    parser.add_argument("--adb", default="adb")
    args = parser.parse_args()
    ARTIFACTS.mkdir(parents=True, exist_ok=True)
    report = dict(issue=129, status="failed", startedAtUtc=datetime.now(timezone.utc).isoformat())
    model = ThreadingHTTPServer(("0.0.0.0", 0), agent.FakeModel)
    threading.Thread(target=model.serve_forever, daemon=True).start()
    original_compose = db.compose
    installed = False
    reverse_port = None

    def adb(*parts, check=True):
        result = subprocess.run([args.adb, "-s", args.device, *parts], text=True, capture_output=True)
        if check and result.returncode:
            raise RuntimeError("adb command failed; inspect the private test package/device")
        return result.stdout

    with tempfile.TemporaryDirectory(prefix="habitraid-read129-") as temp:
        overlay = Path(temp) / "agent.yaml"
        overlay.write_text(json.dumps({"services": {"api": {
            "extra_hosts": ["host.docker.internal:host-gateway"],
            "environment": {"Agent__BaseUrl": f"http://host.docker.internal:{model.server_port}/v1",
                "Agent__Protocol": "responses", "Agent__ApiKey": "fake-test-key", "Agent__Model": "fake-model"}
        }}}), encoding="utf-8")

        def compose(*parts, **kwargs):
            return original_compose("-f", str(overlay), *parts, **kwargs)

        db.compose = compose
        try:
            if adb("shell", "pm", "path", PACKAGE, check=False).strip():
                raise RuntimeError("Private acceptance package already exists; use an unused acceptance device")
            db.start_api("--build")
            db.wait_for_api()
            report["sourceCommit"] = subprocess.check_output(
                ["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
            report["apiImageId"] = db.compose("images", "-q", "api").stdout.strip()
            report["apkSha256"] = {}
            q = queries.request
            owner_id, owner = queries.account()
            _, other = queries.account()
            _, member = queries.account()
            email = q("auth/me", owner)["email"]
            fixture = dict(email=email, otherEmail=q("auth/me", other)["email"],
                           memberEmail=q("auth/me", member)["email"])
            hid = queries.habit(owner, "Read contracts")
            configured = queries.plan(owner, hid)
            # Seed 21 days through the existing submission helper. Shift only dates in
            # this disposable DB so pagination is exercised without waiting 21 days.
            today = datetime.now(timezone(timedelta(hours=8))).date()
            record = None
            for days_ago in range(20, -1, -1):
                record, _ = queries.submit(owner, hid, configured["version"])
                if days_ago:
                    db.sql(f'''UPDATE "DailyCheckIns" SET "CheckInDate" = '{today - timedelta(days=days_ago)}'
                               WHERE "Id" = '{record["id"]}';''')
            # Save a different current target; historical records must retain version 2.
            q(f"habits/{hid}/check-in-plan", owner, payload=dict(requestId=str(uuid4()),
                expectedVersion=configured["version"], weeklyTargetDays=3, method="count",
                targetCount=20, unit="pages"), method="PUT")
            draft = q(f"habits/{hid}/agent-drafts", owner, 201, dict(requestId=str(uuid4())))
            timed = queries.habit(owner, "Timer read contracts")
            timed_plan = queries.plan(owner, timed, timed=True)
            timer = q(f"habits/{timed}/check-in-timers", owner, 201,
                      dict(requestId=str(uuid4()), planVersion=timed_plan["version"]))
            db.sql(f'''UPDATE "CheckInTimers" SET "StartedAtUtc" = now() - interval '70 seconds',
                       "RunningSinceUtc" = now() - interval '61 seconds' WHERE "Id" = '{timer["id"]}';''')
            q(f"habits/{timed}/check-in-timers/{timer['id']}", owner,
              payload=dict(action="pause", stateVersion=timer["stateVersion"]), method="PATCH")
            archived = queries.habit(owner, "Archived read contracts")
            q(f"habits/{archived}/archive", owner, method="POST")
            squad = q("squads", owner, 201, dict(name="Read contracts", description="Cold reads",
                visibility="private", memberLimit=5, requestId=str(uuid4())))
            invite = q(f"squads/{squad['id']}/invitations", owner, 201, dict(requestId=str(uuid4())))
            q("squad-invitations/join", member, 201, dict(code=invite["code"], requestId=str(uuid4())))
            fixture.update(habitId=hid, timedId=timed, archivedId=archived, draftId=draft["id"],
                           recordId=record["id"], squadId=squad["id"], inviteCode=invite["code"],
                           balance=q("action-points/balance", owner)["balance"])
            report["fixtures"] = {k: v for k, v in fixture.items() if k != "inviteCode"}
            reverse_port = db.BASE_URL.rsplit(":", 1)[1]
            adb("reverse", f"tcp:{reverse_port}", f"tcp:{reverse_port}")
            for apk in ("app-debug.apk", "app-debug-androidTest.apk"):
                kind = "androidTest/debug" if "androidTest" in apk else "debug"
                apk_path = ROOT / f"android/app/build/outputs/apk/{kind}/{apk}"
                report["apkSha256"][apk] = hashlib.sha256(apk_path.read_bytes()).hexdigest()
                adb("install", "-r", str(apk_path))
                installed = True
            for phase in ("save", "cold"):
                if phase == "cold":
                    db.compose("restart", "api")
                    # Docker can allocate a new host port even when restarting the
                    # same container. Refresh the API address and private adb tunnel.
                    db.start_api()
                    db.wait_for_api()
                    adb("reverse", "--remove", f"tcp:{reverse_port}")
                    reverse_port = db.BASE_URL.rsplit(":", 1)[1]
                    adb("reverse", f"tcp:{reverse_port}", f"tcp:{reverse_port}")
                fixture["phase"] = phase
                command = ["am", "instrument", "-w", "-r", "-e", "testBaseUrl",
                    f"http://127.0.0.1:{reverse_port}/", "-e", "readContracts",
                    json.dumps(fixture, separators=(",", ":")),
                    f"{PACKAGE}.test/com.habitraid.app.SignOutStorageInstrumentation"]
                # adb shell reparses its command; keep the JSON as one quoted argument.
                result = adb("shell", shlex.join(command))
                (ARTIFACTS / f"android-{phase}.txt").write_text(result, encoding="utf-8")
                if "FAIL" in result or "INSTRUMENTATION_CODE: -1" not in result:
                    raise AssertionError(f"Android {phase} checks failed: {result}")
                print(result, flush=True)
            report["status"] = "passed"
        except subprocess.CalledProcessError as error:
            (ARTIFACTS / "build.log").write_text((error.stdout or "") + (error.stderr or ""), encoding="utf-8")
            raise RuntimeError("Disposable API build/start failed; see artifacts/android-reads/build.log") from None
        finally:
            report["cleanupExitCode"] = db.compose("down", "-v", "--remove-orphans", check=False).returncode
            if installed:
                adb("uninstall", PACKAGE + ".test", check=False)
                adb("uninstall", PACKAGE, check=False)
            if reverse_port:
                adb("reverse", "--remove", f"tcp:{reverse_port}", check=False)
            model.shutdown()
            report["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
            if report["cleanupExitCode"]:
                report["status"] = "failed"
            (ARTIFACTS / "results.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    if report["status"] != "passed":
        raise AssertionError("Read acceptance or cleanup failed")


if __name__ == "__main__":
    main()
