"""Retained #224 device environment. Local-file clock is enabled only in Testing."""
import argparse,importlib.util,json,subprocess,time,os
from datetime import datetime,timedelta,timezone
from pathlib import Path
from uuid import uuid4
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'artifacts/offline-midnight-manual'
PROJECT='habitraid-offline-manual'
spec=importlib.util.spec_from_file_location('inv',ROOT/'scripts/test-squad-invitations.py')
inv=importlib.util.module_from_spec(spec);spec.loader.exec_module(inv)
db=inv.db;db.PROJECT=PROJECT

def run(*args):
    return subprocess.run(args,cwd=ROOT,capture_output=True,text=True,encoding='utf-8',errors='replace',check=True)

def compose(*args,check=True,input_text=None):
    return subprocess.run(['docker','compose','-p',PROJECT,'-f',str(OUT/'compose.json'),*args],cwd=ROOT,
        capture_output=True,text=True,encoding='utf-8',errors='replace',check=check,input=input_text)
db.compose=compose

def clock(stamp):
    temp=OUT/'clock.tmp';temp.write_text(stamp,encoding='utf-8')
    # Windows bind mounts can briefly hold the file while the API reads it.
    for attempt in range(100):
        try:os.replace(temp,OUT/'clock.txt');return
        except PermissionError:
            if attempt==99:raise
            time.sleep(.05)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command',choices=['setup','midnight','contrast'])
    args=parser.parse_args();OUT.mkdir(parents=True,exist_ok=True)
    db.BASE_URL='http://127.0.0.1:19082'
    if args.command=='midnight':
        scene=json.loads((OUT/'scene.json').read_text(encoding='utf-8'))
        clock(scene['midnightUtc'])
        for _ in range(35):
            if db.sql(f'''SELECT count(*) FROM "RaidNights" WHERE "RaidRunId"='{scene["runId"]}';''')=='1':break
            time.sleep(1)
        else:raise TimeoutError('Background midnight not applied')
        print(db.sql(f'''SELECT json_agg(json_build_object('nickname',a."Nickname",'hp',c."CurrentHp")) FROM "RaidCharacters" c JOIN "Accounts" a ON a."Id"=c."AccountId" WHERE c."RaidRunId"='{scene["runId"]}';'''));return
    if args.command=='setup':
        if (OUT/'scene.json').exists():print('Scene exists; no reset performed.');return
        if compose('ps','-a','-q',check=False).stdout.strip():raise RuntimeError('Existing environment preserved; inspect it before setup')
        # Next Sunday keeps test-issued access tickets ahead of the host clock.
        now=datetime.now(timezone.utc)
        days=(6-now.weekday())%7
        midnight=(now+timedelta(days=days)).replace(hour=16,minute=0,second=0,microsecond=0)
        if midnight<=now:midnight+=timedelta(days=7)
        clock((midnight-timedelta(days=1,hours=4)).isoformat())
        image='habitraid-offline-clock:local'
        build=run('docker','build','-t',image,'-f','deploy/Dockerfile','.')
        (OUT/'build.log').write_text(build.stdout+build.stderr,encoding='utf-8')
        config={'services':{'db':{'image':'postgres:17','environment':{'POSTGRES_USER':'habitraid','POSTGRES_DB':'habitraid','POSTGRES_PASSWORD':db.ENV['POSTGRES_PASSWORD']},'volumes':['data:/var/lib/postgresql/data']},
            'api':{'image':image,'ports':['127.0.0.1:19082:8080'],'environment':{'ASPNETCORE_URLS':'http://+:8080','ASPNETCORE_ENVIRONMENT':'Testing','Testing__AllowLegacyRaidObjective':'true','Testing__ClockFile':'/acceptance/clock.txt','Database__Host':'db','Database__Password':db.ENV['POSTGRES_PASSWORD'],'Database__MigrateOnStartup':'true','Resend__ApiKey':db.ENV['RESEND_API_KEY'],'DataProtection__KeyPath':'/app/keys','Raids__ScanSeconds':'1'},'volumes':[str(OUT)+':/acceptance:ro','keys:/app/keys'],'depends_on':['db']}},'volumes':{'data':{},'keys':{}}}
        (OUT/'compose.json').write_text(json.dumps(config,indent=2),encoding='utf-8')
        compose('up','-d');inv.wait_for_api()
        accounts=[]
        for nickname in ('人物甲','人物乙'):
            aid,token=inv.account();email=inv.request('auth/me',token)['email']
            db.sql(f'''UPDATE "Accounts" SET "Nickname"='{nickname}' WHERE "Id"='{aid}';''')
            accounts.append(dict(accountId=aid,email=email,password='ValidPass123',nickname=nickname))
        (OUT/'accounts.private.json').write_text(json.dumps(accounts,ensure_ascii=False,indent=2),encoding='utf-8')
        scene=dict(midnightUtc=midnight.isoformat(),phase='missed')
    else:
        scene=json.loads((OUT/'scene.json').read_text(encoding='utf-8'))
        assert scene['phase']=='missed','Contrast already prepared; original data preserved'
        midnight=datetime.fromisoformat(scene['midnightUtc'])+timedelta(days=1)
        # Move forward one day, preserving the original midnight result and rescue.
        scene=dict(midnightUtc=midnight.isoformat(),phase='prevention')
    accounts=json.loads((OUT/'accounts.private.json').read_text(encoding='utf-8'))
    midpoint=datetime.fromisoformat(scene['midnightUtc'])
    clock((midpoint-timedelta(days=1,hours=4) if scene['phase']=='missed' else midpoint-timedelta(minutes=10)).isoformat())
    actors=[inv.request('auth/login',payload={'email':u['email'],'password':u['password']})['accessToken'] for u in accounts]
    if scene['phase']=='prevention':
        for account,token in zip(accounts,actors):
            old=json.loads(db.sql(f'''SELECT coalesce(json_agg("Id"),'[]') FROM "Habits" WHERE "AccountId"='{account["accountId"]}' AND "Status"='Active';'''))
            for habit in old:inv.request(f'habits/{habit}/archive',token,200,method='POST')
    # First phase needs yesterday's weekly goal. Set up the B income in its current
    # week before the midnight; prevention phase checks B in today instead.
    habits=[]
    for i,token in enumerate(actors):
        h=inv.request('habits',token,201,dict(name='夜袭验收-'+scene['phase'],requestId=str(uuid4())))['id']
        p=inv.request(f'habits/{h}/check-in-plan',token,200,dict(expectedVersion=1,requestId=str(uuid4()),method='count',weeklyTargetDays=7 if i==0 else 1,targetCount=1,unit='次'),method='PUT')
        habits.append(dict(id=h,version=p['version']))
        if i==1:inv.request(f'habits/{h}/check-ins',token,201,dict(requestId=str(uuid4()),planVersion=p['version'],count=1,unit='次'))
    if scene['phase']=='missed':
        clock((midpoint-timedelta(minutes=10)).isoformat())
        actors=[inv.request('auth/login',payload={'email':u['email'],'password':u['password']})['accessToken'] for u in accounts]
    squad=inv.team(actors[0]);inv.request('squad-invitations/join',actors[1],201,dict(code=inv.create(squad,actors[0])['code'],requestId=str(uuid4())))
    db.sql(f'''UPDATE "Squads" SET "Name"='{"夜袭救援验收" if scene["phase"]=="missed" else "夜袭免伤对照"}' WHERE "Id"='{squad}';''')
    path=f'squads/{squad}';members=inv.request(path+'/members',actors[0])['items'];option,=inv.request(path+'/raid-options',actors[0])
    p=inv.request(path+'/raid-preparation',actors[0],200,dict(templateId=option['templateId'],templateVersion=option['templateVersion'],participantMembershipIds=[m['membershipId'] for m in members],objective='defeat-boss',durationMinutes=1440,difficulty='normal'),method='PUT')
    identity=dict(preparationId=p['preparationId'],version=p['version'])
    for t in actors:inv.request(path+'/raid-preparation/participation',t,200,identity|dict(participating=True),method='PUT')
    receipt=inv.request(path+'/raid-preparation/start',actors[0],200,identity)
    db.sql(f'''UPDATE "RaidCharacters" SET "CurrentHp"=2 WHERE "RaidRunId"='{receipt["runId"]}' AND "AccountId"='{accounts[0]["accountId"]}';''')
    scene.update(runId=receipt['runId'],squadId=squad,checkinHabit=habits[0]['id'],application='HabitRaid 离线夜袭验收',apiPort=19082)
    (OUT/'scene.json').write_text(json.dumps(scene,ensure_ascii=False,indent=2),encoding='utf-8')
    print(json.dumps(scene,ensure_ascii=True))

if __name__=='__main__':main()
