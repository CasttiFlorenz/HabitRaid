"""#245: two real runs, missed notices, restart, offline expiry and persistent growth.

Reuses #244's clock, isolated Docker services and first-run fixture. Existing terminal,
history pagination and failure-injection matrices are not rerun.
"""
import argparse, importlib.util, json
from datetime import datetime, timedelta, timezone
from pathlib import Path
from uuid import uuid4

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location('endings245', ROOT/'scripts/test-raid-endings.py')
end = importlib.util.module_from_spec(spec); spec.loader.exec_module(end)
env, db, q = end.env, end.db, end.q
OUT = None


def setup(keep):
    global OUT
    end.setup(keep)
    OUT = ROOT/('artifacts/offline-raid-continuity-manual' if keep else 'artifacts/offline-raid-continuity')
    OUT.mkdir(parents=True, exist_ok=True); end.OUT = env.OUT = OUT
    env.PROJECT = 'habitraid-continuity-manual' if keep else 'habitraid-continuity-'+uuid4().hex[:8]
    db.PROJECT = env.PROJECT; db.BASE_URL = 'http://127.0.0.1:19085'


def write(name, value):
    (OUT/name).write_text(json.dumps(value, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')


def sql_json(statement):
    return json.loads(db.sql(statement))


def accounts_sql(scene):
    return ','.join("'"+a['id']+"'" for a in scene['accounts'])


def finance(scene):
    ids = accounts_sql(scene)
    return sql_json(f'''SELECT json_agg(json_build_object('actor',a."Nickname",'balance',b."Balance",
        'level',p."Level",'experience',p."Experience",'items',(SELECT json_agg(i."ItemId" ORDER BY i."ItemId") FROM "UserItems" i WHERE i."AccountId"=a."Id")) ORDER BY a."Nickname")
        FROM "Accounts" a JOIN "ActionPointAccounts" b ON b."AccountId"=a."Id" JOIN "UserProgresses" p ON p."AccountId"=a."Id" WHERE a."Id" IN ({ids});''')


def sources(scene):
    ids = accounts_sql(scene)
    ledger = sql_json(f'''SELECT json_agg(json_build_object('id',"Id",'accountId',"AccountId",'checkInId',"CheckInId",'runId',"RaidRunId",'actionId',"RaidActionId",'direction',"Direction",'amount',"Amount") ORDER BY "Id") FROM "ActionPointLedgerEntries" WHERE "AccountId" IN ({ids});''')
    allocations = sql_json(f'''SELECT json_agg(json_build_object('debitId',"DebitId",'creditId',"CreditId",'amount',"Amount",'offset',"CreditOffset") ORDER BY "DebitId","CreditId") FROM "RaidIncomeAllocations" WHERE "AccountId" IN ({ids});''')
    return dict(ledger=ledger, allocations=allocations)


def characters(run):
    return sql_json(f'''SELECT json_agg(json_build_object('actor',"DisplayName",'level',"Level",'maxHp',"MaxHp",'hp',"CurrentHp",'attack',"Attack",'defense',"Defense",'rescuesUsed',"RescuesUsed",'rescueLimit',"RescueLimit") ORDER BY "DisplayName") FROM "RaidCharacters" WHERE "RaidRunId"='{run}';''')


def settlement(run):
    return sql_json(f'''SELECT json_build_object('runId',"RaidRunId",'reason',"Reason",'phase',"Phase",'endedAtUtc',"EndedAtUtc",'completedAtUtc',"CompletedAtUtc",'bossHp',"FinalBossHp",'count',(SELECT count(*) FROM "RaidSettlements" WHERE "RaidRunId"='{run}')) FROM "RaidSettlements" WHERE "RaidRunId"='{run}';''')


def report(run, token):
    return q(f'raid-runs/{run}/report', token)


def first_run(base):
    scene = end.fixture('Victory', base); tokens = end.login(scene)
    path = f'squads/{scene["squadId"]}/raid-runs/{scene["runId"]}'
    target = next(m['membershipId'] for m in q(f'squads/{scene["squadId"]}/members', tokens[0])['items'] if m['isMe'])
    # A real rescue supplies old injury/rescue use for the next-run reset comparison.
    v = q(path, tokens[1])['version']
    q(path+'/actions', tokens[1], 200, dict(requestId=str(uuid4()),kind='rescue',expectedVersion=v,targetMembershipId=target))
    scene['firstBeforeEnd'] = characters(scene['runId'])
    v = q(path, tokens[1])['version']
    q(path+'/actions', tokens[1], 200, dict(requestId=str(uuid4()),kind='attack',expectedVersion=v))
    end.wait(f'''SELECT "Phase" FROM "RaidSettlements" WHERE "RaidRunId"='{scene["runId"]}';''', 'Completed')
    scene['firstReport'] = [report(scene['runId'], t) for t in tokens]
    scene['afterFirst'] = finance(scene); scene['sources'] = sources(scene)
    assert {p['actor']:p['balance'] for p in scene['afterFirst']} == {scene['accounts'][0]['nickname']:1,scene['accounts'][1]['nickname']:0}
    assert all(p['level']==1 and 0<p['experience']<10 and p['items']==['leaf'] for p in scene['afterFirst'])
    assert len(scene['sources']['ledger'])==11 and len(scene['sources']['allocations'])==5
    assert all(e['checkInId'] for e in scene['sources']['ledger'] if e['direction']=='Credit')
    assert all(e['runId']==scene['runId'] for e in scene['sources']['ledger'] if e['direction']=='Debit')
    # Remove inbox dependence through the actual acknowledgement API, not report reads.
    for t in tokens:
        notices = q('raid-runs/notifications', t)
        assert any(n['runId']==scene['runId'] for n in notices)
        for n in notices:q('raid-runs/notifications/'+n['notificationId']+'/ack',t,204,method='POST')
        assert q('raid-runs/notifications',t)==[]
        q('auth/logout',t,204,method='POST')
    env.compose('restart','api'); env.inv.wait_for_api()
    for t, old in zip(end.login(scene), scene['firstReport']):
        history = q('raid-runs/history',t)['items']
        assert [h['raidRunId'] for h in history]==[scene['runId']]
        assert report(history[0]['raidRunId'],t)==old
        assert q(f'squads/{scene["squadId"]}/raid-lobby',t)['phase']=='completed'
        profile=q('auth/me',t); items=q('auth/me/items',t)['items']
        assert profile['level']==1 and profile['experience']==old['reward']['experience']['amount']
        assert any(i['id']=='leaf' and i['sourceRaidRunIds']==[scene['runId']] for i in items)
    assert finance(scene)==scene['afterFirst'] and sources(scene)==scene['sources']
    return scene


def checkpoint(scene):
    """Capture a real next run, started by automation or by the two device users."""
    token=end.login(scene)[0]
    lobby=q(f'squads/{scene["squadId"]}/raid-lobby',token)
    assert lobby['phase']=='active', 'Start the second run on both devices before checkpoint'
    run=lobby['runId']; assert run!=scene['runId']
    second=q(f'squads/{scene["squadId"]}/raid-runs/{run}',token)
    scene['secondRunId']=run; scene['secondEndsAt']=db.sql(f'''SELECT "EndsAt" FROM "RaidRuns" WHERE "Id"='{run}';''')
    scene['secondAtStart']=characters(run)
    assert all(p['level']==1 and p['hp']==p['maxHp'] and p['rescuesUsed']==0 for p in scene['secondAtStart'])
    assert all(p['maxHp']==old['maxHp'] and p['attack']==old['attack'] for p,old in zip(scene['secondAtStart'],scene['firstBeforeEnd']))
    assert finance(scene)==scene['afterFirst'] and sources(scene)==scene['sources']
    assert second['runId']==run
    write('scene.private.json',scene)


def offline_expiry(scene):
    assert 'secondRunId' in scene, 'Capture the second run first'
    for token in end.login(scene):q('auth/logout',token,204,method='POST')
    # No game-client request occurs between this clock change and SQL-confirmed completion.
    requested_at=datetime.now(timezone.utc).isoformat()
    end.stamp(datetime.fromisoformat(scene['secondEndsAt']))
    end.wait(f'''SELECT "Phase" FROM "RaidSettlements" WHERE "RaidRunId"='{scene["secondRunId"]}';''','Completed')
    scene['offlineCompletion'] = dict(hostObservedAtUtc=datetime.now(timezone.utc).isoformat(),clockAdvancedAtHostUtc=requested_at,**settlement(scene['secondRunId']))
    assert scene['offlineCompletion']['reason']=='Timeout' and scene['offlineCompletion']['count']==1
    write('scene.private.json',scene)


def verify(scene):
    assert finance(scene)==scene['afterFirst'] and sources(scene)==scene['sources']
    run=scene['secondRunId']; first=settlement(scene['runId']); second=settlement(run)
    assert first['count']==second['count']==1 and second['phase']=='Completed'
    assert first['reason']=='Victory' and second['reason']=='Timeout'
    grants=sql_json(f'''SELECT json_build_object('experienceEntries',(SELECT count(*) FROM "ExperienceEntries" WHERE "SourceId"='{scene["runId"]}'),'rewardRows',(SELECT count(*) FROM "SettlementRewards" WHERE "RaidRunId"='{scene["runId"]}'),'secondRewardRows',(SELECT count(*) FROM "SettlementRewards" WHERE "RaidRunId"='{run}'));''')
    assert grants==dict(experienceEntries=2,rewardRows=4,secondRewardRows=0)
    tokens=end.login(scene)
    for t in tokens:q('auth/logout',t,204,method='POST')
    env.compose('restart','api'); env.inv.wait_for_api()
    for i,t in enumerate(end.login(scene)):
        history=q('raid-runs/history',t)['items']
        assert [h['raidRunId'] for h in history]==[run,scene['runId']]
        assert all(h['squadId']==scene['squadId'] and h['phase']=='Completed' for h in history)
        assert report(scene['runId'],t)==scene['firstReport'][i]
        expired=report(run,t)
        assert expired['reason']=='Timeout' and expired['reward']['noRewardReason']=='raid_timeout'
        assert report(run,t)==expired
    assert finance(scene)==scene['afterFirst'] and sources(scene)==scene['sources']
    assert db.sql(f'''SELECT count(*) FROM "RaidActions" WHERE "RaidRunId"='{run}';''')=='0'
    return dict(status='passed',environment=json.loads((OUT/'environment.json').read_text(encoding='utf-8')),squadId=scene['squadId'],first=first,second=second,
        firstBeforeEnd=scene['firstBeforeEnd'],secondAtStart=scene['secondAtStart'],afterSecond=characters(run),
        persistentAccounts=scene['afterFirst'],incomeAndDebits=scene['sources'],grants=grants,offlineCompletion=scene['offlineCompletion'],
        missedInboxHistoryRecovered=True,restartReloginBothReportsStable=True,growthAndBalanceContinuous=True)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command',nargs='?',default='auto',choices=['auto','prepare','checkpoint','expire','verify'])
    args=parser.parse_args(); keep=args.command!='auto'; setup(keep)
    file=OUT/'scene.private.json'
    if args.command in ('auto','prepare'):
        if keep and file.exists():print('Existing manual scene preserved');return
        result=dict(status='failed')
        try:
            base=end.environment(); scene=first_run(base)
            end.stamp(base+timedelta(minutes=11))
            write('scene.private.json',scene)
            if keep:write('accounts.private.json',scene['accounts'])
            print('PASS first victory, rescue history, missed notices and restart history recovery',flush=True)
            if keep:return
            scene['secondRunId']=end.start(scene); checkpoint(scene)
            print('PASS same-team second run uses new level; balance and source records unchanged',flush=True)
            offline_expiry(scene); result=verify(scene)
            print('PASS offline timeout before client request; two original reports and one-time rewards',flush=True)
        except Exception as error:
            result['error']=str(error)
            logs=env.compose('logs','--no-color',check=False)
            (OUT/'compose.log').write_text(logs.stdout+logs.stderr,encoding='utf-8')
            raise
        finally:
            if not keep:
                result['cleanupExitCode']=env.compose('down','-v','--remove-orphans',check=False).returncode
                write('results.json',result)
        assert result['cleanupExitCode']==0
    else:
        scene=json.loads(file.read_text(encoding='utf-8'))
        if args.command=='checkpoint':checkpoint(scene)
        elif args.command=='expire':offline_expiry(scene)
        else:write('manual-results.json',verify(scene))
        print('PASS '+args.command,flush=True)


if __name__=='__main__':main()
