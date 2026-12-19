"""#223: reuse real Android/SignalR recovery and check-in return; reconcile both clients and ledger."""
import importlib.util,json
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'artifacts/raid-collaboration'
records=[]

def load(name,file):
    spec=importlib.util.spec_from_file_location(name,ROOT/'scripts'/file)
    mod=importlib.util.module_from_spec(spec);spec.loader.exec_module(mod);return mod

def verify(inv,squad,run,a,b):
    views=[inv.request(f'squads/{squad}/raid-runs/{run}',t) for t in (a,b)]
    def public(v):return dict(version=v['version'],bossHp=v['boss']['currentHp'],contribution=v['teamContribution'],members=sorted([{k:m[k] for k in ('membershipId','currentHp','contribution')} for m in v['members']],key=lambda m:m['membershipId']))
    assert public(views[0])==public(views[1]),'Recovered clients disagree'
    rows=json.loads(inv.db.sql(f'''SELECT json_agg(json_build_object('actionId',a."Id",'accountId',a."AccountId",'ledgerId',l."Id",'kind',a."Kind",'cost',a."PointCost",'amount',l."Amount",'direction',l."Direction",'version',a."VersionAfter") ORDER BY a."VersionAfter") FROM "RaidActions" a JOIN "ActionPointLedgerEntries" l ON l."Id"=a."LedgerEntryId" AND l."RaidActionId"=a."Id" WHERE a."RaidRunId"='{run}';'''))
    assert rows and len(rows)==int(inv.db.sql(f'''SELECT count(*) FROM "RaidActions" WHERE "RaidRunId"='{run}';'''))
    for row in rows:assert row['cost']==row['amount']==1 and row['direction']=='Debit'
    for token,view in zip((a,b),views):
        ledger=inv.request('action-points/ledger',token)['items']
        mine=inv.request('auth/me',token)['id']
        for row in rows:
            if row['accountId']==mine:
                assert any(e['id']==row['ledgerId'] and e['amount']==row['cost'] for e in ledger),'Android ledger source mismatches action'
    _,outsider=inv.account()
    raid=load('outsider_transport','test-raid-preparation.py');raid.db=inv.db
    client=raid.RaidClient(outsider)
    try:client.call(run,error='raid_run_not_found')
    finally:client.close()
    records.append(dict(runId=run,bothClients=public(views[0]),balances=[v['myBalance'] for v in views],actions=[{k:v for k,v in row.items() if k!='accountId'} for row in rows],outsiderSubscriptionDenied=True))

if __name__=='__main__':
    OUT.mkdir(parents=True,exist_ok=True)
    report=dict(status='failed',records=records)
    try:
        for name,file in [('reconnect','test-raid-recovery.py'),('checkin-return','test-raid-night-return.py')]:
            runner=load(name,file);runner.OUT=OUT/name;runner.main(verify)
        report['status']='passed';print('PASS #223 real Android transport recovery, same-run check-in return, both-client state, action/ledger matching and denied outsider')
    finally:(OUT/'results.json').write_text(json.dumps(report,indent=2)+'\n',encoding='utf-8')
