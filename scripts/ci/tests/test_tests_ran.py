#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for check-tests-ran.py, run the way CI runs it: as a command."""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "check-tests-ran.py"
RAN = '<testcase name="ran" classname="A"/>'
SKIPPED = '<testcase name="skipped" classname="A"><skipped/></testcase>'


class TestsRanTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)

    def write(self, name, content):
        file = self.root / "connected" / name
        file.parent.mkdir(exist_ok=True)
        file.write_text(content, encoding="utf-8")

    def check(self):
        return subprocess.run(
            [sys.executable, str(SCRIPT), str(self.root)], capture_output=True, text=True, check=False
        ).returncode

    def test_passes_when_a_test_ran_next_to_a_skipped_one(self):
        self.write("TEST-a.xml", f"<testsuite>{SKIPPED}{RAN}</testsuite>")
        self.assertEqual(0, self.check())

    def test_fails_when_there_is_no_result(self):
        self.assertEqual(1, self.check())

    def test_fails_when_the_result_holds_no_test(self):
        self.write("TEST-a.xml", "<testsuite/>")
        self.assertEqual(1, self.check())

    def test_fails_when_every_test_was_skipped(self):
        self.write("TEST-a.xml", f"<testsuite>{SKIPPED}</testsuite>")
        self.assertEqual(1, self.check())

    def test_fails_when_a_result_cannot_be_read(self):
        self.write("TEST-a.xml", f"<testsuite>{RAN}</testsuite>")
        self.write("TEST-b.xml", "<testsuite>")
        self.assertEqual(1, self.check())


if __name__ == "__main__":
    unittest.main()
