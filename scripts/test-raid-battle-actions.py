"""#215/#216: real risk refresh, action controller, lost receipt replay, and ledger reconciliation.

Runs against disposable Compose. No simulator screenshots or recordings are produced.
"""
import importlib.util,json,os,subprocess,sys
from pathlib import Path
from uuid import uuid4
sys.dont_write_bytecode=True
ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'artifacts/raid-battle-215-217'
spec=importlib.util.spec_from_file_location('battle_inv',ROOT/'scripts/test-squad-invitations.py')
inv=importlib.util.module_from_spec(spec);spec.loader.exec_module(inv)
db=inv.db;db.PROJECT='habitraid-battle-'+uuid4().hex[:8]
def main():
    OUT.mkdir(parents=True,exist_ok=True);report=dict(status='failed',issues=[215,216,217])
    try:
        db.start_api('--build');db.wait_for_api();print('Disposable API ready',flush=True)
        aid,a=inv.account();bid,b=inv.account();q=inv.request
        def habit(token,name):
            h=q('habits',token,201,dict(name=name,requestId=str(uuid4())))['id']
            p=q(f'habits/{h}/check-in-plan',token,payload=dict(expectedVersion=1,requestId=str(uuid4()),weeklyTargetDays=1,method='count',targetCount=1,unit='page'),method='PUT')
            return h,p['version']
        for token,n in ((a,4),(b,2)):
            for i in range(n):
                h,v=habit(token,'Action credit '+str(i));q(f'habits/{h}/check-ins',token,201,dict(requestId=str(uuid4()),planVersion=v,count=1,unit='page'))
        risk,plan=habit(a,'Unfinished risk habit')
        squad=inv.team(a);code=inv.create(squad,a)['code'];q('squad-invitations/join',b,201,dict(code=code,requestId=str(uuid4())))
        path=f'squads/{squad}';members=q(path+'/members',a)['items'];option,=q(path+'/raid-options',a)
        p=q(path+'/raid-preparation',a,payload=dict(preparationId=None,expectedVersion=None,templateId=option['templateId'],templateVersion=option['templateVersion'],participantMembershipIds=[m['membershipId'] for m in members],objective='defeat-boss',durationMinutes=1440,difficulty='normal'),method='PUT')
        identity=dict(preparationId=p['preparationId'],version=p['version'])
        for t in (a,b):q(path+'/raid-preparation/participation',t,payload=identity|dict(participating=True),method='PUT')
        run=q(path+'/raid-preparation/start',a,payload=identity,method='POST')['runId']
        db.sql(f'''UPDATE "RaidCharacters" SET "CurrentHp"=10 WHERE "RaidRunId"='{run}' AND "AccountId"='{bid}';''')
        env=dict(os.environ,HABITRAID_BATTLE_ACCEPTANCE='1',HABITRAID_RAID_BASE=db.BASE_URL+'/',HABITRAID_RAID_LEADER=a,HABITRAID_RAID_MEMBER=b,
            HABITRAID_RAID_SQUAD=squad,HABITRAID_RAID_RUN=run,HABITRAID_RAID_HABIT=risk,HABITRAID_RAID_PLAN=str(plan),HABITRAID_RAID_EVIDENCE=str(OUT/'results.json'))
        launcher=['cmd.exe','/c',str(ROOT/'android/gradlew.bat')] if os.name=='nt' else [str(ROOT/'android/gradlew')]
        print('Running Android action/risk integration',flush=True)
        result=subprocess.run([*launcher,':app:testDebugUnitTest','--tests','com.habitraid.app.ui.Issue215216RealInterfaceTest','--rerun-tasks','--offline','--console=plain'],cwd=ROOT/'android',env=env,capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=300)
        (OUT/'gradle.log').write_text(result.stdout+result.stderr,encoding='utf-8')
        assert result.returncode==0,'Integration failed; inspect artifacts/raid-battle-215-217/gradle.log'
        evidence=json.loads((OUT/'results.json').read_text(encoding='utf-8'));assert evidence['status']=='passed' and evidence['sameOriginalRequestId']
        counts=db.sql(f'''SELECT count(*),count(DISTINCT "RequestId") FROM "RaidActions" WHERE "RaidRunId"='{run}' AND "AccountId"='{aid}';''')
        assert counts=='3|3','Replayed action duplicated: '+counts
        ledger=db.sql(f'''SELECT count(*) FROM "ActionPointLedgerEntries" WHERE "AccountId"='{aid}' AND "RaidActionId" IN (SELECT "Id" FROM "RaidActions" WHERE "RaidRunId"='{run}');''')
        assert ledger=='3','Wrong debit count'
        report.update(status='passed',actionRows=3,debitRows=3,sameRequestReplay=True,versions=[r['version'] for r in evidence['records']]);print(json.dumps(report),flush=True)
    except subprocess.CalledProcessError as e:
        (OUT/'service-error.log').write_text((e.stdout or '')+(e.stderr or ''),encoding='utf-8');raise RuntimeError('Service failed; see service-error.log') from None
    finally:
        report['cleanupExitCode']=db.compose('down','-v','--remove-orphans',check=False).returncode
        (OUT/'summary.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
        assert report['cleanupExitCode']==0
if __name__=='__main__':main()
