"""#358 regression: non-root clock reads survive Linux temp permissions and restrictive umasks."""
from datetime import datetime, timedelta, timezone
import importlib.util
import os
from pathlib import Path
import stat
from tempfile import TemporaryDirectory
import unittest

spec = importlib.util.spec_from_file_location("review_privacy", Path(__file__).with_name("test-review-privacy.py"))
privacy = importlib.util.module_from_spec(spec)
spec.loader.exec_module(privacy)


class ReviewClockTests(unittest.TestCase):
    def test_clock_uses_a_separate_traversable_mount_without_opening_private_parent(self):
        with TemporaryDirectory() as root:
            parent = Path(root)
            before = stat.S_IMODE(parent.stat().st_mode)
            directory = privacy.prepare_clock(root)
            self.assertEqual(directory.parent, parent)
            self.assertEqual(directory.name, "clock")
            self.assertEqual(stat.S_IMODE(parent.stat().st_mode), before)
            if os.name == "posix":
                self.assertEqual(before, 0o700)
                self.assertEqual(stat.S_IMODE(directory.stat().st_mode), 0o755)

    def test_atomic_replacements_remain_readable_with_restrictive_umask(self):
        with TemporaryDirectory() as root:
            directory = privacy.prepare_clock(root)
            old_umask = os.umask(0o077)
            try:
                start = datetime(2026, 12, 27, 15, 59, tzinfo=timezone.utc)
                for stamp in (start, start + timedelta(minutes=1)):
                    privacy.clock(stamp)
                    self.assertEqual(privacy.CLOCK.read_text(encoding="utf-8"), stamp.isoformat())
                    self.assertFalse((directory / "clock.next").exists())
                    if os.name == "posix":
                        self.assertEqual(stat.S_IMODE(privacy.CLOCK.stat().st_mode), 0o644)
            finally:
                os.umask(old_umask)


if __name__ == "__main__":
    unittest.main()
