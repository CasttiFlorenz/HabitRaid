"""#221: focused authenticated HTTP concurrency regression; reuses existing raid setup and isolated Compose runner."""
import importlib.util
import json
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

spec = importlib.util.spec_from_file_location('raid', Path(__file__).with_name('test-raid-preparation.py'))
raid = importlib.util.module_from_spec(spec)
spec.loader.exec_module(raid)
inv, db, request, check = raid.inv, raid.db, raid.request, raid.check
db.PROJECT = 'habitraid-action-concurrency-' + uuid4().hex[:10]
OUT = db.ROOT / 'artifacts/action-concurrency'
CASES, STATES, REQUESTS = [], [], []


# Store one initial state, changed fields at each checkpoint, and one final state.
# Stable record IDs replace array indexes so additions do not repeat unchanged rows.
def indexed_state(state):
    keys = dict(balances=('AccountId',), characters=('AccountId',), participants=('AccountId',),
                actions=('Id',), ledger=('Id',), allocations=('DebitId', 'CreditId'))
    result = dict(state)
    for name, fields in keys.items():
        result[name] = {'/'.join(str(row[field]) for field in fields):
            {key: value for key, value in row.items() if key not in fields}
            for row in state[name]}
    return result


def changed_fields(before, after):
    changes = {}
    for key in before.keys() | after.keys():
        if key not in after:
            changes[key] = {'$remove': True}
        elif key not in before:
            changes[key] = after[key]
        elif before[key] != after[key]:
            changes[key] = changed_fields(before[key], after[key]) if (
                isinstance(before[key], dict) and isinstance(after[key], dict)) else after[key]
    return dict(sorted(changes.items()))


def compact_report(report):
    if not report['states']:
        return {**report, 'format': 'state-deltas-v1'}
    states = [indexed_state(row['database']) for row in report['states']]
    requests = []
    responses = {}
    for row in report['requests']:
        item = {key: value for key, value in row.items() if key not in ('runId', 'response')}
        response_key = json.dumps(row['response'], sort_keys=True)
        if response_key in responses:
            item['responseRef'] = responses[response_key]
        else:
            item['response'] = row['response']
            responses[response_key] = len(requests)
        requests.append(item)
    result = dict(format='state-deltas-v1', status=report['status'], cases=report['cases'],
        runId=report['states'][0]['runId'], initialStage=report['states'][0]['stage'],
        initialState=states[0], transitions=[dict(stage=row['stage'], changes=changed_fields(before, after))
            for row, before, after in zip(report['states'][1:], states, states[1:])],
        finalState=states[-1], requests=requests)
    if 'error' in report:
        result['error'] = report['error']
    return result


def exercise():
    aid, a = inv.account()
    bid, b = inv.account()
    _, outsider = inv.account()
    team = inv.team(a)
    base = f'squads/{team}'
    bm = request('squad-invitations/join', b, 201,
        dict(code=inv.create(team, a)['code'], requestId=str(uuid4())))['membershipId']
    am = next(m['membershipId'] for m in request(base+'/members', a)['items'] if m['isMe'])
    item, = request(base+'/raid-options', a)
    for actor in (a, b):
        raid.earn_point(actor, item)
    config = base+'/raid-preparation'
    saved = request(config, a, 200, dict(templateId=item['templateId'], templateVersion=item['templateVersion'],
        participantMembershipIds=[am,bm], objective='defeat-boss', durationMinutes=1440, difficulty='normal'), method='PUT')
    version = dict(preparationId=saved['preparationId'], version=saved['version'])
    for actor in (a,b):
        request(config+'/participation', actor, 200, version | dict(participating=True), method='PUT')
    run = request(config+'/start', a, 200, version)['runId']
    battle, path = base+'/raid-runs/'+run, base+'/raid-runs/'+run+'/actions'
    opener = build_opener(ProxyHandler({}))

    def action(actor, payload, expected=200):
        req = Request(db.BASE_URL+'/api/v1/'+path, json.dumps(payload).encode(),
            {'Content-Type':'application/json','Authorization':'Bearer '+actor})
        try: response = opener.open(req, timeout=20)
        except HTTPError as error: response = error
        with response:
            raw=response.read()
            body=json.loads(raw) if raw else None
            REQUESTS.append(dict(runId=run, actor='A' if actor==a else 'B' if actor==b else 'outsider',
                request=payload, status=response.status, response=body))
            check(response.status in (expected if isinstance(expected,tuple) else (expected,)),
                f'run={run} request={payload["requestId"]} HTTP {response.status}: {body}')
            return body

    def snapshot(stage):
        state=json.loads(db.sql(f'''SELECT json_build_object(
          'run',(SELECT json_build_object('hp',"BossHp",'version',"StateVersion",'status',"Status") FROM "RaidRuns" WHERE "Id"='{run}'),
          'balances',(SELECT json_agg(t ORDER BY t."AccountId") FROM (SELECT "AccountId","Balance" FROM "ActionPointAccounts" WHERE "AccountId" IN ('{aid}','{bid}'))t),
          'characters',(SELECT json_agg(t ORDER BY t."AccountId") FROM (SELECT "AccountId","CurrentHp","MaxHp","Alive" FROM "RaidCharacters" WHERE "RaidRunId"='{run}')t),
          'participants',(SELECT json_agg(t ORDER BY t."AccountId") FROM (SELECT "AccountId","Contribution" FROM "RaidRunParticipants" WHERE "RaidRunId"='{run}')t),
          'actions',COALESCE((SELECT json_agg(t ORDER BY t."Id") FROM "RaidActions" t WHERE "RaidRunId"='{run}'),'[]'),
          'ledger',(SELECT json_agg(t ORDER BY t."Id") FROM "ActionPointLedgerEntries" t WHERE "AccountId" IN ('{aid}','{bid}')),
          'allocations',COALESCE((SELECT json_agg(t ORDER BY t."DebitId",t."CreditId") FROM "RaidIncomeAllocations" t WHERE "AccountId" IN ('{aid}','{bid}')),'[]'),
          'settlements',(SELECT count(*) FROM "RaidSettlements" WHERE "RaidRunId"='{run}'));'''))
        states=[request(battle,actor) for actor in (a,b)]
        STATES.append(dict(stage=stage,runId=run,database=state,battle=states))
        for row in state['balances']:
            net=sum(e['Amount'] if e['Direction']=='Credit' else -e['Amount'] for e in state['ledger'] if e['AccountId']==row['AccountId'])
            check(row['Balance']==net and net>=0, f'{stage}: account={row["AccountId"]} ledger mismatch')
        debits=[e for e in state['ledger'] if e.get('RaidRunId')==run]
        check(len(debits)==len(state['actions']),f'{stage}: run={run} action/debit mismatch')
        check(sum(x['Amount'] for x in state['allocations'])==sum(x['Amount'] for x in debits),f'{stage}: allocation mismatch')
        for act in state['actions']:
            check(sum(e['Id']==act['LedgerEntryId'] and e['RaidActionId']==act['Id'] and e['Amount']==act['PointCost'] for e in debits)==1,
                f'{stage}: action={act["Id"]} debit mismatch')
        check(state['run']['hp']>=0 and all(0<=c['CurrentHp']<=c['MaxHp'] for c in state['characters']),f'{stage}: negative or excessive HP')
        for public in states:
            check(public['version']==state['run']['version'] and public['boss']['currentHp']==state['run']['hp'],f'{stage}: battle readback')
            check(public['teamContribution']==sum(p['Contribution'] for p in state['participants']),f'{stage}: contribution readback')
        return state

    def passed(name):
        CASES.append(name)
        print('PASS '+name,flush=True)

    # An attack and a teammate heal contend for the same version; the loser refreshes and retries its own ID.
    db.sql(f'''UPDATE "RaidCharacters" SET "CurrentHp"="MaxHp"-2 WHERE "RaidRunId"='{run}' AND "AccountId"='{aid}';''')
    before=snapshot('independent-before')
    attack=dict(requestId=str(uuid4()),expectedVersion=0,kind='attack')
    support=dict(requestId=str(uuid4()),expectedVersion=0,kind='support',targetMembershipId=am)
    replies=raid.race(lambda:action(a,attack,(200,409)),lambda:action(b,support,(200,409)))
    check(sum('actionId' in x for x in replies)==1 and sum(x.get('errorCode')=='raid_version_stale' for x in replies)==1,'Independent race must serialize at version 0')
    snapshot('independent-first-writer')
    loser=next(i for i,x in enumerate(replies) if 'errorCode' in x)
    action((a,b)[loser],(attack,support)[loser] | dict(expectedVersion=1))
    after=snapshot('independent-after')
    check(after['run']['version']==2 and after['run']['hp']==before['run']['hp']-5 and
        sum(x['Contribution'] for x in after['participants'])==7 and all(x['CurrentHp']==x['MaxHp'] for x in after['characters']), 'Attack/heal effects not applied once')
    passed('two-independent-actions-with-stale-version-refresh')

    raid.earn_point(a,item)
    before=snapshot('duplicate-before')
    duplicate=dict(requestId=str(uuid4()),expectedVersion=2,kind='attack')
    first,second=raid.race(lambda:action(a,duplicate),lambda:action(a,duplicate))
    check(first==second and action(a,duplicate)==first,'Duplicate action receipt changed')
    after=snapshot('duplicate-after')
    check(len(after['actions'])==len(before['actions'])+1 and after['run']['hp']==before['run']['hp']-5 and
        sum(x['Contribution'] for x in after['participants'])==12,'Duplicate damage or contribution')
    passed('concurrent-and-sequential-same-request-replay')

    before=snapshot('forgery-before')
    valid=dict(requestId=str(uuid4()),expectedVersion=3,kind='attack')
    for extra in (dict(attack=999),dict(damage=999),dict(pointCost=0),dict(accountId=bid),dict(actorId=bid)):
        action(a,valid|extra,400)
    check(action(outsider,valid,404)['errorCode']=='raid_run_not_found','Outsider accepted')
    check(snapshot('forgery-after')==before,'Forged request changed battle or balances')
    passed('forged-power-cost-actor-and-nonparticipant-rejected')

    raid.earn_point(a,item)
    before=snapshot('failure-before')
    retry=dict(requestId=str(uuid4()),expectedVersion=3,kind='attack')
    old_count=len(before['actions'])
    db.sql(f'''CREATE SEQUENCE action221_seen;
        CREATE FUNCTION action221_fail() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
        IF NEW."Id"='{run}' AND NEW."StateVersion">OLD."StateVersion" THEN
          IF (SELECT count(*) FROM "ActionPointLedgerEntries" WHERE "RaidRunId"='{run}') <= {old_count}
            THEN RAISE EXCEPTION 'Failure did not reach post-debit stage'; END IF;
          PERFORM nextval('action221_seen');
          RAISE EXCEPTION 'Injected battle write failure after debit'; END IF; RETURN NEW; END; $$;
        CREATE TRIGGER action221_fail BEFORE UPDATE ON "RaidRuns" FOR EACH ROW EXECUTE FUNCTION action221_fail();''')
    try:
        action(a,retry,500)
        check(db.sql('SELECT is_called FROM action221_seen;')=='t','Fault did not occur after debit before battle update')
    finally:
        db.sql('DROP TRIGGER action221_fail ON "RaidRuns"; DROP FUNCTION action221_fail(); DROP SEQUENCE action221_seen;')
    check(snapshot('failure-rollback')==before,'Post-debit battle failure left residual data')
    receipt=action(a,retry)
    check(action(a,retry)==receipt,'Rollback retry replay changed')
    after=snapshot('failure-retry-after')
    check(after['run']['version']==4 and after['run']['hp']==1 and len(after['actions'])==old_count+1,'Retry failed to apply exactly once')
    passed('post-debit-battle-write-failure-rollback-and-retry')

    for actor in (a,b): raid.earn_point(actor,item)
    before=snapshot('last-hit-before')
    hits=[dict(requestId=str(uuid4()),expectedVersion=4,kind='attack') for _ in (a,b)]
    replies=raid.race(lambda:action(a,hits[0],(200,409)),lambda:action(b,hits[1],(200,409)))
    winner=next(i for i,x in enumerate(replies) if 'actionId' in x)
    check(sum('actionId' in x for x in replies)==1 and replies[1-winner].get('errorCode')=='raid_ended','Final hit charged both players')
    check(replies[winner]['damage']==1 and action((a,b)[winner],hits[winner])==replies[winner],'Final damage or replay incorrect')
    after=snapshot('last-hit-after')
    check(after['run']['hp']==0 and after['run']['version']==5 and after['settlements']==1 and
        len(after['actions'])==len(before['actions'])+1 and sum(x['Contribution'] for x in after['participants'])==18 and
        sum(x['Balance'] for x in after['balances'])==1,'Overkill or duplicate final charge')
    passed('two-player-final-hit-clamped-and-single-charge')


if __name__=='__main__':
    OUT.mkdir(parents=True,exist_ok=True)
    report=dict(status='failed',cases=CASES,states=STATES,requests=REQUESTS)
    raid.exercise=exercise
    try:
        raid.main()
        report['status']='passed'
    except Exception as error:
        report['error']=str(error)
        print('Last records: '+json.dumps(STATES[-1] if STATES else {},ensure_ascii=True),flush=True)
        raise
    finally:
        (OUT/'results.json').write_text(json.dumps(compact_report(report),ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
