"""#343 retained manual scenes: real APIs, isolated databases and forward-only clocks.

Reuses the invitation/account/SQL helpers and the readable atomic clock from #358.
Does not perform the user's UI actions or mark manual acceptance as passed.
"""
import argparse
from datetime import datetime, timedelta, timezone
import importlib.util
import json
from pathlib import Path
import re
import subprocess
import sys
import time
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("privacy", ROOT / "scripts/test-review-privacy.py")
env = importlib.util.module_from_spec(spec)
spec.loader.exec_module(env)
inv, db = env.inv, env.db
OUT = ROOT / "artifacts/dual-device-acceptance"
SCENE = None


def save(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def compose(*args, check=True, input_text=None):
    return subprocess.run(["docker", "compose", "-p", "habitraid-dual343-" + SCENE.name,
        "-f", str(SCENE / "compose.json"), *args], cwd=ROOT, env=db.ENV,
        text=True, encoding="utf-8", capture_output=True, check=check, input=input_text)


def use(difficulty):
    global SCENE
    SCENE = OUT / difficulty
    db.compose = compose
    db.BASE_URL = "http://127.0.0.1:" + str(19086 if difficulty == "normal" else 19087)
    env.CLOCK = SCENE / "clock/clock.txt"


def stamp(at):
    if env.CLOCK.exists():
        assert at >= datetime.fromisoformat(env.CLOCK.read_text()), "Clock cannot move backwards"
    env.clock(at)


def login(accounts):
    return [inv.request("auth/login", payload=dict(email=a["email"], password=a["password"]))["accessToken"]
        for a in accounts]


def habit(token, name, complete=False):
    hid = inv.request("habits", token, 201, dict(name=name, requestId=str(uuid4())))["id"]
    plan = inv.request(f"habits/{hid}/check-in-plan", token, 200,
        dict(requestId=str(uuid4()), expectedVersion=1, method="count", targetCount=1,
             weeklyTargetDays=7, unit="次"), "PUT")
    if complete:
        inv.request(f"habits/{hid}/check-ins", token, 201,
            dict(requestId=str(uuid4()), planVersion=plan["version"], count=1, unit="次"))
    return dict(id=hid, name=name, planVersion=plan["version"])


def preparation(team, tokens, objective, difficulty, minutes):
    path = f"squads/{team}"
    option, = inv.request(path + "/raid-options", tokens[0])
    members = inv.request(path + "/members", tokens[0])["items"]
    return inv.request(path + "/raid-preparation", tokens[0], 200,
        dict(templateId=option["templateId"], templateVersion=option["templateVersion"],
             participantMembershipIds=[m["membershipId"] for m in members], objective=objective,
             durationMinutes=minutes, difficulty=difficulty), "PUT")


def setup(difficulty, image):
    use(difficulty)
    manifest = SCENE / "scene.json"
    if manifest.exists():
        print(difficulty + ": existing scene preserved", flush=True)
        compose("up", "-d", "--no-build")
        inv.wait_for_api()
        return
    SCENE.mkdir(parents=True, exist_ok=True)
    resuming = (SCENE / "compose.json").exists()
    if resuming and not (SCENE / "accounts.private.json").exists():
        raise RuntimeError("Partial account setup preserved; inspect before retrying: " + str(SCENE))
    if resuming:
        base = datetime.fromisoformat(env.CLOCK.read_text()) + timedelta(days=1)
    else:
        env.prepare_clock(SCENE)
        base = (datetime.now(timezone.utc) + timedelta(days=7)).replace(hour=15, minute=50, second=0, microsecond=0)
        stamp(base - timedelta(days=2))
    config = dict(services=dict(
        db=dict(image="postgres:17", environment=dict(POSTGRES_USER="habitraid", POSTGRES_DB="habitraid",
            POSTGRES_PASSWORD=db.ENV["POSTGRES_PASSWORD"]), volumes=["data:/var/lib/postgresql/data"],
            healthcheck=dict(test=["CMD-SHELL", "pg_isready -h 127.0.0.1 -U habitraid -d habitraid"], interval="2s", timeout="3s", retries=40)),
        api=dict(image=image, ports=[db.BASE_URL.removeprefix("http://") + ":8080"],
            depends_on=dict(db=dict(condition="service_healthy")),
            environment=dict(ASPNETCORE_URLS="http://+:8080", ASPNETCORE_ENVIRONMENT="Testing", Testing__AllowLegacyRaidObjective="true",
                Testing__ClockFile="/clock/clock.txt", Database__Host="db",
                Database__Password=db.ENV["POSTGRES_PASSWORD"], Database__MigrateOnStartup="true",
                Resend__ApiKey=db.ENV["RESEND_API_KEY"], DataProtection__KeyPath="/app/keys",
                Raids__ScanSeconds="1", AGENT_API_KEY="", AGENT_API_BASE_URL="http://127.0.0.1:1", AGENT_MODEL=""),
            volumes=[dict(type="bind", source=str(SCENE / "clock"), target="/clock", read_only=True), "keys:/app/keys"])),
        volumes=dict(data={}, keys={}))
    if not resuming:
        save(SCENE / "compose.json", config)
    compose("up", "-d")
    inv.wait_for_api()
    accounts, tokens = [], []
    for actor in (() if resuming else ("A", "B")):
        aid, token = inv.account()
        nickname = "人物甲" if actor == "A" else "人物乙"
        email = inv.request("auth/me", token)["email"]
        db.sql(f'''UPDATE "Accounts" SET "Nickname"='{nickname}' WHERE "Id"='{aid}';''')
        accounts.append(dict(actor=actor, accountId=aid, email=email, password="ValidPass123", nickname=nickname))
        tokens.append(token)
        # Prior-day earnings do not become today's inspiration; no balance SQL edits.
        for i in range(8):
            h = habit(token, "已归档备战补给" + str(i + 1), True)
            inv.request(f'habits/{h["id"]}/archive', token, 200, method="POST")
    if resuming:
        accounts = json.loads((SCENE / "accounts.private.json").read_text(encoding="utf-8"))
        tokens = login(accounts)
        team = db.sql('SELECT "Id" FROM "Squads";')
        assert len(team.splitlines()) == 1, "Unexpected partial scene; preserved for inspection"
    else:
        save(SCENE / "accounts.private.json", accounts)
        team = inv.team(tokens[0])
        inv.request("squad-invitations/join", tokens[1], 201,
            dict(code=inv.create(team, tokens[0])["code"], requestId=str(uuid4())))
    label = "普通" if difficulty == "normal" else "困难"
    db.sql(f'''UPDATE "Squads" SET "Name"='343{label}双端验收' WHERE "Id"='{team}';''')
    # A current-build legacy-rule run, not a claimed pre-upgrade database snapshot.
    if resuming:
        legacy = db.sql('SELECT "Id" FROM "RaidRuns";')
        assert len(legacy.splitlines()) == 1, "Unexpected partial runs; preserved for inspection"
    else:
        p = preparation(team, tokens, "defeat-boss", "normal", 1440)
        key = dict(preparationId=p["preparationId"], version=p["version"])
        for token in tokens:
            inv.request(f"squads/{team}/raid-preparation/participation", token, 200, key | dict(participating=True), "PUT")
        legacy = inv.request(f"squads/{team}/raid-preparation/start", tokens[0], 200, key)["runId"]
    stamp(base - timedelta(days=1))
    tokens = login(accounts)
    for _ in range(60):
        report = inv.request(f"raid-runs/{legacy}/report", tokens[0], (200, 409))
        if report.get("phase") == "completed":
            break
        time.sleep(.5)
    else:
        raise TimeoutError("Legacy-rule run has not settled")
    save(SCENE / "legacy-report.json", report)
    stamp(base)
    tokens = login(accounts)
    habits = {a["actor"]: [habit(t, "鼓舞验收一"), habit(t, "鼓舞验收二")] for a, t in zip(accounts, tokens)}
    p = preparation(team, tokens, "timed-contribution", difficulty, 1440 if difficulty == "normal" else 4320)
    revision = subprocess.run(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True, capture_output=True, check=True).stdout.strip()
    scene = dict(issue=343, difficulty=difficulty, revision=revision, apiImage=image,
        squadId=team, legacyRunId=legacy, legacyFixture="current-build legacy rules; not a pre-upgrade snapshot",
        baseUtc=base.isoformat(), preparationId=p["preparationId"], habits=habits,
        applicationId="com.habitraid.app.dual343." + difficulty, application="HabitRaid 343" + label,
        apiPort=19086 if difficulty == "normal" else 19087, manualStatus="pending")
    save(manifest, scene)
    print(difficulty + ": ready for both players to confirm preparation in the UI", flush=True)


def state(scene):
    team = scene["squadId"]
    return json.loads(db.sql(f'''SELECT json_build_object(
        'runs',(SELECT coalesce(json_agg(to_jsonb(r)),'[]') FROM "RaidRuns" r
            WHERE r."Rules"->>'SquadId'='{team}'),
        'actions',(SELECT coalesce(json_agg(json_build_object('runId',a."RaidRunId",'actor',ac."Nickname",
            'requestId',a."RequestId",'kind',a."Kind",'effect',a."EffectAmount",'cost',a."PointCost",
            'contributionBefore',a."ContributionBefore",'contributionAfter',a."ContributionAfter",
            'stacks',a."InspirationStacks")),'[]') FROM "RaidActions" a JOIN "Accounts" ac ON ac."Id"=a."AccountId"
            WHERE a."RaidRunId" IN (SELECT "Id" FROM "RaidRuns" WHERE "Rules"->>'SquadId'='{team}')),
        'players',(SELECT coalesce(json_agg(json_build_object('runId',c."RaidRunId",'actor',ac."Nickname",
            'hp',c."CurrentHp",'maxHp',c."MaxHp",'contribution',p."Contribution")),'[]') FROM "RaidCharacters" c
            JOIN "Accounts" ac ON ac."Id"=c."AccountId" JOIN "RaidRunParticipants" p ON p."RaidRunId"=c."RaidRunId" AND p."AccountId"=c."AccountId"
            WHERE c."RaidRunId" IN (SELECT "Id" FROM "RaidRuns" WHERE "Rules"->>'SquadId'='{team}')),
        'nights',(SELECT coalesce(json_agg(to_jsonb(n)-'AccountId'),'[]') FROM "RaidNightResults" n
            WHERE n."RaidRunId" IN (SELECT "Id" FROM "RaidRuns" WHERE "Rules"->>'SquadId'='{team}')),
        'settlements',(SELECT coalesce(json_agg(to_jsonb(s)),'[]') FROM "RaidSettlements" s
            WHERE s."RaidRunId" IN (SELECT "Id" FROM "RaidRuns" WHERE "Rules"->>'SquadId'='{team}')),
        'balances',(SELECT coalesce(json_agg(json_build_object('actor',ac."Nickname",'balance',b."Balance")),'[]')
            FROM "ActionPointAccounts" b JOIN "Accounts" ac ON ac."Id"=b."AccountId"
            WHERE ac."Id" IN (SELECT "AccountId" FROM "SquadMemberships" WHERE "SquadId"='{team}')),
        'profiles',(SELECT coalesce(json_agg(json_build_object('actor',ac."Nickname",'level',p."Level",'experience',p."Experience")),'[]')
            FROM "UserProgresses" p JOIN "Accounts" ac ON ac."Id"=p."AccountId"
            WHERE ac."Id" IN (SELECT "AccountId" FROM "SquadMemberships" WHERE "SquadId"='{team}')),
        'experience',(SELECT coalesce(json_agg(json_build_object('runId',x."SourceId",'actor',ac."Nickname",'amount',x."Amount")),'[]')
            FROM "ExperienceEntries" x JOIN "Accounts" ac ON ac."Id"=x."AccountId" WHERE x."SourceId" IN
            (SELECT "Id" FROM "RaidRuns" WHERE "Rules"->>'SquadId'='{team}')));'''))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=["setup", "status", "capture", "night1", "night2", "night3", "timeout", "verify"])
    parser.add_argument("--difficulty", choices=["normal", "hard"], default="normal")
    parser.add_argument("--api-image", default="habitraid-dual343:eed886f")
    parser.add_argument("--label", default="checkpoint")
    args = parser.parse_args()
    if args.command == "setup":
        for difficulty in ("normal", "hard"):
            setup(difficulty, args.api_image)
        lines = ["# #343 本机验收账号（勿提交）", ""]
        for difficulty, label in (("normal", "普通"), ("hard", "困难")):
            accounts = json.loads((OUT / difficulty / "accounts.private.json").read_text(encoding="utf-8"))
            lines.extend(["## HabitRaid 343" + label, "", "| 模拟器 | 人物 | 邮箱 | 密码 |",
                          "| --- | --- | --- | --- |"])
            for account in accounts:
                lines.append("| " + " | ".join(account[key] for key in ("actor", "nickname", "email", "password")) + " |")
            lines.append("")
        (OUT / "accounts.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
        return
    use(args.difficulty)
    scene = json.loads((SCENE / "scene.json").read_text(encoding="utf-8"))
    if args.command.startswith("night") or args.command == "timeout":
        tokens = login(json.loads((SCENE / "accounts.private.json").read_text(encoding="utf-8")))
        lobby = inv.request(f'squads/{scene["squadId"]}/raid-lobby', tokens[0])
        assert lobby["phase"] == "active", "Start the current run in both UIs first; existing scene preserved"
        run = inv.request(f'squads/{scene["squadId"]}/raid-runs/{lobby["runId"]}', tokens[0])
        assert run.get("challenge") is not None, "Expected a timed challenge"
        if args.command == "timeout":
            assert args.difficulty == "normal", "Hard scene is reserved for wipe"
            target = datetime.fromisoformat(run["endsAt"].replace("Z", "+00:00"))
        else:
            night = int(args.command[-1])
            assert args.difficulty == "hard" or night == 1, "Normal scene only needs night1 and timeout"
            target = datetime.fromisoformat(scene["baseUtc"]).replace(hour=16, minute=0) + timedelta(days=night-1)
            current = datetime.fromisoformat(env.CLOCK.read_text())
            assert target - current <= timedelta(days=1, minutes=10), "Capture each earlier night before advancing"
        stamp(target)
        # Worker settles independently; its scan interval is one second.
        time.sleep(3)
        print("Clock advanced to " + target.isoformat() + "; refresh both apps (relogin if required)")
    data = state(scene)
    if args.command == "verify":
        accounts = json.loads((SCENE / "accounts.private.json").read_text(encoding="utf-8"))
        tokens = login(accounts)
        runs = [r for r in data["runs"] if str(r["Id"]) != scene["legacyRunId"]]
        assert len(runs) == 1, "Verify the first run before starting another"
        rid = runs[0]["Id"]
        before = state(scene)
        reports = [inv.request(f"raid-runs/{rid}/report", t) for t in tokens]
        for token, report in zip(tokens, reports):
            assert report["phase"] == "completed"
            assert report["reason"] == ("Timeout" if args.difficulty == "normal" else "Wipe")
            assert report["reward"]["experience"]["amount"] == report["myContribution"] * (1 if args.difficulty == "normal" else 2)
            for _ in range(3):
                assert inv.request(f"raid-runs/{rid}/report", token) == report
            assert inv.request(f'raid-runs/{scene["legacyRunId"]}/report', token).get("experiencePercent") is None
        assert state(scene) == before, "Repeated report reads changed the server ledger"
        data = dict(status="passed", manualStatus="pending", ledger=before, reports=reports,
            checks=["terminal reason", "contribution experience multiplier", "repeat report ledger stability", "legacy report readable"])
        save(SCENE / "verification.json", data)
    label = args.label if args.command == "capture" else args.command
    assert re.fullmatch(r"[a-zA-Z0-9_-]+", label), "Use a short checkpoint label"
    save(SCENE / (label + ".json"), data)
    print(json.dumps(dict(difficulty=args.difficulty, clock=env.CLOCK.read_text(),
        evidence=str(SCENE / (label + ".json")), manualStatus="pending"), ensure_ascii=False))


if __name__ == "__main__":
    main()
