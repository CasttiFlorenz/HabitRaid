"""Prepare the retained isolated team for #223 device recording; never reset an existing run."""
import importlib.util,json,time
from pathlib import Path
from urllib.request import Request,ProxyHandler,build_opener
from uuid import uuid4
ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('manual',ROOT/'scripts/verify-raid-acceptance.py')
m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
OUT=ROOT/'artifacts/raid-collaboration-manual'

def q(path,token,payload=None,method=None):
    req=Request(m.BASE+path,json.dumps(payload).encode() if payload is not None else None,
                {'Content-Type':'application/json','Authorization':'Bearer '+token},method=method)
    with build_opener(ProxyHandler({})).open(req,timeout=20) as r:return json.load(r)

def main():
    OUT.mkdir(parents=True,exist_ok=True)
    if (OUT/'scene.json').exists():
        print('Scene already exists; no state changed. See artifacts/raid-collaboration-manual/scene.json');return
    m.env.compose('start','squad-db','squad-api')
    for _ in range(45):
        try:
            with m.env.urlopen('http://127.0.0.1:19081/health/ready',timeout=2) as r:
                if r.status==200:break
        except OSError:pass
        time.sleep(1)
    else:raise TimeoutError('Squad environment did not become ready')
    accounts=json.loads((ROOT/'artifacts/issue169/20261216T104742522079Z/accounts.private.json').read_text(encoding='utf-8-sig'))
    users={a['label']:a for a in accounts if a['label'] in ('manual-timed','manual-count')}
    a,b=[users[k] for k in ('manual-timed','manual-count')]
    tokens={u['accountId']:m.request('auth/login',payload={'email':u['email'],'password':u['password']})['accessToken'] for u in (a,b)}
    assert m.run_count()==0,'Existing run preserved; cannot prepare a second scene'
    at,bt=tokens[a['accountId']],tokens[b['accountId']]
    base=f'squads/{m.TEAM}'
    members=q(base+'/members',at)['items']
    leader=at if next(x for x in members if x['isMe'])['role']=='Leader' else bt
    def habit(name):
        h=q('habits',at,dict(name=name,requestId=str(uuid4())))['id']
        p=q(f'habits/{h}/check-in-plan',at,dict(expectedVersion=1,requestId=str(uuid4()),method='count',weeklyTargetDays=3,targetCount=1,unit='次'),'PUT')
        return h,p['version']
    balance=q('action-points/balance',at)['balance']
    assert balance<=2,'Unexpected balance; no adjustment made'
    while balance<2:
        h,v=habit('协作验收准备'+str(balance))
        q(f'habits/{h}/check-ins',at,dict(requestId=str(uuid4()),planVersion=v,count=1,unit='次'))
        balance+=1
    h,v=habit('协作验收补点')
    option,=q(base+'/raid-options',leader)
    config=dict(templateId=option['templateId'],templateVersion=option['templateVersion'],participantMembershipIds=[x['membershipId'] for x in members],objective='defeat-boss',durationMinutes=10080,difficulty='hard')
    p=q(base+'/raid-preparation',leader,config,'PUT')
    identity=dict(preparationId=p['preparationId'],version=p['version'])
    for token in (at,bt):q(base+'/raid-preparation/participation',token,identity|dict(participating=True),'PUT')
    receipt=q(base+'/raid-preparation/start',leader,identity)
    run=receipt['runId']
    # Only the isolated retained clone: injured fixture enables support without waiting for midnight.
    m.env.sql('squad-db',f'''UPDATE "RaidCharacters" SET "CurrentHp"=10 WHERE "RaidRunId"='{run}' AND "AccountId"='{a["accountId"]}';''')
    state=q(base+'/raid-runs/'+run,at)
    assert state['boss']['currentHp']==24 and state['myBalance']==2
    scene=dict(runId=run,squadId=m.TEAM,application='HabitRaid 队伍验收',apiPort=19081,
               actors=[dict(label='A',accountLabel='manual-timed',nickname='人物甲',hp=10,balance=2),dict(label='B',accountLabel='manual-count',nickname='人物乙',hp=16,balance=q('action-points/balance',bt)['balance'])],
               difficulty='hard',bossHp=24,returnHabit=dict(id=h,name='协作验收补点',planVersion=v,count=1,unit='次'),injurySource='isolated character fixture; income earned through real check-ins')
    (OUT/'scene.json').write_text(json.dumps(scene,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(scene,ensure_ascii=True))

if __name__=='__main__':main()
