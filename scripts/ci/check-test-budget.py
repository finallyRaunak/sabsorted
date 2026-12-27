#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Fails when a test class takes longer than the limit, judged from JUnit XML results.

Also fails when a directory holds no result or a result cannot be read, so that a wrong path
or a broken run is never mistaken for a fast one.
"""

import argparse
import math
import sys
import xml.etree.ElementTree as ElementTree
from pathlib import Path


def class_times(file):
    """Returns (class name, seconds) for each test suite in one result file."""
    suites = list(ElementTree.parse(file).getroot().iter("testsuite"))
    if not suites:
        raise ValueError("no testsuite element")
    times = [(suite.attrib["name"], float(suite.attrib["time"])) for suite in suites]
    if not all(math.isfinite(seconds) for _, seconds in times):
        raise ValueError("time is not a number")
    return times


def positive_seconds(text):
    seconds = float(text)
    if not (math.isfinite(seconds) and seconds > 0):
        raise argparse.ArgumentTypeError(f"not a positive number of seconds: {text}")
    return seconds


def main():
    parser = argparse.ArgumentParser(description="Check that no test class is too slow.")
    parser.add_argument("results_dirs", nargs="+", type=Path, metavar="results-dir")
    parser.add_argument("--limit", type=positive_seconds, default=10.0, help="seconds allowed per class (default: 10)")
    arguments = parser.parse_args()

    problems = []
    checked = 0
    for directory in arguments.results_dirs:
        files = sorted(directory.rglob("*.xml"))
        if not files:
            problems.append(f"No test results in {directory}")
        for file in files:
            try:
                times = class_times(file)
            except (OSError, ElementTree.ParseError, KeyError, ValueError) as error:
                problems.append(f"Cannot read {file}: {error}")
                continue
            checked += len(times)
            problems += [
                f"Over {arguments.limit:g} s: {name} took {seconds:.3f} s"
                for name, seconds in times
                if seconds > arguments.limit
            ]

    for problem in problems:
        print(problem)
    if problems:
        return 1
    print(f"Test budget met: {checked} classes, none over {arguments.limit:g} s.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
