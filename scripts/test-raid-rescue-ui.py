"""#220: real Android rescue controller and down-player SignalR observer in disposable Compose.

Down state is an explicit isolated fixture; credits and rescue use real endpoints.
"""
import importlib.util,json,os,subprocess,sys
from pathlib import Path
from uuid import uuid4
sys.dont_write_bytecode=True
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'artifacts/raid-rescue-220'
spec=importlib.util.spec_from_file_location('rescue_inv',ROOT/'scripts/test-squad-invitations.py')
inv=importlib.util.module_from_spec(spec);spec.loader.exec_module(inv)
db=inv.db;db.PROJECT='habitraid-rescue-ui-'+uuid4().hex[:8]

def main():
    OUT.mkdir(parents=True,exist_ok=True);report=dict(status='failed',issue=220)
    try:
        db.start_api('--build');db.wait_for_api();print('Disposable API ready',flush=True)
        aid,a=inv.account();bid,b=inv.account();q=inv.request
        for token,n in ((a,1),(b,2)):
            for i in range(n):
                h=q('habits',token,201,dict(name='Rescue credit '+str(i),requestId=str(uuid4())))['id']
                p=q(f'habits/{h}/check-in-plan',token,payload=dict(expectedVersion=1,requestId=str(uuid4()),weeklyTargetDays=1,method='count',targetCount=1),method='PUT')
                q(f'habits/{h}/check-ins',token,201,dict(requestId=str(uuid4()),planVersion=p['version'],count=1))
        squad=inv.team(a);code=inv.create(squad,a)['code'];q('squad-invitations/join',b,201,dict(code=code,requestId=str(uuid4())))
        path=f'squads/{squad}';members=q(path+'/members',a)['items'];option,=q(path+'/raid-options',a)
        p=q(path+'/raid-preparation',a,payload=dict(preparationId=None,expectedVersion=None,templateId=option['templateId'],templateVersion=option['templateVersion'],participantMembershipIds=[m['membershipId'] for m in members],objective='defeat-boss',durationMinutes=2880,difficulty='normal'),method='PUT')
        identity=dict(preparationId=p['preparationId'],version=p['version'])
        for t in (a,b):q(path+'/raid-preparation/participation',t,payload=identity|dict(participating=True),method='PUT')
        run=q(path+'/raid-preparation/start',a,payload=identity,method='POST')['runId']
        db.sql(f'''UPDATE "RaidCharacters" SET "CurrentHp"=0,"Alive"=false WHERE "RaidRunId"='{run}' AND "AccountId"='{bid}';''')
        env=dict(os.environ,HABITRAID_RESCUE_ACCEPTANCE='1',HABITRAID_RAID_BASE=db.BASE_URL+'/',HABITRAID_RAID_LEADER=a,HABITRAID_RAID_MEMBER=b,HABITRAID_RAID_SQUAD=squad,HABITRAID_RAID_RUN=run,HABITRAID_RAID_EVIDENCE=str(OUT/'client.json'))
        launcher=['cmd.exe','/c',str(ROOT/'android/gradlew.bat')] if os.name=='nt' else [str(ROOT/'android/gradlew')]
        result=subprocess.run([*launcher,':app:testDebugUnitTest','--tests','com.habitraid.app.ui.Issue220RealInterfaceTest','--rerun-tasks','--offline','--console=plain'],cwd=ROOT/'android',env=env,capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=300)
        (OUT/'gradle.log').write_text(result.stdout+result.stderr,encoding='utf-8');assert result.returncode==0,'Client integration failed; inspect gradle.log'
        evidence=json.loads((OUT/'client.json').read_text(encoding='utf-8'))
        assert evidence['status']=='passed' and evidence['runId']==run
        assert evidence['hpAfter']==4 and evidence['charged']==1 and evidence['sentRequests']==1
        assert db.sql(f'''SELECT count(*) FROM "RaidActions" WHERE "RaidRunId"='{run}';''')=='1'
        assert db.sql(f'''SELECT count(*) FROM "ActionPointLedgerEntries" WHERE "RaidRunId"='{run}';''')=='1'
        report.update(status='passed',automaticDownObserver=True,oldSelectionNoCharge=True,actions=1,debits=1)
        print(json.dumps(report),flush=True)
    except subprocess.CalledProcessError as e:
        (OUT/'service-error.log').write_text((e.stdout or '')+(e.stderr or ''),encoding='utf-8');raise RuntimeError('Service failed; inspect service-error.log') from None
    finally:
        report['cleanupExitCode']=db.compose('down','-v','--remove-orphans',check=False).returncode
        (OUT/'summary.json').write_text(json.dumps(report,indent=2),encoding='utf-8');assert report['cleanupExitCode']==0
if __name__=='__main__':main()
