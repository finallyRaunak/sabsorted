#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for check-test-budget.py, run the way CI runs it: as a command."""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[1] / "check-test-budget.py"


def suite(name, time):
    return f'<testsuite name="{name}" tests="1" time="{time}"><testcase name="t" time="{time}"/></testsuite>'


class TestBudgetTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)

    def write(self, path, content):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(content, encoding="utf-8")
        return file.parent

    def check(self, *arguments):
        return subprocess.run(
            [sys.executable, str(SCRIPT), *map(str, arguments)],
            capture_output=True,
            text=True,
            check=False,
        )

    def test_passes_when_every_class_is_within_the_limit(self):
        results = self.write("r/TEST-a.xml", suite("a.FastTest", "0.4"))

        run = self.check(results)

        self.assertEqual(0, run.returncode, run.stdout + run.stderr)

    def test_a_class_taking_exactly_the_limit_passes(self):
        results = self.write("r/TEST-a.xml", suite("a.EdgeTest", "10.0"))

        self.assertEqual(0, self.check(results).returncode)

    def test_names_only_the_classes_over_the_limit(self):
        results = self.write("r/TEST-a.xml", suite("a.FastTest", "1.0"))
        self.write("r/TEST-b.xml", suite("a.SlowTest", "10.001"))

        run = self.check(results)

        self.assertEqual(1, run.returncode)
        self.assertIn("a.SlowTest", run.stdout)
        self.assertNotIn("a.FastTest", run.stdout)

    def test_the_limit_can_be_changed(self):
        results = self.write("r/TEST-a.xml", suite("a.FastTest", "0.4"))

        self.assertEqual(1, self.check(results, "--limit", "0.3").returncode)

    def test_rejects_a_limit_that_is_not_a_positive_number(self):
        results = self.write("r/TEST-a.xml", suite("a.FastTest", "0.4"))

        for limit in ("nan", "inf", "-inf", "0", "-1"):
            with self.subTest(limit):
                run = self.check(results, f"--limit={limit}")

                self.assertEqual(2, run.returncode, run.stdout)
                self.assertIn("--limit", run.stderr)

    def test_reads_every_directory_and_their_subdirectories(self):
        first = self.write("first/TEST-a.xml", suite("a.FastTest", "1"))
        self.write("second/device/TEST-b.xml", f"<testsuites>{suite('a.SlowTest', '11')}</testsuites>")

        run = self.check(first, self.root / "second")

        self.assertEqual(1, run.returncode)
        self.assertIn("a.SlowTest", run.stdout)

    def test_fails_when_a_directory_holds_no_result(self):
        good = self.write("good/TEST-a.xml", suite("a.FastTest", "1"))
        (self.root / "empty").mkdir()

        for missing in ("empty", "not-there"):
            with self.subTest(missing):
                run = self.check(good, self.root / missing)

                self.assertEqual(1, run.returncode)
                self.assertIn(missing, run.stdout)

    def test_fails_when_a_result_cannot_be_read(self):
        unreadable = {
            "cut off": '<testsuite name="a.Test" time="1">',
            "not a result": "<report/>",
            "no time": '<testsuite name="a.Test"/>',
            "time is not a number": '<testsuite name="a.Test" time="nan"/>',
        }
        for case, content in unreadable.items():
            with self.subTest(case):
                results = self.write(f"{case}/TEST-bad.xml", content)

                run = self.check(results)

                self.assertEqual(1, run.returncode)
                self.assertIn("TEST-bad.xml", run.stdout)
                self.assertEqual("", run.stderr)


if __name__ == "__main__":
    unittest.main()
