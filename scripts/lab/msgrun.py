#!/usr/bin/env python3
"""A proof as cases that are done once: each result is on disk at once, a run stops after its time and the
next goes on."""

import json
import os
import time


class TimeUp(Exception):
    """This run has had its time."""


class Run:
    def __init__(self, path, seconds, clock=time.monotonic, out=print):
        self.path, self.clock, self.out = path, clock, out
        self.end = clock() + seconds
        self.done = 0
        self.cases = json.loads(path.read_text())["cases"] if path.exists() else {}

    def case(self, key, work):
        """The result of `key`: from disk, or of `work()`, which returns a dict with `pass`: True, False, or
        None where nothing was shown. What raises is not saved, and is done again by the next run."""
        if key in self.cases:
            return self.cases[key]
        if self.done and self.clock() >= self.end:
            raise TimeUp()
        result = work()
        self.cases[key] = result
        self.done += 1
        self.save()
        state = {True: "PASS", False: "FAIL", None: "NOT SHOWN"}[result["pass"]]
        self.out("%s  %s  %s" % (state, key, json.dumps({k: v for k, v in result.items() if k != "pass"},
                                                       separators=(",", ":"))))
        return result

    def save(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        temporary = self.path.with_name(self.path.name + ".tmp")
        temporary.write_text(json.dumps({"cases": self.cases}, indent=1))
        os.replace(temporary, self.path)

    def summary(self, complete):
        """(the one line, the exit code): 0 all shown to hold, 1 not, 3 there is more to do."""
        states = [case["pass"] for case in self.cases.values()]
        line = "%d passed, %d failed, %d not shown; %s" % (
            states.count(True), states.count(False), states.count(None), "complete" if complete else "more to do")
        if not complete:
            return line, 3
        return line, 0 if states and all(state is True for state in states) else 1
