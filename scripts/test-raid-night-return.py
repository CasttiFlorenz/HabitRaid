"""#218/#219: real weekly exemption, check-in return, original action replay and personal night privacy.

Night history uses explicit read-only fixtures; no real-midnight wait or screenshots.
"""
import importlib.util,json,os,subprocess,sys
from datetime import datetime,timedelta,timezone
from pathlib import Path
from uuid import uuid4
sys.dont_write_bytecode=True
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'artifacts/raid-night-return-218-219'
spec=importlib.util.spec_from_file_location('night_inv',ROOT/'scripts/test-squad-invitations.py')
inv=importlib.util.module_from_spec(spec);spec.loader.exec_module(inv)
db=inv.db;db.PROJECT='habitraid-night-return-'+uuid4().hex[:8]
def main(verify=None):
    OUT.mkdir(parents=True,exist_ok=True);report=dict(status='failed',issues=[218,219])
    try:
        db.start_api('--build');db.wait_for_api();print('Disposable API ready',flush=True)
        aid,a=inv.account();bid,b=inv.account();q=inv.request
        def habit(token,name):
            h=q('habits',token,201,dict(name=name,requestId=str(uuid4())))['id']
            p=q(f'habits/{h}/check-in-plan',token,payload=dict(expectedVersion=1,requestId=str(uuid4()),weeklyTargetDays=1,method='count',targetCount=1,unit='page'),method='PUT')
            return h,p['version']
        h,plan=habit(a,'Earn and return');peer_h,peer_plan=habit(b,'Weekly exempt')
        rec=q(f'habits/{peer_h}/check-ins',b,201,dict(requestId=str(uuid4()),planVersion=peer_plan,count=1,unit='page'))
        today=datetime.now(timezone(timedelta(hours=8))).date();exempt=today.weekday()>0
        if exempt:db.sql(f'''UPDATE "DailyCheckIns" SET "CheckInDate"='{today-timedelta(days=1)}' WHERE "Id"='{rec['id']}';''')
        squad=inv.team(a);code=inv.create(squad,a)['code'];q('squad-invitations/join',b,201,dict(code=code,requestId=str(uuid4())))
        path=f'squads/{squad}';members=q(path+'/members',a)['items'];option,=q(path+'/raid-options',a)
        p=q(path+'/raid-preparation',a,payload=dict(preparationId=None,expectedVersion=None,templateId=option['templateId'],templateVersion=option['templateVersion'],participantMembershipIds=[m['membershipId'] for m in members],objective='defeat-boss',durationMinutes=2880,difficulty='normal'),method='PUT')
        identity=dict(preparationId=p['preparationId'],version=p['version'])
        for token in (a,b):q(path+'/raid-preparation/participation',token,payload=identity|dict(participating=True),method='PUT')
        run=q(path+'/raid-preparation/start',a,payload=identity,method='POST')['runId']
        env=dict(os.environ,HABITRAID_NIGHT_RETURN_ACCEPTANCE='1',HABITRAID_RAID_BASE=db.BASE_URL+'/',HABITRAID_RAID_LEADER=a,HABITRAID_RAID_MEMBER=b,HABITRAID_RAID_SQUAD=squad,HABITRAID_RAID_RUN=run,HABITRAID_RAID_HABIT=h,HABITRAID_RAID_PLAN=str(plan),HABITRAID_RAID_EXEMPT='1' if exempt else '0',HABITRAID_RAID_EVIDENCE=str(OUT/'client.json'))
        launcher=['cmd.exe','/c',str(ROOT/'android/gradlew.bat')] if os.name=='nt' else [str(ROOT/'android/gradlew')]
        result=subprocess.run([*launcher,':app:testDebugUnitTest','--tests','com.habitraid.app.ui.Issue218219RealInterfaceTest','--rerun-tasks','--offline','--console=plain'],cwd=ROOT/'android',env=env,capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=300)
        (OUT/'gradle.log').write_text(result.stdout+result.stderr,encoding='utf-8');assert result.returncode==0,'Client integration failed; inspect gradle.log'
        client=json.loads((OUT/'client.json').read_text(encoding='utf-8'));assert client['status']=='passed' and client['runId']==run
        assert db.sql(f'''SELECT count(*) FROM "RaidActions" WHERE "RaidRunId"='{run}' AND "AccountId"='{aid}';''')=='1'
        if verify:verify(inv,squad,run,a,b)
        # Valid chronological history for read/privacy checks, with synthetic settled damage.
        day=today-timedelta(days=1)
        db.sql(f'''UPDATE "RaidRuns" SET "StartedAt"='{day}T01:00:00Z',"StateVersion"=2 WHERE "Id"='{run}';
            INSERT INTO "RaidNights" ("RaidRunId","BusinessDate","StateVersion","RecordedAtUtc") VALUES ('{run}','{day}',2,now());
            INSERT INTO "RaidNightResults" ("RaidRunId","BusinessDate","AccountId","RuleVersion","Missed","WeeklyExempt","RawDamage","Mitigated","HpBefore","HpAfter") VALUES
            ('{run}','{day}','{aid}',1,2,1,4,2,16,14),('{run}','{day}','{bid}',1,3,0,6,0,16,10);
            UPDATE "RaidCharacters" SET "CurrentHp"=CASE WHEN "AccountId"='{aid}' THEN 14 ELSE 10 END WHERE "RaidRunId"='{run}';''')
        views=[q(path+'/raid-runs/'+run,t) for t in (a,b)]
        for i,v in enumerate(views):
            night=next(e for e in v['recentEvents'] if e['kind']=='night')
            assert night['myNight']['missed']==[2,3][i] and night['myNight']['mitigated']==[2,0][i]
            assert all(set(m)=={'membershipId','hpBefore','hpAfter'} for m in night['team'])
            assert not any(key in json.dumps(v) for key in ('"accountId"','"habitId"'))
        spoof=q(path+'/raid-runs/'+run+'?accountId='+bid,a)
        assert next(e for e in spoof['recentEvents'] if e['kind']=='night')['myNight']['missed']==2
        report.update(status='passed',sameRunReturn=True,singleAction=True,weeklyExemption=exempt,personalNightPrivacy=True)
        print(json.dumps(report),flush=True)
    except subprocess.CalledProcessError as e:
        (OUT/'service-error.log').write_text((e.stdout or '')+(e.stderr or ''),encoding='utf-8');raise RuntimeError('Service failed; inspect service-error.log') from None
    finally:
        report['cleanupExitCode']=db.compose('down','-v','--remove-orphans',check=False).returncode
        (OUT/'summary.json').write_text(json.dumps(report,indent=2),encoding='utf-8');assert report['cleanupExitCode']==0
if __name__=='__main__':main()
