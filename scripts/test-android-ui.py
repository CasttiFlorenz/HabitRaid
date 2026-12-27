"""#267: native accessibility UI acceptance, real isolated API, no screenshots/recordings.

Run with an already booted emulator: python scripts/test-android-ui.py [--offline].
Only the separate com.habitraid.uiacceptance package is installed. Display settings are restored.
"""
import argparse,importlib.util,json,os,re,shutil,subprocess,sys,time
from contextlib import ExitStack
from pathlib import Path
from uuid import uuid4
from xml.etree import ElementTree as ET
sys.dont_write_bytecode=True
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'artifacts/android-ui-267';APP='com.habitraid.uiacceptance'
spec=importlib.util.spec_from_file_location('ui_inv',ROOT/'scripts/test-squad-invitations.py')
inv=importlib.util.module_from_spec(spec);spec.loader.exec_module(inv);db=inv.db;db.PROJECT='habitraid-ui-'+uuid4().hex[:8]
ADB=os.environ.get('ADB') or shutil.which('adb') or 'D:/Android/SDK/platform-tools/adb.exe'
SERIAL=os.environ.get('ANDROID_SERIAL','emulator-5554')
def adb(*args):return subprocess.check_output([ADB,'-s',SERIAL,*args],timeout=45).decode('utf-8',errors='replace')
def connect_api(port, cleanup):
    # Bypass emulator NAT for the isolated Compose service bound to host loopback.
    endpoint = f'tcp:{int(port)}'
    adb('reverse', '--no-rebind', endpoint, endpoint)
    cleanup.callback(subprocess.run, [ADB, '-s', SERIAL, 'reverse', '--remove', endpoint], timeout=15, check=False)
    return f'http://127.0.0.1:{port}/'

def launch_app():
    adb('shell','input','keyevent','KEYCODE_WAKEUP')
    adb('shell','wm','dismiss-keyguard')
    adb('shell','am','start','-W','-n',APP+'/com.habitraid.app.MainActivity')

class UI:
    def wait_for_login(self):
        # am start -W can finish while the splash screen still owns accessibility.
        # Poll only. Never tap a system dialog, dismiss a crash, or restart the app.
        started=time.monotonic()
        attempts=0
        app_nodes=0
        hierarchy=False
        packages=[]
        while time.monotonic()-started < 60:
            attempts+=1
            raw=adb('exec-out','uiautomator','dump','/dev/tty')
            if '<?xml' in raw and '</hierarchy>' in raw:
                tree=ET.fromstring(raw[raw.index('<?xml'):raw.index('</hierarchy>')+12])
                hierarchy=True
                packages=sorted({n.get('package','') for n in tree.iter('node')})
                nodes=[n for n in tree.iter('node') if n.get('package')==APP]
                app_nodes=len(nodes)
                if any(n.get('text')=='邮箱' or n.get('content-desc')=='邮箱' for n in nodes):
                    print(f'Login ready after {attempts} probes ({time.monotonic()-started:.1f}s)',flush=True)
                    return
            time.sleep(.5)
        windows=adb('shell','dumpsys','window','windows')
        focus=next((line.strip() for line in windows.splitlines() if 'mCurrentFocus=' in line),'unknown')
        focused=APP+'/' in focus
        raise AssertionError(f'Cold start missing 邮箱: probes={attempts}, hierarchy={hierarchy}, '
                             f'appNodes={app_nodes}, appFocused={focused}, packages={packages}, focus={focus}')
    def tree(self):
        for attempt in range(4):
            raw=adb('exec-out','uiautomator','dump','/dev/tty')
            if '<?xml' in raw:return ET.fromstring(raw[raw.index('<?xml'):raw.index('</hierarchy>')+12])
            if 'null root node' in raw:
                adb('shell','input','keyevent','KEYCODE_WAKEUP')
                adb('shell','wm','dismiss-keyguard')
            time.sleep(.5)
        raise AssertionError('Native hierarchy unavailable')
    def texts(self,tree):return [n.get('text') for n in tree.iter('node') if n.get('package')==APP and n.get('text')]
    def bounds(self,node):return list(map(int,re.findall(r'-?\d+',node.get('bounds'))))
    def tap_node(self,node):
        a,b,c,d=self.bounds(node);assert node.get('enabled')!='false','Control disabled'
        adb('shell','input','tap',str((a+c)//2),str((b+d)//2));time.sleep(.4)
    def scroll(self,down=True):
        tree=self.tree();nodes=[n for n in tree.iter('node') if n.get('scrollable')=='true']
        if not nodes:return
        a,b,c,d=self.bounds(nodes[0]);x=str((a+c)//2);top=str(b+(d-b)//4);bottom=str(b+3*(d-b)//4)
        adb('shell','input','swipe',x,bottom if down else top,x,top if down else bottom,'250')
    def find(self,label,scroll=True):
        for i in range(14 if scroll else 5):
            tree=self.tree();nodes=[n for n in tree.iter('node') if n.get('package')==APP and (n.get('text')==label or n.get('content-desc')==label)]
            if nodes:return nodes[0]
            if scroll:self.scroll(i<7)
            else:time.sleep(.3)
        raise AssertionError('Missing UI control: '+label+'; visible='+repr(self.texts(tree)))
    def tap(self,label,scroll=True):self.tap_node(self.find(label,scroll))
    def record_tab(self,label):
        # The calendar label identifies the selected category even when all tabs are visible.
        assert label in ('打卡记录','副本记录')
        other='副本记录' if label=='打卡记录' else '打卡记录'
        for _ in range(2):
            nodes=[n for n in self.tree().iter('node') if n.get('package')==APP]
            if any(n.get('content-desc')=='筛选'+label for n in nodes):return
            if any(n.get('content-desc')=='筛选'+other for n in nodes):
                self.tap_node(next(n for n in nodes if n.get('text')==label))
        self.find('筛选'+label,False)
    def delete_keys(self,key,count):
        # Separate injections let Compose apply each edit before the next key.
        for index in range(count):
            adb('shell','input','keyevent',key);time.sleep(.03)
    def field(self,label,tree=None):
        if tree is None:tree=self.tree()
        fields=[n for n in tree.iter('node') if n.get('class')=='android.widget.EditText' and n.get('package')==APP]
        matches=[n for n in fields if n.get('hint')==label or any(
            child is not n and child.get('text')==label for child in n.iter('node'))]
        assert len(matches)==1,f'Expected one input {label}, found {len(matches)}'
        return matches[0]
    def focus_input(self,label,reopen=False):
        for attempt in range(4):
            tree=self.tree()
            field=self.field(label,tree)
            if field.get('enabled')=='false':
                time.sleep(.25)
                continue
            if field.get('focused')=='true' and not reopen:return field
            left,top,right,bottom=self.bounds(field)
            # Only scroll the viewport that actually contains the editor.
            viewport=next((n for n in tree.iter('node') if n.get('scrollable')=='true'
                           and field in n.iter('node')),None)
            if viewport is not None:
                x1,y1,x2,y2=self.bounds(viewport)
                left,top,right,bottom=max(left,x1),max(top,y1),min(right,x2),min(bottom,y2)
                if bottom-top<36 or (attempt and (top<=y1+8 or bottom>=y2-8)):
                    delta=(top+bottom-y1-y2)//2
                    if abs(delta)>20:
                        x=str((x1+x2)//2)
                        start=(y1+3*y2)//4 if delta>0 else (3*y1+y2)//4
                        end=max(y1+8,min(y2-8,start-delta))
                        adb('shell','input','swipe',x,str(start),x,str(end),'400')
                        time.sleep(.4)
                        continue
            assert left<right and top<bottom,'Input outside viewport: '+label
            adb('shell','input','tap',str((left+right)//2),str((top+bottom)//2))
            reopen=False
            time.sleep(.4)
        raise AssertionError('Input did not gain focus: '+label)
    def input(self,label,value):
        self.find(label)
        # A masked field may place the caret mid-string. Allow the IME to
        # settle after moving, and remove both sides if the move was ignored.
        for attempt in range(4):
            current=self.focus_input(label,reopen=attempt==0)
            count=len(current.get('text',''))
            if not count:break
            if attempt==3:raise AssertionError('Input was not cleared: '+label)
            adb('shell','input','keyevent','KEYCODE_MOVE_END')
            time.sleep(.15)
            if self.field(label).get('focused')!='true':continue
            self.delete_keys('KEYCODE_DEL',count)
            if attempt and self.field(label).get('focused')=='true':
                self.delete_keys('KEYCODE_FORWARD_DEL',count)
            time.sleep(.25)
        adb('shell','input','text',value)
        # Poll delayed accessibility updates without typing a second time.
        for attempt in range(3):
            current=self.field(label)
            entered=current.get('text','')
            valid=len(entered)==len(value) if current.get('password')=='true' else entered==value
            if valid:break
            time.sleep(.2)
        else:raise AssertionError('Input replacement verification failed: '+label)
        adb('shell','input','keyevent','KEYCODE_BACK')
    def back(self):adb('shell','input','keyevent','KEYCODE_BACK');time.sleep(.3)
    def record(self,label,width):
        tree=self.tree();(OUT/(label+'.xml')).write_bytes(ET.tostring(tree,encoding='utf-8'))
        nodes=[n for n in tree.iter('node') if n.get('package')==APP and n.get('text')]
        assert all(0<=self.bounds(n)[0]<=self.bounds(n)[2]<=width for n in nodes),'Horizontal text overflow'
        return self.texts(tree)
def verify_archive(ui, token, name, width):
    def archive():
        ui.tap('查看结果');ui.tap('配置方案');ui.tap('归档习惯')
        ui.tap('已归档习惯');ui.find(name);ui.find('恢复习惯');ui.find('彻底删除')
        archived,=inv.request('habits/archived',token)
        assert archived['name']==name and inv.request('habits',token)==[]
    archive()
    ui.record('archived-'+str(width),width)
    ui.tap('恢复习惯');ui.find('今日进度 100%')
    assert inv.request('habits/archived',token)==[]
    archive()
    ui.tap('彻底删除');ui.tap('取消');ui.find('恢复习惯')
    assert len(inv.request('habits/archived',token))==1
    ui.tap('彻底删除');ui.tap('确认删除')
    for _ in range(12):
        if not inv.request('habits/archived',token):break
        time.sleep(.3)
    else:raise AssertionError('Confirmed deletion left the habit in archives')
    assert inv.request('habits',token)==[]
    ui.tap('记录');ui.find(name);ui.find('+1行动点')
    ui.record('retained-history-'+str(width),width)
    print('PASS archive/restore/cancel/delete/retained income '+str(width),flush=True)

def challenge_summary(row):
    return f"夜袭伤害 {row['nightDamage']} 点，经验倍率 ×{row['experiencePercent']/100:g}"

def verify_raid_challenges(ui,option):
    challenges={row['difficulty']:row for row in option['challenges']}
    assert {'normal','hard'} <= challenges.keys(), 'Both challenge difficulties must be available'
    for code,label in (('normal','普通'),('hard','困难')):
        row=challenges[code]
        ui.find(f"{label}，{challenge_summary(row)}")
    return challenges


def verify_battle_targets(ui,token,path,width):
    def snapshot():
        return inv.request(path,token)
    def target(label):
        for _ in range(6):
            for node in ui.tree().iter('node'):
                if node.get('package')==APP and label in node.get('content-desc',''):
                    return node
            time.sleep(.25)
        raise AssertionError('Highlighted battle target missing')
    def committed(before,kind):
        for _ in range(20):
            after=snapshot()
            if after['version']!=before['version']:
                assert after['version']==before['version']+1
                assert after['myBalance']==before['myBalance']-before['costs'][kind]
                return after
            time.sleep(.25)
        raise AssertionError('No battle action committed: '+kind)
    def me(state):
        return next(m for m in state['members'] if m['isMe'])
    initial=snapshot()
    assert initial['myBalance']==2 and initial['actions']['defense']
    ui.find('团队战斗')
    ui.tap('攻击');target('点击首领释放攻击')
    ui.back();ui.find('团队战斗')
    ui.tap('攻击');ui.tap('防御')
    shield=target('对'+me(initial)['displayName']+'释放防御')
    assert snapshot()['version']==initial['version'],'Selection charged before target tap'
    ui.tap_node(shield)
    defended=committed(initial,'defense')
    assert me(defended)['shield']>me(initial)['shield']
    ui.find('行动点 1')
    ui.tap('攻击');ui.tap_node(target('点击首领释放攻击'))
    attacked=committed(defended,'attack')
    assert attacked['boss']['currentHp']<defended['boss']['currentHp']
    ui.find('行动点 0')
    texts=ui.record('battle-targets',width)
    assert not {'行动点不足','本场无夜袭','暂无受伤队友','确认提交'}.intersection(texts)
    assert snapshot()['version']==attacked['version'],'Duplicate battle action'
    print('PASS battle cancel/switch, defense on self, attack on boss and exact charges',flush=True)

def verify_frame_and_squad(ui, token, width):
    avatar='守护者，潮汐头像框'
    ui.tap('头像框');ui.tap('佩戴');ui.find('卸下');ui.back();ui.find(avatar)
    assert inv.request('auth/me',token)['avatarFrame']['id']=='tide'
    ui.record('frame-'+str(width),width)
    ui.tap('今日');ui.find('今日习惯')
    assert any(avatar in n.get('content-desc','') for n in ui.tree().iter('node')), 'Home frame did not refresh'
    ui.tap('小队');ui.find('创建小队');ui.record('squad-empty-'+str(width),width)
    name='晚间共读'
    squad=inv.request('squads',token,201,dict(name=name,description='下班后读书半小时',
        memberLimit=5,requestId=str(uuid4())))['id']
    ui.tap('刷新');ui.find(name);ui.find('成员 1/5')
    card=ui.record('squad-card-'+str(width),width)
    assert not set(card).intersection({'管理成员与邀请','小队设置','解散小队','小队资料','小队成员'})
    ui.tap(name);ui.find('小队资料');ui.find('小队成员');ui.find(avatar)
    detail=ui.record('squad-detail-'+str(width),width)
    assert not set(detail).intersection({'创建备战','返回战斗','小队设置','公开小队资料','编辑小队资料'})
    ui.find('生成邀请码');ui.tap('解散小队');ui.find('确认解散');ui.tap('取消')
    ui.back();ui.find('创建小队')
    ui.tap('我的');ui.tap('头像框');ui.tap('卸下');ui.find('佩戴');ui.back()
    assert inv.request('auth/me',token)['avatarFrame']['id']=='default'
    ui.tap('副本');ui.find('我的副本');ui.tap('小队');ui.tap(name);ui.find('小队成员')
    ui.find('守护者');ui.back();ui.find('创建小队')
    print('PASS frame equip/unequip, squad card, inline management and raid-to-squad '+str(width),flush=True)
    return squad,name

def verify_member_permissions(ui, token, mate, width):
    squad=inv.team(mate)
    inv.request('squad-invitations/join',token,201,
        dict(code=inv.create(squad,mate)['code'],requestId=str(uuid4())))
    ui.tap('小队');ui.tap('Private readers');ui.find('小队成员')
    forbidden={'解散小队','小队资料','生成邀请码','移除成员','转让队长','返回战斗','创建备战'}
    assert not forbidden.intersection(ui.texts(ui.tree()))
    ui.find('退出小队')
    assert not forbidden.intersection(ui.record('member-permissions-'+str(width),width))
    ui.back()

def main():
    global OUT
    args=argparse.ArgumentParser();args.add_argument('--offline',action='store_true');args.add_argument('--records-only',action='store_true');args.add_argument('--rotation-only',action='store_true');args.add_argument('--timer-raid-only',action='store_true');args.add_argument('--login-only',action='store_true');args.add_argument('--account-switch-only',action='store_true')
    args.add_argument('--archive-only',action='store_true');options=args.parse_args()
    if options.archive_only:OUT=ROOT/'artifacts/android-archive'
    if options.records_only:OUT=ROOT/'artifacts/android-records-267'
    if options.rotation_only:OUT=ROOT/'artifacts/android-rotation-267'
    if options.timer_raid_only:OUT=ROOT/'artifacts/android-timer-raid-267'
    if options.login_only:OUT=ROOT/'artifacts/android-login-267'
    if options.account_switch_only:OUT=ROOT/'artifacts/android-switch-267'
    OUT.mkdir(parents=True,exist_ok=True);report=dict(status='failed',cases=[]);ui=UI();restore=None;rotation=None
    cleanup=ExitStack()
    try:
        size=adb('shell','wm','size');density=adb('shell','wm','density');font=adb('shell','settings','get','system','font_scale').strip()
        restore=(re.search(r'Override size: (\d+x\d+)',size),re.search(r'Override density: (\d+)',density),font)
        if options.rotation_only:rotation=(adb('shell','settings','get','system','accelerometer_rotation').strip(),adb('shell','settings','get','system','user_rotation').strip())
        db.start_api('--build');db.wait_for_api();port=db.BASE_URL.rsplit(':',1)[1]
        api_url=connect_api(port, cleanup)
        launcher=['cmd.exe','/c',str(ROOT/'android/gradlew.bat')] if os.name=='nt' else ['bash',str(ROOT/'android/gradlew')]
        command=[*launcher,':app:assembleDebug','-PacceptanceApplicationId='+APP,'-PapiBaseUrl='+api_url,'--console=plain']
        if options.offline:command.append('--offline')
        build=subprocess.run(command,cwd=ROOT/'android',capture_output=True,text=True,encoding='utf-8',errors='replace',timeout=300)
        (OUT/'gradle.log').write_text(build.stdout+build.stderr,encoding='utf-8');assert build.returncode==0,'Build failed; inspect gradle.log'
        adb('install','-r',str(ROOT/'android/app/build/outputs/apk/debug/app-debug.apk'))
        for width,scale in ([(393,'1.0')] if (options.rotation_only or options.timer_raid_only) else [(393,'1.0'),(320,'1.3')]):
            aid,token=inv.account();email=db.sql(f'''SELECT "Email" FROM "Accounts" WHERE "Id"='{aid}';''')
            if options.timer_raid_only:
                h=inv.request('habits',token,201,dict(name='Live timer267',requestId=str(uuid4())))['id']
                inv.request('habits/'+h+'/check-in-plan',token,payload=dict(expectedVersion=1,requestId=str(uuid4()),weeklyTargetDays=1,method='timed',targetDurationSeconds=1200),method='PUT')
                _,mate=inv.account();squad=inv.team(token);invitation=inv.create(squad,token)
                inv.request('squad-invitations/join',mate,201,dict(code=invitation['code'],requestId=str(uuid4())))
                base='squads/'+squad;roster=inv.request(base+'/members',token)['items'];option,=inv.request(base+'/raid-options',token)
                config=dict(preparationId=None,expectedVersion=None,templateId=option['templateId'],templateVersion=option['templateVersion'],participantMembershipIds=[m['membershipId'] for m in roster],objective='defeat-boss',durationMinutes=1440,difficulty='normal')
                saved=inv.request(base+'/raid-preparation',token,payload=config,method='PUT');identity=dict(preparationId=saved['preparationId'],version=saved['version'])
                for actor in (token,mate):inv.request(base+'/raid-preparation/participation',actor,payload=identity|dict(participating=True),method='PUT')
                run=inv.request(base+'/raid-preparation/start',token,payload=identity,method='POST')['runId']
            if options.records_only or options.archive_only:
                name='History267'+str(width)
                h=inv.request('habits',token,201,dict(name=name,requestId=str(uuid4())))['id']
                plan=inv.request('habits/'+h+'/check-in-plan',token,payload=dict(expectedVersion=1,requestId=str(uuid4()),weeklyTargetDays=1,method='count',targetCount=1),method='PUT')
                inv.request('habits/'+h+'/check-ins',token,201,dict(requestId=str(uuid4()),planVersion=plan['version'],count=1))
            adb('shell','wm','size',str(width)+'x852');adb('shell','wm','density','160');adb('shell','settings','put','system','font_scale',scale)
            adb('shell','pm','clear',APP);launch_app()
            ui.wait_for_login();ui.record('login-'+str(width),width)
            if options.timer_raid_only:
                ui.input('邮箱',email);ui.input('密码','ValidPass123');ui.tap('登录',False);ui.find('Live timer267')
                ui.find('今日进度 0%');ui.tap('开始计时');ui.tap('配置方案');ui.find('每日提醒');ui.find('打卡方案')
                ui.back();ui.find('开始计时');ui.tap('开始计时');ui.find('暂停计时');print('PASS timer started',flush=True)
                def seconds():
                    for attempt in range(8):
                        values=[t for t in ui.texts(ui.tree()) if re.fullmatch(r'\d+:\d{2}',t)]
                        if values:
                            minutes,secs=map(int,values[0].split(':'));return 1200-(minutes*60+secs)
                        ui.scroll(False)
                    raise AssertionError('Timer display missing')
                first=seconds();time.sleep(3);second=seconds();assert second>=first+2,'Running timer did not tick locally'
                ui.tap('暂停计时');ui.find('继续计时');paused=seconds();time.sleep(3);assert seconds()==paused,'Paused timer still ticks';print('PASS live tick and pause',flush=True)
                ui.tap('继续计时');ui.find('暂停计时');resumed=seconds();time.sleep(3);assert seconds()>=resumed+2,'Resumed timer did not tick'
                # A server-side pause while backgrounded must override the local estimate on return.
                adb('shell','input','keyevent','KEYCODE_HOME')
                receipt=inv.request('habits/'+h+'/check-in-timers',token)
                receipt=inv.request('habits/'+h+'/check-in-timers/'+receipt['id'],token,payload=dict(action='pause',stateVersion=receipt['stateVersion']),method='PATCH')
                launch_app();ui.find('继续计时')
                assert seconds()==receipt['elapsedSeconds'],'Foreground did not calibrate from server'
                ui.record('timer-recalibrated',width);ui.back();ui.find('新建');ui.tap('副本');ui.find('Private readers');ui.tap('Private readers')
                ui.find('返回');ui.back();ui.find('我的副本');ui.find('Private readers');texts=ui.record('raid-back-initial',width)
                assert '团队副本' not in texts and '还没有冒险队伍' not in texts,'Returned to obsolete intermediate page'
                # Earn both skills through real check-ins, independently of the paused timer.
                for label in ('午间散步','晚间阅读'):
                    source=inv.request('habits',token,201,dict(name=label,requestId=str(uuid4())))['id']
                    plan=inv.request('habits/'+source+'/check-in-plan',token,payload=dict(
                        expectedVersion=1,requestId=str(uuid4()),weeklyTargetDays=3,method='count',targetCount=1),method='PUT')
                    inv.request('habits/'+source+'/check-ins',token,201,dict(requestId=str(uuid4()),planVersion=plan['version'],count=1))
                ui.tap('Private readers')
                verify_battle_targets(ui,token,base+'/raid-runs/'+run,width)
                ui.tap('返回');ui.find('我的副本');ui.find('Private readers')
                assert inv.request(base+'/raid-lobby',token)['runId']==run,'Navigation changed the active run'
                assert db.sql(f'''SELECT count(*) FROM "DailyCheckIns" WHERE "HabitId"='{h}';''')=='0','Display created an unintended check-in'
                report['cases'].append(dict(width=width,liveTick=True,pause=True,resume=True,foregroundCalibration=True,systemBackToInitialRaid=True,buttonBackToInitialRaid=True,sameRun=True,noUnexpectedCheckIn=True,targetSwitch=True,defense=True,attack=True,exactCharges=True))
                print('PASS timer/tick/pause/resume/foreground and raid/back/same-run',flush=True);continue
            if options.rotation_only:
                ui.input('邮箱',email);ui.input('密码','ValidPass123');ui.tap('登录',False);ui.find('新建')
                ui.tap('我的');ui.tap('编辑资料');draft='Draft267'+str(width);ui.input('昵称',draft)
                adb('shell','settings','put','system','accelerometer_rotation','0')
                adb('shell','settings','put','system','user_rotation','1');time.sleep(1)
                ui.find('返回资料',False)
                adb('shell','settings','put','system','user_rotation','0');time.sleep(1)
                ui.find(draft);ui.record('editor-restored-'+str(width),width);ui.back();ui.find('我的',False)
                assert inv.request('auth/me',token).get('nickname') is None,'Rotation saved profile unexpectedly'
                ui.tap('小队');ui.tap('创建小队');teamDraft='TeamDraft267';ui.input('队名（2–30 字）',teamDraft)
                adb('shell','settings','put','system','user_rotation','1');time.sleep(1)
                adb('shell','settings','put','system','user_rotation','0');time.sleep(1)
                ui.find(teamDraft);ui.record('squad-draft-restored-'+str(width),width);ui.back();ui.find('我的小队',False)
                assert inv.request('squads',token)['items']==[],'Rotation created a team unexpectedly'
                report['cases'].append(dict(width=width,editorDraftRestored=True,squadDraftRestored=True,noUnexpectedSave=True,backToProfile=True))
                print('PASS rotation/editor/back '+str(width),flush=True);continue
            if options.archive_only:
                ui.input('邮箱',email);ui.input('密码','ValidPass123');ui.tap('登录',False);ui.find('新建')
                verify_archive(ui,token,name,width)
                report['cases'].append(dict(width=width,fontScale=scale,archive=True,restore=True,retainedHistory=True))
                continue
            if options.records_only:
                ui.input('邮箱',email);ui.input('密码','ValidPass123');ui.tap('登录',False);ui.find('新建')
                ui.tap('记录');ui.find('打卡记录');ui.find(name);ui.find('+1行动点');ui.record('history-'+str(width),width)
                ui.record_tab('副本记录');ui.find('还没有副本记录',False)
                ui.record_tab('打卡记录');ui.find(name,False);ui.find('+1行动点',False)
                assert '撤回' not in ui.record('records-'+str(width),width)
                report['cases'].append(dict(width=width,fontScale=scale,directHistory=True,readOnly=True))
                print('PASS records/raid tab/read-only '+str(width),flush=True);continue
            if not (options.account_switch_only or options.login_only):
                nickname='林枫' if width==393 else '杨雨晴'
                db.sql(f'''UPDATE "Accounts" SET "Nickname"='{nickname}',"Avatar"='guardian' WHERE "Id"='{aid}';
                    INSERT INTO "UserItems" ("AccountId","ItemId") VALUES ('{aid}','tide');''')
            ui.input('邮箱',email);ui.input('密码','WrongPass123');ui.tap('登录',False);ui.find('邮箱或密码错误，请修改后重试',False)
            ui.input('密码','ValidPass123');ui.tap('登录',False);ui.find('新建');ui.record('home-empty-'+str(width),width)
            print('PASS login/error/empty '+str(width),flush=True)
            if options.account_switch_only:
                ui.tap('我的');ui.tap('退出登录');ui.find('邮箱',False)
                time.sleep(2.5);assert '已退出登录' not in ui.texts(ui.tree()),'Logout message persisted'
                next_id,next_token=inv.account();next_email=db.sql(f'''SELECT "Email" FROM "Accounts" WHERE "Id"='{next_id}';''')
                ui.input('邮箱',next_email);ui.input('密码','ValidPass123');ui.tap('登录',False);ui.find('新建')
                ui.tap('我的');ui.find(next_email);ui.record('switched-'+str(width),width)
                report['cases'].append(dict(width=width,fontScale=scale,wrongPasswordThenReplacement=True,logoutThenNewAccount=True))
                print('PASS logout/account replacement '+str(width),flush=True);continue
            if options.login_only:
                report['cases'].append(dict(width=width,fontScale=scale,wrongPasswordThenReplacement=True,authenticated=True))
                continue
            ui.tap('新建');ui.find('每日次数');ui.tap('返回首页');ui.find('新建')
            assert inv.request('habits',token)==[], 'Back from creation unexpectedly created a habit'
            ui.tap('新建');ui.find('返回首页',False);ui.input('习惯名称','Daily267'+str(width));ui.find('每周达标天数')
            ui.input('每日次数','2');ui.tap('保存方案');ui.find('新建');ui.find('Daily267'+str(width))
            ui.find('今日进度 0%');ui.tap('去打卡');ui.tap('打卡 +1');ui.find('今日进度 50%')
            ui.record('partial-'+str(width),width)
            today,=inv.request('check-ins/today',token)
            assert (today['actualValue'],today['targetValue'],today['completed'])==(1,2,False)
            assert db.sql(f'''SELECT count(*) FROM "DailyCheckIns" WHERE "HabitId"='{today["habitId"]}';''')=='0'
            ui.back();ui.find('今日进度 50%');ui.tap('去打卡');ui.find('今日进度 50%')
            ui.tap('配置方案');ui.find('每日提醒');ui.find('打卡方案');ui.find('归档习惯');ui.find('删除习惯')
            ui.back();ui.tap('打卡 +1');ui.find('今日进度 100%');ui.find('今日已完成')
            ui.record('check-in-'+str(width),width)
            today,=inv.request('check-ins/today',token)
            assert (today['actualValue'],today['targetValue'],today['completed'])==(2,2,True)
            ui.back();ui.find('今日进度 100%');ui.tap('记录');ui.find('+1行动点');assert '实际完成 2 次' not in ui.texts(ui.tree())
            ui.record('income-'+str(width),width)
            ui.tap('我的');ui.find('编辑资料');ui.tap('编辑资料');ui.find('返回资料',False);ui.back();ui.find('我的',False)
            ui.record('profile-'+str(width),width);print('PASS create/count progress/income/profile/back '+str(width),flush=True)
            squad,squad_name=verify_frame_and_squad(ui,token,width)
            _,mate=inv.account()
            inv.request('squad-invitations/join',mate,201,dict(code=inv.create(squad,token)['code'],requestId=str(uuid4())))
            base='squads/'+squad
            option,=inv.request(base+'/raid-options',token)
            ui.tap('副本');ui.find('我的副本');ui.tap(squad_name);ui.find('选择副本')
            selection=ui.record('selection-'+str(width),width)
            assert not any('副本规则' in t or '夜袭' in t or t.startswith('时长 ') for t in selection)
            ui.find('敬请期待后续副本');ui.tap(option['name']);ui.find('副本配置')
            ui.back();ui.find('选择副本');ui.back();ui.find('我的副本')
            ui.record('raid-hall-'+str(width),width)
            ui.tap(squad_name);ui.tap(option['name'])
            challenges=verify_raid_challenges(ui,option)
            ui.tap('困难，'+challenge_summary(challenges['hard']))
            ui.find('鼓舞');ui.find('夜袭');ui.find('贡献结算')
            ui.tap('保存副本配置并确认');ui.find('成员准备');ui.find('已准备')
            saved=inv.request(base+'/raid-preparation',token)
            assert saved['difficulty']=='hard' and saved['readyCount']==1
            assert saved['objective']=='timed-contribution' and saved['challenge']==challenges['hard']
            ui.find(challenge_summary(saved['challenge']))
            ui.back();ui.find('我的副本')
            for tab in ('副本','今日'):
                ui.tap(tab);ui.tap('刷新副本入口');ui.find(squad_name)
                texts=ui.record('preparing-'+('hall' if tab=='副本' else 'today')+'-'+str(width),width)
                assert not {'正在备战','创建备战','可创建备战'}.intersection(texts) and squad_name in texts
                ui.tap(squad_name);ui.find('成员准备');ui.back();ui.find('我的副本')
            print('PASS create back and preparation from both tabs '+str(width),flush=True)
            habits=inv.request('habits',token);assert len(habits)==1,'UI created duplicate habits'
            assert db.sql(f'''SELECT count(*) FROM "DailyCheckIns" WHERE "HabitId"='{habits[0]['id']}';''')=='1'
            assert db.sql(f'''SELECT "Balance" FROM "ActionPointAccounts" WHERE "AccountId"='{aid}';''')=='1'
            ui.tap('今日');verify_archive(ui,token,habits[0]['name'],width)
            verify_member_permissions(ui,token,mate,width)
            report['cases'].append(dict(width=width,fontScale=scale,loginError=True,createdHabits=1,checkIn=True,partialCount=True,income=True,profileBack=True,squad=True,raidHall=True,archive=True,restore=True,retainedHistory=True,frameEquip=True,frameRemoval=True,memberPermissions=True))
            print('PASS squad/raid/navigation '+str(width),flush=True)
        report['status']='passed'
    except Exception as e:
        report['error']=str(e);raise
    finally:
        cleanup.close()
        if rotation:
            adb('shell','settings','put','system','user_rotation',rotation[1]);adb('shell','settings','put','system','accelerometer_rotation',rotation[0])
        if restore:
            adb('shell','wm','size',restore[0].group(1) if restore[0] else 'reset')
            adb('shell','wm','density',restore[1].group(1) if restore[1] else 'reset')
            adb('shell','settings','put','system','font_scale',restore[2])
        report['cleanupExitCode']=db.compose('down','-v','--remove-orphans',check=False).returncode
        (OUT/'summary.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf-8')
        if report['status']=='passed':assert report['cleanupExitCode']==0
if __name__=='__main__':main()
