"""Regression tests for deterministic native text replacement; no emulator required."""
import importlib.util
from pathlib import Path
import unittest
from unittest.mock import patch
from xml.etree import ElementTree as ET

spec=importlib.util.spec_from_file_location('native_input',Path(__file__).with_name('test-android-ui.py'))
native=importlib.util.module_from_spec(spec);spec.loader.exec_module(native)

class InputReplacementTest(unittest.TestCase):
    def exercise(self,previous,replacement,password=False,ignore_delete=False,truncate=False,
                 ignore_end=False,lost_focus_once=False,never_focus=False):
        class FakeUI(native.UI):
            value=previous
            cursor=len(previous)//2
            typed=False
            focused=False
            taps=0
            def tree(self):
                root=ET.Element('hierarchy')
                field=ET.SubElement(root,'node',{'class':'android.widget.EditText',
                    'text':'•'*len(self.value) if password else self.value,'password':str(password).lower(),
                    'focused':str(self.focused).lower()})
                ET.SubElement(field,'node',{'text':'Field'})
                return root
            def find(self,*args,**kwargs):return self.field('Field')
            def tap_node(self,node):
                self.taps+=1
                self.focused=not never_focus and (not lost_focus_once or self.taps>1)
            def command(self,*args):
                if not self.focused:return ''
                if args[:3]==('shell','input','keyevent'):
                    for key in args[3:]:
                        if key=='KEYCODE_MOVE_END' and not ignore_end:self.cursor=len(self.value)
                        if key=='KEYCODE_DEL' and self.cursor and not ignore_delete:
                            self.value=self.value[:self.cursor-1]+self.value[self.cursor:];self.cursor-=1
                        if key=='KEYCODE_FORWARD_DEL' and not ignore_delete:
                            self.value=self.value[:self.cursor]+self.value[self.cursor+1:]
                elif args[:3]==('shell','input','text'):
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
    def test_refocuses_when_route_change_drops_first_focus(self):
        self.assertEqual('new@example.test',self.exercise('old@example.test','new@example.test',lost_focus_once=True))
    def test_ignored_move_end_still_clears_prefix_and_suffix(self):
        self.assertEqual('new@example.test',self.exercise('old@example.test','new@example.test',ignore_end=True))
    def test_unfocused_field_stops_before_typing(self):
        with self.assertRaisesRegex(AssertionError,'receive focus'):
            self.exercise('previous','replacement',never_focus=True)
    def test_failed_clear_stops_before_typing(self):
        with self.assertRaisesRegex(AssertionError,'not cleared'):
            self.exercise('previous','replacement',ignore_delete=True)
    def test_truncated_password_is_rejected_before_submission(self):
        with self.assertRaisesRegex(AssertionError,'verification failed'):
            self.exercise('','ValidPass123',password=True,truncate=True)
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

if __name__=='__main__':unittest.main(verbosity=2)
