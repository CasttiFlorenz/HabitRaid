"""Issue #118 backend: active capacity and persisted local reminder settings."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import time
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("habit_tests", ROOT / "scripts/test-habit-management.py")
t = importlib.util.module_from_spec(spec)
spec.loader.exec_module(t)
db, request, check = t.db, t.request, t.check
db.PROJECT = "habitraid-limit-test-" + uuid4().hex[:8]
ARTIFACTS = ROOT / "artifacts/habit-limits-reminders"
CASES, EVIDENCE = [], []


def passed(name, **values):
    CASES.append(name)
    EVIDENCE.append(dict(case=name, **values))
    print("PASS " + name, flush=True)


def create(token, body=None, expected=201):
    return request("habits", token, expected, body or dict(name="Read daily", requestId=str(uuid4())))


def count(aid, token, expected):
    result = request("habits/summary", token)
    actual = int(db.sql(f'''SELECT count(*) FROM "Habits" WHERE "AccountId"='{aid}' AND "Status"='Active';'''))
    check(result == dict(activeCount=expected, activeLimit=20) and actual == expected, "Summary/SQL mismatch")
    return result


def action(hid, token, name, expected=200):
    return request(f"habits/{hid}/{name}", token, expected, method="POST")


def reminder(hid, token, body=None, expected=200):
    return request(f"habits/{hid}/reminder", token, expected, body, method="PUT" if body is not None else "GET")


def archive_one(token):
    hid = request("habits", token)[-1]["id"]
    action(hid, token, "archive")
    return hid


def records(aid):
    return db.sql(f'''SELECT json_build_array(
        (SELECT json_agg(h ORDER BY h."Id") FROM "Habits" h WHERE h."AccountId"='{aid}'),
        (SELECT json_agg(p ORDER BY p."Id") FROM "CheckInPlans" p JOIN "Habits" h ON h."Id"=p."HabitId"
            WHERE h."AccountId"='{aid}'));''')


def overlap(aid, event, first_call, second_call):
    """A sequence proves the first capacity/reminder write holds its account lock."""
    gate = "limit_gate_" + uuid4().hex
    db.sql(f'''CREATE SEQUENCE {gate};
        CREATE FUNCTION {gate}() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
        IF NEW."AccountId"='{aid}' THEN PERFORM nextval('{gate}'); PERFORM pg_sleep(3); END IF;
        RETURN NEW; END $$;
        CREATE TRIGGER {gate} BEFORE {event} ON "Habits" FOR EACH ROW EXECUTE FUNCTION {gate}();''')
    try:
        with ThreadPoolExecutor(max_workers=2) as pool:
            first = pool.submit(first_call)
            for _ in range(80):
                if db.sql(f"SELECT is_called FROM {gate};") == "t":
                    break
                check(not first.done(), "First request completed without reaching concurrency gate")
                time.sleep(.025)
            else:
                raise AssertionError("Concurrency gate was not reached")
            second = pool.submit(second_call)
            return first.result(), second.result()
    finally:
        db.sql(f'''DROP TRIGGER {gate} ON "Habits"; DROP FUNCTION {gate}(); DROP SEQUENCE {gate};''')


def reconnect():
    address = db.compose("port", "api", "8080").stdout.strip()
    check(address.startswith("127.0.0.1:"), "API port was not loopback")
    db.BASE_URL = "http://" + address
    db.wait_for_api()


def checks():
    aid, owner = t.account()
    bid, other = t.account()
    count(aid, owner, 0)
    body = dict(name="Original habit", requestId=str(uuid4()))
    original = create(owner, body)
    hid = original["id"]
    frozen = t.snapshot(hid)
    # Simulate the previous deployed schema, then exercise the new migration's real Up.
    db.compose("stop", "api")
    db.sql('''ALTER TABLE "Habits" DROP CONSTRAINT "CK_Habits_Reminder";
        ALTER TABLE "Habits" DROP COLUMN "ReminderEnabled", DROP COLUMN "ReminderTime";
        DELETE FROM "__EFMigrationsHistory" WHERE "MigrationId" LIKE '%_AddHabitReminders';''')
    db.start_api("--no-build")
    db.wait_for_api()
    check(t.snapshot(hid) == frozen and reminder(hid, owner) == dict(enabled=False, time=None), "Upgrade changed existing data")
    passed("empty-and-existing-habit-upgrade-defaults-and-identity")

    for token in (None, "invalid-token"):
        request("habits/summary", token, 401)
        reminder(hid, token, expected=401)
        reminder(hid, token, dict(enabled=True, time="08:30"), 401)
    reminder(hid, other, expected=404)
    reminder(hid, other, dict(enabled=True, time="08:30"), 404)
    reminder(str(uuid4()), owner, expected=404)
    check(request(f"habits/summary?accountId={aid}", other) == dict(activeCount=0, activeLimit=20), "Summary account isolation")
    passed("summary-and-reminders-require-owner-session")

    for _ in range(19):
        create(owner)
    count(aid, owner, 20)
    frozen = records(aid)
    error = create(owner, expected=409)
    check(error["errorCode"] == "active_habit_limit_reached" and records(aid) == frozen, "21st habit persisted")
    check(create(owner, body) == original, "Create replay failed at capacity")
    check(create(owner, {**body, "name":"Changed name"}, 409)["errorCode"] == "habit_request_conflict", "Changed replay should conflict")
    check(all(set(row) == {"id", "name"} for row in request("habits", owner)), "List compatibility changed")
    passed("20-allowed-21-rejected-no-partial-plan-and-idempotent-replay", summary=count(aid,owner,20))

    action(hid, owner, "archive")
    count(aid, owner, 19)
    action(hid, owner, "restore")
    action(hid, owner, "restore")
    count(aid, owner, 20)
    action(hid, owner, "archive")
    create(owner)
    frozen = records(aid)
    check(action(hid, owner, "restore",409)["errorCode"] == "active_habit_limit_reached" and records(aid)==frozen,
          "Restore at capacity changed state")
    archived = archive_one(owner)
    count(aid,owner,19)
    passed("archive-frees-slot-restore-checks-limit-and-is-idempotent")

    results = overlap(aid,"INSERT",lambda:create(owner,expected=(201,409)),lambda:create(owner,expected=(201,409)))
    check([r[0] for r in results]==[201,409], "Concurrent creation crossed limit")
    count(aid,owner,20)
    passed("concurrent-create-only-one-slot", statuses=[r[0] for r in results], gateReached=True)

    archive_one(owner)
    results = overlap(aid,"UPDATE",lambda:action(hid,owner,"restore",(200,409)),
                      lambda:action(archived,owner,"restore",(200,409)))
    check([r[0] for r in results]==[200,409], "Concurrent recovery crossed limit")
    count(aid,owner,20)
    passed("concurrent-restore-only-one-slot", statuses=[r[0] for r in results], gateReached=True)

    archive_one(owner)
    results = overlap(aid,"INSERT",lambda:create(owner,expected=(201,409)),
                      lambda:action(archived,owner,"restore",(200,409)))
    check([r[0] for r in results]==[201,409], "Mixed create-first crossed limit")
    count(aid,owner,20)
    archive_one(owner)
    results2 = overlap(aid,"UPDATE",lambda:action(archived,owner,"restore",(200,409)),
                       lambda:create(owner,expected=(201,409)))
    check([r[0] for r in results2]==[200,409], "Mixed restore-first crossed limit")
    count(aid,owner,20)
    passed("mixed-create-restore-both-orders-share-account-capacity", statuses=[[r[0] for r in values] for values in (results,results2)], gateReached=True)

    rhid = create(other)["id"]
    count(bid, other, 1)
    count(aid, owner, 20)
    passed("active-count-and-capacity-isolated-by-account")
    check(reminder(rhid,other)==dict(enabled=False,time=None), "Default reminder")
    for bad in ({},{"enabled":None},{"enabled":True},{"enabled":True,"time":None},
                {"enabled":False,"time":"24:00"},{"enabled":True,"time":"7:30"},
                {"enabled":True,"time":"12:60"},{"enabled":True,"time":"08:30\n"},
                {"enabled":True,"time":"０８:３０"},{"enabled":"yes","time":"08:30"}):
        frozen=t.snapshot(rhid)
        reminder(rhid,other,bad,400)
        check(t.snapshot(rhid)==frozen,"Invalid reminder partially persisted")
    for sql in ('"ReminderEnabled"=true,"ReminderTime"=NULL', '\"ReminderTime\"=\'24:00\''):
        db.sql(f'''UPDATE "Habits" SET {sql} WHERE "Id"='{rhid}';''',expected_error="CK_Habits_Reminder")
    passed("reminder-defaults-time-format-and-database-constraints")

    setting=dict(enabled=True,time="23:59")
    check(reminder(rhid,other,setting)==setting and reminder(rhid,other)==setting,"Reminder write/read")
    db.compose("up","-d","--no-build","--no-deps","--force-recreate","api")
    reconnect()
    check(reminder(rhid,other)==setting,"Reminder did not survive API recreation")
    # Simulate reopening a client with a fresh session as well as a fresh API process.
    request("auth/logout",other,204,method="POST")
    reminder(rhid,other,expected=401)
    other=request("auth/login",payload=dict(email=db.sql(f'''SELECT "Email" FROM "Accounts" WHERE "Id"='{bid}';'''),password="ValidPass123"))["accessToken"]
    check(reminder(rhid,other)==setting,"Reopening client lost settings")
    passed("reminder-survives-container-recreation-and-client-relogin", response=setting)

    t.save_plan(other,rhid,1,3)
    t.submit(rhid,other)
    week=request(f"habits/{rhid}/weekly-progress",other)
    frozen=t.snapshot(rhid)
    for value in (dict(enabled=False,time="23:59"),dict(enabled=True,time="00:00"),dict(enabled=False,time=None)):
        check(reminder(rhid,other,value)==value and reminder(rhid,other)==value,"Reminder toggle/readback")
    after=t.snapshot(rhid)
    check({k:v for k,v in frozen.items() if k!="Habits"}=={k:v for k,v in after.items() if k!="Habits"},"Reminder generated tasks or changed plans/checkins")
    check(request(f"habits/{rhid}/weekly-progress",other)==week and week["achievedDays"]==1,"Reminder affected weekly progress")
    passed("disable-reminder-no-tasks-or-progress-changes", week=week)

    reminder(rhid,other,dict(enabled=True,time="08:30"))
    action(rhid,other,"archive")
    check(reminder(rhid,other)==dict(enabled=False,time="08:30"),"Archive left reminder enabled")
    reminder(rhid,other,dict(enabled=True,time="08:30"),409)
    check(reminder(rhid,other)==dict(enabled=False,time="08:30"),"Archived reminder re-enabled")
    action(rhid,other,"restore")
    check(reminder(rhid,other)==dict(enabled=False,time="08:30"),"Restore re-enabled reminders")
    passed("archive-disables-reminder-and-restore-keeps-it-disabled")

    results=overlap(bid,"UPDATE",lambda:reminder(rhid,other,dict(enabled=True,time="08:30"),(200,409)),
                    lambda:action(rhid,other,"archive",(200,409)))
    check([r[0] for r in results]==[200,200] and reminder(rhid,other)["enabled"] is False,"Enable/archive race")
    action(rhid,other,"restore")
    results2=overlap(bid,"UPDATE",lambda:action(rhid,other,"archive",(200,409)),
                     lambda:reminder(rhid,other,dict(enabled=True,time="08:30"),(200,409)))
    check([r[0] for r in results2]==[200,409] and reminder(rhid,other)["enabled"] is False,"Archive/enable race")
    passed("concurrent-archive-and-enable-both-orders-end-disabled", gateReached=True)

    empty=create(other)["id"]
    reminder(empty,other,dict(enabled=True,time="09:00"))
    request(f"habits/{empty}?confirm=true",other,204,method="DELETE")
    reminder(empty,other,expected=404)
    check(db.sql('''SELECT count(*) FROM "CheckInPlans" p LEFT JOIN "Habits" h ON h."Id"=p."HabitId" WHERE h."Id" IS NULL;''')=="0","Orphan plan")
    passed("deleted-habit-reminder-unavailable-and-no-orphan-plans")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image",help="Use a locally compiled candidate API image")
    args=parser.parse_args()
    ARTIFACTS.mkdir(parents=True,exist_ok=True)
    if args.api_image:
        override=ARTIFACTS/"local-image.json"
        override.write_text(json.dumps({"services":{"api":{"image":args.api_image}}}))
        def compose(*items,check=True,input_text=None):
            items=[item for item in items if item!="--build"]
            if items and items[0]=="up":items.insert(1,"--no-build")
            return subprocess.run(["docker","compose","--project-name",db.PROJECT,"-f","compose.yaml",
                "-f","compose.data-model-test.yaml","-f",str(override),*items],cwd=ROOT,env=db.ENV,
                input=input_text,text=True,capture_output=True,check=check)
        db.compose=compose
    report=dict(issue=118,project=db.PROJECT,status="failed",cases=CASES,apiImage=args.api_image,
                startedAtUtc=datetime.now(timezone.utc).isoformat())
    try:
        db.start_api("--build")
        db.wait_for_api()
        checks()
        report["status"]="passed"
    except Exception as error:
        report["error"]=str(error)
        if getattr(error,"stdout",None):(ARTIFACTS/"build.log").write_text(error.stdout,encoding="utf-8")
        raise
    finally:
        logs=db.compose("logs","--no-color",check=False)
        (ARTIFACTS/"compose.log").write_text(logs.stdout+logs.stderr,encoding="utf-8")
        cleanup=db.compose("down","-v","--remove-orphans",check=False)
        report["cleanupExitCode"]=cleanup.returncode
        report["finishedAtUtc"]=datetime.now(timezone.utc).isoformat()
        if cleanup.returncode:report["status"]="failed"
        (ARTIFACTS/"results.json").write_text(json.dumps(report,indent=2)+'\n',encoding="utf-8")
        (ARTIFACTS/"database-comparison.json").write_text(json.dumps(EVIDENCE,indent=2)+'\n',encoding="utf-8")
        check(cleanup.returncode==0,"Test cleanup failed")
    print(f"Issue #118 backend: {len(CASES)} integration groups passed.",flush=True)


if __name__=="__main__":
    main()
