"""Read back both clients' prepared squad, roster and permissions without modifying business data."""
import argparse
import json
import subprocess
from datetime import datetime, timezone
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--accounts', type=Path, required=True)
    parser.add_argument('--squad-name', default='打卡副本测试队')
    parser.add_argument('--leader', default='人物乙')
    parser.add_argument('--member', default='人物甲')
    parser.add_argument('--project', default='habitraid')
    parser.add_argument('--url', default='http://127.0.0.1:8080')
    parser.add_argument('--output', type=Path, default=ROOT / 'artifacts/squad-preparation/results.json')
    args = parser.parse_args()
    if not args.url.startswith('http://127.0.0.1:') or not args.project.startswith('habitraid'):
        parser.error('Only local HabitRaid test services are supported')
    opener = build_opener(ProxyHandler({}))
    requests = []

    def request(path, token=None, payload=None):
        headers = {'Content-Type': 'application/json'}
        if token:
            headers['Authorization'] = 'Bearer ' + token
        req = Request(args.url.rstrip('/') + '/api/v1/' + path,
            json.dumps(payload).encode() if payload else None, headers)
        try:
            response = opener.open(req, timeout=15)
        except HTTPError as error:
            response = error
        with response:
            raw = response.read()
            body = json.loads(raw) if raw else None
            # Login credentials and tokens stay in memory.
            if payload is None:
                requests.append({'path': path, 'status': response.status, 'response': body})
            allowed = (200, 404) if path.endswith('/raid-preparation') else (200,)
            assert response.status in allowed, (path, response.status)
            return body

    accounts = json.loads(args.accounts.read_text(encoding='utf-8'))
    players = []
    for a in accounts:
        if a['label'] not in ('manual-count', 'manual-timed'):
            continue
        token = request('auth/login', payload={'email': a['email'], 'password': a['password']})['accessToken']
        profile = request('auth/me', token)
        assert profile['nickname'] in (args.leader, args.member)
        team = next(s for s in request('squads', token)['items'] if s['name'] == args.squad_name)
        sid = team['id']
        detail = request(f'squads/{sid}', token)
        roster = request(f'squads/{sid}/members', token)
        options = request(f'squads/{sid}/raid-options', token)
        preparation = request(f'squads/{sid}/raid-preparation', token)
        balance = request('action-points/balance', token)['balance']
        role = 'Leader' if profile['nickname'] == args.leader else 'Member'
        assert team['myRole'] == detail['myRole'] == role
        assert detail['memberCount'] == 2 and detail['status'] == 'Active'
        assert detail['permissions']['canEdit'] == (role == 'Leader')
        assert detail['permissions']['canDisband'] == (role == 'Leader')
        assert {v['nickname'] for v in roster['items']} == {args.leader, args.member}
        assert next(v for v in roster['items'] if v['isMe'])['role'] == role
        players.append({'accountId': a['accountId'], 'accountLabel': a['label'],
            'nickname': profile['nickname'], 'squad': detail, 'members': roster,
            'raidOptions': options, 'raidPreparation': preparation, 'balance': balance})
    assert len(players) == 2
    sid = players[0]['squad']['id']
    assert sid == players[1]['squad']['id']
    assert {v['membershipId'] for v in players[0]['members']['items']} == {
        v['membershipId'] for v in players[1]['members']['items']}
    # sid is a UUID returned by the authenticated API, never a free-text SQL input.
    from uuid import UUID
    UUID(sid)
    statement = f'''SELECT json_build_object('id',s."Id",'name',s."Name",'status',s."Status",'version',s."Version",
        'members',(SELECT json_agg(json_build_object('membershipId',m."Id",'accountId',m."AccountId",'role',m."Role",'nickname',a."Nickname"))
        FROM "SquadMemberships" m JOIN "Accounts" a ON a."Id"=m."AccountId"
        WHERE m."SquadId"=s."Id" AND m."EndedAtUtc" IS NULL)) FROM "Squads" s WHERE s."Id"='{sid}';'''
    result = subprocess.run(['docker', 'compose', '--project-name', args.project,
        'exec', '-T', 'db', 'psql', '-X', '-q', '-A', '-t', '-v', 'ON_ERROR_STOP=1',
        '-U', 'habitraid', '-d', 'habitraid'], cwd=ROOT, input=statement,
        text=True, encoding='utf-8', capture_output=True, check=True)
    database = json.loads(result.stdout)
    assert len(database['members']) == 2
    assert [v['nickname'] for v in database['members'] if v['role'] == 'Leader'] == [args.leader]
    assert {v['membershipId'] for v in database['members']} == {
        v['membershipId'] for v in players[0]['members']['items']}
    report = {'issue': 180, 'status': 'passed', 'checkedAtUtc': datetime.now(timezone.utc).isoformat(),
        'squadId': sid, 'players': players, 'database': database, 'requests': requests}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
    print('Both clients and PostgreSQL agree; squad: ' + sid)
    print('Results: ' + str(args.output))


if __name__ == '__main__':
    main()
