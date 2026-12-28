"""Prepare retained, isolated manual environments for empty-database registration and existing-team acceptance."""
import argparse
import json
import subprocess
import time
from pathlib import Path
from urllib.request import ProxyHandler, build_opener

ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'artifacts/raid-acceptance'
PROJECT='habitraid-start-acceptance'
COMPOSE=OUT/'compose.json'
urlopen=build_opener(ProxyHandler({})).open


def run(args,input=None,check=True,binary=False):
    r=subprocess.run(args,cwd=ROOT,input=input,capture_output=True,
        **({} if binary else dict(text=True,encoding='utf-8')))
    if check and r.returncode: raise RuntimeError((r.stdout+r.stderr).decode() if binary else r.stdout+r.stderr)
    return r


def compose(*args):
    return run(['docker','compose','--env-file',str(ROOT/'.env'),'-p',PROJECT,'-f',str(COMPOSE),*args])


def sql(service,query):
    return compose('exec','-T',service,'psql','-X','-q','-A','-t','-v','ON_ERROR_STOP=1','-U','habitraid','-d','habitraid','-c',query).stdout.strip()


def status():
    result={}
    for name,port in [('fresh',19080),('squad',19081)]:
        with urlopen(f'http://127.0.0.1:{port}/health/ready',timeout=5) as response: assert response.status==200
        result[name]={'port':port,'accounts':int(sql(name+'-db','SELECT count(*) FROM "Accounts";')),
            'templates':int(sql(name+'-db','SELECT count(*) FROM "RaidTemplates";')),
            'rules':int(sql(name+'-db','SELECT count(*) FROM "RaidRuleVersions";'))}
    result['squad']['team']=json.loads(sql('squad-db', '''SELECT json_build_object('id',s."Id",'name',s."Name",'status',s."Status",'members',
        (SELECT json_agg(json_build_object('accountId',m."AccountId",'role',m."Role",'nickname',a."Nickname")) FROM "SquadMemberships" m
        JOIN "Accounts" a ON a."Id"=m."AccountId" WHERE m."SquadId"=s."Id" AND m."EndedAtUtc" IS NULL))
        FROM "Squads" s WHERE s."Id"='b34cdde6-16f6-4e38-a943-0effb6d11f79';'''))
    return result


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command',choices=['start','status'])
    args=parser.parse_args()
    OUT.mkdir(parents=True,exist_ok=True)
    if args.command=='status':
        print(json.dumps(status(),ensure_ascii=True,indent=2));return
    if (OUT/'environment.json').exists():
        raise RuntimeError('Environment already prepared. Use status; no reset is performed.')
    sha=run(['git','rev-parse','--short','HEAD']).stdout.strip()
    image='habitraid-raid-acceptance:'+sha
    built=run(['docker','build','-t',image,'-f','deploy/Dockerfile','.'],check=False)
    (OUT/'build.log').write_text(built.stdout+built.stderr,encoding='utf-8')
    if built.returncode: raise RuntimeError('API build failed; see artifacts/raid-acceptance/build.log')
    services={}
    volumes={}
    for name,port in [('fresh',19080),('squad',19081)]:
        services[name+'-db']={'image':'postgres:17','environment':{'POSTGRES_USER':'habitraid','POSTGRES_DB':'habitraid','POSTGRES_PASSWORD':'${POSTGRES_PASSWORD}'},
            'volumes':[name+'-data:/var/lib/postgresql/data']}
        services[name+'-api']={'image':image,'depends_on':[name+'-db'],'ports':[f'127.0.0.1:{port}:8080'],
            'environment':{'ASPNETCORE_ENVIRONMENT':'Testing','Testing__AllowLegacyRaidObjective':'true','ASPNETCORE_URLS':'http://+:8080','Database__Host':name+'-db','Database__MigrateOnStartup':'true',
                'Database__Password':'${POSTGRES_PASSWORD}','DataProtection__KeyPath':'/app/keys','Resend__ApiKey':'${RESEND_API_KEY}',
                'Resend__From':'${RESEND_FROM}'},'volumes':[name+'-keys:/app/keys']}
        volumes[name+'-data']={};volumes[name+'-keys']={}
    COMPOSE.write_text(json.dumps({'services':services,'volumes':volumes},indent=2),encoding='utf-8')
    compose('up','-d','fresh-db','squad-db')
    for service in ['fresh-db','squad-db']:
        for _ in range(30):
            try: sql(service,'SELECT 1;');break
            except RuntimeError: time.sleep(1)
        else: raise TimeoutError('Database startup timeout')
    # Restore a read-only dump into the separate squad database. Never reset the original service.
    if sql('squad-db',"SELECT to_regclass('public.\"Accounts\"') IS NOT NULL;") != 't':
        dump=run(['docker','compose','exec','-T','db','pg_dump','-U','habitraid','-d','habitraid','--no-owner','--no-acl'],binary=True).stdout
        restored=run(['docker','compose','--env-file',str(ROOT/'.env'),'-p',PROJECT,'-f',str(COMPOSE),'exec','-T','squad-db',
            'psql','-q','-v','ON_ERROR_STOP=1','-U','habitraid','-d','habitraid'],input=dump,binary=True,check=False)
        if restored.returncode: raise RuntimeError('Snapshot restore failed')
    # Existing invitation payloads use the original key ring; copy it without writing to the source.
    api=run(['docker','compose','ps','-q','api']).stdout.strip()
    info=json.loads(run(['docker','inspect',api]).stdout)[0]
    old=next(m['Name'] for m in info['Mounts'] if m['Destination']=='/app/keys')
    compose('create','squad-api')
    run(['docker','run','--rm','-v',old+':/from:ro','-v',PROJECT+'_squad-keys:/to',
        'mcr.microsoft.com/dotnet/sdk:10.0','sh','-c','cp -a /from/. /to/'])
    compose('up','-d','fresh-api','squad-api')
    for port in (19080,19081):
        for _ in range(90):
            try:
                with urlopen(f'http://127.0.0.1:{port}/health/ready',timeout=2) as response:
                    if response.status==200:break
            except OSError: pass
            time.sleep(1)
        else: raise TimeoutError('API startup timeout')
    before=status()
    assert before['fresh']['accounts']==0
    # Run the same migrations and seed initialization a second time without adding any users/resources.
    compose('restart','fresh-api')
    for _ in range(45):
        try:
            after=status()
            if after==before:break
        except OSError: pass
        time.sleep(1)
    else: raise AssertionError('Repeated initialization changed the initial data')
    manifest={'project':PROJECT,'baseSha':sha,'apiImage':image,'initializationRepeatedWithoutChanges':True,'environments':after}
    (OUT/'environment.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps(manifest,ensure_ascii=True,indent=2))


if __name__=='__main__':main()
