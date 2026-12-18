"""#196 real HTTP start/recovery/member re-entry checks in disposable PostgreSQL.

No emulator is used. The first start response body is deliberately discarded after
the server commits, then both accounts recover the run through readiness.
"""
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
from datetime import datetime, timezone
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'artifacts/issue196-start'
spec = importlib.util.spec_from_file_location('start196_inv', ROOT / 'scripts/test-squad-invitations.py')
inv = importlib.util.module_from_spec(spec)
spec.loader.exec_module(inv)
db = inv.db
db.PROJECT = 'habitraid-start196-' + uuid4().hex[:8]


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    report = dict(issue=196, status='failed', startedAtUtc=datetime.now(timezone.utc).isoformat(), cases=[])
    try:
        print('Starting disposable API and PostgreSQL', flush=True)
        db.start_api('--build')
        db.wait_for_api()
        report['apiImageId'] = db.compose('images', '-q', 'api').stdout.strip()
        _, leader = inv.account()
        _, member = inv.account()
        team = inv.team(leader)
        invite = inv.create(team, leader)
        inv.request('squad-invitations/join', member, 201, dict(code=invite['code'], requestId=str(uuid4())))
        base = f'squads/{team}'
        roster = inv.request(base + '/members', leader)['items']
        option, = inv.request(base + '/raid-options', leader)
        prep = inv.request(base + '/raid-preparation', leader, payload=dict(
            preparationId=None, expectedVersion=None, templateId=option['templateId'], templateVersion=option['templateVersion'],
            participantMembershipIds=[m['membershipId'] for m in roster], objective='defeat-boss',
            durationMinutes=1440, difficulty='normal'), method='PUT')
        identity = dict(preparationId=prep['preparationId'], version=prep['version'])
        for token in (leader, member):
            inv.request(base + '/raid-preparation/participation', token,
                payload=identity | dict(participating=True), method='PUT')
        before = inv.request(base + '/raid-preparation/readiness', leader)
        assert before['canStart'] and before['runId'] is None
        report['cases'].append(dict(name='ready-before-start', response=before))
        # Drop the response body instead of making it available to the client.
        req = Request(db.BASE_URL + '/api/v1/' + base + '/raid-preparation/start',
            json.dumps(identity).encode(), {'Content-Type':'application/json', 'Authorization':'Bearer ' + leader}, method='POST')
        with build_opener(ProxyHandler({})).open(req, timeout=30) as response:
            assert response.status == 200
        recovered = inv.request(base + '/raid-preparation/readiness', leader)
        assert recovered['runId']
        report['cases'].append(dict(name='discarded-first-receipt-recovered-by-readiness', response=recovered))
        receipt = inv.request(base + '/raid-preparation/start', leader, payload=identity, method='POST')
        assert receipt['runId'] == recovered['runId']
        again = inv.request(base + '/raid-preparation/start', leader, payload=identity, method='POST')
        assert again == receipt
        report['cases'].append(dict(name='start-success-and-identical-replay', response=receipt))
        # New login mirrors re-entering from a fresh member session.
        profile = inv.request('auth/me', member)
        member2 = inv.request('auth/login', payload=dict(email=profile['email'], password='ValidPass123'))['accessToken']
        member_read = inv.request(base + '/raid-preparation/readiness', member2)
        assert member_read['runId'] == receipt['runId'] and not member_read['canStart']
        closed = inv.request(base + '/raid-preparation', member2, 404)
        assert closed['errorCode'] == 'raid_preparation_not_found'
        inv.request(base + '/raid-preparation/start', member2, 403, identity, method='POST')
        report['cases'].append(dict(name='member-reentry-same-run-and-cannot-start', response=member_read,
            closedPreparation=closed))
        count = int(db.sql(f'''SELECT count(*) FROM "RaidRuns" WHERE "RaidPreparationId"='{prep['preparationId']}';'''))
        assert count == 1
        report['databaseRunCount'] = count
        report['receiptLossSimulation'] = 'Discarded the body after receiving HTTP status; JVM tests inject IOException after commit.'
        # Exercise the manual fixture generator against this disposable database too.
        seeded = subprocess.run([sys.executable, str(ROOT / 'scripts/seed-android-page-acceptance.py'),
            '--project', db.PROJECT, '--url', db.BASE_URL], cwd=ROOT, text=True, encoding='utf-8',
            capture_output=True, env={**os.environ, 'RESEND_API_KEY': db.ENV['RESEND_API_KEY']})
        if seeded.returncode:
            (OUT / 'seed-error.log').write_text(seeded.stderr, encoding='utf-8')
            raise RuntimeError('Fixture generator failed; see seed-error.log')
        fixtures = json.loads((ROOT / 'artifacts/manual-164-176-196/fixtures.json').read_text(encoding='utf-8'))
        profiles = fixtures['profiles']
        assert profiles['pages-normal']['experienceInLevel'] > 0
        assert profiles['pages-upgraded']['experienceInLevel'] == 0
        assert profiles['pages-max-empty']['isMaxLevel']
        assert profiles['pages-max-empty']['experienceRequiredForLevelUp'] is None
        private = json.loads((ROOT / 'artifacts/manual-164-176-196/accounts.private.json').read_text(encoding='utf-8'))
        data = {}
        for actor in private:
            token = inv.request('auth/login', payload=dict(email=actor['email'], password=actor['password']))['accessToken']
            ledger = inv.request('action-points/ledger', token)
            data[actor['label']] = dict(totalCount=ledger['totalCount'], items=ledger['items'])
            if actor['label'] == 'pages-normal':
                assert ledger['totalCount'] == 23 and ledger['hasMore']
                assert {r['reason'] for r in ledger['items']} == {'CheckInCompleted','CheckInWithdrawn','RaidAction'}
            if actor['label'] == 'pages-max-empty':
                assert ledger['totalCount'] == 0 and not ledger['items']
        report['cases'].append(dict(name='growth-and-mixed-empty-ledger-manual-fixtures', profiles=profiles, ledger=data))
        report['status'] = 'passed'
        print('PASS 5 HTTP/fixture cases; both sessions have the same run; database run count=1', flush=True)
    except subprocess.CalledProcessError as error:
        (OUT / 'service-error.log').write_text((error.stdout or '') + (error.stderr or ''), encoding='utf-8')
        raise RuntimeError('Disposable service failed; see service-error.log') from None
    finally:
        report['cleanupExitCode'] = db.compose('down', '-v', '--remove-orphans', check=False).returncode
        if report['cleanupExitCode']:
            report['status'] = 'failed'
        report['finishedAtUtc'] = datetime.now(timezone.utc).isoformat()
        (OUT / 'results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    if report['status'] != 'passed':
        raise AssertionError('Start acceptance or cleanup failed')


if __name__ == '__main__':
    main()
