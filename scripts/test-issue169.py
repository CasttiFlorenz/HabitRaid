"""Issue #169: real HTTP/PostgreSQL count + timer credits and controlled week fixtures.

Uses the local Compose test service. Creates dedicated accounts only; never tops up points.
Retains accounts for subsequent raid tests. Credentials are written under ignored artifacts/.
"""
import argparse
import json
import os
import subprocess
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from runpy import run_path
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

ROOT = Path(__file__).resolve().parents[1]


class Regression:
    def __init__(self, args):
        self.args = args
        self.steps = []
        self.cases = []
        self.accounts = []
        self.opener = build_opener(ProxyHandler({}))
        self.key = os.environ.get('RESEND_API_KEY')
        if not self.key:
            for line in (ROOT / '.env').read_text(encoding='utf-8-sig').splitlines():
                if line.startswith('RESEND_API_KEY='):
                    self.key = line.split('=', 1)[1].strip().strip('"').strip("'")
        if not self.key:
            raise ValueError('RESEND_API_KEY is required to seed local registration challenges')

    def sql(self, statement):
        result = subprocess.run(['docker', 'compose', '--project-name', self.args.project,
            'exec', '-T', 'db', 'psql', '-X', '-q', '-A', '-t', '-v', 'ON_ERROR_STOP=1',
            '-U', 'habitraid', '-d', 'habitraid'], cwd=ROOT, input=statement,
            text=True, capture_output=True, check=True)
        return result.stdout.strip()

    def request(self, path, token=None, expected=200, payload=None, method=None, record=True):
        method = method or ('POST' if payload is not None else 'GET')
        headers = {'Content-Type': 'application/json'}
        if token:
            headers['Authorization'] = f'Bearer {token}'
        req = Request(self.args.url.rstrip('/') + '/api/v1/' + path,
            json.dumps(payload).encode() if payload is not None else None, headers, method=method)
        try:
            response = self.opener.open(req, timeout=15)
        except HTTPError as error:
            response = error
        with response:
            raw = response.read()
            body = json.loads(raw) if raw else None
            if record:
                self.steps.append(dict(method=method, path=path, request=payload,
                    status=response.status, response=body))
            if response.status != expected:
                raise AssertionError(f'{method} {path}: expected {expected}, got {response.status}: {body}')
            return body

    def account(self, label, timed):
        data = dict(email=f'issue169-{label}-{uuid4().hex[:12]}@example.test',
            password='T169-' + uuid4().hex, code='042731')
        seed = run_path(str(ROOT / 'scripts/test-account.py'))['seed_code']
        seed(data['email'], data['code'], write_sql=self.sql, key=self.key)
        aid = self.request('auth/register', expected=201, payload=data, record=False)['id']
        token = self.request('auth/login', payload=data, record=False)['accessToken']
        hid = self.request('habits', token, 201,
            dict(name=f'169 {label}', requestId=str(uuid4())))['id']
        fields = dict(targetDurationSeconds=60) if timed else dict(targetCount=10, unit='pages')
        plan = self.request(f'habits/{hid}/check-in-plan', token, payload=dict(
            requestId=str(uuid4()), expectedVersion=1, method='timed' if timed else 'count',
            weeklyTargetDays=3, **fields), method='PUT')
        account = dict(label=label, accountId=aid, email=data['email'], password=data['password'],
            habitId=hid, planVersion=plan['version'], timed=timed)
        self.accounts.append(account)
        return {**account, 'token': token}

    def snapshot(self, a, label):
        aid, hid, token = a['accountId'], a['habitId'], a['token']
        balance = self.request('action-points/balance', token)['balance']
        ledger = self.request('action-points/ledger?page=1&pageSize=100', token)
        progress = self.request(f'habits/{hid}/weekly-progress', token)
        db = json.loads(self.sql(f'''SELECT json_build_object(
            'balance', COALESCE((SELECT "Balance" FROM "ActionPointAccounts" WHERE "AccountId"='{aid}'),0),
            'credits', (SELECT count(*) FROM "ActionPointLedgerEntries" WHERE "AccountId"='{aid}' AND "Direction"='Credit'),
            'net', COALESCE((SELECT sum(CASE WHEN "Direction"='Credit' THEN "Amount" ELSE -"Amount" END)
                FROM "ActionPointLedgerEntries" WHERE "AccountId"='{aid}'),0),
            'checkIns', (SELECT count(*) FROM "DailyCheckIns" WHERE "AccountId"='{aid}'))'''))
        assert balance == db['balance'] == db['net'], (label, balance, db)
        assert ledger['totalCount'] == db['credits'] == len(ledger['items']), (label, ledger, db)
        assert all(row['direction'] == 'Credit' and row['amount'] == 1 for row in ledger['items'])
        value = dict(label=label, accountId=aid, habitId=hid, balance=balance,
            ledgerCount=ledger['totalCount'], achievedDays=progress['achievedDays'],
            today=progress['today'], start=progress['start'], database=db)
        self.steps.append(dict(snapshot=value))
        return value

    def prepare_input(self, a):
        body = dict(requestId=str(uuid4()), planVersion=a['planVersion'])
        if a['timed']:
            timer = self.request(f'habits/{a["habitId"]}/check-in-timers', a['token'], 201, body)
            body['timerId'] = timer['id']
        else:
            body.update(count=10, unit='pages')
        return body

    def elapse(self, a, body):
        if a['timed']:
            self.sql(f'''UPDATE "CheckInTimers" SET "StartedAtUtc"=now()-interval '70 seconds',
                "RunningSinceUtc"=now()-interval '61 seconds'
                WHERE "Id"='{body["timerId"]}' AND "AccountId"='{a["accountId"]}';''')

    def flow(self, a):
        path, token = f'habits/{a["habitId"]}/check-ins', a['token']
        assert self.snapshot(a, a['label'] + '-initial')['balance'] == 0
        body = self.prepare_input(a)
        if a['timed']:
            # Pause immediately: the insufficient-time result remains deterministic on slow CI.
            self.request(f'habits/{a["habitId"]}/check-in-timers/{body["timerId"]}', token,
                payload=dict(action='pause', stateVersion=1), method='PATCH')
        failed_body = body if a['timed'] else {**body, 'count': 9}
        failure = self.request(path, token, 422, failed_body)
        assert failure['errorCode'] == 'check_in_target_not_met'
        assert failure['actualValue'] < failure['targetValue']
        empty = self.snapshot(a, a['label'] + '-below-target')
        assert (empty['balance'], empty['ledgerCount'], empty['achievedDays'], empty['database']['checkIns']) == (0, 0, 0, 0)
        if a['timed']:
            self.request(f'habits/{a["habitId"]}/check-in-timers/{body["timerId"]}', token,
                payload=dict(action='resume', stateVersion=2), method='PATCH')
        self.elapse(a, body)
        accepted = self.request(path, token, 201, body)
        assert accepted['pointsAwarded'] == 1 and accepted['actualValue'] >= accepted['targetValue']
        one = self.snapshot(a, a['label'] + '-accepted')
        assert (one['balance'], one['ledgerCount'], one['achievedDays']) == (1, 1, 1)
        assert self.request(path, token, 200, body) == accepted
        conflict = self.request(path, token, 409, {**body, 'requestId': str(uuid4())})
        assert conflict['errorCode'] == 'daily_check_in_exists'
        after = self.snapshot(a, a['label'] + '-retry')
        assert (after['balance'], after['ledgerCount'], after['achievedDays'], after['database']['checkIns']) == (1, 1, 1, 1)
        self.cases.append(a['label'] + ': below target / award / replay / daily duplicate / ledger conservation')
        return accepted

    def week(self, timed):
        a = self.account('week-timed' if timed else 'week-count', timed)
        accepted = self.flow(a)
        today = date.fromisoformat(accepted['checkInDate'])
        monday = today - timedelta(days=today.weekday())
        sunday = monday - timedelta(days=1)
        hid, aid, cid = a['habitId'], a['accountId'], accepted['id']
        # Dedicated fixture only: date-anchor queries test Sunday/Monday partitioning,
        # without changing host/emulator time or pre-crediting any point account.
        self.sql(f'''UPDATE "Habits" SET "CreatedAtUtc"='{sunday-timedelta(days=8)}T00:00:00Z' WHERE "Id"='{hid}';
            UPDATE "CheckInPlans" SET "CreatedAtUtc"='{sunday-timedelta(days=7)}T00:00:00Z' WHERE "HabitId"='{hid}';
            UPDATE "DailyCheckIns" SET "CheckInDate"='{sunday}', "SubmittedAtUtc"='{sunday}T12:00:00Z'
                WHERE "Id"='{cid}' AND "AccountId"='{aid}';
            UPDATE "ActionPointLedgerEntries" SET "PostedAtUtc"='{sunday}T12:00:00Z'
                WHERE "CheckInId"='{cid}' AND "AccountId"='{aid}';''')
        old = self.request(f'habits/{hid}/weekly-progress?date={sunday}', a['token'])
        new = self.request(f'habits/{hid}/weekly-progress?date={monday}', a['token'])
        assert old['endExclusive'] == new['start'] == str(monday)
        assert old['achievedDays'] == 1 and new['achievedDays'] == 0
        assert old['targetDays'] == new['targetDays'] == 3
        assert old['timeZone'] == new['timeZone'] == 'Asia/Shanghai'
        assert self.snapshot(a, a['label'] + '-new-week-empty')['balance'] == 1
        body = self.prepare_input(a)
        self.elapse(a, body)
        self.request(f'habits/{hid}/check-ins', a['token'], 201, body)
        result = self.snapshot(a, a['label'] + '-new-week-accepted')
        assert (result['balance'], result['ledgerCount'], result['achievedDays']) == (2, 2, 1)
        assert self.request(f'habits/{hid}/weekly-progress?date={sunday}', a['token']) == old
        self.cases.append(a['label'] + ': Sunday/Monday partition + fresh current-week submission')

    def run(self):
        a = self.account('auto-count', False)
        b = self.account('auto-timed', True)
        self.flow(a)
        self.flow(b)
        self.request(f'habits/{a["habitId"]}/weekly-progress', b['token'], 404)
        self.request(f'habits/{a["habitId"]}/check-ins', b['token'], 404,
            dict(requestId=str(uuid4()), planVersion=a['planVersion'], count=10, unit='pages'))
        self.request('action-points/balance', expected=401)
        for player in (a, b):
            assert self.snapshot(player, player['label'] + '-isolation')['balance'] == 1
        self.cases.append('two-account ownership and unauthenticated access')
        self.week(False)
        self.week(True)
        if self.args.prepare_manual:
            for label, timed in [('manual-count', False), ('manual-timed', True)]:
                player = self.account(label, timed)
                assert self.snapshot(player, label + '-ready')['balance'] == 0
            self.cases.append('two untouched manual accounts prepared; zero initial balance')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--url', default='http://127.0.0.1:8080')
    parser.add_argument('--project', default='habitraid')
    parser.add_argument('--prepare-manual', action='store_true')
    parser.add_argument('--verify-manual', type=Path, help='Read retained accounts and verify completed manual submissions; creates no data')
    args = parser.parse_args()
    if not args.url.startswith('http://127.0.0.1:') or not args.project.startswith('habitraid'):
        parser.error('Only local HabitRaid test services are supported')
    out = ROOT / 'artifacts/issue169' / datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%S%fZ')
    out.mkdir(parents=True)
    test = Regression(args)
    report = dict(issue=169, status='failed', cases=test.cases, steps=test.steps,
        startedAtUtc=datetime.now(timezone.utc).isoformat(), api=args.url, project=args.project)
    try:
        if args.verify_manual:
            retained = json.loads(args.verify_manual.read_text(encoding='utf-8'))
            players = [a for a in retained if a['label'].startswith('manual-')]
            if len(players) != 2:
                raise ValueError('Expected two prepared manual accounts')
            for player in players:
                token = test.request('auth/login', payload=dict(email=player['email'],
                    password=player['password']), record=False)['accessToken']
                state = test.snapshot({**player, 'token': token}, player['label'] + '-after-device')
                assert (state['balance'], state['ledgerCount'], state['achievedDays'],
                    state['database']['checkIns']) == (1, 1, 1, 1), state
                test.cases.append(player['label'] + ': manual results agree with HTTP/PostgreSQL')
        else:
            test.run()
        report['status'] = 'passed'
    except Exception as error:
        report['error'] = str(error)
        raise
    finally:
        report['finishedAtUtc'] = datetime.now(timezone.utc).isoformat()
        (out / 'results.json').write_text(json.dumps(report, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
        if test.accounts:
            (out / 'accounts.private.json').write_text(json.dumps(test.accounts, indent=2)+'\n', encoding='utf-8')
        print(f'Results: {out / "results.json"}', flush=True)
        if test.accounts:
            print(f'Local retained accounts: {out / "accounts.private.json"}', flush=True)
    print(f'Issue #169: {len(test.cases)} integration groups passed.')


if __name__ == '__main__':
    main()
