"""#241: real worker, Android profile refresh/retry and complete owned inventory.

Frozen settlement inputs are isolated fixtures. Profile-only network failure is injected in the JVM client.
"""
import importlib.util,json,os,subprocess,sys,time
from pathlib import Path
from uuid import uuid4
sys.dont_write_bytecode=True
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'artifacts/settlement-profile-241'
def load(name,path):
    spec=importlib.util.spec_from_file_location(name,path);module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module);return module
inv=load('profile_inv',ROOT/'scripts/test-squad-invitations.py')
settlement=load('profile_fixture',ROOT/'scripts/test-raid-settlement.py')
db=inv.db;db.PROJECT='habitraid-profile-ui-'+uuid4().hex[:8];settlement.db=db

def main():
    OUT.mkdir(parents=True,exist_ok=True);pending=OUT/'pending.txt'
    if pending.exists():pending.unlink()
    report=dict(status='failed',issue=241);process=None
    try:
        db.start_api('--build');db.wait_for_api();print('Disposable API ready',flush=True)
        aid,a=inv.account();bid,b=inv.account();cid,c=inv.account();q=inv.request
        squad=inv.team(a);q('squad-invitations/join',b,201,dict(code=inv.create(squad,a)['code'],requestId=str(uuid4())))
        db.sql(f'''INSERT INTO "UserItems" ("AccountId","ItemId") VALUES ('{aid}','tide'),('{aid}','first');
            INSERT INTO "UserProgresses" ("AccountId","EquippedFrameId") VALUES ('{aid}','tide');
            ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "Profile241Hold" CHECK (false) NOT VALID;''')
        run=settlement.stage(squad,aid,bid)
        def email(account):return db.sql(f'''SELECT "Email" FROM "Accounts" WHERE "Id"='{account}';''')
        env=dict(os.environ,HABITRAID_PROFILE_ACCEPTANCE='1',HABITRAID_PROFILE_BASE=db.BASE_URL+'/',HABITRAID_PROFILE_LEADER=email(aid),HABITRAID_PROFILE_OUTSIDER=email(cid),HABITRAID_PROFILE_SQUAD=squad,HABITRAID_PROFILE_RUN=run,HABITRAID_PROFILE_PENDING=str(pending),HABITRAID_PROFILE_EVIDENCE=str(OUT/'client.json'))
        launcher=['cmd.exe','/c',str(ROOT/'android/gradlew.bat')] if os.name=='nt' else [str(ROOT/'android/gradlew')]
        with (OUT/'gradle.log').open('w',encoding='utf-8') as log:
            process=subprocess.Popen([*launcher,':app:testDebugUnitTest','--tests','com.habitraid.app.ui.Issue241RealInterfaceTest','--rerun-tasks','--offline','--console=plain'],cwd=ROOT/'android',env=env,stdout=log,stderr=subprocess.STDOUT)
            until=time.monotonic()+300
            while not pending.exists() and process.poll() is None and time.monotonic()<until:time.sleep(.25)
            assert pending.exists(),'Android did not reach settling; inspect gradle.log'
            db.sql('ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "Profile241Hold";')
            assert process.wait(timeout=120)==0,'Client integration failed; inspect gradle.log'
        assert json.loads((OUT/'client.json').read_text(encoding='utf-8'))['status']=='passed'
        assert db.sql(f'''SELECT count(*) FROM "ExperienceEntries" WHERE "SourceId"='{run}';''')=='2'
        assert db.sql(f'''SELECT count(*) FROM "SettlementRewards" WHERE "RaidRunId"='{run}';''')=='4'
        assert db.sql(f'''SELECT count(*) FROM "UserItems" WHERE "AccountId"='{aid}';''')=='3'
        assert q('auth/me',a)['experience']==10
        report.update(status='passed',profileFailureIndependent=True,retryAndReopenNoDuplicateGrant=True,ownedItems=3,experience=10)
        print(json.dumps(report),flush=True)
    except subprocess.CalledProcessError as e:
        (OUT/'service-error.log').write_text((e.stdout or '')+(e.stderr or ''),encoding='utf-8');raise RuntimeError('Service failed; inspect service-error.log') from None
    finally:
        if process is not None and process.poll() is None:process.terminate();process.wait(timeout=20)
        report['cleanupExitCode']=db.compose('down','-v','--remove-orphans',check=False).returncode
        (OUT/'summary.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
        if report['status']=='passed':assert report['cleanupExitCode']==0
if __name__=='__main__':main()
