"""#244 ending matrix. Reuse the Testing clock, authenticated API fixtures and real workers.

Default: disposable automation. prepare/wipe/timeout/advance/next prepare retained
device scenes without requiring the tester to register, build teams or wait overnight.
"""
import argparse,importlib.util,json,time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime,timedelta,timezone
from pathlib import Path
from uuid import uuid4

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('clock_env',ROOT/'scripts/manual-offline-midnight.py')
env=importlib.util.module_from_spec(spec);spec.loader.exec_module(env)
db,q=env.db,env.inv.request
OUT=None

def wait(query,value):
    for _ in range(60):
        if db.sql(query)==value:return
        time.sleep(.3)
    raise AssertionError('Database state not reached: '+value)

def stamp(value):env.clock(value.isoformat())

def login(scene):
    return [q('auth/login',payload={'email':a['email'],'password':a['password']})['accessToken'] for a in scene['accounts']]

def setup(keep):
    global OUT
    OUT=ROOT/('artifacts/raid-endings-manual' if keep else 'artifacts/raid-endings')
    OUT.mkdir(parents=True,exist_ok=True);env.OUT=OUT
    env.PROJECT='habitraid-endings-manual' if keep else 'habitraid-endings-'+uuid4().hex[:8]
    db.PROJECT=env.PROJECT;db.BASE_URL='http://127.0.0.1:19084'

def environment():
    now=datetime.now(timezone.utc);day=(6-now.weekday())%7
    base=(now+timedelta(days=day)).replace(hour=15,minute=50,second=0,microsecond=0)
    if base<=now:base+=timedelta(days=7)
    stamp(base-timedelta(days=1,hours=4))
    sha=env.run('git','rev-parse','--short','HEAD').stdout.strip();image='habitraid-endings:'+sha
    build=env.run('docker','build','-t',image,'-f','deploy/Dockerfile','.')
    (OUT/'build.log').write_text(build.stdout+build.stderr,encoding='utf-8')
    config={'services':{'db':{'image':'postgres:17','environment':{'POSTGRES_USER':'habitraid','POSTGRES_DB':'habitraid','POSTGRES_PASSWORD':db.ENV['POSTGRES_PASSWORD']},'volumes':['data:/var/lib/postgresql/data']},
        'api':{'image':image,'ports':[db.BASE_URL.removeprefix('http://')+':8080'],'environment':{'ASPNETCORE_URLS':'http://+:8080','ASPNETCORE_ENVIRONMENT':'Testing','Testing__AllowLegacyRaidObjective':'true','Testing__ClockFile':'/acceptance/clock.txt','Database__Host':'db','Database__Password':db.ENV['POSTGRES_PASSWORD'],'Database__MigrateOnStartup':'true','Resend__ApiKey':db.ENV['RESEND_API_KEY'],'DataProtection__KeyPath':'/app/keys','Raids__ScanSeconds':'1'},'volumes':[str(OUT)+':/acceptance:ro','keys:/app/keys'],'depends_on':['db']}},'volumes':{'data':{},'keys':{}}}
    config['services']['db']['healthcheck']={'test':['CMD-SHELL','pg_isready -U habitraid -d habitraid'],'interval':'1s','timeout':'3s','retries':40}
    config['services']['api']['depends_on']={'db':{'condition':'service_healthy'}}
    (OUT/'compose.json').write_text(json.dumps(config,indent=2),encoding='utf-8')
    env.compose('up','-d');env.inv.wait_for_api()
    (OUT/'environment.json').write_text(json.dumps(dict(baseSha=sha,base=base.isoformat(),image=image),indent=2),encoding='utf-8')
    return base

def start(scene):
    tokens=login(scene);path='squads/'+scene['squadId']
    members=q(path+'/members',tokens[0])['items'];option,=q(path+'/raid-options',tokens[0])
    p=q(path+'/raid-preparation',tokens[0],200,dict(templateId=option['templateId'],templateVersion=option['templateVersion'],participantMembershipIds=[m['membershipId'] for m in members],objective='defeat-boss',durationMinutes=4320 if scene['scenario']=='Wipe' else 1440,difficulty='normal'),method='PUT')
    identity=dict(preparationId=p['preparationId'],version=p['version'])
    for t in tokens:q(path+'/raid-preparation/participation',t,200,identity|dict(participating=True),method='PUT')
    run=q(path+'/raid-preparation/start',tokens[0],200,identity)['runId']
    return run

def fixture(scenario,base):
    offset={'Victory':0,'Wipe':3,'Timeout':6,'Deadline':9}[scenario]
    begin=base+timedelta(days=offset);stamp(begin-timedelta(days=1,hours=4))
    accounts=[]
    for i in range(2):
        aid,t=env.inv.account();email=q('auth/me',t)['email']
        nickname={'Victory':'击败','Wipe':'团灭','Timeout':'超时','Deadline':'截止'}[scenario]+'人物'+('甲' if i==0 else '乙')
        db.sql(f'''UPDATE "Accounts" SET "Nickname"='{nickname}' WHERE "Id"='{aid}';''')
        accounts.append(dict(id=aid,email=email,password='ValidPass123',nickname=nickname))
        for h in range(3):
            habit=q('habits',t,201,dict(name=f'{scenario} income {h}',requestId=str(uuid4())))['id']
            plan=q(f'habits/{habit}/check-in-plan',t,200,dict(expectedVersion=1,requestId=str(uuid4()),method='count',weeklyTargetDays=1 if scenario=='Victory' and i==1 else 7,targetCount=1),method='PUT')
            q(f'habits/{habit}/check-ins',t,201,dict(requestId=str(uuid4()),planVersion=plan['version'],count=1))
            if h==2:q(f'habits/{habit}/archive',t,200,method='POST')
    stamp(begin);tokens=[q('auth/login',payload={'email':a['email'],'password':a['password']})['accessToken'] for a in accounts]
    squad=env.inv.team(tokens[0]);q('squad-invitations/join',tokens[1],201,dict(code=env.inv.create(squad,tokens[0])['code'],requestId=str(uuid4())))
    db.sql(f'''UPDATE "Squads" SET "Name"='终局验收-{scenario}' WHERE "Id"='{squad}';''')
    scene=dict(scenario=scenario,accounts=accounts,squadId=squad,startUtc=begin.isoformat(),midnightUtc=(begin+timedelta(minutes=10)).isoformat())
    scene['runId']=start(scene)
    scene['endsAt']=(begin+timedelta(minutes=4320 if scenario=='Wipe' else 1440)).isoformat()
    aid,bid=[a['id'] for a in accounts];run=scene['runId']
    if scenario in ('Victory','Wipe'):
        db.sql(f'''UPDATE "RaidCharacters" SET "CurrentHp"=CASE WHEN "AccountId"='{aid}' THEN 2 ELSE {16 if scenario=='Victory' else 6} END,
            "RescuesUsed"=CASE WHEN "AccountId"='{aid}' THEN {1 if scenario=='Wipe' else 0} ELSE 0 END WHERE "RaidRunId"='{run}';''')
    if scenario=='Victory':
        for version,t in enumerate((tokens[0],tokens[1],tokens[0])):
            q(f'squads/{squad}/raid-runs/{run}/actions',t,200,dict(requestId=str(uuid4()),kind='attack',expectedVersion=version))
        stamp(datetime.fromisoformat(scene['midnightUtc']))
        wait(f'''SELECT count(*) FROM "RaidNights" WHERE "RaidRunId"='{run}';''','1')
        assert q(f'squads/{squad}/raid-runs/{run}',tokens[1])['boss']['currentHp']==1
    return scene

def finish(scene):
    kind=scene['scenario'];run=scene['runId'];path=f'squads/{scene["squadId"]}/raid-runs/{run}/actions'
    if kind=='Victory':
        token=login(scene)[1];v=q(f'squads/{scene["squadId"]}/raid-runs/{run}',token)['version']
        body=dict(requestId=str(uuid4()),kind='attack',expectedVersion=v)
        with ThreadPoolExecutor(max_workers=2) as pool:
            jobs=[pool.submit(q,path,token,200,body) for _ in range(2)]
            responses=[j.result() for j in jobs]
        assert responses[0]==responses[1] and responses[0]['damage']==1
    elif kind=='Wipe':
        stamp(datetime.fromisoformat(scene['midnightUtc']))
        wait(f'''SELECT count(*) FROM "RaidNights" WHERE "RaidRunId"='{run}';''','1')
        assert db.sql(f'''SELECT "CurrentHp" FROM "RaidCharacters" WHERE "RaidRunId"='{run}' AND "AccountId"='{scene["accounts"][1]["id"]}';''')=='2'
        stamp(datetime.fromisoformat(scene['midnightUtc'])+timedelta(days=1))
    else:
        stamp(datetime.fromisoformat(scene['endsAt']))
        if kind=='Deadline':
            token=login(scene)[1];body=dict(requestId=str(uuid4()),kind='attack',expectedVersion=0)
            with ThreadPoolExecutor(max_workers=2) as pool:
                jobs=[pool.submit(q,path,token,409,body) for _ in range(2)]
                assert all(j.result()['errorCode']=='raid_ended' for j in jobs)
    wait(f'''SELECT "Phase" FROM "RaidSettlements" WHERE "RaidRunId"='{run}';''','Completed')

def snapshot(scene):
    run=scene['runId']
    return json.loads(db.sql(f'''SELECT json_build_object('runId','{run}',
        'reason',(SELECT "Reason" FROM "RaidSettlements" WHERE "RaidRunId"='{run}'),
        'settlements',(SELECT count(*) FROM "RaidSettlements" WHERE "RaidRunId"='{run}'),
        'actions',(SELECT count(*) FROM "RaidActions" WHERE "RaidRunId"='{run}'),
        'players',(SELECT json_agg(json_build_object('actor',a."Nickname",'hp',c."CurrentHp",'rescuesUsed',c."RescuesUsed",'contribution',p."Contribution",'balance',b."Balance",'rewardRows',(SELECT count(*) FROM "SettlementRewards" r WHERE r."RaidRunId"='{run}' AND r."AccountId"=a."Id"),'experience',coalesce((SELECT "Amount" FROM "ExperienceEntries" x WHERE x."SourceId"='{run}' AND x."AccountId"=a."Id"),0),'items',(SELECT coalesce(json_agg(r."ItemId"),'[]') FROM "SettlementRewards" r WHERE r."RaidRunId"='{run}' AND r."AccountId"=a."Id" AND r."ItemId" IS NOT NULL))) FROM "RaidRunParticipants" p JOIN "Accounts" a ON a."Id"=p."AccountId" JOIN "RaidCharacters" c ON c."RaidRunId"=p."RaidRunId" AND c."AccountId"=p."AccountId" JOIN "ActionPointAccounts" b ON b."AccountId"=p."AccountId" WHERE p."RaidRunId"='{run}'));'''))

def verify(scene):
    state=snapshot(scene);kind=scene['scenario'];expected='Timeout' if kind=='Deadline' else kind
    assert state['settlements']==1 and state['reason']==expected
    assert state['actions']==(4 if kind=='Victory' else 0)
    expected_hp={'Victory':[0,16],'Wipe':[0,0],'Timeout':[12,12],'Deadline':[12,12]}[kind]
    assert sorted(p['hp'] for p in state['players'])==expected_hp
    for p in state['players']:
        assert p['experience']==(10*p['contribution']//sum(x['contribution'] for x in state['players']) if kind=='Victory' else 0)
        assert p['items']==(['leaf'] if kind=='Victory' else [])
        assert p['rewardRows']==(2 if kind=='Victory' else 0)
    tokens=login(scene);run=scene['runId'];report=f'raid-runs/{run}/report'
    reports=[q(report,t) for t in tokens]
    for t,r in zip(tokens,reports):
        assert r['reason']==expected and r['phase']=='completed'
        assert r['myFinalHp'] in expected_hp
        if kind!='Victory':assert r['reward']['noRewardReason']=='raid_'+expected.lower()
        for action in ('attack','rescue'):
            body=dict(requestId=str(uuid4()),kind=action,expectedVersion=0)
            if action=='rescue':body['targetMembershipId']=q(f'squads/{scene["squadId"]}/members',t)['items'][0]['membershipId']
            assert q(f'squads/{scene["squadId"]}/raid-runs/{run}/actions',t,409,body)['errorCode']=='raid_ended'
    assert snapshot(scene)==state,'Post-end attack/rescue mutated financial state'
    env.compose('restart','api');env.inv.wait_for_api()
    for i,t in enumerate(tokens):
        q('auth/logout',t,204,method='POST')
        fresh=login(scene)[i]
        assert q(report,fresh)==reports[i] and q(report,fresh)==reports[i]
    assert snapshot(scene)==state,'Restart/relogin/repeated reports changed result'
    return dict(**state,endedAttackAndRescueRejected=True,restartReloginReportsStable=True)

def next_round(scene):
    old=snapshot(scene);new=start(scene);players=json.loads(db.sql(f'''SELECT json_agg(json_build_object('hp',"CurrentHp",'maxHp',"MaxHp",'rescuesUsed',"RescuesUsed")) FROM "RaidCharacters" WHERE "RaidRunId"='{new}';'''))
    assert new!=scene['runId'] and all(p['hp']==p['maxHp'] and p['rescuesUsed']==0 for p in players)
    assert snapshot(scene)==old
    return dict(runId=new,players=players,oldRunUnchanged=True)

def main():
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('command',nargs='?',default='auto',choices=['auto','prepare','wipe','timeout','advance','next']);args=parser.parse_args()
    keep=args.command!='auto';setup(keep)
    if args.command=='auto':
        result=dict(status='failed',cases=[])
        try:
            base=environment()
            for kind in ('Victory','Wipe','Timeout','Deadline'):
                scene=fixture(kind,base);finish(scene);data=verify(scene)
                if kind=='Wipe':data['nextRound']=next_round(scene)
                result['cases'].append(data);print('PASS #244 '+kind,flush=True)
            result['status']='passed'
        except Exception as error:result['error']=str(error);raise
        finally:
            result['cleanupExitCode']=env.compose('down','-v','--remove-orphans',check=False).returncode
            (OUT/'results.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
        assert result['cleanupExitCode']==0
    else:
        file=OUT/'scene.private.json'
        if args.command=='prepare':
            if file.exists():print('Scene preserved; no reset');return
            base=environment();scene=fixture('Victory',base)
        else:
            old=json.loads(file.read_text(encoding='utf-8'))
            if args.command=='advance':finish(old);print(json.dumps(snapshot(old),ensure_ascii=True));return
            if args.command=='next':
                if old.get('nextRunId'):print(json.dumps({'runId':old['nextRunId'],'preserved':True}));return
                new=next_round(old);old['nextRunId']=new['runId'];file.write_text(json.dumps(old,ensure_ascii=False,indent=2),encoding='utf-8');print(json.dumps(new));return
            # Preserve the completed scene before moving the clock forward.
            assert db.sql(f'''SELECT "Phase" FROM "RaidSettlements" WHERE "RaidRunId"='{old["runId"]}';''')=='Completed'
            (OUT/(old['scenario']+'-results.json')).write_text(json.dumps(snapshot(old),ensure_ascii=False,indent=2),encoding='utf-8')
            base=datetime.fromisoformat(json.loads((OUT/'environment.json').read_text())['base'])
            scene=fixture('Wipe' if args.command=='wipe' else 'Timeout',base)
            if args.command=='wipe':
                stamp(datetime.fromisoformat(scene['midnightUtc']));wait(f'''SELECT count(*) FROM "RaidNights" WHERE "RaidRunId"='{scene["runId"]}';''','1')
        file.write_text(json.dumps(scene,ensure_ascii=False,indent=2),encoding='utf-8')
        print(json.dumps({k:v for k,v in scene.items() if k!='accounts'},ensure_ascii=True))

if __name__=='__main__':main()
