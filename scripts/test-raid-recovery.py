"""#214: Android JVM data/state + official SignalR transport against disposable real API.

Two accounts perform real attack/support actions. The observer's network is gated in
the test transport/repository; this is not a device airplane-mode acceptance test.
Only newly-created test characters are injured by a fixture to enable real support.
"""
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'artifacts/raid-recovery-214'
spec = importlib.util.spec_from_file_location('recovery_inv', ROOT / 'scripts/test-squad-invitations.py')
inv = importlib.util.module_from_spec(spec)
spec.loader.exec_module(inv)
db = inv.db
db.PROJECT = 'habitraid-recovery-' + uuid4().hex[:8]

def main(verify=None):
    OUT.mkdir(parents=True, exist_ok=True)
    report = dict(issue=214, status='failed')
    try:
        db.start_api('--build')
        db.wait_for_api()
        print('Disposable API ready', flush=True)
        q = inv.request
        leader_id, a = inv.account()
        _, b = inv.account()
        squad = inv.team(a)
        code = inv.create(squad, a)['code']
        q('squad-invitations/join', b, 201, dict(code=code, requestId=str(uuid4())))
        # Earn four independent credits through check-ins, without changing financial tables.
        for i in range(4):
            habit = q('habits', b, 201, dict(name='Recovery credit '+str(i), requestId=str(uuid4())))
            plan = q(f"habits/{habit['id']}/check-in-plan", b, payload=dict(expectedVersion=1,
                requestId=str(uuid4()), weeklyTargetDays=1, method='count', targetCount=1), method='PUT')
            q(f"habits/{habit['id']}/check-ins", b, 201, dict(requestId=str(uuid4()), planVersion=plan['version'], count=1))
        base = f'squads/{squad}'
        members = q(base+'/members', a)['items']
        option, = q(base+'/raid-options', a)
        prep = q(base+'/raid-preparation', a, payload=dict(preparationId=None, expectedVersion=None,
            templateId=option['templateId'], templateVersion=option['templateVersion'],
            participantMembershipIds=[m['membershipId'] for m in members], objective='defeat-boss',
            durationMinutes=1440, difficulty='normal'), method='PUT')
        identity = dict(preparationId=prep['preparationId'], version=prep['version'])
        for token in (a, b):
            q(base+'/raid-preparation/participation', token, payload=identity | dict(participating=True), method='PUT')
        run = q(base+'/raid-preparation/start', a, payload=identity, method='POST')['runId']
        db.sql(f'''UPDATE "RaidCharacters" SET "CurrentHp"=10 WHERE "RaidRunId"='{run}' AND "AccountId"='{leader_id}';''')
        print('Two-account battle ready; running Android JVM SignalR test', flush=True)
        env = dict(os.environ, HABITRAID_RAID_ACCEPTANCE='1', HABITRAID_RAID_BASE=db.BASE_URL+'/',
            HABITRAID_RAID_SQUAD=squad, HABITRAID_RAID_RUN=run, HABITRAID_RAID_LEADER=a,
            HABITRAID_RAID_MEMBER=b, HABITRAID_RAID_EVIDENCE=str(OUT/'versions.json'))
        launcher = ['cmd.exe', '/c', str(ROOT/'android/gradlew.bat')] if os.name == 'nt' else [str(ROOT/'android/gradlew')]
        command = [*launcher, ':app:testDebugUnitTest', '--tests',
            'com.habitraid.app.ui.Issue214RealInterfaceTest', '--rerun-tasks', '--offline', '--console=plain']
        result = subprocess.run(command, cwd=ROOT/'android', env=env, capture_output=True, text=True, encoding='utf-8', errors='replace', timeout=300)
        (OUT/'gradle.log').write_text(result.stdout+result.stderr, encoding='utf-8')
        assert result.returncode == 0, 'Android JVM real-interface test failed; inspect artifacts/raid-recovery-214/gradle.log'
        evidence = json.loads((OUT/'versions.json').read_text(encoding='utf-8'))
        assert evidence['status'] == 'passed'
        assert all(stage['runId'] == run for stage in evidence['stages']), 'Evidence is not from this run'
        assert [stage['bossHp'] for stage in evidence['stages']] == [16, 9, 9, 9, 2], 'Unexpected boosted attack or replay'
        if verify: verify(inv, squad, run, a, b)
        report.update(status='passed', runId=run, versions=[x['version'] for x in evidence['stages']])
        print(json.dumps(report), flush=True)
    except subprocess.CalledProcessError as error:
        (OUT/'service-error.log').write_text((error.stdout or '')+(error.stderr or ''), encoding='utf-8')
        raise RuntimeError('Disposable service failed; inspect service-error.log') from None
    finally:
        report['cleanupExitCode'] = db.compose('down', '-v', '--remove-orphans', check=False).returncode
        (OUT/'results.json').write_text(json.dumps(report, indent=2)+'\n', encoding='utf-8')
        if report['cleanupExitCode']:
            raise RuntimeError('Disposable resources were not fully cleaned up')

if __name__ == '__main__':
    main()
