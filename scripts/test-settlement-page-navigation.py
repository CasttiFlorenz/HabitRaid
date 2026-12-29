"""#242: real result variants, report -> profile -> hall -> a new unconfirmed preparation.

Frozen ended runs are fixtures; rewards, reads and new preparation writes use actual services.
"""
import importlib.util,json,os,subprocess,sys
from pathlib import Path
from uuid import uuid4
sys.dont_write_bytecode=True
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'artifacts/settlement-page-242'
def load(name,path):
    spec=importlib.util.spec_from_file_location(name,path);module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module);return module
inv=load('page_inv',ROOT/'scripts/test-squad-invitations.py')
settlement=load('page_fixture',ROOT/'scripts/test-raid-settlement.py')
db=inv.db;db.PROJECT='habitraid-page-ui-'+uuid4().hex[:8];settlement.db=db

def main():
    OUT.mkdir(parents=True,exist_ok=True);report=dict(status='failed',issue=242)
    try:
        db.start_api('--build');db.wait_for_api();print('Disposable API ready',flush=True)
        aid,a=inv.account();bid,b=inv.account();q=inv.request
        squad=inv.team(a);q('squad-invitations/join',b,201,dict(code=inv.create(squad,a)['code'],requestId=str(uuid4())))
        db.sql('ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "Page242Hold" CHECK (false) NOT VALID;')
        runs=[]
        for reason,hp,zero in [('Wipe',0,False),('Timeout',8,False),('Victory',9,True),('Victory',9,False)]:
            run=settlement.stage(squad,aid,bid);runs.append(run)
            db.sql(f'''UPDATE "RaidSettlements" SET "Reason"='{reason}',"FinalBossHp"={0 if reason=='Victory' else 6} WHERE "RaidRunId"='{run}';
                UPDATE "RaidSettlementContributions" SET "FinalHp"={hp} WHERE "RaidRunId"='{run}';''')
            if zero:db.sql(f'''UPDATE "RaidSettlementContributions" SET "Contribution"=0 WHERE "RaidRunId"='{run}' AND "AccountId"='{aid}';
                UPDATE "RaidRunParticipants" SET "Contribution"=0 WHERE "RaidRunId"='{run}' AND "AccountId"='{aid}';''')
        db.sql('ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "Page242Hold";')
        for run in runs:settlement.wait_phase(run,'Completed')
        run=runs[-1];old=db.sql(f'''SELECT "RaidPreparationId" FROM "RaidRuns" WHERE "Id"='{run}';''')
        email=db.sql(f'''SELECT "Email" FROM "Accounts" WHERE "Id"='{aid}';''')
        env=dict(os.environ,HABITRAID_PAGE_ACCEPTANCE='1',HABITRAID_PAGE_BASE=db.BASE_URL+'/',HABITRAID_PAGE_LEADER=email,HABITRAID_PAGE_SQUAD=squad,HABITRAID_PAGE_RUN=run,HABITRAID_PAGE_WIPE=runs[0],HABITRAID_PAGE_TIMEOUT=runs[1],HABITRAID_PAGE_ZERO=runs[2],HABITRAID_PAGE_OLDPREP=old,HABITRAID_PAGE_EVIDENCE=str(OUT/'client.json'))
        launcher=['cmd.exe','/c',str(ROOT/'android/gradlew.bat')] if os.name=='nt' else [str(ROOT/'android/gradlew')]
        (OUT/'client.json').unlink(missing_ok=True)
        result=subprocess.run([*launcher,':app:testDebugUnitTest','--tests','com.habitraid.app.ui.Issue242RealInterfaceTest','--rerun-tasks','--offline','--console=plain'],cwd=ROOT/'android',env=env,capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=300)
        (OUT/'gradle.log').write_text(result.stdout+result.stderr,encoding='utf-8');assert result.returncode==0,'Client integration failed; inspect gradle.log'
        client=json.loads((OUT/'client.json').read_text(encoding='utf-8'));assert client['status']=='passed'
        assert db.sql(f'''SELECT count(*) FROM "RaidRuns" r JOIN "RaidPreparations" p ON p."Id"=r."RaidPreparationId" WHERE p."SquadId"='{squad}';''')=='4'
        assert q('raid-runs/'+run+'/report',a)['phase']=='completed'
        report.update(status='passed',threeReasonsAndNoReward=True,profileLevel=client['profileLevel'],newPreparationWithoutOldBattle=True,newRunNotStarted=True)
        print(json.dumps(report),flush=True)
    except subprocess.CalledProcessError as e:
        (OUT/'service-error.log').write_text((e.stdout or '')+(e.stderr or ''),encoding='utf-8');raise RuntimeError('Service failed; inspect service-error.log') from None
    finally:
        report['cleanupExitCode']=db.compose('down','-v','--remove-orphans',check=False).returncode
        (OUT/'summary.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
        if report['status']=='passed':assert report['cleanupExitCode']==0
if __name__=='__main__':main()
