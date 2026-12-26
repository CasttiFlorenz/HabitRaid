"""#342: real challenge damage, shield/support and inspiration comparisons with a fixed clock."""
import argparse
from datetime import datetime, timedelta, timezone
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import time
from uuid import uuid4

sys.dont_write_bytecode = True
spec = importlib.util.spec_from_file_location("privacy", Path(__file__).with_name("test-review-privacy.py"))
env = importlib.util.module_from_spec(spec)
spec.loader.exec_module(env)
db, inv, check = env.db, env.inv, env.check
OUT = db.ROOT / "artifacts/challenge-balance"
db.PROJECT = "habitraid-challenge-balance-" + uuid4().hex[:8]
CASES, NIGHTS, ATTACKS, REQUESTS = [], [], [], []


def passed(name):
    CASES.append(name)
    print("PASS " + name, flush=True)


def exercise(base):
    aid, a = inv.account()
    bid, b = inv.account()
    env.shared.SECRETS.extend([a, b])
    team = inv.team(a)
    bm = inv.request("squad-invitations/join", b, 201,
        dict(code=inv.create(team, a)["code"], requestId=str(uuid4())))["membershipId"]
    am = next(x["membershipId"] for x in inv.request(f"squads/{team}/members", a)["items"] if x["isMe"])
    option, = inv.request(f"squads/{team}/raid-options", a)
    emails=[inv.request("auth/me",token)["email"] for token in (a,b)]
    check({x["difficulty"]: x["nightDamage"] for x in option["challenges"]} == {"normal": 3, "hard": 8}, "Unexpected challenge parameters")
    def new_players():
        # New real level-one accounts prevent rewards from an earlier scenario
        # increasing HP/attack in a later fixed-16-HP comparison.
        nonlocal aid,a,bid,b,team,am,bm,emails
        aid,a=inv.account()
        bid,b=inv.account()
        env.shared.SECRETS.extend([a,b])
        team=inv.team(a)
        bm=inv.request("squad-invitations/join",b,201,
            dict(code=inv.create(team,a)["code"],requestId=str(uuid4())))["membershipId"]
        am=next(x["membershipId"] for x in inv.request(f"squads/{team}/members",a)["items"] if x["isMe"])
        emails=[inv.request("auth/me",token)["email"] for token in (a,b)]

    def advance(value):
        nonlocal a,b
        env.clock(value)
        # Access tokens last two hours; a simulated day must reauthenticate.
        tokens=[]
        for email in emails:
            for _ in range(65):
                login=inv.request("auth/login",expected=(200,429),payload=dict(email=email,password="ValidPass123"))
                if login:
                    tokens.append(login["accessToken"])
                    break
                time.sleep(1)
            else:
                raise AssertionError("Login remained rate limited")
        a,b=tokens
        env.shared.SECRETS.extend(tokens)

    def habit(token, name, complete=False):
        hid = inv.request("habits", token, 201, dict(name=name, requestId=str(uuid4())))["id"]
        plan = inv.request(f"habits/{hid}/check-in-plan", token, 200,
            dict(requestId=str(uuid4()), expectedVersion=1, method="count", targetCount=1, weeklyTargetDays=7), "PUT")
        if complete:
            inv.request(f"habits/{hid}/check-ins", token, 201,
                dict(requestId=str(uuid4()), planVersion=plan["version"], count=1))
        return hid

    def archive(token, hid):
        inv.request(f"habits/{hid}/archive", token, 200, method="POST")

    def battle(run, token=None):
        return inv.request(f"squads/{team}/raid-runs/{run}", token or a)

    def start(difficulty):
        p = inv.request(f"squads/{team}/raid-preparation", a, 200,
            dict(templateId=option["templateId"], templateVersion=option["templateVersion"],
                 participantMembershipIds=[am,bm], objective="timed-contribution", durationMinutes=4320, difficulty=difficulty), "PUT")
        key = dict(preparationId=p["preparationId"], version=p["version"])
        for token in (a,b):
            inv.request(f"squads/{team}/raid-preparation/participation", token, 200, key | dict(participating=True), "PUT")
        run = inv.request(f"squads/{team}/raid-preparation/start", a, 200, key)["runId"]
        state = battle(run)
        check(all(m["currentHp"] == m["maxHp"] == 16 for m in state["members"]), "Expected real level-one 16 HP")
        return run

    def action(run, token, kind, target=None):
        state = battle(run, token)
        payload = dict(requestId=str(uuid4()), expectedVersion=state["version"], kind=kind)
        if target:
            payload["targetMembershipId"] = target
        result = inv.request(f"squads/{team}/raid-runs/{run}/actions", token, 200, payload)
        replay = inv.request(f"squads/{team}/raid-runs/{run}/actions", token, 200, payload)
        check(replay == result, "Action replay changed receipt")
        REQUESTS.append(dict(runId=run, kind=kind, requestId=payload["requestId"], result=result))
        return result

    def end(run, at):
        advance(at + timedelta(days=3))
        battle(run)
        for _ in range(60):
            if inv.request(f"squads/{team}/raid-lobby", a)["phase"] == "none":
                return
            time.sleep(.2)
        raise AssertionError("Settlement did not release the next preparation")

    # Create real uncompleted habits for the zero/seven contrast, then archive
    # between scenarios. The clock only moves forward and all runs use real APIs.
    day = 0
    for difficulty, raw, expected in (("normal",3,10),("hard",8,0)):
        for missed in (0,7):
            at = base + timedelta(days=day)
            env.clock(at)
            new_players()
            habits = [habit(a, f"Uncompleted {i}") for i in range(missed)]
            run = start(difficulty)
            preview = battle(run)["myRisk"]["expectedDamage"]
            check(preview == raw, "Missed habit count changed fixed night preview")
            observed = []
            for night in (1,2):
                advance(at.replace(hour=16, minute=0) + timedelta(days=night-1))
                state = battle(run)
                hp = next(m["currentHp"] for m in state["members"] if m["isMe"])
                observed.append(hp)
            check(observed == ([13,10] if difficulty == "normal" else [8,0]), "Two-night HP mismatch")
            sql = json.loads(db.sql(f'''SELECT json_agg(t ORDER BY t."BusinessDate") FROM
                (SELECT "BusinessDate","RawDamage","Mitigated","HpBefore","HpAfter" FROM "RaidNightResults"
                 WHERE "RaidRunId"='{run}' AND "AccountId"='{aid}')t;'''))
            check(len(sql) == 2 and all(x["RawDamage"] == raw for x in sql) and sql[-1]["HpAfter"] == expected, "SQL night results mismatch")
            check(battle(run)["members"] == state["members"], "Reconnect repeated night damage")
            NIGHTS.append(dict(difficulty=difficulty, missed=missed, protection="none", initialHp=16,
                expected=[13,10] if difficulty == "normal" else [8,0], actual=observed, preview=preview, database=sql))
            for hid in habits:
                archive(a,hid)
            end(run,at)
            day += 4
        passed(difficulty + "-zero-and-seven-misses-two-nights")

    for difficulty, raw in (("normal",3),("hard",8)):
        for kind in ("defense","support"):
            at = base + timedelta(days=day)
            env.clock(at)
            new_players()
            funding = habit(a if kind == "defense" else b, "Fund protection", True)
            archive(a if kind == "defense" else b, funding)
            run = start(difficulty)
            if kind == "defense":
                receipt = action(run,a,"defense",am)
                check(receipt["shield"] == 4, "Real level-one defense must grant four shield")
            advance(at.replace(hour=16,minute=0))
            first = battle(run)
            hp1 = next(m["currentHp"] for m in first["members"] if m["isMe"])
            healed = 0
            if kind == "support":
                receipt = action(run,b,"support",am)
                healed = min(first["effects"]["support"],raw)
                check(receipt["healed"] == healed, "Healing credited more than real HP increment")
            advance(at.replace(hour=16,minute=0)+timedelta(days=1))
            second = battle(run)
            hp2 = next(m["currentHp"] for m in second["members"] if m["isMe"])
            expected1 = 16-max(0,raw-4) if kind == "defense" else 16-raw
            expected2 = max(0,expected1+healed-raw)
            check((hp1,hp2)==(expected1,expected2), "Protection comparison mismatch")
            NIGHTS.append(dict(difficulty=difficulty,missed=0,protection=kind,initialHp=16,
                expected=[expected1,expected2],actual=[hp1,hp2],healed=healed,shield=4 if kind=="defense" else 0))
            end(run,at)
            day += 4
        passed(difficulty + "-defense-and-support-effective-values")

    # Generate five real distinct completions. Archived funding on earlier dates
    # cannot add stacks today. Compare server previews and posted attack damage.
    for difficulty, expected in (("normal",[5,6,6,7,7,8]),("hard",[4,4,5,5,6,6])):
        at=base+timedelta(days=day)
        env.clock(at-timedelta(days=1))
        new_players()
        funding=[habit(a,f"Attack funds {i}",True) for i in range(6)]
        for hid in funding:
            archive(a,hid)
        advance(at)
        run=start(difficulty)
        actorStats=json.loads(db.sql(f'''SELECT json_build_object('level',"Level",'hp',"MaxHp",'attack',"Attack",'defense',"Defense")
            FROM "RaidCharacters" WHERE "RaidRunId"='{run}' AND "AccountId"='{aid}';'''))
        completed=[]
        for stacks in range(6):
            if stacks:
                completed.append(habit(a,f"Inspiration {stacks}",True))
            state=battle(run)
            own=state["challenge"]
            check(own["inspirationStacks"]==stacks and own["expectedAttack"]==expected[stacks], "Attack table differs from fixed expectation")
            receipt=action(run,a,"attack")
            check(receipt["damage"]==expected[stacks], "Preview and posted damage differ")
            ATTACKS.append(dict(difficulty=difficulty,stacks=stacks,stats=actorStats,
                expected=expected[stacks],preview=own["expectedAttack"],actual=receipt["damage"]))
        before=battle(run)["challenge"]
        peer=habit(b,"Peer completion",True)
        after=battle(run)["challenge"]
        check(before["inspirationStacks"]==after["inspirationStacks"]==5 and
              before["expectedAttack"]==after["expectedAttack"], "Teammate completion changed own damage")
        for hid in completed:
            archive(a,hid)
        archive(b,peer)
        end(run,at)
        day+=4
        passed(difficulty+"-zero-to-five-stacks-posted-damage-and-peer-isolation")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image")
    args=parser.parse_args()
    OUT.mkdir(parents=True,exist_ok=True)
    now=datetime.now(timezone.utc)
    base=(now+timedelta(days=2)).replace(hour=8,minute=0,second=0,microsecond=0)
    revision=subprocess.run(["git","rev-parse","HEAD"],cwd=db.ROOT,capture_output=True,text=True,check=True).stdout.strip()
    report=dict(issue=342,status="failed",revision=revision,apiImage=args.api_image,startedAtUtc=now.isoformat(),cases=CASES,nights=NIGHTS,attacks=ATTACKS,requests=REQUESTS)
    with TemporaryDirectory(prefix="habitraid-balance-") as root:
        directory=env.prepare_clock(root)
        env.clock(base)
        override=Path(root)/"compose.json"
        cfg=dict(services=dict(api=dict(environment=dict(ASPNETCORE_ENVIRONMENT="Testing",Testing__ClockFile="/clock/clock.txt"),
            volumes=[dict(type="bind",source=str(directory),target="/clock",read_only=True)])))
        if args.api_image:
            cfg["services"]["api"]["image"]=args.api_image
        override.write_text(json.dumps(cfg),encoding="utf-8")
        def compose(*items,check=True,input_text=None):
            return subprocess.run(["docker","compose","--project-name",db.PROJECT,"-f","compose.yaml","-f","compose.data-model-test.yaml","-f",str(override),*items],
                cwd=db.ROOT,env=db.ENV,input=input_text,text=True,capture_output=True,check=check)
        db.compose=compose
        try:
            db.start_api("--no-build" if args.api_image else "--build")
            inv.wait_for_api()
            exercise(base)
            report["status"]="passed"
        except Exception as error:
            report["error"]=env.shared.redact(str(error))
            raise
        finally:
            logs=db.compose("logs","--no-color","--tail=100",check=False)
            (OUT/"compose.log").write_text(env.shared.redact(logs.stdout+logs.stderr),encoding="utf-8")
            cleanup=db.compose("down","-v","--remove-orphans",check=False)
            report.update(cleanupExitCode=cleanup.returncode,finishedAtUtc=datetime.now(timezone.utc).isoformat())
            if cleanup.returncode:
                report["status"]="failed"
            (OUT/"results.json").write_text(env.shared.redact(json.dumps(report,ensure_ascii=False,indent=2))+"\n",encoding="utf-8")
            check(cleanup.returncode==0,"Cleanup failed")


if __name__=="__main__":
    main()
