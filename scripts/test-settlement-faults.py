"""#243 gaps only: kill API during grant, delivery-worker failure, precise post-settlement locking.

Reuse authenticated fixtures and disposable Compose. Earlier deadline-race, offline
timeout and row-lock race tests are referenced by the report instead of rerun.
"""
import importlib.util
import json
import subprocess
import time
from pathlib import Path
from uuid import uuid4

spec=importlib.util.spec_from_file_location('raid',Path(__file__).with_name('test-raid-preparation.py'))
raid=importlib.util.module_from_spec(spec);spec.loader.exec_module(raid)
inv,db,q=raid.inv,raid.db,raid.request
db.PROJECT='habitraid-settlement-faults-'+uuid4().hex[:10]
OUT=db.ROOT/'artifacts/settlement-faults'
evidence={'status':'failed','stages':[]}


def service_logs():
    container=db.compose('ps','-a','-q','api').stdout.strip()
    result=subprocess.run(['docker','logs',container],capture_output=True,text=True,encoding='utf-8',errors='replace')
    return result.stdout+result.stderr


def wait(query,expected,seconds=45):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline:
        result=db.sql(query)
        if result==expected:return
        time.sleep(.3)
    raise AssertionError(f'Database did not reach {expected!r}: {result!r}')


def exercise():
    aid,a=inv.account();bid,b=inv.account();_,outsider=inv.account()
    team=inv.team(a)
    q('squad-invitations/join',b,201,dict(code=inv.create(team,a)['code'],requestId=str(uuid4())))
    def earn(token,name):
        habit=q('habits',token,201,dict(name=name,requestId=str(uuid4())))['id']
        plan=q(f'habits/{habit}/check-in-plan',token,200,dict(expectedVersion=1,requestId=str(uuid4()),method='count',weeklyTargetDays=3,targetCount=1,unit='page'),method='PUT')
        return q(f'habits/{habit}/check-ins',token,201,dict(requestId=str(uuid4()),planVersion=plan['version'],count=1,unit='page'))['id']
    credits={actor:[earn(token,f'Grant income {i}') for i in range(3)] for actor,token in [(aid,a),(bid,b)]}
    base=f'squads/{team}'
    roster=q(base+'/members',a)['items'];option,=q(base+'/raid-options',a)
    prep=q(base+'/raid-preparation',a,200,dict(templateId=option['templateId'],templateVersion=option['templateVersion'],participantMembershipIds=[m['membershipId'] for m in roster],objective='defeat-boss',durationMinutes=1440,difficulty='normal'),method='PUT')
    identity=dict(preparationId=prep['preparationId'],version=prep['version'])
    for token in (a,b):q(base+'/raid-preparation/participation',token,200,identity|dict(participating=True),method='PUT')
    run=q(base+'/raid-preparation/start',a,200,identity)['runId']
    evidence.update(runId=run,initialBalances=[3,3])
    # Sequence changes are visible even while the reward transaction is blocked.
    # Notification insert occurs after the first recipient's XP and item writes.
    db.sql(f'''CREATE SEQUENCE settlement_fault_probe;
        CREATE FUNCTION settlement_fault_pause() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN IF NEW."RaidRunId"='{run}' THEN
            IF NOT EXISTS (SELECT FROM "ExperienceEntries" WHERE "SourceId"=NEW."RaidRunId" AND "AccountId"=NEW."AccountId")
                OR (SELECT count(*) FROM "SettlementRewards" WHERE "RaidRunId"=NEW."RaidRunId" AND "AccountId"=NEW."AccountId")<>2
                THEN RAISE EXCEPTION 'Grant probe did not follow actual XP and item writes'; END IF;
            PERFORM nextval('settlement_fault_probe'); PERFORM pg_sleep(120);
        END IF; RETURN NEW; END $$;
        CREATE TRIGGER settlement_fault_pause BEFORE INSERT ON "SettlementNotifications"
        FOR EACH ROW EXECUTE FUNCTION settlement_fault_pause();
        ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "DeliveryAttemptFault"
        CHECK ("RaidRunId" <> '{run}' OR "Attempts"=0) NOT VALID;''')
    def snapshot():
        return json.loads(db.sql(f'''SELECT json_build_object(
            'phase',(SELECT "Phase" FROM "RaidSettlements" WHERE "RaidRunId"='{run}'),
            'settlements',(SELECT count(*) FROM "RaidSettlements" WHERE "RaidRunId"='{run}'),
            'experienceSources',(SELECT count(*) FROM "ExperienceEntries" WHERE "SourceId"='{run}'),
            'rewardRows',(SELECT count(*) FROM "SettlementRewards" WHERE "RaidRunId"='{run}'),
            'notifications',(SELECT count(*) FROM "SettlementNotifications" WHERE "RaidRunId"='{run}'),
            'lockedCredits',(SELECT count(*) FROM "DailyCheckIns" WHERE "AccountId" IN ('{aid}','{bid}') AND "SettledAtUtc" IS NOT NULL),
            'players',(SELECT json_agg(json_build_object('actor',CASE WHEN u."Id"='{aid}' THEN 'A' ELSE 'B' END,
                'experience',p."Experience",'level',p."Level",'balance',b."Balance",
                'rewardRows',(SELECT count(*) FROM "SettlementRewards" r WHERE r."RaidRunId"='{run}' AND r."AccountId"=u."Id"),
                'experienceSources',(SELECT count(*) FROM "ExperienceEntries" x WHERE x."SourceId"='{run}' AND x."AccountId"=u."Id"),
                'items',(SELECT json_agg(i."ItemId" ORDER BY i."ItemId") FROM "UserItems" i WHERE i."AccountId"=u."Id")))
                FROM "Accounts" u LEFT JOIN "UserProgresses" p ON p."AccountId"=u."Id" JOIN "ActionPointAccounts" b ON b."AccountId"=u."Id" WHERE u."Id" IN ('{aid}','{bid}')));'''))
    for version,token in enumerate((a,b,a,b)):
        receipt=q(base+f'/raid-runs/{run}/actions',token,200,dict(requestId=str(uuid4()),kind='attack',expectedVersion=version))
    assert receipt['bossHp']==0
    wait("SELECT is_called FROM settlement_fault_probe;",'t')
    before=snapshot()
    assert before['experienceSources']==before['rewardRows']==before['lockedCredits']==0
    db.compose('kill','-s','SIGKILL','api')
    # PostgreSQL can keep a sleeping query until its next socket I/O even after
    # the client process dies. Close that isolated orphan connection explicitly.
    terminated=db.sql('''SELECT pg_terminate_backend(pid) FROM pg_stat_activity
        WHERE pid<>pg_backend_pid() AND wait_event='PgSleep'
        AND query LIKE '%INSERT INTO "SettlementNotifications"%';''')
    assert terminated=='t','Expected exactly one interrupted grant connection'
    wait('''SELECT count(*) FROM pg_stat_activity WHERE wait_event='PgSleep' AND query LIKE '%SettlementNotifications%';''','0')
    crashed=snapshot()
    assert crashed==before and crashed['notifications']==0 and crashed['phase']=='Pending'
    evidence['stages'].append(dict(stage='process-killed-after-first-grants',phase=crashed['phase'],committedExperience=0,committedRewards=0,lockedCredits=0,probeReached=True,orphanDatabaseConnectionClosed=True))
    db.sql('DROP TRIGGER settlement_fault_pause ON "SettlementNotifications"; DROP FUNCTION settlement_fault_pause();')
    inv.restart_api()
    wait(f'''SELECT "Phase" FROM "RaidSettlements" WHERE "RaidRunId"='{run}';''','Completed')
    recovered=snapshot()
    assert (recovered['settlements'],recovered['experienceSources'],recovered['rewardRows'],recovered['notifications'],recovered['lockedCredits'])==(1,2,4,2,4)
    assert all(p['experience']==10 and p['level']==2 and p['items']==['leaf'] and p['rewardRows']==2 and p['experienceSources']==1 for p in recovered['players'])
    evidence['stages'].append(dict(stage='startup-recovered-without-business-request',phase='Completed',settlements=1,experienceSources=2,rewardRows=4,notifications=2,lockedCredits=4))
    # Explicit delivery-worker failure, distinct from a failed notification INSERT at grant time.
    deadline=time.monotonic()+20
    delivery_logs=[]
    while time.monotonic()<deadline:
        lines=service_logs().splitlines()
        delivery_logs=[line.strip() for line in lines if 'attempt' in line and 'failed' in line and 'Notification' in line]
        if delivery_logs:break
        time.sleep(.3)
    assert delivery_logs,'Delivery fault was not observed by the real background worker'
    assert snapshot()==recovered,'Delivery failure changed grants or accounts'
    assert db.sql(f'''SELECT count(*) FROM "SettlementNotifications" WHERE "RaidRunId"='{run}' AND "Attempts"=0;''')=='2'
    evidence['stages'].append(dict(stage='delivery-worker-failed',financialStateUnchanged=True,attempts=[0,0],log=delivery_logs[0]))
    db.sql('ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "DeliveryAttemptFault";')
    # Restart repeats settlement scanning and resumes delivery; no participant is connected.
    inv.restart_api()
    wait(f'''SELECT count(*) FROM "SettlementNotifications" WHERE "RaidRunId"='{run}' AND "Attempts">=1;''','2')
    assert snapshot()==recovered,'Retry/restart duplicated rewards or changed accounts'
    for token in (a,b):
        notice,=q('raid-runs/notifications',token)
        q(f"raid-runs/notifications/{notice['notificationId']}/ack",outsider,404,method='POST')
        for _ in range(2):q(f"raid-runs/notifications/{notice['notificationId']}/ack",token,204,method='POST')
        assert not q('raid-runs/notifications',token)
        assert q(f'raid-runs/{run}/report',token)['phase']=='completed'
    q(f'raid-runs/{run}/report',outsider,404)
    assert snapshot()==recovered,'Notification acknowledgement changed financial state'
    evidence['stages'].append(dict(stage='restart-retry-and-duplicate-ack',financialStateUnchanged=True,foreignReportAndAck=404,notificationsDelivered=2))
    # Restore sufficient balance with genuine new income before checking settlement-specific rejection.
    for i in range(2):earn(a,f'After settlement credit {i}')
    used=json.loads(db.sql(f'''SELECT json_agg("Id") FROM "DailyCheckIns" WHERE "AccountId"='{aid}' AND "SettledAtUtc" IS NOT NULL;'''))
    for checkin in used:
        error=q(f'check-ins/{checkin}/withdraw',a,409,method='POST')
        assert error['errorCode']=='check_in_already_settled'
    unused=next(c for c in credits[aid] if c not in used)
    assert q(f'check-ins/{unused}/withdraw',a,200,method='POST')['status']=='Withdrawn'
    final=snapshot()
    assert final['lockedCredits']==4 and final['experienceSources']==2 and final['rewardRows']==4
    details=json.loads(db.sql(f'''SELECT json_agg(json_build_object('actor',CASE WHEN c."AccountId"='{aid}' THEN 'A' ELSE 'B' END,'checkInId',c."Id",'status',c."Status",'settledAtUtc',c."SettledAtUtc")) FROM "DailyCheckIns" c WHERE c."AccountId" IN ('{aid}','{bid}');'''))
    notices=json.loads(db.sql(f'''SELECT json_agg(json_build_object('status',"Status",'attempts',"Attempts")) FROM "SettlementNotifications" WHERE "RaidRunId"='{run}';'''))
    assert len(notices)==2 and all(n['status']=='Delivered' and n['attempts']>=1 for n in notices)
    evidence.update(status='passed',recoveredState=recovered,finalPlayers=final['players'],checkins=details,notifications=notices)
    evidence['stages'].append(dict(stage='replenish-then-withdraw',usedRejected='check_in_already_settled',unusedWithdrawn=True,lockedCredits=4))
    print('PASS #243 actual mid-grant process kill, startup recovery, delivery failure/retry, single grants and precise funded withdrawal rejection',flush=True)


if __name__=='__main__':
    OUT.mkdir(parents=True,exist_ok=True);raid.exercise=exercise
    original=raid.exercise
    def checked_exercise():
        try:original()
        except Exception:
            (OUT/'service-error.log').write_text(service_logs(),encoding='utf-8')
            raise
    raid.exercise=checked_exercise
    try:raid.main()
    except Exception as error:evidence['status']='failed';evidence['error']=str(error);raise
    finally:(OUT/'results.json').write_text(json.dumps(evidence,indent=2)+'\n',encoding='utf-8')
