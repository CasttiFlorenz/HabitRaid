"""#199/#200: real lobby cancellation, recovery and preview contracts in disposable Compose.

No device interaction is performed. Settlement phases use explicit database fixtures;
check-in, fixed night damage, cancellation and startup use the real API.
"""
import importlib.util
import json
import re
from datetime import datetime, timedelta, timezone
from pathlib import Path
import subprocess
import sys
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'artifacts/raid-continuity'
spec = importlib.util.spec_from_file_location('continuity_inv', ROOT / 'scripts/test-squad-invitations.py')
inv = importlib.util.module_from_spec(spec)
spec.loader.exec_module(inv)
db = inv.db
db.PROJECT = 'habitraid-continuity-' + uuid4().hex[:8]


def timestamp(value):
    # .NET emits up to seven fractional digits. Python 3.10 accepts three or six.
    value = re.sub(r'\.(\d+)', lambda m: '.' + m[1][:6].ljust(6, '0'), value)
    return datetime.fromisoformat(value.replace('Z', '+00:00'))


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    report = dict(issues=[199, 200], status='failed', cases=[])
    q = inv.request
    def passed(name, **details):
        report['cases'].append(dict(name=name, **details))
        print('PASS ' + name, flush=True)
    try:
        db.start_api('--build')
        db.wait_for_api()
        _, a = inv.account()
        _, b = inv.account()
        team = inv.team(a)
        invitation = inv.create(team, a)
        q('squad-invitations/join', b, 201, dict(code=invitation['code'], requestId=str(uuid4())))
        base = f'squads/{team}'
        leader_none = q(base + '/raid-lobby', a)
        member_none = q(base + '/raid-lobby', b)
        assert leader_none['phase'] == 'none' and leader_none['canCreate'] and not member_none['canCreate']
        passed('none-phase-and-role-permissions')
        roster = q(base + '/members', a)['items']
        option, = q(base + '/raid-options', a)
        config = dict(preparationId=None, expectedVersion=None, templateId=option['templateId'], templateVersion=option['templateVersion'],
            participantMembershipIds=[m['membershipId'] for m in roster], objective='defeat-boss', durationMinutes=1440, difficulty='normal')
        saved = q(base + '/raid-preparation', a, payload=config, method='PUT')
        identity = dict(preparationId=saved['preparationId'], version=saved['version'])
        q(base + '/raid-preparation/participation', a, payload=identity | dict(participating=True), method='PUT')
        assert q(base + '/raid-lobby', a)['phase'] == 'preparing'
        q(base + '/raid-preparation/cancel', a, payload=identity, method='POST')
        after = q(base + '/raid-lobby', b)
        assert after['phase'] == 'none' and not after['canChoose']
        rejected = q(base + '/raid-preparation/participation', b, 409, identity | dict(participating=True), method='PUT')
        assert rejected['errorCode'] == 'raid_reconfirmation_required'
        passed('cancel-invalidates-member-old-confirmation', memberLobby=after)
        saved2 = q(base + '/raid-preparation', a, payload=config, method='PUT')
        assert saved2['preparationId'] != saved['preparationId'] and saved2['version'] == 1 and saved2['readyCount'] == 0
        current = dict(preparationId=saved2['preparationId'], version=saved2['version'])
        for token in (a, b):
            q(base + '/raid-preparation/participation', token, payload=current | dict(participating=True), method='PUT')
        passed('new-round-does-not-reuse-old-identity-or-confirmations')
        habit = q('habits', a, 201, dict(name='Weekly target preview', requestId=str(uuid4())))
        hid = habit['id']
        plan = q(f'habits/{hid}/check-in-plan', a, payload=dict(expectedVersion=1, requestId=str(uuid4()),
            weeklyTargetDays=1, method='count', targetCount=1), method='PUT')
        before = datetime.now(timezone.utc)
        ready = q(base + '/raid-preparation/readiness', a)
        after_clock = datetime.now(timezone.utc)
        preview = ready['preview']
        deadline = timestamp(preview['endsAt'])
        assert before + timedelta(minutes=1440) <= deadline <= after_clock + timedelta(minutes=1440)
        assert preview['nextMidnight'] and timestamp(preview['nextMidnight']) < deadline
        normal_risk = dict(missedHabits=0, nightDamage=3, shield=0)
        assert len(preview['characters']) == 2 and preview['myRisk'] == normal_risk
        assert q(base + '/raid-preparation/readiness', b)['preview']['myRisk'] == normal_risk
        record = q(f'habits/{hid}/check-ins', a, 201, dict(requestId=str(uuid4()), planVersion=plan['version'], count=1))
        today = datetime.now(timezone(timedelta(hours=8))).date()
        shifted = today.weekday() > 0
        if shifted:
            db.sql(f'''UPDATE "DailyCheckIns" SET "CheckInDate"='{today - timedelta(days=1)}' WHERE "Id"='{record['id']}';''')
        progress = q(f'habits/{hid}/weekly-progress', a)
        assert progress['targetMet']
        if shifted:
            assert not progress['todayAchieved']
        reached = q(base + '/raid-preparation/readiness', a)['preview']
        assert reached['myRisk'] == normal_risk
        passed('server-deadline-two-player-fixed-damage-independent-of-weekly-target', beforePreview=preview,
            afterPreview=reached, weeklyProgress=progress, shiftedWithinWeek=shifted)
        receipt = q(base + '/raid-preparation/start', a, payload=current, method='POST')
        run = receipt['runId']
        member_email = q('auth/me', b)['email']
        fresh_b = q('auth/login', payload=dict(email=member_email, password='ValidPass123'))['accessToken']
        assert q(base + '/raid-lobby', fresh_b)['runId'] == run
        assert q(base + '/raid-preparation/start', a, payload=current, method='POST')['runId'] == run
        assert int(db.sql(f'''SELECT count(*) FROM "RaidRuns" WHERE "RaidPreparationId"='{saved2['preparationId']}';''')) == 1
        passed('fresh-member-login-recovers-same-single-run', runId=run)
        other = inv.team(a)
        assert q(f'squads/{other}/raid-lobby', a)['phase'] == 'none'
        assert q(base + '/raid-lobby', a)['phase'] == 'active'
        passed('multiple-squads-have-independent-lobbies')
        db.sql(f'''ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "TestContinuitySettlementHold"
            CHECK ("RaidRunId" <> '{run}') NOT VALID;
            UPDATE "RaidRuns" SET "Status"='Ended',"BossHp"=0 WHERE "Id"='{run}';
            INSERT INTO "RaidSettlements" ("RaidRunId","Reason","EndedAtUtc","FinalBossHp","Phase")
            VALUES ('{run}','Victory',now(),0,'Pending');
            INSERT INTO "RaidSettlementContributions" ("RaidRunId","AccountId","Contribution","FinalHp")
            SELECT p."RaidRunId",p."AccountId",p."Contribution",c."CurrentHp"
            FROM "RaidRunParticipants" p JOIN "RaidCharacters" c
              ON c."RaidRunId"=p."RaidRunId" AND c."AccountId"=p."AccountId"
            WHERE p."RaidRunId"='{run}';''')
        settling = q(base + '/raid-lobby', a)
        assert settling['phase'] == 'settling' and settling['runId'] == run and not settling['canCreate']
        db.sql(f'''UPDATE "RaidSettlements" SET "Phase"='Completed',"CompletedAtUtc"=now() WHERE "RaidRunId"='{run}';
            ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "TestContinuitySettlementHold";''')
        completed = q(base + '/raid-lobby', a)
        assert completed['phase'] == 'completed' and completed['canCreate']
        assert q(base + '/raid-runs/' + run, fresh_b)['phase'] == 'completed'
        passed('settling-and-completed-navigation', settling=settling, completed=completed)
        next_round = q(base + '/raid-preparation', a, payload=config, method='PUT')
        assert next_round['preparationId'] != saved2['preparationId'] and next_round['readyCount'] == 0
        passed('completed-raid-can-create-new-preparation')
        report['status'] = 'passed'
    except subprocess.CalledProcessError as error:
        (OUT / 'service-error.log').write_text((error.stdout or '')+(error.stderr or ''), encoding='utf-8')
        raise RuntimeError('Service failed; see service-error.log') from None
    finally:
        report['cleanupExitCode'] = db.compose('down', '-v', '--remove-orphans', check=False).returncode
        if report['cleanupExitCode']:
            report['status'] = 'failed'
        (OUT / 'results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
    assert report['status'] == 'passed'


if __name__ == '__main__':
    main()
