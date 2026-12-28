#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Fails unless at least one test ran, judged from JUnit XML results. A skipped test did not run.

Usage: check-tests-ran.py <results directory>
"""

import sys
import xml.etree.ElementTree as ElementTree
from pathlib import Path


def main(directory):
    ran = 0
    for file in sorted(Path(directory).rglob("TEST-*.xml")):
        try:
            cases = ElementTree.parse(file).getroot().iter("testcase")
            ran += sum(case.find("skipped") is None for case in cases)
        except (OSError, ElementTree.ParseError) as error:
            print(f"::error::Cannot read {file}: {error}")
            return 1
    if ran == 0:
        print("::error::No test ran.")
        return 1
    print(f"{ran} tests ran.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]))
