"""Regression tests for deterministic native text replacement; no emulator required."""
import importlib.util
from pathlib import Path
import unittest
from unittest.mock import patch
from xml.etree import ElementTree as ET

spec=importlib.util.spec_from_file_location('native_input',Path(__file__).with_name('test-android-ui.py'))
native=importlib.util.module_from_spec(spec);spec.loader.exec_module(native)

class EmulatorConnectionTest(unittest.TestCase):
    def test_connection_removed_on_failure(self):
        with patch.object(native, 'adb') as adb, patch.object(native.subprocess, 'run') as remove:
            with self.assertRaises(RuntimeError), native.ExitStack() as stack:
                self.assertEqual(native.connect_api('49123', stack), 'http://127.0.0.1:49123/')
                raise RuntimeError('test interrupted')
            adb.assert_called_once_with('reverse', '--no-rebind', 'tcp:49123', 'tcp:49123')
            self.assertEqual(remove.call_args.args[0][-3:], ['reverse', '--remove', 'tcp:49123'])

    def test_existing_mapping_untouched(self):
        with patch.object(native, 'adb', side_effect=RuntimeError), patch.object(native.subprocess, 'run') as remove:
            with self.assertRaises(RuntimeError), native.ExitStack() as stack:
                native.connect_api('49123', stack)
            remove.assert_not_called()

class InputReplacementTest(unittest.TestCase):
    def exercise(self,previous,replacement,password=False,ignore_delete=False,truncate=False,
                 missed_taps=0,clipped=False,delayed=False,ignore_end=False,lose_focus=False):
        class FakeUI(native.UI):
            value=previous
            cursor=len(previous)//2
            typed=False
            focused=False
            taps=0
            scrolled=False
            lost=False
            lag=False
            def tree(self):
                root=ET.Element('hierarchy')
                pane=ET.SubElement(root,'node',{'scrollable':'true','bounds':'[0,38][320,804]'})
                bounds='[38,790][282,860]' if clipped and not self.scrolled else '[38,341][282,414]'
                displayed='' if self.lag else self.value
                self.lag=False
                field=ET.SubElement(pane,'node',{'class':'android.widget.EditText','package':native.APP,
                    'focused':str(self.focused).lower(),'bounds':bounds,
                    'text':'•'*len(displayed) if password else displayed,'password':str(password).lower()})
                ET.SubElement(field,'node',{'text':'Field'})
                return root
            def find(self,*args,**kwargs):return self.field('Field')
            def command(self,*args):
                if args[:3]==('shell','input','swipe'):
                    self.scrolled=True
                elif args[:3]==('shell','input','tap'):
                    assert (not clipped or self.scrolled) and args[3:]==('160','377')
                    self.taps+=1
                    self.focused=self.taps>missed_taps
                elif args[:3]==('shell','input','keyevent'):
                    assert self.focused
                    for key in args[3:]:
                        if key=='KEYCODE_MOVE_END' and not ignore_end:self.cursor=len(self.value)
                        if key=='KEYCODE_MOVE_END' and lose_focus and not self.lost:
                            self.focused=False;self.lost=True
                        if key=='KEYCODE_DEL' and self.cursor and not ignore_delete:
                            self.value=self.value[:self.cursor-1]+self.value[self.cursor:];self.cursor-=1
                        if key=='KEYCODE_FORWARD_DEL' and not ignore_delete:
                            self.value=self.value[:self.cursor]+self.value[self.cursor+1:]
                elif args[:3]==('shell','input','text'):
                    assert self.focused and not self.typed and not self.value
                    self.lag=delayed
                    self.typed=True;text=args[3][:-1] if truncate else args[3]
                    self.value=self.value[:self.cursor]+text+self.value[self.cursor:];self.cursor+=len(text)
                return ''
        ui=FakeUI()
        with patch.object(native,'adb',ui.command),patch.object(native.time,'sleep'):
            try:ui.input('Field',replacement)
            except AssertionError:
                if ignore_delete:self.assertFalse(ui.typed)
                raise
        return ui.value
    def test_masked_wrong_password_is_replaced_instead_of_appended(self):
        self.assertEqual('ValidPass123',self.exercise('WrongPass123','ValidPass123',password=True))
    def test_plain_field_is_cleared_even_when_cursor_started_in_middle(self):
        self.assertEqual('new@example.test',self.exercise('old@example.test','new@example.test'))
    def test_empty_field_can_be_filled(self):
        self.assertEqual('draft',self.exercise('','draft'))
    def test_failed_clear_stops_before_typing(self):
        with self.assertRaisesRegex(AssertionError,'not cleared'):
            self.exercise('previous','replacement',ignore_delete=True)
    def test_truncated_password_is_rejected_before_submission(self):
        with self.assertRaisesRegex(AssertionError,'verification failed'):
            self.exercise('','ValidPass123',password=True,truncate=True)
    def test_clipped_field_scrolls_and_missed_tap_retries(self):
        self.assertEqual('new',self.exercise('old','new',clipped=True,missed_taps=1))
    def test_focus_loss_prevents_deleting_the_wrong_field(self):
        self.assertEqual('new',self.exercise('old','new',lose_focus=True))
    def test_unfocusable_field_never_receives_input(self):
        with self.assertRaisesRegex(AssertionError,'gain focus'):
            self.exercise('old','new',missed_taps=10)
    def test_ignored_move_end_does_not_leave_password_suffix(self):
        self.assertEqual('new',self.exercise('oldSecret','new',password=True,ignore_end=True))
    def test_delayed_accessibility_update_does_not_type_twice(self):
        self.assertEqual('new',self.exercise('old','new',delayed=True))
    def test_label_must_be_exact_and_unique(self):
        root=ET.Element('hierarchy')
        def add(label):
            field=ET.SubElement(root,'node',{'class':'android.widget.EditText','package':native.APP})
            ET.SubElement(field,'node',{'text':label})
            return field
        add('确认密码')
        password=add('密码')
        self.assertIs(password,native.UI().field('密码',root))
        add('密码')
        with self.assertRaisesRegex(AssertionError,'found 2'):
            native.UI().field('密码',root)
    def test_refocuses_when_route_change_drops_first_focus(self):
        self.assertEqual('new@example.test',self.exercise('old@example.test','new@example.test',missed_taps=1))
    def test_null_root_wakes_device_before_retry(self):
        responses=iter(['ERROR: null root node returned by UiTestAutomationBridge.',
            '<?xml version="1.0"?><hierarchy></hierarchy>'])
        commands=[]
        def command(*args):
            commands.append(args)
            return next(responses) if args[:2]==('exec-out','uiautomator') else ''
        with patch.object(native,'adb',command),patch.object(native.time,'sleep'):
            self.assertEqual('hierarchy',native.UI().tree().tag)
        self.assertIn(('shell','input','keyevent','KEYCODE_WAKEUP'),commands)
        self.assertIn(('shell','wm','dismiss-keyguard'),commands)

class RaidChallengePresentationTest(unittest.TestCase):
    def test_checks_both_server_challenges_instead_of_legacy_experience_pool(self):
        class FakeUI:
            def __init__(self):self.found=[]
            def find(self,label):
                if label not in ('普通 · 每日夜袭 3 点 · 经验 100%',
                                 '困难 · 每日夜袭 8 点 · 经验 200%'):
                    raise AssertionError('Missing UI control: '+label)
                self.found.append(label)
        option={'challenges':[
            {'difficulty':'normal','nightDamage':3,'experiencePercent':100},
            {'difficulty':'hard','nightDamage':8,'experiencePercent':200}]}
        ui=FakeUI()
        challenges=native.verify_raid_challenges(ui,option)
        self.assertEqual(2,len(ui.found))
        self.assertEqual(option['challenges'][1],challenges['hard'])

    def test_changed_server_values_cannot_pass_with_stale_ui(self):
        class StaleUI:
            def find(self,label):
                if label!='普通 · 每日夜袭 3 点 · 经验 100%':
                    raise AssertionError('Missing UI control: '+label)
        option={'challenges':[
            {'difficulty':'normal','nightDamage':3,'experiencePercent':100},
            {'difficulty':'hard','nightDamage':9,'experiencePercent':250}]}
        with self.assertRaisesRegex(AssertionError,'9 点 · 经验 250%'):
            native.verify_raid_challenges(StaleUI(),option)

if __name__=='__main__':unittest.main(verbosity=2)
