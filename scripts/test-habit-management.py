"""Issue #115: habit management, migrations, visibility and concurrent deletion."""
import argparse
import time
from concurrent.futures import ThreadPoolExecutor
import importlib.util
import json
import os
import subprocess
import sys
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("database", ROOT / "scripts/test-data-model.py")
db = importlib.util.module_from_spec(spec)
spec.loader.exec_module(db)
db.PROJECT = f"habitraid-habit-test-{uuid4().hex[:8]}"
ARTIFACTS = ROOT / "artifacts/habit-management"
CASES = []
EVIDENCE = []


def check(value, message):
    if not value:
        raise AssertionError(message)


def passed(name):
    CASES.append(name)
    print("PASS " + name, flush=True)


def request(path, token=None, expected=200, payload=None, method=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = "Bearer " + token
    req = Request(db.BASE_URL + "/api/v1/" + path,
                  json.dumps(payload).encode() if payload is not None else None, headers, method=method)
    try:
        response = build_opener(ProxyHandler({})).open(req, timeout=15)
    except HTTPError as error:
        response = error
    with response:
        body = response.read().decode()
        check(response.status in (expected if isinstance(expected, tuple) else (expected,)), f"{path}: {response.status}, expected {expected}: {body}")
        if expected == 401:
            check(not body, "401 exposed data")
        parsed = json.loads(body) if body else None
        return (response.status, parsed) if isinstance(expected, tuple) else parsed


def account():
    data = dict(email=f"week-{uuid4().hex}@example.test", password="ValidPass123", code="042731")
    db.seed_code(data["email"], data["code"], write_sql=db.sql, key=db.ENV["RESEND_API_KEY"])
    aid = request("auth/register", expected=201, payload=data)["id"]
    return aid, request("auth/login", payload=data)["accessToken"]


def habit(token, name):
    return request("habits", token, 201, dict(name=name, requestId=str(uuid4())))["id"]


def save_plan(token, hid, version, target):
    return request(f"habits/{hid}/check-in-plan", token, payload=dict(requestId=str(uuid4()),
                   expectedVersion=version, method="count", weeklyTargetDays=target,
                   targetCount=10, unit="pages"), method="PUT")


def read(hid, token, anchor=None):
    return request(f"habits/{hid}/weekly-progress" + (f"?date={anchor}" if anchor else ""), token)



def details(hid, token):
    return request(f"habits/{hid}", token)


def patch(hid, token, fields, expected=200):
    return request(f"habits/{hid}", token, expected, fields, method="PATCH")


def action(hid, token, name, expected=200):
    return request(f"habits/{hid}/{name}", token, expected, method="POST")


def delete(hid, token, expected=204):
    return request(f"habits/{hid}?confirm=true", token, expected, method="DELETE")


def submit(hid, token, version=2, expected=201):
    return request(f"habits/{hid}/check-ins", token, expected,
        dict(requestId=str(uuid4()), planVersion=version, count=12, unit="pages"))


def snapshot(hid):
    values={}
    for table, column in (("Habits","Id"), ("CheckInPlans","HabitId"), ("DailyCheckIns","HabitId"),
                          ("CheckInTimers","HabitId"), ("AgentDrafts","HabitId"), ("AgentTasks","HabitId")):
        values[table]=json.loads(db.sql(f'''SELECT COALESCE(jsonb_agg(to_jsonb(t) ORDER BY t."Id"), '[]')
            FROM "{table}" t WHERE "{column}" = '{hid}';'''))
    return values


def no_orphans():
    for table in ("CheckInPlans","DailyCheckIns","CheckInTimers","AgentDrafts","AgentTasks"):
        check(db.sql(f'''SELECT count(*) FROM "{table}" d LEFT JOIN "Habits" h ON h."Id" = d."HabitId"
            WHERE h."Id" IS NULL;''')=="0", table+" orphaned")


def gate(hid, token, kind):
    """Sequence proves the first request holds the row lock before its competitor starts."""
    table="DailyCheckIns" if kind=="submit-first" else "Habits"
    event="INSERT" if kind=="submit-first" else "UPDATE" if kind=="archive-first" else "DELETE"
    row="NEW" if event!="DELETE" else "OLD"
    field="HabitId" if table=="DailyCheckIns" else "Id"
    db.sql(f'''CREATE SEQUENCE habit_test_gate;
        CREATE FUNCTION habit_test_gate() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
        IF {row}."{field}" = '{hid}' THEN PERFORM nextval('habit_test_gate'); PERFORM pg_sleep(2); END IF;
        RETURN {row}; END $$;
        CREATE TRIGGER habit_test_gate BEFORE {event} ON "{table}" FOR EACH ROW EXECUTE FUNCTION habit_test_gate();''')
    try:
        with ThreadPoolExecutor(max_workers=2) as pool:
            first=pool.submit(submit,hid,token,2,(201,404,409)) if kind=="submit-first" else (
                pool.submit(action,hid,token,"archive",(200,404)) if kind=="archive-first" else
                pool.submit(delete,hid,token,(204,409)))
            for _ in range(50):
                if db.sql('SELECT is_called FROM habit_test_gate;')=="t": break
                time.sleep(.02)
            else: raise AssertionError("First transaction never reached gate")
            second=pool.submit(delete,hid,token,(204,409)) if kind=="submit-first" else pool.submit(submit,hid,token,2,(201,404,409))
            result=(first.result(),second.result())
    finally:
        db.sql(f'''DROP TRIGGER habit_test_gate ON "{table}"; DROP FUNCTION habit_test_gate(); DROP SEQUENCE habit_test_gate;''')
    EVIDENCE.append(dict(case=kind, responses=result, after=snapshot(hid)))
    no_orphans()
    return result


def checks():
    aid, owner=account()
    _, other=account()
    legacy=habit(owner,"Legacy reading")
    save_plan(owner,legacy,1,3)
    old=submit(legacy,owner)
    before=snapshot(legacy)
    db.compose("stop","api")
    db.sql('''ALTER TABLE "Habits" DROP COLUMN "Visibility" CASCADE;
        ALTER TABLE "DailyCheckIns" DROP COLUMN "Visibility" CASCADE;
        DELETE FROM "__EFMigrationsHistory" WHERE "MigrationId" LIKE '%_AddHabitManagementVisibility';''')
    db.start_api("--no-build")
    db.wait_for_api()
    check(snapshot(legacy)==before,"Upgrade changed legacy data or IDs")
    check(details(legacy,owner)["visibility"]=="private","Legacy default visibility")
    check(request(f'check-ins/{old["id"]}',owner)["checkIn"]["visibility"]=="private","Legacy check-in default")
    passed("empty-and-existing-database-migration-preserves-ids-and-defaults")
    hid=habit(owner,"Manage this habit")
    d=details(hid,owner)
    check(d["status"]=="Active" and d["visibility"]=="private" and d["currentPlan"]["version"]==1,"Initial detail")
    for token, status in ((None,401),("bad-token",401),(other,404)):
        request(f"habits/{hid}",token,status)
        patch(hid,token,{"name":"Other name"},status)
        action(hid,token,"archive",status)
        action(hid,token,"restore",status)
        delete(hid,token,status)
    passed("detail-and-all-management-operations-enforce-owner")
    for fields in ({}, {"name":None}, {"name":7}, {"name":"a"}, {"name":"x"*101}, {"name":"ab\0cd"},
                   {"visibility":"public"}, {"visibility":None}, {"name":"Valid rename","visibility":"bad"}):
        before=snapshot(hid)
        patch(hid,owner,fields,400)
        check(snapshot(hid)==before,"Invalid PATCH partially saved")
    check(patch(hid,owner,{"name":"  阅读 daily  "})["name"]=="阅读 daily","Trimmed rename")
    check(patch(hid,owner,{"name":"📚🏃"})["name"]=="📚🏃","Unicode characters")
    check(patch(hid,owner,{"name":"阅"*100})["name"]=="阅"*100,"100 character Chinese boundary")
    for value in ("private","summary","detail"):
        check(patch(hid,owner,{"visibility":value})["visibility"]==value,"Visibility write")
        check(details(hid,owner)["visibility"]==value,"Visibility read back")
        request(f"habits/{hid}",other,404)
    passed("rename-validation-unicode-and-three-visibility-levels")
    patch(legacy,owner,{"visibility":"detail"})
    check(request(f'check-ins/{old["id"]}',owner)["checkIn"]["visibility"]=="private","Old privacy overwritten")
    vh=habit(owner,"Summary snapshot")
    save_plan(owner,vh,1,3)
    patch(vh,owner,{"visibility":"summary"})
    record=submit(vh,owner)
    check(record["visibility"]=="summary","New snapshot missing")
    patch(vh,owner,{"visibility":"detail"})
    check(request(f'check-ins/{record["id"]}',owner)["checkIn"]["visibility"]=="summary","Historical snapshot overwritten")
    passed("old-and-new-checkins-retain-creation-visibility")
    save_plan(owner,hid,1,3)
    before=snapshot(hid)
    archived=action(hid,owner,"archive")
    check(archived["status"]=="Archived" and action(hid,owner,"archive")==archived,"Idempotent archive")
    check(hid not in [h["id"] for h in request("habits",owner)],"Archived habit leaked into active list")
    check(hid in [h["id"] for h in request("habits/archived",owner)],"Archived list missing habit")
    check(request("habits/archived",other)==[],"Other account archive leak")
    submit(hid,owner,expected=409)
    request(f"habits/{hid}/check-in-plan",owner)
    save_input=dict(requestId=str(uuid4()),expectedVersion=2,weeklyTargetDays=3,method="count",targetCount=10,unit="pages")
    request(f"habits/{hid}/check-in-plan",owner,409,save_input,method="PUT")
    check(action(hid,owner,"restore")["status"]=="Active","Restore failed")
    action(hid,owner,"restore")
    check(hid in [h["id"] for h in request("habits",owner)],"Restored habit missing")
    check(snapshot(hid)["CheckInPlans"]==before["CheckInPlans"],"Archive changed plans")
    passed("archive-lists-write-protection-and-idempotent-recovery")
    for withdrawn in (False,True):
        if withdrawn: db.sql(f'''UPDATE "DailyCheckIns" SET "Status" = 'Withdrawn' WHERE "Id" = '{old["id"]}';''')
        frozen=snapshot(legacy)
        check(delete(legacy,owner,409)["errorCode"]=="habit_has_history","History not protected")
        check(snapshot(legacy)==frozen,"Rejected deletion changed history")
    action(legacy,owner,"archive")
    action(legacy,owner,"restore")
    check(request(f'check-ins/{old["id"]}',owner)["plan"]["version"]==2,"Historical plan missing")
    passed("valid-and-withdrawn-history-preserved-after-archive-and-restore")
    timer_habit=habit(owner,"Timer configuration")
    request(f"habits/{timer_habit}/check-in-plan",owner,payload=dict(requestId=str(uuid4()),expectedVersion=1,
        method="timed",weeklyTargetDays=3,targetDurationSeconds=60),method="PUT")
    timer=request(f"habits/{timer_habit}/check-in-timers",owner,201,dict(requestId=str(uuid4()),planVersion=2))
    action(timer_habit,owner,"archive")
    check(db.sql(f'''SELECT "Status" FROM "CheckInTimers" WHERE "Id" = '{timer["id"]}';''')=="Expired","Archive timer kept running")
    request(f"habits/{timer_habit}/check-in-timers",owner,404,method="GET")
    action(timer_habit,owner,"restore")
    request(f"habits/{timer_habit}/check-in-timers/{timer['id']}",owner,409,
        dict(action="resume",stateVersion=2),method="PATCH")
    passed("archive-expires-timers-without-resuming-archived-time")
    draft,task=str(uuid4()),str(uuid4())
    db.sql(f'''INSERT INTO "AgentDrafts" ("Id","AccountId","HabitId","RequestId","Version","Status","HabitVersion","RuleVersion","RecommendationJson","CreatedAtUtc")
        VALUES ('{draft}','{aid}','{timer_habit}','{uuid4()}',1,'PendingConfirmation',2,1,'{{}}',now());
        INSERT INTO "AgentTasks" ("Id","AccountId","HabitId","RequestId","InputHash","Status","DraftId","CreatedAtUtc")
        VALUES ('{task}','{aid}','{timer_habit}','{uuid4()}','fixture','Completed','{draft}',now());
        CREATE TABLE "HabitSchedules" ("HabitId" uuid NOT NULL REFERENCES "Habits"("Id") ON DELETE RESTRICT);
        INSERT INTO "HabitSchedules" VALUES ('{timer_habit}');''')
    request(f"habits/{timer_habit}",owner,400,method="DELETE")
    before=snapshot(timer_habit)
    db.sql('''CREATE FUNCTION habit_test_fail_delete() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN RAISE EXCEPTION 'intentional_delete_failure'; END $$;
        CREATE TRIGGER habit_test_fail_delete BEFORE DELETE ON "Habits" FOR EACH ROW EXECUTE FUNCTION habit_test_fail_delete();''')
    try:
        delete(timer_habit,owner,500)
        check(snapshot(timer_habit)==before,"Delete failure left partial configuration")
        check(db.sql(f'''SELECT count(*) FROM "HabitSchedules" WHERE "HabitId" = '{timer_habit}';''')=="1","Legacy config partly deleted")
    finally:
        db.sql('DROP TRIGGER habit_test_fail_delete ON "Habits"; DROP FUNCTION habit_test_fail_delete();')
    EVIDENCE.append(dict(case="delete-failure-rollback",before=before,after=snapshot(timer_habit)))
    delete(timer_habit,owner)
    check(all(not entries for entries in snapshot(timer_habit).values()),"Configuration not fully removed")
    check(db.sql(f'''SELECT count(*) FROM "HabitSchedules" WHERE "HabitId" = '{timer_habit}';''')=="0","Legacy schedule remained")
    passed("confirmed-deletion-cleans-all-configs-and-failure-rolls-back")
    running=habit(owner,"Running draft protection")
    db.sql(f'''INSERT INTO "AgentTasks" ("Id","AccountId","HabitId","RequestId","InputHash","Status","CreatedAtUtc")
        VALUES ('{uuid4()}','{aid}','{running}','{uuid4()}','fixture','Running',now());''')
    check(delete(running,owner,409)["errorCode"]=="habit_generation_in_progress","Active task removed")
    db.sql(f'''UPDATE "AgentTasks" SET "Status" = 'Completed' WHERE "HabitId" = '{running}';''')
    delete(running,owner)
    passed("running-agent-generation-protects-delete")
    for kind in ("submit-first","delete-first","archive-first"):
        concurrent=habit(owner,"Concurrent " + kind)
        save_plan(owner,concurrent,1,3)
        first,second=gate(concurrent,owner,kind)
        codes=(first[0],second[0])
        check(codes=={"submit-first":(201,409),"delete-first":(204,404),"archive-first":(200,409)}[kind],f"Unexpected race {kind}: {codes}")
        if kind=="archive-first":
            check(details(concurrent,owner)["status"]=="Archived" and not snapshot(concurrent)["DailyCheckIns"],"Archived submission persisted")
    passed("forced-overlap-delete-submit-both-orders-and-archive-submit")
    no_orphans()
    request("auth/logout",owner,204,method="POST")
    request(f"habits/{hid}",owner,401)
    passed("logout-invalidates-management-access")
    env={**os.environ,**db.ENV,"COMPOSE_PROJECT_NAME":db.PROJECT,"HABITRAID_TEST_URL":db.BASE_URL}
    for script in ("test-habits.py","test-checkins.py"):
        subprocess.run([sys.executable,str(ROOT/"scripts"/script)],cwd=ROOT,env=env,check=True)
    passed("existing-creation-and-checkin-regressions")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image", help="Use a locally compiled API image instead of building deploy/Dockerfile")
    args = parser.parse_args()
    ARTIFACTS.mkdir(parents=True, exist_ok=True)
    if args.api_image:
        override = ARTIFACTS / "local-image.json"
        override.write_text(json.dumps({"services": {"api": {"image": args.api_image}}}))
        def compose(*items, check=True, input_text=None):
            items = [i for i in items if i != "--build"]
            if items and items[0] == "up":
                items.insert(1, "--no-build")
            return subprocess.run(["docker", "compose", "--project-name", db.PROJECT,
                "-f", "compose.yaml", "-f", "compose.data-model-test.yaml", "-f", str(override), *items],
                cwd=ROOT, env=db.ENV, input=input_text, text=True, capture_output=True, check=check)
        db.compose = compose
    report = dict(issue=115, project=db.PROJECT, status="failed", cases=CASES, apiImage=args.api_image,
                  startedAtUtc=datetime.now(timezone.utc).isoformat())
    try:
        db.start_api("--build")
        db.wait_for_api()
        checks()
        report["status"] = "passed"
    except Exception as error:
        report["error"] = str(error)
        if getattr(error, "stdout", None):
            (ARTIFACTS / "build.log").write_text(error.stdout, encoding="utf-8")
        raise
    finally:
        logs = db.compose("logs", "--no-color", check=False)
        (ARTIFACTS / "compose.log").write_text(logs.stdout + logs.stderr, encoding="utf-8")
        cleanup = db.compose("down", "-v", "--remove-orphans", check=False)
        report["cleanupExitCode"] = cleanup.returncode
        report["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
        if cleanup.returncode:
            report["status"] = "failed"
        (ARTIFACTS / "results.json").write_text(json.dumps(report, indent=2)+'\n', encoding="utf-8")
        (ARTIFACTS / "database-comparison.json").write_text(json.dumps(EVIDENCE, indent=2)+'\n', encoding="utf-8")
        check(cleanup.returncode == 0, "Test resource cleanup failed")
    print(f"Issue #115: {len(CASES)} integration groups passed.", flush=True)


if __name__ == "__main__":
    main()
