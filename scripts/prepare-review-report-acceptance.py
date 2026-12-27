"""#359 retained review -> battle -> next-week report manual acceptance environment."""
import argparse
from datetime import datetime, timedelta, timezone
from http.server import ThreadingHTTPServer
import importlib.util
import io
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import threading
import time
from urllib.request import ProxyHandler, build_opener
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "artifacts/review-report-acceptance"
PROJECT = "habitraid-review-report359"
APP = "com.habitraid.app.review359"
ADB = os.environ.get("ADB", str(Path.home() / "AppData/Local/Android/Sdk/platform-tools/adb.exe"))


def load(name, filename):
    spec = importlib.util.spec_from_file_location(name, ROOT / "scripts" / filename)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


env = load("privacy359", "test-review-privacy.py")
weekly = load("weekly359", "test-weekly-report-acceptance.py")
inv, db = env.inv, env.db
db.BASE_URL = "http://127.0.0.1:19088"
env.CLOCK = OUT / "clock/clock.txt"


def save(name, value):
    (OUT / name).write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def compose(*args, check=True, input_text=None):
    return subprocess.run(["docker", "compose", "-p", PROJECT, "-f", str(OUT / "compose.json"), *args],
        cwd=ROOT, env=db.ENV, text=True, encoding="utf-8", capture_output=True, check=check, input=input_text)


db.compose = compose


def login(accounts):
    return [inv.request("auth/login", payload=dict(email=a["email"], password=a["password"]))["accessToken"] for a in accounts]


class Model(weekly.Model):
    def do_GET(self):
        body = b'{"mode":"local-test-model"}'
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        if self.path != "/v1/responses":
            self.send_error(404)
            return
        raw = self.rfile.read(int(self.headers["Content-Length"]))
        payload = json.loads(raw)
        inputs = json.loads(payload["input"])
        assert set(inputs) == {"habits"}
        assert all(set(h) == {"code", "target", "completed", "unit"} and re.fullmatch(r"h\d+", h["code"])
                   for h in inputs["habits"])
        with self.server.record_lock:
            file = OUT / "model-requests.json"
            rows = json.loads(file.read_text(encoding="utf-8")) if file.exists() else []
            rows.append(dict(provider="local deterministic mock", atClockUtc=env.CLOCK.read_text(),
                input=inputs, inputFields=sorted(inputs), imagesIncluded=False, notesIncluded=False))
            save("model-requests.json", rows)
        self.rfile = io.BytesIO(raw)
        super().do_POST()


def model():
    OUT.mkdir(parents=True, exist_ok=True)
    server = ThreadingHTTPServer(("0.0.0.0", 19089), Model)
    server.real = False
    server.configuration = {}
    server.lock = threading.Lock()
    server.record_lock = threading.Lock()
    server.calls = 0
    server.release = threading.Event()
    server.release.set()
    server.fail = False
    server.serve_forever()


def health_model():
    with build_opener(ProxyHandler({})).open("http://127.0.0.1:19089/", timeout=2) as response:
        assert json.load(response)["mode"] == "local-test-model"


def habit(token, name, method, **extra):
    hid = inv.request("habits", token, 201, dict(name=name, requestId=str(uuid4())))["id"]
    p = inv.request(f"habits/{hid}/check-in-plan", token, 200,
        dict(requestId=str(uuid4()), expectedVersion=1, method=method, **extra), "PUT")
    return dict(id=hid, name=name, version=p["version"])


def setup(image):
    OUT.mkdir(parents=True, exist_ok=True)
    pictures = OUT / "pictures"
    pictures.mkdir(exist_ok=True)
    for source in (ROOT / "docs/testing/互审打卡战斗与跨周周报验收/fixtures").glob("*.png"):
        target = pictures / source.name
        if not target.exists():
            shutil.copyfile(source, target)
    health_model()
    if (OUT / "scene.json").exists():
        compose("up", "-d", "--no-build")
        inv.wait_for_api()
        print("Existing #359 scene preserved")
        return
    if (OUT / "compose.json").exists():
        raise RuntimeError("Partial environment preserved; inspect before retrying setup")
    env.prepare_clock(OUT)
    # Future Sunday keeps authentication tickets valid against the host clock.
    now = datetime.now(timezone.utc)
    base = (now + timedelta(days=7 + (6-now.weekday()) % 7)).replace(hour=8, minute=0, second=0, microsecond=0)
    env.clock(base)
    config = dict(services=dict(
        db=dict(image="postgres:17", environment=dict(POSTGRES_USER="habitraid", POSTGRES_DB="habitraid",
            POSTGRES_PASSWORD=db.ENV["POSTGRES_PASSWORD"]), volumes=["data:/var/lib/postgresql/data"],
            healthcheck=dict(test=["CMD-SHELL", "pg_isready -h 127.0.0.1 -U habitraid -d habitraid"], interval="2s", timeout="3s", retries=40)),
        api=dict(image=image, ports=["127.0.0.1:19088:8080"], depends_on=dict(db=dict(condition="service_healthy")),
            environment=dict(ASPNETCORE_URLS="http://+:8080", ASPNETCORE_ENVIRONMENT="Testing", Testing__ClockFile="/clock/clock.txt",
                Database__Host="db", Database__Password=db.ENV["POSTGRES_PASSWORD"], Database__MigrateOnStartup="true",
                Resend__ApiKey=db.ENV["RESEND_API_KEY"], DataProtection__KeyPath="/app/keys", Raids__ScanSeconds="1",
                Testing__AgentProtocol="responses", Testing__AgentGateway="http://host.docker.internal:19089/v1"),
            volumes=[dict(type="bind", source=str(OUT / "clock"), target="/clock", read_only=True), "keys:/app/keys"])) ,
        volumes=dict(data={}, keys={}))
    save("compose.json", config)
    compose("up", "-d")
    inv.wait_for_api()
    accounts, tokens = [], []
    for actor, nickname in (("A", "人物甲"), ("B", "人物乙")):
        aid, token = inv.account()
        # Only A is configured so the rollover produces exactly one model request.
        if actor == "A":
            inv.request("agent-settings", token, 200, dict(model="local-test-model",
                apiKey="local-model-test", baseUrl="http://host.docker.internal:19089/v1"), "PUT")
        db.sql(f'''UPDATE "Accounts" SET "Nickname"='{nickname}' WHERE "Id"='{aid}';''')
        accounts.append(dict(actor=actor, nickname=nickname, accountId=aid,
            email=inv.request("auth/me", token)["email"], password="ValidPass123"))
        tokens.append(token)
    save("accounts.private.json", accounts)
    lines = ["# #359 本机测试账号（勿提交）", "", "| 模拟器 | 人物 | 邮箱 | 密码 |", "| --- | --- | --- | --- |"]
    for a in accounts:
        lines.append("| " + " | ".join(a[k] for k in ("actor", "nickname", "email", "password")) + " |")
    (OUT / "accounts.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    team = inv.team(tokens[0])
    inv.request("squad-invitations/join", tokens[1], 201,
        dict(code=inv.create(team, tokens[0])["code"], requestId=str(uuid4())))
    db.sql(f'''UPDATE "Squads" SET "Name"='359互审周报验收' WHERE "Id"='{team}';''')
    review = habit(tokens[0], "互审周目标3次", "review", weeklyTargetCount=3)
    count = habit(tokens[1], "计数方式回归", "count", targetCount=1, weeklyTargetDays=3, unit="次")
    timed = habit(tokens[1], "计时方式回归", "timed", targetDurationSeconds=60, weeklyTargetDays=3)
    option, = inv.request(f"squads/{team}/raid-options", tokens[0])
    members = inv.request(f"squads/{team}/members", tokens[0])["items"]
    p = inv.request(f"squads/{team}/raid-preparation", tokens[0], 200,
        dict(templateId=option["templateId"], templateVersion=option["templateVersion"],
            participantMembershipIds=[m["membershipId"] for m in members], objective="timed-contribution",
            durationMinutes=4320, difficulty="normal"), "PUT")
    key = dict(preparationId=p["preparationId"], version=p["version"])
    for token in tokens:
        inv.request(f"squads/{team}/raid-preparation/participation", token, 200, key | dict(participating=True), "PUT")
    run = inv.request(f"squads/{team}/raid-preparation/start", tokens[0], 200, key)["runId"]
    battle = inv.request(f"squads/{team}/raid-runs/{run}", tokens[0])
    assert battle["myBalance"] == battle["challenge"]["inspirationStacks"] == 0
    assert battle["challenge"]["nightDamage"] == 3
    local_date = (base + timedelta(hours=8)).date()
    week = local_date - timedelta(days=local_date.weekday())
    revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    save("scene.json", dict(issue=359, revision=revision, apiImage=image, application="HabitRaid 359互审周报",
        applicationId=APP, apiPort=19088, model="local deterministic mock", baseUtc=base.isoformat(),
        rolloverUtc=base.replace(hour=16, minute=0).isoformat(), weekStart=str(week), nextWeek=str(week+timedelta(days=7)),
        squadId=team, runId=run, habit=review, regressionHabits=dict(count=count, timed=timed)))
    print("Prepared #359: two accounts, target3 review habit, active normal run, zero initial points")


def adb(serial, *args):
    return subprocess.check_output([ADB, "-s", serial, *args], timeout=90).decode("utf-8", errors="replace").strip()


def devices(install=False, restore=False):
    serials = [row.split()[0] for row in subprocess.check_output([ADB, "devices"], text=True).splitlines()[1:]
        if row.startswith("emulator-") and row.split()[1:] == ["device"]]
    assert len(serials) == 2, "Start exactly two emulators"
    serials.sort()
    state_file = OUT / "device-settings.private.json"
    if not state_file.exists():
        save(state_file.name, {s: dict(autoTime=adb(s, "shell", "settings", "get", "global", "auto_time")) for s in serials})
    saved = json.loads(state_file.read_text(encoding="utf-8"))
    stamp = int(datetime.fromisoformat(env.CLOCK.read_text()).timestamp()*1000)
    for serial in serials:
        if restore:
            adb(serial, "shell", "cmd", "alarm", "set-time", str(int(time.time()*1000)))
            adb(serial, "shell", "settings", "put", "global", "auto_time", saved[serial]["autoTime"])
            continue
        adb(serial, "shell", "settings", "put", "global", "auto_time", "0")
        adb(serial, "shell", "cmd", "alarm", "set-time", str(stamp))
        if install:
            adb(serial, "install", "-r", str(OUT / "review359.apk"))
            adb(serial, "shell", "mkdir", "-p", "/sdcard/Pictures/HabitRaid359")
            for picture in sorted((OUT / "pictures").glob("*.png")):
                remote = "/sdcard/Pictures/HabitRaid359/" + picture.name
                adb(serial, "push", str(picture), remote)
                adb(serial, "shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", "file://"+remote)
        else:
            adb(serial, "shell", "am", "force-stop", APP)
        adb(serial, "shell", "am", "start", "-W", "-n", APP + "/com.habitraid.app.MainActivity")
    print(("Original device time restored; " if restore else "Devices synchronized; ")+"A="+serials[0]+", B="+serials[1])


def snapshot(scene):
    accounts = json.loads((OUT / "accounts.private.json").read_text(encoding="utf-8"))
    a, b = login(accounts)
    hid, team, run = scene["habit"]["id"], scene["squadId"], scene["runId"]
    progress = inv.request(f"habits/{hid}/weekly-progress?date="+scene["weekStart"], a)
    # Archive summaries omit notes, images and account identifiers.
    rows = inv.request("review-submissions/mine?weekStart="+scene["weekStart"], a)
    summaries = [{k:r[k] for k in ("id", "status", "submittedAt", "canDecide") if k in r} for r in rows]
    battle = inv.request(f"squads/{team}/raid-runs/{run}", a)
    financial = json.loads(db.sql(f'''SELECT json_build_object('checkIns',
      (SELECT count(*) FROM "DailyCheckIns" WHERE "HabitId"='{hid}' AND "Status"='Valid'),
      'pointsAwarded',(SELECT coalesce(sum("PointsAwarded"),0) FROM "DailyCheckIns" WHERE "HabitId"='{hid}' AND "Status"='Valid'),
      'creditRows',(SELECT count(*) FROM "ActionPointLedgerEntries" l JOIN "DailyCheckIns" c ON c."Id"=l."CheckInId" WHERE c."HabitId"='{hid}'),
      'postedReviews',(SELECT coalesce(json_agg(json_build_object('id',"Id",'date',"CheckInDate",'points',"PointsAwarded")),'[]') FROM "DailyCheckIns" WHERE "HabitId"='{hid}'));'''))
    regression = {kind: inv.request(f'habits/{h["id"]}/weekly-progress', b) for kind,h in scene["regressionHabits"].items()}
    return dict(atClockUtc=env.CLOCK.read_text(), week=scene["weekStart"], progress=progress, submissions=summaries,
        battle=dict(runId=run, phase=battle["phase"], challenge=battle["challenge"], myRisk=battle["myRisk"],
            balance=battle["myBalance"], members=[{k:m[k] for k in ("displayName","currentHp","maxHp","contribution","isMe")} for m in battle["members"]]), financial=financial,
        regression=dict(progress=regression,balance=inv.request("action-points/balance", b)["balance"]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=["model", "setup", "devices", "status", "capture", "tick", "rollover", "verify", "restore-devices"])
    parser.add_argument("--api-image", default="habitraid-dual343:eed886f")
    parser.add_argument("--label", default="checkpoint")
    args = parser.parse_args()
    if args.command == "model":
        model()
        return
    if args.command == "setup":
        setup(args.api_image)
        return
    if args.command in ("devices", "restore-devices"):
        devices(install=args.command == "devices", restore=args.command == "restore-devices")
        return
    scene = json.loads((OUT / "scene.json").read_text(encoding="utf-8"))
    inv.wait_for_api()
    if args.command == "tick":
        hid = scene["regressionHabits"]["timed"]["id"]
        assert db.sql(f'''SELECT count(*) FROM "CheckInTimers" WHERE "HabitId"='{hid}' AND "Status"='Running';''') == "1", "Start the B timer in the UI first"
        target = datetime.fromisoformat(env.CLOCK.read_text()) + timedelta(seconds=61)
        assert target < datetime.fromisoformat(scene["rolloverUtc"]), "Finish the timer before the week changes"
        env.clock(target)
        devices()
    if args.command == "rollover":
        before = snapshot(scene)
        assert before["financial"]["checkIns"] == 2 and before["financial"]["pointsAwarded"] == 1
        assert sorted(r["status"] for r in before["submissions"]) == ["Approved", "Approved", "Pending"]
        save("before-rollover.json", before)
        target = datetime.fromisoformat(scene["rolloverUtc"])
        assert target >= datetime.fromisoformat(env.CLOCK.read_text()), "Clock cannot move backwards"
        env.clock(target)
        devices()
        time.sleep(2)
    value = snapshot(scene)
    if args.command == "verify":
        assert value["financial"]["checkIns"] == 2 and value["financial"]["pointsAwarded"] == value["financial"]["creditRows"] == 1
        assert sorted(r["status"] for r in value["submissions"]) == ["Approved", "Approved", "Expired"]
        token = login(json.loads((OUT / "accounts.private.json").read_text(encoding="utf-8")))[0]
        def scheduled_report():
            result = inv.request("weekly-reports/"+scene["weekStart"], token, (200, 404))
            return result if result.get("status") in ("Completed", "Failed") else None
        report = weekly.wait_until(scheduled_report)
        assert report["status"] == "Completed"
        assert len(report["statistics"]["habits"]) == 1
        h, = report["statistics"]["habits"]
        assert (h["target"],h["completed"],h["unit"]) == (3,2,"次")
        calls = json.loads((OUT / "model-requests.json").read_text(encoding="utf-8"))
        assert calls[-1]["input"] == dict(habits=[dict(code="h1",target=3,completed=2,unit="次")])
        assert report["advice"][0]["suggestedTarget"] == 8
        for _ in range(3):
            assert inv.request("weekly-reports/"+scene["weekStart"], token) == report
            assert inv.request("weekly-reports/"+scene["weekStart"], token, 200, method="POST") == report
        assert json.loads((OUT / "model-requests.json").read_text(encoding="utf-8")) == calls
        aid = json.loads((OUT / "accounts.private.json").read_text(encoding="utf-8"))[0]["accountId"]
        assert db.sql(f'''SELECT count(*) FROM "WeeklyReports" WHERE "AccountId"='{aid}' AND "WeekStart"='{scene["weekStart"]}';''') == "1"
        value.update(report=report,modelRequests=calls,reportRows=1,repeatReadsStable=True,status="passed")
    label = args.label if args.command == "capture" else args.command
    assert re.fullmatch(r"[a-zA-Z0-9_-]+", label)
    save(label+".json", value)
    print(json.dumps(dict(command=args.command,evidence=str(OUT/(label+".json")),financial=value["financial"]),ensure_ascii=True))


if __name__ == "__main__":
    main()
