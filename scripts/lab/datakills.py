#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""The proofs that kill the app's process during an import, a rebuild and a catch-up."""

import labkit
from databench import FOLDER, decided, fits, same_as_before, snapshot

KILL_SIZE = 10_000
ACT_SIZE = 2_000
KILLS = 25
MOST_ROUNDS = 8


class Kills:
    """Counts a kill only once it is shown that the process was there and its work unfinished."""

    def __init__(self):
        self.counted = 0
        self.pending = 0

    def killed(self):
        self.pending += 1

    def seen(self, unfinished):
        """The state found by a later run. Unfinished then means unfinished at every kill before it."""
        if unfinished:
            self.counted += self.pending
        self.pending = 0


def never_rises(states, name):
    values = [s[name] for s in states if s.get(name, -1) >= 0]
    return all(later <= earlier for earlier, later in zip(values, values[1:]))


def never_falls(states, name):
    values = [s[name] for s in states if name in s]
    return all(later >= earlier for earlier, later in zip(values, values[1:]))


def kill_after(bench, command, delay):
    """Starts the command and kills the process after `delay` seconds, in one shell. True when it was there."""
    bench.run_as("rm -f %s/before.json %s/now.json" % (FOLDER, FOLDER))
    script = (
        "am start -n {p}/.lab.LabActivity >/dev/null 2>&1; "
        "am broadcast -f 32 -n {p}/.lab.LabCommandReceiver --es cmd {c} >/dev/null; "
        "sleep {d:.3f}; x=$(pidof {p}); [ -n \"$x\" ] && {k} && echo killed || true"
    ).format(p=labkit.PACKAGE, c=command, d=delay, k=bench.kill_words())
    return "killed" in bench.shell(script)


def kill_rounds(bench, command, unfinished, prepare, finish):
    """Kills `command` again and again. When it gets to the end with fewer than 25 kills counted, `finish`
    judges that round and `prepare` sets up the next."""
    kills, states, total, longest = Kills(), [], 0, 3.0
    for round_number in range(1, MOST_ROUNDS + 1):
        prepare()
        states.clear()
        while True:
            delay = bench.random.uniform(0.3, longest)
            there = kill_after(bench, command, delay)
            before, now = bench.read("before.json"), bench.read("now.json")
            if before is not None:
                kills.seen(unfinished(before))
                states.append(before)
                if not unfinished(before):
                    break
            if there:
                kills.killed()
                total += 1
            if now is not None:
                states.append(now)
            if total > 40 * KILLS:
                raise labkit.LabError("The work does not get to its end")
        finish(states)
        bench.verdict.numbers("round, kills counted, kills made", [round_number, kills.counted, total])
        if kills.counted >= KILLS:
            break
        longest = max(0.6, longest / 2)
    bench.verdict.mark("at least %d kills that count" % KILLS, kills.counted >= KILLS, "%d of %d" % (kills.counted, total))


def killed_during_import(bench):
    bench.fill(KILL_SIZE)

    def finish(states):
        v = bench.verdict
        bench.start_app_data()
        v.mark("no row doubled after any kill", all(s.get("doubled") == 0 for s in states))
        v.mark("rows are never lost between starts", never_falls(states, "rows"))
        v.mark("each start goes on from the saved position", never_rises(states, "positionMs"))
        bench.judge(bench.check(), "after the last start")

    kill_rounds(bench, "data-start", lambda s: s.get("importFinished") == 0, bench.fresh, finish)


def killed_during_rebuild(bench):
    decided(bench, KILL_SIZE)
    before = snapshot(bench, "before")

    def prepare():
        marked = bench.run("data-stale-all")
        bench.verdict.numbers("marked old", marked)

    def finish(states):
        bench.run("data-pass")
        after = snapshot(bench, "after")
        bench.verdict.mark("no row is left on the old version", after[0].get("oldVersion") == 0)
        same_as_before(bench, before, after, "after the rebuild")

    kill_rounds(bench, "data-rebuild", lambda s: s.get("stale", 0) > 0, prepare, finish)


def act_outcome(before, after, kind, eligible):
    """What a killed act left: "whole", "nothing" or "part"."""
    key, full = ("bigMarked", eligible) if kind == "spam-chat" else ("bigBlocked", 1)
    was, now = before[key], after[key]
    if now == was:
        return "nothing"
    return "whole" if now == (full if was == 0 else 0) else "part"


def killed_during_catch_up(bench):
    v = bench.verdict
    bench.fill(ACT_SIZE, big=1)
    bench.fresh()
    bench.start_app_data()
    for kind in ("spam-chat", "block"):
        # One act each way, unkilled, to know how long it takes and how many messages it takes in.
        first = bench.run("data-act", kind=kind, count=1200)
        second = bench.run("data-act", kind=kind, count=1200)
        eligible, longest = first["eligible"], max(first["ms"], second["ms"]) / 1000 * 1.2 + 0.1
        v.numbers(kind + " unkilled", [first, second])
        kills, total, outcomes = 0, 0, {"whole": 0, "nothing": 0, "part": 0}
        while kills < KILLS:
            total += 1
            if total > 6 * KILLS:
                break
            start = bench.status()
            there = kill_after(bench, "data-act --es kind %s --ei count 1200" % kind, bench.random.uniform(0, longest))
            cut = bench.status()
            saved = cut["lastChange"] > start["lastChange"]
            # Unfinished: not saved yet, or saved and not yet applied to the rows.
            kills += there and (not saved or cut["applied"] < cut["lastChange"])
            bench.start_app_data()
            outcome = act_outcome(start, bench.status(), kind, eligible)
            if saved and outcome == "nothing":
                outcome = "part"
            outcomes[outcome] += 1
            if total % 10 == 0:
                v.mark("%s after kill %d: the check fits" % (kind, total), fits(bench.check()))
        v.numbers(kind + " kills counted, made, outcomes", [kills, total, outcomes])
        v.mark("%s: at least %d kills that count" % (kind, KILLS), kills >= KILLS, kills)
        v.mark(kind + ": the act is wholly there or not at all", outcomes["part"] == 0, outcomes["part"])
        bench.judge(bench.check(), kind + " after the last start")


PROOFS = {"P2": killed_during_import, "P3": killed_during_rebuild, "P4": killed_during_catch_up}
