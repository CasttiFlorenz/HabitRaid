"""Focused readiness/start acceptance; reuses the existing disposable authenticated HTTP runner."""
import importlib.util
import json
from pathlib import Path
from uuid import uuid4

spec=importlib.util.spec_from_file_location('raid',Path(__file__).with_name('test-raid-preparation.py'))
raid=importlib.util.module_from_spec(spec);spec.loader.exec_module(raid)
inv,db,request,check=raid.inv,raid.db,raid.request,raid.check
db.PROJECT='habitraid-start-regression-'+uuid4().hex[:10]
OUT=db.ROOT/'artifacts/raid-start-regression'
RECORDS=[]


def exercise():
    aid,a=inv.account();bid,b=inv.account()
    team=inv.team(a);base=f'squads/{team}'
    bm=request('squad-invitations/join',b,201,dict(code=inv.create(team,a)['code'],requestId=str(uuid4())))['membershipId']
    am=next(m['membershipId'] for m in request(base+'/members',a)['items'] if m['isMe'])
    item,=request(base+'/raid-options',a)
    for actor in (a,b):raid.earn_point(actor,item)
    config=base+'/raid-preparation';start=config+'/start';choice=config+'/participation'
    data=dict(templateId=item['templateId'],templateVersion=item['templateVersion'],participantMembershipIds=[am,bm],objective='defeat-boss',durationMinutes=1440,difficulty='normal')
    current=request(config,a,200,data,method='PUT')
    def version():return dict(preparationId=current['preparationId'],version=current['version'])
    def count():return int(db.sql(f'''SELECT count(*) FROM "RaidRuns" WHERE "RaidPreparationId"='{current["preparationId"]}';'''))
    def observe(stage,actor='A',result=None):
        ready=[request(config+'/readiness',token) for token in (a,b)]
        RECORDS.append(dict(stage=stage,actor=actor,version=current['version'],readyCount=ready[0]['preparation']['readyCount'],runCount=count(),readiness=ready,result=result))
        return ready
    def confirm():
        for actor in (a,b):request(choice,actor,200,version()|dict(participating=True),method='PUT')
    confirm();observe('both-confirmed')
    old=version()
    current=request(config,a,200,data|dict(preparationId=current['preparationId'],expectedVersion=current['version'],durationMinutes=2880),method='PUT')
    check(current['readyCount']==0,'Duration edit reused old confirmations')
    check(request(start,a,409,old)['errorCode']=='raid_preparation_stale','Old config started')
    check(request(choice,b,409,old|dict(participating=True),method='PUT')['errorCode']=='raid_reconfirmation_required','Old confirmation accepted')
    observe('duration-reset-and-old-version-rejected')
    confirm();request(choice,b,200,version()|dict(participating=False),method='PUT')
    check(request(start,a,409,version())['errorCode']=='raid_requirements_not_met','Cancelled player still started')
    check(observe('cancelled-confirmation')[0]['preparation']['readyCount']==1,'Cancel did not reduce ready count')
    request(choice,b,200,version()|dict(participating=True),method='PUT')
    current=request(config,a,200,data|dict(preparationId=current['preparationId'],expectedVersion=current['version'],durationMinutes=2880,difficulty='hard'),method='PUT')
    check(current['readyCount']==0,'Difficulty edit reused confirmations')
    rejected=request(config,a,400,data|dict(preparationId=current['preparationId'],expectedVersion=current['version'],objective='invalid-objective'),method='PUT')
    check(rejected['errorCode']=='invalid_raid_configuration','Invalid objective accepted')
    observe('difficulty-reset-and-invalid-objective-rejected',result=rejected)
    confirm()
    request(base+'/transfer-leadership',a,204,dict(membershipId=bm))
    check(request(start,a,403,version())['errorCode']=='leader_required','Old leader started')
    preview=observe('leadership-transferred-and-reconfirmed','B')[1]['preview']
    first,second=raid.race(lambda:request(start,b,200,version()),lambda:request(start,b,200,version()))
    check(first==second and count()==1,'Concurrent start duplicated run')
    run=first['runId']
    characters=json.loads(db.sql(f'''SELECT json_agg(json_build_object('membershipId',p."MembershipId",'level',c."Level",'maxHp',c."MaxHp",'currentHp',c."CurrentHp",'attack',c."Attack",'defense',c."Defense",'contribution',p."Contribution"))
        FROM "RaidCharacters" c JOIN "RaidRunParticipants" p ON p."RaidRunId"=c."RaidRunId" AND p."AccountId"=c."AccountId" WHERE c."RaidRunId"='{run}';'''))
    check(first['bossHp']==preview['bossMaxHp']==24 and all(p['contribution']==0 and p['currentHp']==p['maxHp'] for p in first['participants']),'Wrong initial HP/contribution')
    for expected in preview['characters']:
        actual=next(p for p in characters if p['membershipId']==expected['membershipId'])
        check(all(actual[k]==expected[k] for k in ('level','maxHp','attack','defense')),'Preview/database mismatch')
    for actor in (a,b):
        state=request(base+'/raid-runs/'+run,actor)
        check(state['boss']['currentHp']==24 and state['teamContribution']==0 and len(state['members'])==2,'Both sides disagree about opening')
    observe('concurrent-start-single-run','B',first)
    reject=[]
    for path,actor,payload in [(base+'/leave',a,dict(membershipId=am)),(base+'/remove',b,dict(membershipId=am)),
        (base+'/disband',b,dict(confirmed=True,expectedVersion=request(base,b)['version']))]:
        error=request(path,actor,409,payload);check(error['errorCode']=='raid_roster_locked','Active roster was changed');reject.append(error)
    check(count()==1 and request(base,b)['memberCount']==2,'Roster rejection broke the run')
    observe('active-roster-preserved','B',reject)
    RECORDS.append(dict(stage='opening-database',squadId=team,runId=run,characters=characters))
    print('PASS confirmation invalidation, old leader, concurrent single start, matching snapshots and active roster lock',flush=True)


if __name__=='__main__':
    OUT.mkdir(parents=True,exist_ok=True);raid.exercise=exercise
    result=dict(status='failed',records=RECORDS)
    try:raid.main();result['status']='passed'
    except Exception as error:result['error']=str(error);raise
    finally:(OUT/'results.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
