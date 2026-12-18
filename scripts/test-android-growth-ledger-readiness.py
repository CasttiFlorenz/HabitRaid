"""#163/#175/#195 real Retrofit/page-state acceptance in a disposable Compose project.

Build both APKs with -PacceptanceApplicationId=com.habitraid.app.evidence163175195.
Only synthetic accounts and a private emulator package are used. Growth and raid-debit
fixtures use SQL because this baseline has no public settlement/action endpoints.
"""
import argparse
from datetime import datetime, timedelta, timezone
import hashlib
import importlib.util
import json
from pathlib import Path
import shlex
import subprocess
import sys
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
PACKAGE = 'com.habitraid.app.evidence163175195'
OUT = ROOT / 'artifacts/android-growth-ledger-readiness'


def load(name, file):
    spec = importlib.util.spec_from_file_location(name, ROOT / 'scripts' / file)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--device', required=True)
    parser.add_argument('--adb', default='adb')
    args = parser.parse_args()
    inv = load('data_acceptance_inv', 'test-squad-invitations.py')
    queries = load('data_acceptance_queries', 'test-checkin-queries.py')
    db = inv.db
    db.PROJECT = 'habitraid-android-data-' + uuid4().hex[:8]
    queries.db, queries.request = db, inv.request
    OUT.mkdir(parents=True, exist_ok=True)
    report = dict(issues=[163, 175, 195], status='failed',
        startedAtUtc=datetime.now(timezone.utc).isoformat(), responses={}, apkSha256={})
    installed = []
    port = None

    def adb(*parts, check=True):
        result = subprocess.run([args.adb, '-s', args.device, *parts], text=True,
            encoding='utf-8', capture_output=True, timeout=180 if 'instrument' in ' '.join(parts) else 60)
        if check and result.returncode:
            raise RuntimeError('adb failed: ' + result.stderr)
        return result.stdout

    def capture(label, path, token):
        value = inv.request(path, token)
        report['responses'][label] = value
        return value

    try:
        if adb('shell', 'pm', 'path', PACKAGE, check=False).strip():
            raise RuntimeError('Private acceptance package already installed')
        print('Starting disposable API and PostgreSQL', flush=True)
        db.start_api('--build')
        db.wait_for_api()
        report['apiImageId'] = db.compose('images', '-q', 'api').stdout.strip()
        aid, a = inv.account()
        _, b = inv.account()
        leader_email = inv.request('auth/me', a)['email']
        peer_email = inv.request('auth/me', b)['email']
        squad = inv.team(a)
        invitation = inv.create(squad, a)
        inv.request('squad-invitations/join', b, 201,
            dict(code=invitation['code'], requestId=str(uuid4())))
        members = inv.request(f'squads/{squad}/members', a)['items']
        option, = inv.request(f'squads/{squad}/raid-options', a)
        config_path = f'squads/{squad}/raid-preparation'
        inv.request(config_path, a, payload=dict(preparationId=None, expectedVersion=None,
            templateId=option['templateId'], templateVersion=option['templateVersion'],
            participantMembershipIds=[m['membershipId'] for m in members], objective='defeat-boss',
            durationMinutes=1440, difficulty='normal'), method='PUT')

        hid = queries.habit(a, 'Ledger pagination acceptance')
        plan = queries.plan(a, hid)
        today = datetime.now(timezone(timedelta(hours=8))).date()
        for days_ago in range(20, -1, -1):
            record, _ = queries.submit(a, hid, plan['version'])
            if days_ago:
                db.sql(f'''UPDATE "DailyCheckIns" SET "CheckInDate"='{today - timedelta(days=days_ago)}'
                    WHERE "Id"='{record['id']}';''')
        inv.request(f"check-ins/{record['id']}/withdraw", a, method='POST')
        run_id, action_id, _ = queries.raid_spend(aid, a)
        report['fixtureLimitations'] = [
            'Check-in dates shifted in disposable DB to exercise pagination.',
            'Raid expense seeded with existing raid_spend SQL fixture and real FIFO trigger; no public action endpoint.',
            'Upgrade seeded in UserProgresses; tests real auth/me and Android mapping, not settlement awarding.']
        fixture = dict(leaderEmail=leader_email, peerEmail=peer_email, squadId=squad,
            ledgerCount=23, phase='before', level=1, experience=0, experienceInLevel=0,
            experienceRequiredForLevelUp=10)
        capture('profileBefore', 'auth/me', a)
        capture('ledgerPage1', 'action-points/ledger?page=1', a)
        capture('ledgerPage2', 'action-points/ledger?page=2', a)
        capture('readinessBefore', config_path + '/readiness', a)
        port = db.BASE_URL.rsplit(':', 1)[1]
        adb('reverse', f'tcp:{port}', f'tcp:{port}')
        for apk, kind in [('app-debug.apk', 'debug'), ('app-debug-androidTest.apk', 'androidTest/debug')]:
            path = ROOT / f'android/app/build/outputs/apk/{kind}/{apk}'
            report['apkSha256'][apk] = hashlib.sha256(path.read_bytes()).hexdigest()
            adb('install', '-r', str(path))
            installed.append(PACKAGE + ('.test' if 'androidTest' in apk else ''))
        for phase in ('before', 'after'):
            if phase == 'after':
                db.sql(f'''INSERT INTO "UserProgresses" ("AccountId", "Level", "Experience")
                    VALUES ('{aid}',2,14) ON CONFLICT ("AccountId") DO UPDATE SET "Level"=2,"Experience"=14;''')
                fixture.update(phase=phase, level=2, experience=14, experienceInLevel=4,
                    experienceRequiredForLevelUp=15)
                capture('profileAfter', 'auth/me', a)
                capture('readinessAfterTwoClients', config_path + '/readiness', a)
            command = ['am', 'instrument', '-w', '-r', '-e', 'testBaseUrl', db.BASE_URL + '/',
                '-e', 'dataContracts', json.dumps(fixture, separators=(',', ':')),
                PACKAGE + '.test/com.habitraid.app.SignOutStorageInstrumentation']
            result = adb('shell', shlex.join(command))
            (OUT / f'android-{phase}.txt').write_text(result, encoding='utf-8')
            print(result, flush=True)
            if 'FAIL' in result or 'INSTRUMENTATION_CODE: -1' not in result:
                raise AssertionError('Android data contracts failed: ' + phase)
        report['fixtureSources'] = dict(raidRunId=run_id, raidActionId=action_id)
        report['status'] = 'passed'
    except subprocess.CalledProcessError as error:
        (OUT / 'service-error.log').write_text((error.stdout or '') + (error.stderr or ''), encoding='utf-8')
        raise RuntimeError('Disposable service failed; see service-error.log') from None
    finally:
        for package in reversed(installed):
            adb('uninstall', package, check=False)
        if port:
            adb('reverse', '--remove', f'tcp:{port}', check=False)
        report['cleanupExitCode'] = db.compose('down', '-v', '--remove-orphans', check=False).returncode
        if report['cleanupExitCode']:
            report['status'] = 'failed'
        report['finishedAtUtc'] = datetime.now(timezone.utc).isoformat()
        (OUT / 'results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    if report['status'] != 'passed':
        raise AssertionError('Data acceptance or cleanup failed')
    print('Results: ' + str(OUT / 'results.json'), flush=True)


if __name__ == '__main__':
    main()
