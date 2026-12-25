"""#240 native history acceptance. Disposable services, separate app, no screenshots/video."""
import argparse, importlib.util, json, os, re, subprocess, sys, time
from pathlib import Path
from uuid import uuid4
sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'artifacts/android-history-240'

def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec); spec.loader.exec_module(module); return module

native = load('native240', ROOT / 'scripts/test-android-ui.py')
settlement = load('settlement240', ROOT / 'scripts/test-raid-settlement.py')
inv, db, adb = native.inv, native.db, native.adb
settlement.db = db; native.OUT = OUT
APP = native.APP

def main():
    args = argparse.ArgumentParser(); args.add_argument('--offline', action='store_true'); options = args.parse_args()
    OUT.mkdir(parents=True, exist_ok=True); result = dict(status='failed'); restore = None
    ui = native.UI(); q = inv.request
    cleanup = native.ExitStack()
    try:
        size = adb('shell','wm','size'); density = adb('shell','wm','density')
        restore = (re.search(r'Override size: (\d+x\d+)',size), re.search(r'Override density: (\d+)',density), adb('shell','settings','get','system','font_scale').strip())
        db.start_api('--build'); db.wait_for_api(); print('PASS disposable API ready', flush=True)
        aid, token = inv.account(); bid, mate = inv.account(); empty, _ = inv.account()
        squad = inv.team(token); q('squad-invitations/join',mate,201,dict(code=inv.create(squad,token)['code'],requestId=str(uuid4())))
        db.sql('ALTER TABLE "SettlementNotifications" ADD CONSTRAINT "History240Hold" CHECK (false) NOT VALID;')
        runs = []
        for index in range(22):
            run = settlement.stage(squad, bid if index == 1 else aid, aid if index == 1 else bid); runs.append(run)
            name = '周末徒步队' if index == 0 else '夜跑互助组' if index == 1 else '晨读小组 %02d' % index
            amount = 15 if index == 0 else 20 if index == 1 else 10
            db.sql(f'''UPDATE "RaidRuns" SET "Rules"=jsonb_set(jsonb_set("Rules",'{{SquadName}}','"{name}"'::jsonb),'{{VictoryExperience}}','{amount}'::jsonb) WHERE "Id"='{run}';''')
        db.sql('ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "History240Hold";')
        for attempt in range(60):
            if db.sql('''SELECT count(*) FROM "RaidSettlements" WHERE "Phase"='Completed';''') == str(len(runs)):
                break
            time.sleep(1)
        else:
            raise AssertionError('Not all fixture runs completed')
        # Use the database clock throughout, including on hosts outside UTC+08.
        old = ",".join(f"('{run}'::uuid,{index})" for index, run in enumerate(runs) if index >= 2)
        db.sql(f"""
            UPDATE "RaidSettlements" s SET "EndedAtUtc"=now()-interval '1 day'+v.n*interval '1 minute'
            FROM (VALUES {old}) v(run,n) WHERE s."RaidRunId"=v.run;
        """)
        habit = q('habits',token,201,dict(name='午休散步',requestId=str(uuid4())))['id']
        plan = q('habits/'+habit+'/check-in-plan',token,method='PUT',payload=dict(
            expectedVersion=1,requestId=str(uuid4()),weeklyTargetDays=3,method='count',targetCount=1))
        check = q('habits/'+habit+'/check-ins',token,201,dict(requestId=str(uuid4()),planVersion=plan['version'],count=1))
        action_id, ledger = uuid4(), uuid4()
        db.sql(f"""
            BEGIN;
            INSERT INTO "ActionPointLedgerEntries" ("Id","AccountId","RaidRunId","RaidActionId","Direction",
                "Reason","Amount","RuleVersion","PostedAtUtc")
            VALUES ('{ledger}','{aid}','{runs[0]}','{action_id}','Debit','RaidAction',1,1,now());
            INSERT INTO "RaidActions" ("Id","RaidRunId","AccountId","RequestId","Kind","VersionBefore","VersionAfter",
                "BossHpBefore","BossHpAfter","ContributionBefore","ContributionAfter","EffectAmount","PointCost",
                "LedgerEntryId","CreatedAt")
            VALUES ('{action_id}','{runs[0]}','{aid}','{uuid4()}','attack',0,1,4,0,8,12,4,1,'{ledger}',now());
            UPDATE "ActionPointAccounts" SET "Balance"="Balance"-1 WHERE "AccountId"='{aid}';
            UPDATE "RaidSettlements" SET "EndedAtUtc"=now()+interval '1 millisecond', "CompletedAtUtc"=now()+interval '3 milliseconds' WHERE "RaidRunId"='{runs[0]}';
            UPDATE "RaidSettlements" SET "EndedAtUtc"=now()+interval '2 milliseconds', "CompletedAtUtc"=now()+interval '3 milliseconds'
                WHERE "RaidRunId"='{runs[1]}';
            COMMIT;
        """)
        assert [r['kind'] for r in q('raid-runs/records',token)['items'][:3]] == ['settlement','settlement','action']
        # History must work without any delivered local notice.
        for notice in q('raid-runs/notifications', token): q('raid-runs/notifications/'+notice['notificationId']+'/ack',token,204,method='POST')
        assert q('raid-runs/notifications',token) == []
        expected = [q('raid-runs/'+run+'/report',token) for run in runs[:2]]
        assert [x['myContribution'] for x in expected] == [12,1]
        assert [x['reward']['experience']['amount'] for x in expected] == [13,1]
        print('PASS 22 frozen ended runs settled and missed notices prepared', flush=True)
        launcher = ['cmd.exe','/c',str(ROOT/'android/gradlew.bat')] if os.name == 'nt' else ['bash',str(ROOT/'android/gradlew')]
        api_url = native.connect_api(db.BASE_URL.rsplit(':', 1)[1], cleanup)
        command = [*launcher,':app:assembleDebug','-PacceptanceApplicationId='+APP,'-PapiBaseUrl='+api_url,'--console=plain']
        if options.offline: command.append('--offline')
        build = subprocess.run(command,cwd=ROOT/'android',capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=300)
        (OUT/'gradle.log').write_text(build.stdout+build.stderr,encoding='utf-8'); assert build.returncode == 0, 'Inspect gradle.log'
        adb('install','-r',str(ROOT/'android/app/build/outputs/apk/debug/app-debug.apk'))
        adb('shell','wm','size','393x852'); adb('shell','wm','density','160'); adb('shell','settings','put','system','font_scale','1.0')
        adb('shell','pm','clear',APP); native.launch_app()
        ui.wait_for_login()
        def login(account):
            email = db.sql(f'''SELECT "Email" FROM "Accounts" WHERE "Id"='{account}';''')
            ui.input('邮箱',email); ui.input('密码','ValidPass123'); ui.tap('登录',False); ui.find('新建')
        def records():
            assert not any(n.get('content-desc') in ('结算通知','查看收支明细') for n in ui.tree().iter('node'))
            ui.tap('记录',False)
        def open_raids():
            # Wait for the active category, not just the permanently visible tab label.
            def active(label):
                return any(n.get('package')==APP and n.get('content-desc')=='刷新'+label
                           for n in ui.tree().iter('node'))
            if active('副本记录'):
                return
            ui.find('刷新打卡记录',False)
            ui.tap('副本记录',False)
            if active('打卡记录'):
                ui.tap('副本记录',False)
            ui.find('刷新副本记录',False)
        login(aid); records(); ui.find('午休散步',False)
        ui.find('+'+str(check['pointsAwarded'])+'行动点',False)
        assert not any('提交时方案' in text or '撤回' in text for text in ui.record('check-in-records',393))
        open_raids(); ui.find('夜跑互助组',False)
        for index, name in [(1,'夜跑互助组'),(0,'周末徒步队')]:
            ui.tap(name); ui.find('副本结算',False)
            ui.find('团队贡献榜')
            ui.find('+'+str(expected[index]['reward']['experience']['amount'])+' 经验')
            ui.find(name)
            assert expected[index]['runId'] == runs[index]
            texts = ui.record('report-'+str(index),393)
            assert not any(runs[index] in line or '场次编号' in line for line in texts)
            if index == 1: ui.tap('返回副本记录')
            else: ui.back()
            ui.find('副本记录',False)
        print('PASS second then first report with exact run, contribution and reward',flush=True)
        ui.find('攻击'); ui.find('−1 行动点'); ui.find('伤害 4'); ui.find('贡献 +4'); ui.record('raid-records',393)
        for _ in range(25):
            if '加载更多副本记录' in ui.texts(ui.tree()): break
            ui.scroll()
        ui.tap('加载更多副本记录'); ui.find('晨读小组 02')
        before = ui.tree()
        rows = [n for n in before.iter('node') if n.get('package')==APP and n.get('text','').startswith('晨读小组 ')]
        positions = [(n.get('text'),n.get('bounds')) for n in rows]
        ui.tap_node(rows[0]); ui.find('副本结算',False); ui.back(); ui.find('副本记录',False)
        after = ui.tree()
        assert positions == [(n.get('text'),n.get('bounds')) for n in after.iter('node') if n.get('package')==APP and n.get('text','').startswith('晨读小组 ')], 'History scroll position changed'
        ui.record('history-restored',393); print('PASS mixed-feed pagination and exact scroll restoration',flush=True)
        db.compose('pause','api'); ui.record('before-offline-refresh',393)
        refresh = ui.find('刷新副本记录',False)
        print('Refreshing history at '+refresh.get('bounds'),flush=True)
        ui.tap_node(refresh); ui.record('offline-loading',393)
        for attempt in range(12):
            if '重试加载副本记录' in ui.texts(ui.tree()): break
            time.sleep(.5)
        ui.find('重试加载副本记录',False)
        assert ui.texts(ui.tree()).count('还没有副本记录') == 0, 'Failure displayed as empty history'
        db.compose('unpause','api'); db.wait_for_api(); ui.tap('重试加载副本记录',False)
        for attempt in range(8):
            if '重试加载副本记录' not in ui.texts(ui.tree()): break
            time.sleep(.5)
        assert '重试加载副本记录' not in ui.texts(ui.tree()), 'Retry did not recover'
        ui.record('retry-recovered',393); print('PASS real service outage and retry',flush=True)
        ui.tap('我的',False); ui.tap('退出登录'); ui.find('邮箱',False); login(empty); records()
        ui.find('还没有打卡记录',False); open_raids(); ui.find('还没有副本记录',False)
        texts = ui.record('new-account-empty',393)
        assert not any(t.startswith(('夜跑互助组','周末徒步队','晨读小组 ')) for t in texts), 'Old account history leaked'
        ui.tap('我的',False); ui.tap('退出登录'); ui.find('邮箱',False); login(bid); records()
        ui.find('还没有打卡记录',False); open_raids()
        ui.tap('夜跑互助组',False); ui.find('副本结算',False)
        ui.find('团队贡献榜'); ui.find('夜跑互助组'); ui.find('+18 经验')
        ui.tap('返回副本记录'); ui.find('刷新副本记录',False)
        ui.tap('今日',False)
        if '新建' not in ui.texts(ui.tree()):
            ui.tap('今日',False)
        ui.find('新建'); records(); open_raids()
        ui.find('夜跑互助组',False)
        print('PASS second account report and reopening from records',flush=True)
        result.update(status='passed',missedNotices=True,secondThenFirst=True,exactContributionsAndRewards=True,pagination=True,scrollRestored=True,retry=True,newAccountEmpty=True)
        print('PASS switched account empty state and isolation',flush=True)
    except Exception as error:
        result['error'] = str(error); raise
    finally:
        try:
            if restore:
                adb('shell','wm','size',restore[0].group(1) if restore[0] else 'reset')
                adb('shell','wm','density',restore[1].group(1) if restore[1] else 'reset')
                adb('shell','settings','put','system','font_scale',restore[2])
        finally:
            cleanup.close()
            db.compose('unpause','api',check=False)
            result['cleanupExitCode'] = db.compose('down','-v','--remove-orphans',check=False).returncode
            (OUT/'summary.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
            if result['status']=='passed': assert result['cleanupExitCode']==0
if __name__ == '__main__': main()
