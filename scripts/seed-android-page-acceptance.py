"""Prepare retained, dedicated local accounts for manual #164/#176/#196 acceptance.

Run only against a local API and its matching Compose project after updating the API.
Existing accounts are untouched. Credentials stay in ignored artifacts/.
"""
import argparse
from datetime import datetime, timedelta, timezone
import importlib.util
import json
from pathlib import Path
import sys
from types import SimpleNamespace
from uuid import uuid4

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'artifacts/manual-164-176-196'


def load(name, file):
    spec = importlib.util.spec_from_file_location(name, ROOT / 'scripts' / file)
    result = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(result)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--project', required=True, help='The local API database Compose project, e.g. habitraid-git')
    parser.add_argument('--url', default='http://127.0.0.1:8080')
    args = parser.parse_args()
    if not args.url.startswith('http://127.0.0.1:') or not args.project.startswith('habitraid'):
        parser.error('Only local HabitRaid services are supported')
    helper = load('pages_seed_helper', 'test-issue169.py')
    test = helper.Regression(args)
    # Read the published curve before creating any dedicated accounts.
    curve = json.loads(test.sql('''SELECT json_agg(json_build_object('level',"Level",'xp',"MinimumExperience")
        ORDER BY "Level") FROM "LevelThresholds" WHERE "RuleVersion"=(SELECT max("Version") FROM "ExperienceRuleSets");'''))
    if len(curve) < 3:
        raise ValueError('At least three published levels are needed for these fixtures')
    OUT.mkdir(parents=True, exist_ok=True)
    try:
        normal = test.account('pages-normal', False)
        upgraded = test.account('pages-upgraded', False)
        maximum = test.account('pages-max-empty', False)
        floor, next_floor = curve[1]['xp'], curve[2]['xp']
        for actor, level, xp, nickname in (
            (normal, 2, floor + (next_floor - floor) // 2, ('成长卡片长昵称窄屏测试' + uuid4().hex[:6]).ljust(20, '长')),
            (upgraded, 2, floor, '刚升级' + uuid4().hex[:6]),
            (maximum, curve[-1]['level'], curve[-1]['xp'], '满级空流水' + uuid4().hex[:6])):
            test.sql(f'''INSERT INTO "UserProgresses" ("AccountId","Level","Experience")
                VALUES ('{actor['accountId']}',{level},{xp}) ON CONFLICT ("AccountId")
                DO UPDATE SET "Level"={level},"Experience"={xp};''')
            test.request('auth/me', actor['token'], expected=204, payload=dict(nickname=nickname, avatar=None,
                timeZone='Asia/Shanghai'), method='PUT')
        aid = normal['accountId']
        test.sql(f'''INSERT INTO "UserItems" ("AccountId","ItemId") VALUES ('{aid}','leaf'),('{aid}','first');
            UPDATE "UserProgresses" SET "EquippedFrameId"='leaf' WHERE "AccountId"='{aid}';''')
        today = datetime.now(timezone(timedelta(hours=8))).date()
        for days_ago in range(20, -1, -1):
            record = test.request(f"habits/{normal['habitId']}/check-ins", normal['token'], 201,
                dict(requestId=str(uuid4()), planVersion=normal['planVersion'], count=10, unit='pages'))
            if days_ago:
                test.sql(f'''UPDATE "DailyCheckIns" SET "CheckInDate"='{today - timedelta(days=days_ago)}'
                    WHERE "Id"='{record['id']}';''')
        test.request(f"check-ins/{record['id']}/withdraw", normal['token'], method='POST')
        queries = load('pages_seed_queries', 'test-checkin-queries.py')
        queries.db, queries.request = SimpleNamespace(sql=test.sql), test.request
        queries.raid_spend(normal['accountId'], normal['token'])
        team = test.request('squads', normal['token'], 201, dict(name='界面验收' + uuid4().hex[:6],
            description='成长/流水/启动专用测试队', visibility='private', memberLimit=5, requestId=str(uuid4())))
        sid = team['id']
        invitation = test.request(f'squads/{sid}/invitations', normal['token'], 201, dict(requestId=str(uuid4())))
        test.request('squad-invitations/join', upgraded['token'], 201,
            dict(code=invitation['code'], requestId=str(uuid4())))
        roster = test.request(f'squads/{sid}/members', normal['token'])['items']
        option, = test.request(f'squads/{sid}/raid-options', normal['token'])
        prep = test.request(f'squads/{sid}/raid-preparation', normal['token'], payload=dict(
            preparationId=None, expectedVersion=None, templateId=option['templateId'], templateVersion=option['templateVersion'],
            participantMembershipIds=[m['membershipId'] for m in roster], objective='defeat-boss', durationMinutes=1440,
            difficulty='normal'), method='PUT')
        for actor in (normal, upgraded):
            test.request(f'squads/{sid}/raid-preparation/participation', actor['token'], payload=dict(
                preparationId=prep['preparationId'], version=prep['version'], participating=True), method='PUT')
        state = dict(squadId=sid, squadName=team['name'], leader='pages-normal', member='pages-upgraded',
            profiles={a['label']: test.request('auth/me', a['token']) for a in (normal, upgraded, maximum)},
            expectedNormalLedgerCount=23, note='Dedicated retained fixtures; progression and raid expense use SQL, not reward settlement.')
        (OUT / 'fixtures.json').write_text(json.dumps(state, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
    finally:
        # Preserve partial fixtures too, so no created test account becomes inaccessible after a failure.
        (OUT / 'accounts.private.json').write_text(json.dumps(test.accounts, ensure_ascii=False, indent=2)+'\n', encoding='utf-8')
    print('Manual fixtures ready. Credentials: ' + str(OUT / 'accounts.private.json'))
    print('Expected states: ' + str(OUT / 'fixtures.json'))


if __name__ == '__main__':
    main()
