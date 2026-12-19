"""Read manual acceptance state; optionally start the retained team with two concurrent requests."""
import argparse
import importlib.util
import json
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('environment',Path(__file__).with_name('prepare-raid-acceptance.py'))
env=importlib.util.module_from_spec(spec);spec.loader.exec_module(env)
TEAM='b34cdde6-16f6-4e38-a943-0effb6d11f79'
BASE='http://127.0.0.1:19081/api/v1/'


def run_count():
    return int(env.sql('squad-db',f'''SELECT count(*) FROM "RaidRuns" r JOIN "RaidPreparations" p
        ON p."Id"=r."RaidPreparationId" WHERE p."SquadId"='{TEAM}';'''))


def request(path,token=None,payload=None):
    headers={'Content-Type':'application/json'}
    if token:headers['Authorization']='Bearer '+token
    req=Request(BASE+path,json.dumps(payload).encode() if payload is not None else None,headers)
    try:
        with build_opener(ProxyHandler({})).open(req,timeout=30) as response:
            return json.load(response)
    except HTTPError as error:
        raise RuntimeError(f'{path}: HTTP {error.code}') from None


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--start-retained',action='store_true',help='Only after both players confirm the current version in the emulators')
    parser.add_argument('--accounts',type=Path,default=ROOT/'artifacts/issue169/20261216T104742522079Z/accounts.private.json')
    args=parser.parse_args()
    state=env.status()
    if not args.start_retained:
        print(json.dumps(state,ensure_ascii=True,indent=2));return
    accounts=json.loads(args.accounts.read_text(encoding='utf-8-sig'))
    actors={a['accountId']:request('auth/login',payload={'email':a['email'],'password':a['password']})['accessToken']
            for a in accounts if a['label'] in ('manual-count','manual-timed')}
    members=state['squad']['team']['members']
    assert len(actors)==len(members)==2 and all(m['accountId'] in actors for m in members)
    leader=next(m for m in members if m['role']=='Leader')
    token=actors[leader['accountId']]
    path=f'squads/{TEAM}/raid-preparation'
    readiness=request(path+'/readiness',token)
    assert readiness['canStart'],'Both players must confirm the current configuration before starting'
    prep=readiness['preparation']
    before=run_count()
    assert before==0,'The retained team already has a run; no start request was sent'
    payload={'preparationId':prep['preparationId'],'version':prep['version']}
    with ThreadPoolExecutor(max_workers=2) as pool:
        futures=[pool.submit(request,path+'/start',token,payload) for _ in range(2)]
        receipts=[f.result() for f in futures]
    assert receipts[0]==receipts[1],'Concurrent requests returned different receipts'
    receipt=receipts[0];run=receipt['runId']
    assert run_count()==1
    views=[request(f'squads/{TEAM}/raid-runs/{run}',t) for t in actors.values()]
    for view in views:
        assert view['teamContribution']==0 and len(view['members'])==2
        assert all(m['currentHp']==m['maxHp'] for m in view['members'])
    evidence={'status':'passed','squadId':TEAM,'leader':leader['nickname'],'preparationId':payload['preparationId'],
              'version':payload['version'],'concurrentResponses':2,'runCount':1,'receipt':receipt,
              'bothPlayersSeeFullHpAndZeroContribution':True,'preview':readiness['preview']}
    output=env.OUT/'manual-start.json'
    output.write_text(json.dumps(evidence,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps({'runId':run,'runCount':1,'result':str(output)},ensure_ascii=True))


if __name__=='__main__':main()
