"""#166: two authenticated clients, lost response, replay and current balance (local API)."""
import os
from pathlib import Path
from runpy import run_path
from uuid import uuid4

root = Path(__file__).resolve().parents[1]
# Local credentials stay in memory and are never included in evidence.
for line in (root / '.env').read_text(encoding='utf-8-sig').splitlines():
    if '=' in line and not line.lstrip().startswith('#'):
        key, value = line.split('=', 1)
        os.environ.setdefault(key.strip(), value.strip().strip('"').strip("'"))
os.environ.setdefault('COMPOSE_PROJECT_NAME', 'habitraid')
c = run_path(str(root / 'scripts/test-checkins.py'))
request, new_habit, plan = c['request'], c['new_habit'], c['plan']
account, a = c['habits']['create_account']()
b = c['accounts']['call']('login', 200, account)['accessToken']

for timed in (False, True):
    label = 'timed' if timed else 'count'
    path = new_habit(a, f'Replay {label}')
    if timed:
        version = plan(path, a, 'timed', targetDurationSeconds=60)
        timers = f'{path}/check-in-timers'
        missing = request(timers, a, 404, method='GET')[1]
        assert missing['errorCode'] == 'timer_not_found'
        timer = request(timers, a, 201, {'requestId': str(uuid4()), 'planVersion': version})[1]
        assert request(timers, a, 200, method='GET')[1]['id'] == timer['id']
        c['sql'](f'''UPDATE "CheckInTimers" SET "StartedAtUtc" = now() - interval '70 seconds',
            "RunningSinceUtc" = now() - interval '61 seconds' WHERE "Id" = '{timer["id"]}';''')
        payload = {'requestId': str(uuid4()), 'planVersion': version, 'timerId': timer['id']}
    else:
        version = plan(path, a, 'count', targetCount=10, unit='pages')
        payload = c['count_input'](version)
    before = request('action-points/balance', a, 200, method='GET')[1]['balance']
    # Server accepted; intentionally do not deliver this result to the simulated UI.
    accepted = request(f'{path}/check-ins', a, 201, payload)[1]
    other = new_habit(b, f'Other client {label}')
    v2 = plan(other, b, 'count', targetCount=10, unit='pages')
    request(f'{other}/check-ins', b, 201, c['count_input'](v2))
    replay = request(f'{path}/check-ins', a, 200, payload)[1]
    assert replay == accepted
    current = request('action-points/balance', a, 200, method='GET')[1]['balance']
    assert replay['pointsAwarded'] == 1
    assert replay['actionPointBalance'] == before + 1 and current == before + 2
    # A balance-only retry cannot award additional points.
    assert request('action-points/balance', a, 200, method='GET')[1]['balance'] == current
    print(f'{label}: A POST 201 (response discarded), B POST 201, A replay POST 200; '
          f'original award=1, historical balance={before+1}, GET balance={current}; GET-only retry unchanged')
    withdrawn = request(f'check-ins/{accepted["id"]}/withdraw', a, 200)[1]
    assert request('action-points/balance', a, 200, method='GET')[1]['balance'] == current - 1
    print(f'{label}: withdrawal and reopening balance={current-1}')
print('Issue #166 real API replay checks passed.')
