"""#329: weekly report consistency, retry and measured latency with an isolated model server."""
import argparse
from datetime import datetime, timedelta, timezone
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import threading
import time
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

sys.dont_write_bytecode=True
# The checked-in copy lives in scripts/.
ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location("review357",ROOT/"scripts/test-review-concurrency.py")
shared=importlib.util.module_from_spec(spec)
spec.loader.exec_module(shared)
inv,db,check=shared.inv,shared.db,shared.check
OUT=ROOT/"artifacts/weekly-report-acceptance"
db.PROJECT="habitraid-weekly-acceptance-"+uuid4().hex[:8]
CASES,MEASUREMENTS,SAMPLES=[],[],[]


def settings():
    result={}
    path=ROOT/".env"
    if path.exists():
        for line in path.read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.lstrip().startswith("#"):
                key,value=line.split("=",1)
                result[key.strip()]=value.strip().strip('"').strip("'")
    return {key:os.environ.get(key,result.get(key,"")) for key in
        ("AGENT_API_KEY","AGENT_MODEL","AGENT_BASE_URL","AGENT_PROTOCOL")}


class Model(BaseHTTPRequestHandler):
    def log_message(self,*args):
        pass

    def do_POST(self):
        payload=json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        text=payload.get("input") or payload["messages"][-1]["content"]
        data=json.loads(text)
        habits=data["habits"]
        check(set(data)=={"habits"} and all(set(x)=={"code","target","completed","unit"}
              and x["unit"] in ("天","次") for x in habits),"Unexpected weekly model input or private fields")
        with self.server.lock:
            self.server.calls+=1
            call_number=self.server.calls
        if self.server.real and call_number>3:
            self.send_error(503,"Authorized experiment budget exhausted")
            return
        started=time.perf_counter()
        if self.server.real:
            cfg=self.server.configuration
            url=cfg["AGENT_BASE_URL"].rstrip("/")+self.path.removeprefix("/v1")
            req=Request(url,json.dumps(payload).encode(),{"Authorization":"Bearer "+cfg["AGENT_API_KEY"],"Content-Type":"application/json"})
            try:
                response=build_opener(ProxyHandler({})).open(req,timeout=60)
            except HTTPError as error:
                response=error
            with response:
                first=(time.perf_counter()-started)*1000
                raw=response.read()
                status=response.status
                complete=(time.perf_counter()-started)*1000
                data=json.loads(raw)
            self.server.metrics.append(dict(firstResponseMs=round(first,2),completeMs=round(complete,2),
                usage=data.get("usage"),httpStatus=status,inputBytes=len(text.encode()),sample=habits))
        else:
            check(self.server.release.wait(30),"Mock release timeout")
            advice={"advice":[]}
            for h in habits:
                # Count-based reviews can exceed seven per week, unlike a goal in days.
                target=h["target"] if h["completed"]>=h["target"] else (8 if h["unit"]=="次" else 2)
                row=dict(code="unknown" if self.server.fail else h["code"],text="尝试安排固定的完成时段。",
                         suggestedTarget=target)
                invalid=getattr(self.server,"invalid_target",None)
                if invalid=="missing":row.pop("suggestedTarget")
                elif invalid=="days" and h["unit"]=="天":row["suggestedTarget"]=8
                elif invalid=="count" and h["unit"]=="次":row["suggestedTarget"]=0
                advice["advice"].append(row)
            raw=json.dumps(dict(status="completed",output=[dict(type="message",content=[dict(type="output_text",text=json.dumps(advice))])])).encode()
            status=200
        self.send_response(status)
        self.send_header("Content-Type","application/json")
        self.send_header("Content-Length",str(len(raw)))
        self.end_headers()
        try:
            self.wfile.write(raw)
        except (BrokenPipeError,ConnectionResetError):
            pass


def wait_until(predicate):
    until=time.monotonic()+85
    while time.monotonic()<until:
        value=predicate()
        if value:
            return value
        time.sleep(.15)
    raise AssertionError("Weekly report did not finish")


def check_targets(report,expected):
    targets={h["habitId"]:h["target"] if h["completed"]>=h["target"] else (8 if h["unit"]=="次" else 2)
             for h in expected}
    check(len(report["advice"])==len(expected) and
          {row["habitId"]:row["suggestedTarget"] for row in report["advice"]}==targets,
          "Suggested targets are missing or mapped to the wrong habits")


def fixture(week,model):
    aid,a=inv.account()
    bid,b=inv.account()
    current=week+timedelta(days=7)
    live_path=f"weekly-reports/{current}"
    initial=inv.request(live_path,a)
    check(initial["status"]=="Live" and initial["statistics"]["habits"]==[] and not initial["advice"]
          and not initial["canRetry"],"New account should have live empty statistics")
    check(inv.request(live_path,a,400,method="POST")["errorCode"]=="invalid_report_week",
          "An unfinished week cannot be generated")
    inv.request(f"weekly-reports/{current+timedelta(days=7)}",a,400)
    inv.request(f"weekly-reports/{current+timedelta(days=7)}",a,400,method="POST")
    shared.SECRETS.extend([a,b])
    team=inv.team(a)
    inv.request("squad-invitations/join",b,201,dict(code=inv.create(team,a)["code"],requestId=str(uuid4())))
    expected=[]
    for method,target in (("count",3),("timed",2),("review",3),("count",4)):
        name="Sample "+str(len(expected)+1)
        hid=inv.request("habits",a,201,dict(name=name,requestId=str(uuid4())))["id"]
        extra=dict(weeklyTargetCount=target) if method=="review" else dict(weeklyTargetDays=target)
        if method=="count": extra["targetCount"]=1
        if method=="timed": extra["targetDurationSeconds"]=60
        plan=inv.request(f"habits/{hid}/check-in-plan",a,200,
            dict(requestId=str(uuid4()),expectedVersion=1,method=method,**extra),"PUT")
        completed=0
        if len(expected)==0:
            inv.request(f"habits/{hid}/check-ins",a,201,dict(requestId=str(uuid4()),planVersion=plan["version"],count=1))
            completed=1
        elif method=="timed":
            timer=inv.request(f"habits/{hid}/check-in-timers",a,201,dict(requestId=str(uuid4()),planVersion=plan["version"]))
            db.sql(f'''UPDATE "CheckInTimers" SET "StartedAtUtc"=now()-interval '70 seconds',
              "RunningSinceUtc"=now()-interval '61 seconds' WHERE "Id"='{timer['id']}';''')
            inv.request(f"habits/{hid}/check-ins",a,201,dict(requestId=str(uuid4()),planVersion=plan["version"],timerId=timer["id"]))
            completed=1
        elif method=="review":
            for _ in range(2):
                image=shared.reviews.upload(a)
                row=inv.request(f"habits/{hid}/review-submissions",a,201,
                    dict(requestId=str(uuid4()),squadId=team,reviewerIds=[bid],imageIds=[image],note="Private fixture note"))
                inv.request(f"review-submissions/{row['id']}/decisions",b,200,dict(decision="approve"))
            completed=2
        expected.append(dict(habitId=hid,name=name,target=target,unit="次" if method=="review" else "天",completed=completed))
    live=inv.request(live_path,a)
    check(live["status"]=="Live" and sorted(live["statistics"]["habits"],key=lambda h:h["habitId"])==
          sorted(expected,key=lambda h:h["habitId"]),"Current-week statistics did not reflect new records")
    check(inv.request(live_path,b)["statistics"]["habits"]==[],"Another account received the author's habits")
    inv.request("agent-settings",a,200,dict(model=model.configuration.get("AGENT_MODEL","fake-model"),
        baseUrl=f"http://host.docker.internal:{model.server_port}/v1",apiKey="local-model-test"),"PUT")
    check(inv.request(live_path,a,400,method="POST")["errorCode"]=="invalid_report_week" and
          inv.request(live_path,a)==live and model.calls==0,"Live statistics must remain read-only")
    check(db.sql('SELECT count(*) FROM "WeeklyReports"')=="0","Open-week read persisted a report")
    CASES.append("live-stats-fresh-isolated-and-never-cached")
    day=week+timedelta(days=1)
    since=week-timedelta(days=7)
    db.sql(f'''UPDATE "Habits" SET "CreatedAtUtc"='{since}T00:00:00Z' WHERE "AccountId"='{aid}';
      UPDATE "CheckInPlans" SET "CreatedAtUtc"='{since}T00:00:00Z' WHERE "HabitId" IN
        (SELECT "Id" FROM "Habits" WHERE "AccountId"='{aid}');
      UPDATE "DailyCheckIns" SET "CheckInDate"='{day}',"SubmittedAtUtc"='{day}T02:00:00Z' WHERE "AccountId"='{aid}';
      UPDATE "ReviewSubmissions" SET "WeekStart"='{week}',"EndExclusive"='{week+timedelta(days=7)}',
        "SubmittedAt"='{day}T01:00:00Z',"ApprovedAt"='{day}T02:00:00Z' WHERE "AccountId"='{aid}';''')
    return aid,a,b,expected


def run(model,real):
    current=datetime.now(timezone(timedelta(hours=8))).date()
    week=current-timedelta(days=current.weekday()+7)
    runs=3 if real else 1
    aid,a,b,expected=fixture(week,model)
    for index in range(runs):
        calls_before=model.calls
        if index:
            # Benchmark-only reset in the disposable DB: keep the identical
            # account, source records and anonymous input for all three calls.
            db.sql(f'''DELETE FROM "WeeklyReports" WHERE "AccountId"='{aid}' AND "WeekStart"='{week}';''')
        path=f"weekly-reports/{week}"
        unread=inv.request(path,a,404)
        check(unread["errorCode"]=="weekly_report_not_found" and
              sorted(unread["statistics"]["habits"],key=lambda h:h["habitId"])==
              sorted(expected,key=lambda h:h["habitId"]) and model.calls==calls_before,
              "Unrequested history must return statistics without generation")
        if not real:
            empty=inv.request(path,b,200,method="POST")
            check(empty["status"]=="Empty" and model.calls==calls_before,"Empty week called the model")
            CASES.append("empty-week-no-model-call")
        start=time.perf_counter()
        # Lose only the successful receipt. The next POST must reuse the report.
        from urllib.parse import urlsplit
        url=urlsplit(db.BASE_URL)
        conn=http.client.HTTPConnection(url.hostname,url.port,timeout=20)
        conn.request("POST","/api/v1/"+path,headers={"Authorization":"Bearer "+a})
        response=conn.getresponse()
        first_ms=(time.perf_counter()-start)*1000
        check(response.status==202,"Expected asynchronous acceptance")
        response.close()
        conn.close()
        check(inv.request(path,a,(200,202),method="POST")["status"] in ("Generating","Completed"),"Lost-receipt retry failed")
        if not real:
            wait_until(lambda:model.calls==calls_before+1)
            generating=inv.request(path,a)
            check(generating["status"]=="Generating","Mock generation gate ineffective")
            model.release.set()
        def finished():
            r=inv.request(path,a)
            return r if r["status"] in ("Completed","Failed") else None
        result=wait_until(finished)
        duration=(time.perf_counter()-start)*1000
        # Independent expected fixture includes zero progress, day counting and
        # two same-day approvals; SQL count confirms the valid source records.
        actual=sorted(result["statistics"]["habits"],key=lambda x:x["habitId"])
        check(actual==sorted(expected,key=lambda x:x["habitId"]),"Statistics differ from source fixture")
        sql_count=int(db.sql(f'''SELECT count(*) FROM "DailyCheckIns" WHERE "AccountId"='{aid}' AND "Status"='Valid';'''))
        check(sql_count==4,"Expected four real source check-ins")
        sql_completed=json.loads(db.sql(f'''SELECT json_object_agg(t."HabitId",t.completed) FROM
          (SELECT h."Id" AS "HabitId",CASE WHEN EXISTS(SELECT 1 FROM "CheckInPlans" p
            WHERE p."HabitId"=h."Id" AND p."Method"='Review')
            THEN (SELECT count(*) FROM "ReviewSubmissions" s WHERE s."HabitId"=h."Id" AND s."Status"='Approved'
              AND s."ApprovedAt">='{week}T00:00:00+08:00' AND s."ApprovedAt"<'{week+timedelta(days=7)}T00:00:00+08:00')
            ELSE (SELECT count(DISTINCT d."CheckInDate") FROM "DailyCheckIns" d WHERE d."HabitId"=h."Id"
              AND d."Status"='Valid' AND d."CheckInDate">='{week}' AND d."CheckInDate"<'{week+timedelta(days=7)}') END AS completed
           FROM "Habits" h WHERE h."AccountId"='{aid}')t;'''))
        check(all(sql_completed[x["habitId"]]==x["completed"] for x in expected),"SQL per-habit count differs from fixture")
        before=model.calls
        for _ in range(3):
            check(inv.request(path,a)==result,"Repeated GET changed result")
            if result["status"]=="Completed":
                check(inv.request(path,a,200,method="POST")==result,"Repeated POST changed result")
        check(model.calls==before,"Repeated read triggered a new model request")
        check(db.sql(f'''SELECT count(*) FROM "WeeklyReports" WHERE "AccountId"='{aid}' AND "WeekStart"='{week}';''')=="1","Retry created duplicate report")
        SAMPLES.append(dict(expected=expected,actual=actual,sourceCheckIns=sql_count,databaseCompleted=sql_completed))
        MEASUREMENTS.append(dict(sample=index+1,firstAcceptanceMs=round(first_ms,2),completedMs=round(duration,2),
            status=result["status"],modelCalls=model.calls-calls_before,statisticsDeviations=0))
        if not real:
            check(result["status"]=="Completed","Mock completion failed")
            check_targets(result,expected)
            CASES.extend(["lost-receipt-retry-single-report","source-statistics-count-timer-review-zero",
                          "completed-read-and-post-reuse-without-model-call"])
            previous=week-timedelta(days=7)
            model.fail=True
            failed_path=f"weekly-reports/{previous}"
            inv.request(failed_path,a,202,method="POST")
            failed=wait_until(lambda:(r if (r:=inv.request(failed_path,a))["status"]=="Failed" else None))
            check(failed["canRetry"] and not failed["advice"],"Invalid model advice did not preserve retryable statistics")
            model.fail=False
            for invalid in ("missing","days","count"):
                model.invalid_target=invalid
                inv.request(failed_path,a,202,method="POST")
                rejected=wait_until(lambda:(r if (r:=inv.request(failed_path,a))["status"]!="Generating" else None))
                check(rejected["status"]=="Failed" and rejected["canRetry"] and not rejected["advice"]
                      and rejected["statistics"]==failed["statistics"],f"Invalid {invalid} suggestion was accepted")
            model.invalid_target=None
            inv.request(failed_path,a,202,method="POST")
            retried=wait_until(lambda:(r if (r:=inv.request(failed_path,a))["status"]=="Completed" else None))
            check(retried["statistics"]==failed["statistics"],"Retry replaced frozen statistics")
            check_targets(retried,expected)
            check(db.sql(f'''SELECT count(*) FROM "WeeklyReports" WHERE "AccountId"='{aid}' AND "WeekStart"='{previous}';''')=="1","Failed retry duplicated report")
            CASES.append("invalid-output-retry-keeps-one-frozen-report")
        print("PASS weekly report sample "+str(index+1),flush=True)
    return aid,week+timedelta(days=7)


def verify_schedule(model,api,override,aid,week):
    """Enable scheduling only after the gated manual/retry tests have completed."""
    clock_dir=override.parent/"clock"
    clock_dir.mkdir()
    monday=datetime.combine(week+timedelta(days=7),datetime.min.time(),tzinfo=timezone(timedelta(hours=8)))

    def move_clock(stamp):
        temp=clock_dir/"next.txt"
        temp.write_text(stamp.astimezone(timezone.utc).isoformat(),encoding="utf-8")
        for attempt in range(100):
            try:
                temp.replace(clock_dir/"clock.txt")
                return
            except PermissionError:
                if attempt==99:raise
                time.sleep(.05)

    def start():
        db.start_api("--no-build")
        inv.wait_for_api()

    def status(start):
        return db.sql(f'''SELECT "Status" FROM "WeeklyReports"
            WHERE "AccountId"='{aid}' AND "WeekStart"='{start}';''')

    def wait_report(start,expected,calls):
        wait_until(lambda:status(start) in ("Completed","Failed"))
        check(status(start)==expected and model.calls==calls,
              f"Unexpected scheduled result for {start}: {status(start)}, calls={model.calls}")

    before=model.calls
    move_clock(monday-timedelta(seconds=1))
    api["environment"].update(Testing__ClockFile="/clock/clock.txt",Testing__DisableWeeklyReportSchedule="false")
    api["volumes"]=[dict(type="bind",source=str(clock_dir),target="/clock",read_only=True)]
    override.write_text(json.dumps(dict(services=dict(api=api))),encoding="utf-8")
    start()
    time.sleep(3)
    check(not status(week) and model.calls==before,"Scheduler ran before Shanghai Monday or repeated a completed week")
    # No weekly HTTP requests from here on. Only the background service can create these rows.
    move_clock(monday)
    wait_report(week,"Completed",before+1)
    db.compose("stop","api")
    start()
    time.sleep(3)
    check(status(week)=="Completed" and model.calls==before+1,"Restart regenerated completed advice")
    CASES.append("shanghai-monday-midnight-auto-generation-once-across-restart")
    model.fail=True
    move_clock(monday+timedelta(days=7))
    failed_week=week+timedelta(days=7)
    wait_report(failed_week,"Failed",before+2)
    db.compose("stop","api")
    model.fail=False
    start()
    time.sleep(4)
    check(status(failed_week)=="Failed" and model.calls==before+2,"Failed generation retried without user action")
    CASES.append("automatic-failure-requires-explicit-retry")
    db.compose("stop","api")
    move_clock(monday+timedelta(days=14))
    start()
    wait_report(week+timedelta(days=14),"Completed",before+3)
    check(status(failed_week)=="Failed","Catch-up retried an earlier failure")
    CASES.append("startup-catches-up-last-closed-week")
    print("PASS Shanghai Monday auto-generation, completed and failed restart safety, offline catch-up",flush=True)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api-image")
    parser.add_argument("--real",action="store_true",help="Use existing local Agent config for three compact-input experiments")
    args=parser.parse_args()
    global OUT
    if args.real: OUT=ROOT/"artifacts/weekly-report-real"
    OUT.mkdir(parents=True,exist_ok=True)
    cfg=settings() if args.real else {}
    if args.real:
        check(cfg["AGENT_API_KEY"] and cfg["AGENT_MODEL"],"Real experiment requires local Agent configuration")
        check(cfg["AGENT_BASE_URL"].rstrip("/")=="https://api.deepseek.com" and
              cfg["AGENT_MODEL"]=="deepseek-flash" and (cfg["AGENT_PROTOCOL"] or "responses")=="responses",
              "Real experiment differs from the explicitly approved endpoint/model/protocol")
    model=ThreadingHTTPServer(("0.0.0.0",0),Model)
    model.real=args.real
    model.configuration=cfg
    model.lock=threading.Lock()
    model.calls=0
    model.metrics=[]
    model.release=threading.Event()
    model.fail=False
    if args.real:model.release.set()
    threading.Thread(target=model.serve_forever,daemon=True).start()
    report=dict(issue=329,status="failed",real=args.real,startedAtUtc=datetime.now(timezone.utc).isoformat(),
        cases=CASES,measurements=MEASUREMENTS,samples=SAMPLES,modelMetrics=model.metrics,
        historicalReference=dict(completionSeconds=25,approximate=True,basis="Previously recorded single generation time",
            comparisonType="historical reference, not a controlled same-condition experiment"))
    if args.real:report.update(model=cfg["AGENT_MODEL"],protocol=cfg["AGENT_PROTOCOL"] or "responses")
    with TemporaryDirectory() as root:
        override=Path(root)/"compose.json"
        api=dict(environment=dict(ASPNETCORE_ENVIRONMENT="Testing",Testing__AgentProtocol="responses",
            Testing__DisableWeeklyReportSchedule="true",
            Testing__AgentGateway=f"http://host.docker.internal:{model.server_port}/v1"))
        if sys.platform.startswith("linux"):api["extra_hosts"]=["host.docker.internal:host-gateway"]
        if args.api_image:api["image"]=args.api_image
        override.write_text(json.dumps(dict(services=dict(api=api))),encoding="utf-8")
        def compose(*items,check=True,input_text=None):
            return subprocess.run(["docker","compose","--project-name",db.PROJECT,"-f","compose.yaml","-f","compose.data-model-test.yaml","-f",str(override),*items],
                cwd=ROOT,env=db.ENV,input=input_text,text=True,capture_output=True,check=check)
        db.compose=compose
        try:
            db.start_api("--no-build" if args.api_image else "--build")
            inv.wait_for_api()
            aid,week=run(model,args.real)
            if not args.real:verify_schedule(model,api,override,aid,week)
            report["status"]="passed"
        except Exception as error:
            report["error"]=shared.redact(str(error))
            raise
        finally:
            model.release.set()
            logs=db.compose("logs","--tail=100","--no-color",check=False)
            (OUT/"compose.log").write_text(shared.redact(logs.stdout+logs.stderr),encoding="utf-8")
            cleanup=db.compose("down","-v","--remove-orphans",check=False)
            report.update(cleanupExitCode=cleanup.returncode,modelCalls=model.calls,finishedAtUtc=datetime.now(timezone.utc).isoformat())
            if cleanup.returncode:report["status"]="failed"
            (OUT/"results.json").write_text(shared.redact(json.dumps(report,ensure_ascii=False,indent=2))+"\n",encoding="utf-8")
            model.shutdown()
            check(cleanup.returncode==0,"Cleanup failed")


if __name__=="__main__":main()
