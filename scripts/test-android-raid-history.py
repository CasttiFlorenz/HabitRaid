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
            name = 'History-first' if index == 0 else 'History-second' if index == 1 else 'Archive-%02d' % index
            amount = 15 if index == 0 else 20 if index == 1 else 10
            db.sql(f'''UPDATE "RaidRuns" SET "Rules"=jsonb_set(jsonb_set("Rules",'{{SquadName}}','"{name}"'::jsonb),'{{VictoryExperience}}','{amount}'::jsonb) WHERE "Id"='{run}';''')
        db.sql('ALTER TABLE "SettlementNotifications" DROP CONSTRAINT "History240Hold";')
        for index, run in enumerate(runs):
            settlement.wait_phase(run, 'Completed')
            date = '2026-12-19T09:00:00Z' if index == 0 else '2026-12-19T10:00:00Z' if index == 1 else '2026-12-01T00:%02d:00Z' % index
            db.sql(f'''UPDATE "RaidSettlements" SET "EndedAtUtc"='{date}' WHERE "RaidRunId"='{run}';''')
        # History must work without any delivered local notice.
        for notice in q('raid-runs/notifications', token): q('raid-runs/notifications/'+notice['notificationId']+'/ack',token,204,method='POST')
        assert q('raid-runs/notifications',token) == []
        expected = [q('raid-runs/'+run+'/report',token) for run in runs[:2]]
        assert [x['myContribution'] for x in expected] == [12,1]
        assert [x['reward']['experience']['amount'] for x in expected] == [15,20]
        print('PASS 22 frozen ended runs settled and missed notices prepared', flush=True)
        launcher = ['cmd.exe','/c',str(ROOT/'android/gradlew.bat')] if os.name == 'nt' else ['bash',str(ROOT/'android/gradlew')]
        command = [*launcher,':app:assembleDebug','-PacceptanceApplicationId='+APP,'-PapiBaseUrl=http://10.0.2.2:'+db.BASE_URL.rsplit(':',1)[1]+'/','--console=plain']
        if options.offline: command.append('--offline')
        build = subprocess.run(command,cwd=ROOT/'android',capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=300)
        (OUT/'gradle.log').write_text(build.stdout+build.stderr,encoding='utf-8'); assert build.returncode == 0, 'Inspect gradle.log'
        adb('install','-r',str(ROOT/'android/app/build/outputs/apk/debug/app-debug.apk'))
        adb('shell','wm','size','393x852'); adb('shell','wm','density','160'); adb('shell','settings','put','system','font_scale','1.0')
        adb('shell','pm','clear',APP); native.launch_app()
        def login(account):
            email = db.sql(f'''SELECT "Email" FROM "Accounts" WHERE "Id"='{account}';''')
            ui.input('邮箱',email); ui.input('密码','ValidPass123'); ui.tap('登录',False); ui.find('新建')
        login(aid); ui.tap('我的'); ui.tap('副本战报历史'); ui.find('History-second',False)
        for index, name in [(1,'History-second'),(0,'History-first')]:
            ui.tap(name); ui.find('副本结算报告',False)
            ui.find('本人最终贡献 '+str(expected[index]['myContribution']))
            ui.find('经验增量 +'+str(expected[index]['reward']['experience']['amount']))
            ui.tap('场次详情'); ui.find('场次编号：'+runs[index]); ui.record('report-'+str(index),393)
            if index == 1: ui.tap('返回战报历史')
            else: ui.back()
            ui.find('副本战报历史',False)
        print('PASS second then first report with exact run, contribution and reward',flush=True)
        ui.tap('加载更多战报'); ui.find('Archive-02')
        before = ui.tree()
        rows = [n for n in before.iter('node') if n.get('package')==APP and n.get('text','').startswith('Archive-')]
        positions = [(n.get('text'),n.get('bounds')) for n in rows]
        ui.tap_node(rows[0]); ui.find('副本结算报告',False); ui.back(); ui.find('副本战报历史',False)
        after = ui.tree()
        assert positions == [(n.get('text'),n.get('bounds')) for n in after.iter('node') if n.get('package')==APP and n.get('text','').startswith('Archive-')], 'History scroll position changed'
        ui.record('history-restored',393); print('PASS cursor pagination and exact scroll restoration',flush=True)
        db.compose('pause','api'); ui.record('before-offline-refresh',393)
        refresh = ui.find('刷新战报历史',False)
        print('Refreshing history at '+refresh.get('bounds'),flush=True)
        ui.tap_node(refresh); ui.record('offline-loading',393)
        for attempt in range(12):
            if '重试加载战报' in ui.texts(ui.tree()): break
            time.sleep(.5)
        ui.find('重试加载战报',False)
        assert ui.texts(ui.tree()).count('还没有副本战报') == 0, 'Failure displayed as empty history'
        db.compose('unpause','api'); db.wait_for_api(); ui.tap('重试加载战报',False)
        for attempt in range(8):
            if '重试加载战报' not in ui.texts(ui.tree()): break
            time.sleep(.5)
        assert '重试加载战报' not in ui.texts(ui.tree()), 'Retry did not recover'
        ui.record('retry-recovered',393); print('PASS real service outage and retry',flush=True)
        ui.back(); ui.tap('退出登录'); ui.find('邮箱',False); login(empty); ui.tap('我的'); ui.tap('副本战报历史'); ui.find('还没有副本战报',False)
        texts = ui.record('new-account-empty',393)
        assert not any(t.startswith(('History-','Archive-')) for t in texts), 'Old account history leaked'
        ui.back(); ui.tap('退出登录'); ui.find('邮箱',False); login(bid)
        ui.tap('结算通知'); ui.tap('查看结算报告 1',False); ui.find('副本结算报告',False)
        ui.tap('场次详情'); ui.scroll()
        run_labels = {'场次编号：'+run for run in runs}
        assert run_labels.intersection(ui.texts(ui.tree())), 'Inbox report not in settled runs'
        ui.tap('返回首页'); ui.tap('结算通知'); ui.find('查看结算报告 1',False); ui.tap('关闭',False)
        print('PASS inbox report and reopening from home',flush=True)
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
            db.compose('unpause','api',check=False)
            result['cleanupExitCode'] = db.compose('down','-v','--remove-orphans',check=False).returncode
            (OUT/'summary.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
            if result['status']=='passed': assert result['cleanupExitCode']==0
if __name__ == '__main__': main()
