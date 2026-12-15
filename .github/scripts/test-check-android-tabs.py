"""Smoke-runner regression fixtures; no Android SDK is needed."""
import importlib.util
from pathlib import Path
import subprocess
import unittest
from unittest.mock import patch
from xml.etree import ElementTree as ET

spec = importlib.util.spec_from_file_location("check_tabs", Path(__file__).with_name("check-android-tabs.py"))
tabs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tabs)
PAGE = """<hierarchy>
    <node content-desc="Agenda" bounds="[0,100][40,140]" />
    <node content-desc="Courses" bounds="[40,100][80,140]" />
    <node content-desc="Overview" bounds="[80,100][120,140]" />
    <node content-desc="Settings" bounds="[120,100][160,140]" />
    <node content-desc="Select schedule" bounds="[0,0][160,50]" />
</hierarchy>"""


class DumpRecoveryTest(unittest.TestCase):
    def test_missing_first_dump_retries_at_new_path(self):
        seen = []

        def simulated_shell(*args):
            if args[0] == "cat":
                seen.append(args[1])
                if len(seen) == 1:
                    raise subprocess.CalledProcessError(1, args)
                return PAGE
            return "ERROR: null root node returned" if not seen else "UI hierarchy dumped"

        with patch.object(tabs, "shell", side_effect=simulated_shell), patch.object(tabs.time, "sleep"):
            self.assertEqual(tabs.tabs(1)[1], (40, 100, 80, 140))
        self.assertEqual(len(seen), 2)
        self.assertNotEqual(seen[0], seen[1])

    def test_wrong_page_marker_still_fails(self):
        with patch.object(tabs, "dump_hierarchy", return_value=ET.fromstring(PAGE)), patch.object(tabs.time, "sleep"):
            with self.assertRaisesRegex(RuntimeError, "expected screen 0"):
                tabs.tabs(0)


if __name__ == "__main__":
    unittest.main()
