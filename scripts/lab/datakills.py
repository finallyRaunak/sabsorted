#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""The proofs that kill the app's process during an import, a rebuild and a catch-up.

A kill counts only when state read afterwards shows that it met the work the proof is about. The delays
move towards that by what each kill met.
"""

import labkit
from databench import FOLDER, decided, snapshot
from datamarks import equal_to_store, fits, judge_decisions
from datamarks_runs import (
    judge_catch_up,
    judge_finished,
    judge_hits,
    judge_no_old_rows,
    judge_resume,
    resume_faults,
)

KILL_SIZE = 10_000
ACT_SIZE = 2_000
KILLS = 25
MOST_ROUNDS = 20
# Kills of one proof, and tries of one act, after which it gives up: the mark is then not shown.
MOST_KILLS = 400
MOST_ACTS = 300


def kill_after(bench, command, delay):
    """Starts the command and kills the process after `delay` seconds, in one shell. True when it was there."""
    bench.run_as("rm -f %s/before.json %s/now.json" % (FOLDER, FOLDER))
    script = (
        "am start -n {p}/.lab.LabActivity >/dev/null 2>&1; "
        "am broadcast -f 32 -n {p}/.lab.LabCommandReceiver --es cmd {c} >/dev/null; "
        "sleep {d:.3f}; x=$(pidof {p}); [ -n \"$x\" ] && {k} && echo killed || true"
    ).format(p=labkit.PACKAGE, c=command, d=delay, k=bench.kill_words())
    return "killed" in bench.shell(script)


def met(kind, before, now, after):
    """What a kill of the "import" or the "rebuild" met: "work", "finished" when the work had ended, or
    "early" when the killed run had not begun it."""
    if (after.get("importFinished") == 1) if kind == "import" else (after.get("stale") == 0):
        return "finished"
    if before is None or now is None:
        return "early"
    moved = now["rows"] > before["rows"] if kind == "import" else now["stale"] < before["stale"]
    return "work" if moved else "early"


def next_delay(delay, outcome):
    return delay * {"early": 1.15, "finished": 0.75}.get(outcome, 1.0)


def kill_rounds(bench, kind, command, prepare, finish):
    """Kills `command` again and again. `prepare` sets up a round and `finish` does the work to its end
    and judges it; it gets the states read in the round."""
    hits, made, delay = 0, 0, 1.0
    for round_number in range(1, MOST_ROUNDS + 1):
        prepare()
        states = []
        while hits < KILLS and made < MOST_KILLS:
            there = kill_after(bench, command, delay * bench.random.uniform(0.6, 1.4))
            before, now = bench.read("before.json"), bench.read("now.json")
            after = bench.status()
            # The new process may go on by itself: ended, so that the next run is the one that works.
            bench.end_app()
            states += [state for state in (before, now, after) if state is not None]
            outcome = met(kind, before, now, after)
            if there:
                made += 1
                hits += outcome == "work"
            delay = next_delay(delay, outcome)
            if outcome == "finished":
                break
        finish(states)
        bench.verdict.numbers("round, kills that met the work, kills made", [round_number, hits, made])
        if hits >= KILLS or made >= MOST_KILLS:
            break
    judge_hits(bench.verdict, kind, hits, made, KILLS)


def killed_during_import(bench):
    v = bench.verdict
    bench.fill(KILL_SIZE)
    totals, seen = {}, {"pairs": 0, "rounds": 0, "unfinished": 0}

    def finish(states):
        bench.start_app_data()
        last = bench.status()
        faults, pairs = resume_faults(states + [last])
        for name, count in faults.items():
            totals[name] = totals.get(name, 0) + count
        seen["pairs"] += pairs
        seen["rounds"] += 1
        seen["unfinished"] += last.get("importFinished") != 1
        bench.judge(bench.check(), "after the last start")

    kill_rounds(bench, "import", "data-start", bench.fresh, finish)
    judge_resume(v, totals, seen["pairs"])
    judge_finished(v, "import", seen["unfinished"], seen["rounds"])


def killed_during_rebuild(bench):
    v = bench.verdict
    chosen = decided(bench, KILL_SIZE)
    before = snapshot(bench, "before")
    seen = {"rounds": 0, "unfinished": 0}

    def prepare():
        v.numbers("marked old", bench.run("data-stale-all"))

    def finish(_states):
        bench.start_app_data()
        after = snapshot(bench, "after")
        seen["rounds"] += 1
        seen["unfinished"] += bench.status().get("stale") != 0
        judge_no_old_rows(v, "after the rebuild", after[0])
        bench.judge(after[0], "after the rebuild")
        judge_decisions(v, "after the rebuild", before, after, chosen, False)

    kill_rounds(bench, "rebuild", "data-rebuild", prepare, finish)
    judge_finished(v, "rebuild", seen["unfinished"], seen["rounds"])


def act_outcome(before, after, kind, eligible):
    """What a killed act left: "whole", "nothing" or "part"."""
    key, full = ("bigMarked", eligible) if kind == "spam-chat" else ("bigBlocked", 1)
    was, now = before[key], after[key]
    if now == was:
        return "nothing"
    return "whole" if now == (full if was == 0 else 0) else "part"


def act_met(start, cut):
    """"early" before the act was saved, "work" between its save and the end of the catch-up, else "finished"."""
    if cut["lastChange"] <= start["lastChange"]:
        return "early"
    return "work" if cut["applied"] < cut["lastChange"] else "finished"


def killed_during_catch_up(bench):
    v = bench.verdict
    bench.fill(ACT_SIZE, big=1)
    bench.fresh()
    bench.start_app_data()
    for kind in ("spam-chat", "block"):
        # One act each way, unkilled, to know how long it takes and how many messages it takes in.
        first = bench.run("data-act", kind=kind, count=1200)
        second = bench.run("data-act", kind=kind, count=1200)
        eligible, length = first["eligible"], max(first["ms"], second["ms"]) / 1000
        v.numbers(kind + " unkilled", [first, second])
        hits, made, centre = 0, 0, length * 0.6
        tally = {"starts": 0, "not applied": 0, "part": 0, "checked": 0, "not fitting": 0}
        outcomes = {"whole": 0, "nothing": 0, "part": 0}
        while hits < KILLS and tally["starts"] < MOST_ACTS:
            start = bench.status()
            delay = max(0.0, centre + bench.random.uniform(-0.25, 0.25) * length)
            there = kill_after(bench, "data-act --es kind %s --ei count 1200" % kind, delay)
            cut = bench.status()
            outcome = act_met(start, cut)
            bench.start_app_data()
            end = bench.status()
            tally["starts"] += 1
            tally["not applied"] += end["applied"] != end["lastChange"]
            left = act_outcome(start, end, kind, eligible)
            # Saved and then gone is a part too.
            if cut["lastChange"] > start["lastChange"] and left == "nothing":
                left = "part"
            outcomes[left] += 1
            tally["part"] += left == "part"
            if there:
                made += 1
            if there and outcome == "work":
                hits += 1
                found = bench.check()
                tally["checked"] += 1
                tally["not fitting"] += not (fits(found) and equal_to_store(found))
            centre = max(0.0, centre + {"early": 0.1, "finished": -0.1}.get(outcome, 0) * length)
        v.numbers(kind + " kills that met the catch-up, made, outcomes", [hits, made, outcomes])
        judge_hits(v, kind, hits, made, KILLS)
        judge_catch_up(v, kind, tally)
        bench.judge(bench.check(), kind + " after the last start")
