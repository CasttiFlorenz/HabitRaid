"""#267: native accessibility UI acceptance, real isolated API, no screenshots/recordings.

Run with an already booted emulator: python scripts/test-android-ui.py [--offline].
Only the separate com.habitraid.uiacceptance package is installed. Display settings are restored.
"""
import argparse,importlib.util,json,os,re,shutil,subprocess,sys,time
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
def launch_app():
    adb('shell','input','keyevent','KEYCODE_WAKEUP')
    adb('shell','wm','dismiss-keyguard')
    adb('shell','am','start','-W','-n',APP+'/com.habitraid.app.MainActivity')

class UI:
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
def main():
    global OUT
    args=argparse.ArgumentParser();args.add_argument('--offline',action='store_true');args.add_argument('--records-only',action='store_true');args.add_argument('--rotation-only',action='store_true');args.add_argument('--timer-raid-only',action='store_true');args.add_argument('--login-only',action='store_true');args.add_argument('--account-switch-only',action='store_true');options=args.parse_args()
    if options.records_only:OUT=ROOT/'artifacts/android-records-267'
    if options.rotation_only:OUT=ROOT/'artifacts/android-rotation-267'
    if options.timer_raid_only:OUT=ROOT/'artifacts/android-timer-raid-267'
    if options.login_only:OUT=ROOT/'artifacts/android-login-267'
    if options.account_switch_only:OUT=ROOT/'artifacts/android-switch-267'
    OUT.mkdir(parents=True,exist_ok=True);report=dict(status='failed',cases=[]);ui=UI();restore=None;rotation=None
    try:
        size=adb('shell','wm','size');density=adb('shell','wm','density');font=adb('shell','settings','get','system','font_scale').strip()
        restore=(re.search(r'Override size: (\d+x\d+)',size),re.search(r'Override density: (\d+)',density),font)
        if options.rotation_only:rotation=(adb('shell','settings','get','system','accelerometer_rotation').strip(),adb('shell','settings','get','system','user_rotation').strip())
        db.start_api('--build');db.wait_for_api();port=db.BASE_URL.rsplit(':',1)[1]
        launcher=['cmd.exe','/c',str(ROOT/'android/gradlew.bat')] if os.name=='nt' else ['bash',str(ROOT/'android/gradlew')]
        command=[*launcher,':app:assembleDebug','-PacceptanceApplicationId='+APP,'-PapiBaseUrl=http://10.0.2.2:'+port+'/','--console=plain']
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
            if options.records_only:
                name='History267'+str(width)
                h=inv.request('habits',token,201,dict(name=name,requestId=str(uuid4())))['id']
                plan=inv.request('habits/'+h+'/check-in-plan',token,payload=dict(expectedVersion=1,requestId=str(uuid4()),weeklyTargetDays=1,method='count',targetCount=1),method='PUT')
                inv.request('habits/'+h+'/check-ins',token,201,dict(requestId=str(uuid4()),planVersion=plan['version'],count=1))
            adb('shell','wm','size',str(width)+'x852');adb('shell','wm','density','160');adb('shell','settings','put','system','font_scale',scale)
            adb('shell','pm','clear',APP);launch_app()
            ui.find('邮箱',False);ui.record('login-'+str(width),width)
            if options.timer_raid_only:
                ui.input('邮箱',email);ui.input('密码','ValidPass123');ui.tap('登录',False);ui.find('Live timer267')
                ui.tap('开始计时');ui.find('开始计时');ui.tap('开始计时');ui.find('暂停计时');print('PASS timer started',flush=True)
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
                ui.record('timer-recalibrated',width);ui.back();ui.find('新建');ui.tap('副本');ui.find('返回战斗');ui.tap('返回战斗')
                ui.find('返回');ui.back();ui.find('我的副本');ui.find('返回战斗');texts=ui.record('raid-back-initial',width)
                assert '团队副本' not in texts and '还没有冒险队伍' not in texts,'Returned to obsolete intermediate page'
                ui.tap('返回战斗');ui.find('返回');ui.tap('返回');ui.find('我的副本');ui.find('返回战斗')
                assert inv.request(base+'/raid-lobby',token)['runId']==run,'Navigation changed the active run'
                assert db.sql(f'''SELECT count(*) FROM "DailyCheckIns" WHERE "HabitId"='{h}';''')=='0','Display created an unintended check-in'
                report['cases'].append(dict(width=width,liveTick=True,pause=True,resume=True,foregroundCalibration=True,systemBackToInitialRaid=True,buttonBackToInitialRaid=True,sameRun=True,noUnexpectedCheckIn=True))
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
            if options.records_only:
                ui.input('邮箱',email);ui.input('密码','ValidPass123');ui.tap('登录',False);ui.find('新建')
                ui.tap('记录');ui.find(name);ui.tap(name);ui.find('打卡历史');ui.record('history-'+str(width),width)
                ui.back();ui.find('打卡记录');ui.record('records-'+str(width),width)
                report['cases'].append(dict(width=width,fontScale=scale,directHistory=True,backToRecordList=True))
                print('PASS records/history/back '+str(width),flush=True);continue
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
            ui.tap('结算通知',False);ui.find('暂无结算通知',False);ui.tap('刷新结算通知',False)
            ui.find('暂无结算通知',False);ui.tap('关闭',False)
            ui.tap('新建');ui.find('每日次数');ui.tap('返回首页');ui.find('新建')
            assert inv.request('habits',token)==[], 'Back from creation unexpectedly created a habit'
            ui.tap('新建');ui.find('返回首页',False);ui.input('习惯名称','Daily267'+str(width));ui.find('每周达标天数')
            ui.find('每日次数');ui.tap('保存方案');ui.find('新建');ui.find('Daily267'+str(width));ui.tap('去打卡')
            ui.tap('提交打卡');ui.find('今日已完成');ui.record('check-in-'+str(width),width)
            ui.back();ui.tap('查看收支明细');ui.find('行动点收支明细',False);ui.record('ledger-'+str(width),width);ui.back()
            ui.tap('我的');ui.find('编辑资料');ui.tap('编辑资料');ui.find('返回资料',False);ui.back();ui.find('我的',False)
            ui.record('profile-'+str(width),width);print('PASS create/check-in/ledger/profile/back '+str(width),flush=True)
            ui.tap('小队');ui.find('创建小队');ui.record('squad-empty-'+str(width),width)
            # A real team makes the summary and raid entry available without sending invitations externally.
            squad=inv.team(token);ui.tap('刷新');ui.find('Private readers');ui.tap('管理成员与邀请')
            ui.find('小队成员');ui.record('squad-detail-'+str(width),width);ui.back()
            ui.tap('副本');ui.find('我的副本');ui.find('创建备战');ui.tap('创建备战');ui.find('副本备战');ui.back();ui.find('我的副本');ui.find('创建备战');ui.record('raid-hall-'+str(width),width)
            _,mate=inv.account()
            inv.request('squad-invitations/join',mate,201,dict(code=inv.create(squad,token)['code'],requestId=str(uuid4())))
            base='squads/'+squad
            roster=inv.request(base+'/members',token)['items']
            option,=inv.request(base+'/raid-options',token)
            config=dict(preparationId=None,expectedVersion=None,templateId=option['templateId'],
                        templateVersion=option['templateVersion'],participantMembershipIds=[m['membershipId'] for m in roster],
                        objective='defeat-boss',durationMinutes=1440,difficulty='normal')
            inv.request(base+'/raid-preparation',token,payload=config,method='PUT')
            for tab in ('副本','今日'):
                ui.tap(tab);ui.tap('刷新副本入口');ui.find('正在备战')
                texts=ui.record('preparing-'+('hall' if tab=='副本' else 'today')+'-'+str(width),width)
                assert '继续准备' not in texts and '核对当前配置与双方确认状态' not in texts
                assert '当前队伍' in texts and 'Private readers' in texts
                ui.tap('正在备战');ui.find('副本备战');ui.back();ui.find('我的副本')
            print('PASS inbox/create back and preparation from both tabs '+str(width),flush=True)
            habits=inv.request('habits',token);assert len(habits)==1,'UI created duplicate habits'
            assert db.sql(f'''SELECT count(*) FROM "DailyCheckIns" WHERE "HabitId"='{habits[0]['id']}';''')=='1'
            assert db.sql(f'''SELECT "Balance" FROM "ActionPointAccounts" WHERE "AccountId"='{aid}';''')=='1'
            report['cases'].append(dict(width=width,fontScale=scale,loginError=True,createdHabits=1,checkIn=True,ledger=True,profileBack=True,squad=True,raidHall=True))
            print('PASS squad/raid/navigation '+str(width),flush=True)
        report['status']='passed'
    except Exception as e:
        report['error']=str(e);raise
    finally:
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
