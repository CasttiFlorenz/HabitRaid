"""#239: Android ViewModel end/report navigation and durable notice contract against real HTTP.

Frozen settlement inputs are fixtures; actual worker grants and HTTP acknowledgments run normally.
"""
import importlib.util,json,os,subprocess,sys,time
from pathlib import Path
from uuid import uuid4
sys.dont_write_bytecode=True
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'artifacts/raid-report-239'
def load(name,path):
    spec=importlib.util.spec_from_file_location(name,path);module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module);return module
inv=load('report_inv',ROOT/'scripts/test-squad-invitations.py')
settlement=load('report_fixtures',ROOT/'scripts/test-raid-settlement.py')
db=inv.db;db.PROJECT='habitraid-report-ui-'+uuid4().hex[:8];settlement.db=db

def main():
    OUT.mkdir(parents=True,exist_ok=True);pending=OUT/'pending.txt'
    if pending.exists():pending.unlink()
    report=dict(status='failed',issue=239);process=None
    try:
        db.start_api('--build');db.wait_for_api();print('Disposable API ready',flush=True)
        aid,a=inv.account();bid,b=inv.account();cid,c=inv.account();q=inv.request
        squad=inv.team(a);q('squad-invitations/join',b,201,dict(code=inv.create(squad,a)['code'],requestId=str(uuid4())))
        db.sql('ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "Report239Hold" CHECK (false) NOT VALID;')
        # Stage losses before victory so the lobby's latest original run is the victory.
        losses=[]
        for reason,hp in [('Wipe',0),('Timeout',8)]:
            run=settlement.stage(squad,aid,bid);losses.append(run)
            db.sql(f'''UPDATE "RaidSettlements" SET "Reason"='{reason}',"FinalBossHp"=6 WHERE "RaidRunId"='{run}';
                UPDATE "RaidSettlementContributions" SET "FinalHp"={hp} WHERE "RaidRunId"='{run}';''')
        run=settlement.stage(squad,aid,bid)
        db.sql(f'''UPDATE "RaidCharacters" SET "CurrentHp"=0,"Alive"=false WHERE "RaidRunId"='{run}' AND "AccountId"='{bid}';
            UPDATE "RaidSettlementContributions" SET "FinalHp"=0 WHERE "RaidRunId"='{run}' AND "AccountId"='{bid}';''')
        def email(account):return db.sql(f'''SELECT "Email" FROM "Accounts" WHERE "Id"='{account}';''')
        env=dict(os.environ,HABITRAID_REPORT_ACCEPTANCE='1',HABITRAID_REPORT_BASE=db.BASE_URL+'/',HABITRAID_REPORT_LEADER=email(aid),HABITRAID_REPORT_MEMBER=email(bid),HABITRAID_REPORT_OUTSIDER=email(cid),HABITRAID_REPORT_SQUAD=squad,HABITRAID_REPORT_RUN=run,HABITRAID_REPORT_WIPE=losses[0],HABITRAID_REPORT_TIMEOUT=losses[1],HABITRAID_REPORT_PENDING=str(pending),HABITRAID_REPORT_EVIDENCE=str(OUT/'client.json'))
        launcher=['cmd.exe','/c',str(ROOT/'android/gradlew.bat')] if os.name=='nt' else [str(ROOT/'android/gradlew')]
        with (OUT/'gradle.log').open('w',encoding='utf-8') as log:
            process=subprocess.Popen([*launcher,':app:testDebugUnitTest','--tests','com.habitraid.app.ui.Issue239RealInterfaceTest','--rerun-tasks','--offline','--console=plain'],cwd=ROOT/'android',env=env,stdout=log,stderr=subprocess.STDOUT)
            until=time.monotonic()+300
            while not pending.exists() and process.poll() is None and time.monotonic()<until:time.sleep(.25)
            assert pending.exists(),'Android did not reach settling; inspect gradle.log'
            db.sql('ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "Report239Hold";')
            assert process.wait(timeout=120)==0,'Client integration failed; inspect gradle.log'
        client=json.loads((OUT/'client.json').read_text(encoding='utf-8'));assert client['status']=='passed'
        # The 10 XP pool is split by contributions 12:1, rounded down per player.
        assert db.sql(f'''SELECT count(*) FROM "ExperienceEntries" WHERE "SourceId"='{run}';''')=='1'
        assert db.sql(f'''SELECT count(*) FROM "SettlementNotifications" WHERE "RaidRunId"='{run}';''')=='2'
        assert q('raid-runs/notifications',a)==[]
        report.update(status='passed',settlingToCompleted=True,sameRunAfterLogin=True,threeReasons=True,accountIsolation=True,experienceEntries=1)
        print(json.dumps(report),flush=True)
    except subprocess.CalledProcessError as e:
        (OUT/'service-error.log').write_text((e.stdout or '')+(e.stderr or ''),encoding='utf-8');raise RuntimeError('Service failed; inspect service-error.log') from None
    finally:
        if process is not None and process.poll() is None:process.terminate();process.wait(timeout=20)
        report['cleanupExitCode']=db.compose('down','-v','--remove-orphans',check=False).returncode
        (OUT/'summary.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
        if report['status']=='passed':assert report['cleanupExitCode']==0
if __name__=='__main__':main()
