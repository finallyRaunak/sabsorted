#!/usr/bin/env python3
"""A proof as cases that are done once: each result is on disk at once, a run stops after its time and the
next goes on."""

import json
import os
import time


class TimeUp(Exception):
    """This run has had its time."""


class Run:
    def __init__(self, path, seconds, clock=time.monotonic, out=print, stamp="", part=None):
        """`stamp` names the build and the scripts: results found under another are not taken.
        `part`: (i, n), to do only the i-th of every n cases; those begun `always` are in every part."""
        self.path, self.clock, self.out, self.stamp = path, clock, out, stamp
        self.part, self.seen = part, 0
        self.end = clock() + seconds
        self.done = 0
        kept = json.loads(path.read_text()) if path.exists() else {}
        same = kept.get("stamp") == stamp
        self.cases = kept["cases"] if same else {}
        self.raised = kept.get("raised", {}) if same else {}

    def case(self, key, work, always=False):
        """The result of `key`: from disk, or of `work()`, which returns a dict with `pass`: True, False, or
        None where nothing was shown. What raises is not saved, and is done again by the next run."""
        if self.part and not always:
            index, of = self.part
            self.seen += 1
            if (self.seen - 1) % of != index - 1:
                return self.cases.get(key)
        if key in self.cases:
            return self.cases[key]
        if self.done and self.clock() >= self.end:
            raise TimeUp()
        try:
            result = work()
        except Exception:
            self.raised[key] = self.raised.get(key, 0) + 1
            self.save()
            raise
        if key in self.raised:
            result["raised_before"] = self.raised[key]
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
        temporary.write_text(json.dumps({"stamp": self.stamp, "cases": self.cases, "raised": self.raised}, indent=1))
        os.replace(temporary, self.path)

    def summary(self, complete, part=False):
        """(the one line, the exit code): 0 all shown to hold, 1 not, 3 there is more to do, 4 the part that
        was asked for is done, which is not the whole proof."""
        states = [case["pass"] for case in self.cases.values()]
        raised = sum(self.raised.values())
        line = "%d passed, %d failed, %d not shown, %d raised; %s" % (
            states.count(True), states.count(False), states.count(None), raised,
            "more to do" if not complete else "the part asked is done" if part else "complete")
        if not complete:
            return line, 3
        if part:
            return line, 4
        return line, 0 if states and not raised and all(state is True for state in states) else 1
