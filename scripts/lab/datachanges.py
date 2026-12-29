#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""The proofs for another app's changes, for twins and like numbers, and for the search.

Where the app is open or is opened, the app itself brings everything up to date: nothing that runs a pass
is sent between a change and the look at what became of it.
"""

import shlex
import time

import labkit
from databench import FOLDER, app_brings_up_to_date, snapshot
from datamarks import brought_up_to_date
from datamarks_runs import (
    judge_no_decision_moved,
    judge_probes,
    judge_removed,
    judge_search,
    judge_took,
    judge_twins,
    judge_word_before,
    judge_word_gone,
)

SEARCH_SIZE = 10_000
SMALL = 300
THERE = "+915550090%03d"
# How long the app may take on its own.
CHANGE_SECONDS = 120
IMPORT_SECONDS = 3600
CLEAN_SECONDS = 60
HOLD_SECONDS = 30
# The app gives no sign that the start it runs on coming to the screen is over, so it is given this long.
START_SECONDS = 15
# The end of the removed message's word. A full-text index leaves out of a word what it shares with the one
# before it, here its first two letters, so only the end can be looked for.
WORD_END = "movedword"


def sms(bench, verb, row=None, **values):
    """A change made as another app. `row` is an id of the store."""
    words = ["content", verb, "--uri", "content://sms" + ("/%d" % row if row else "/inbox")]
    for name, value in values.items():
        kind = "s" if isinstance(value, str) else "i" if -(2**31) <= value < 2**31 else "l"
        words += ["--bind", "%s:%s:%s" % (name, kind, value)]
    bench.shell(shlex.join(words))


def field(bench, row, name):
    """One number of a row of the store, or None when the row is not there."""
    lines = bench.query("content://sms/%d" % row, name)
    return int(lines[0].rsplit(name + "=", 1)[1].strip()) if lines else None


def add(bench, number):
    before = bench.highest("sms")
    sms(bench, "insert", address=THERE % number, body="Made-up note %d." % number, date=int(time.time() * 1000))
    new = bench.rows_above("sms", before)
    if len(new) != 1:
        raise labkit.LabError("The shell could not add to the store")
    return new[0]


def prepare(bench, number):
    """The newest message, put in the bin: the decision that must not move to the one that takes its id.
    Also says whether the decision was made and the message is listed in the bin."""
    newest = add(bench, number)
    bench.run("data-pass")
    done = bench.run("data-act", kind="bin", id="s%d" % newest).get("done")
    bench.check()
    return newest, done == 1 and "BIN" in bench.listed().get("s%d" % newest, {}).get("places", ())


def open_started(bench):
    """The app on the screen, with its own start over: what comes after is for its watching to take in."""
    bench.open_app()
    bench.sleep(START_SECONDS)


def held(bench):
    return bench.ask_app("ls " + FOLDER).split().count("held")


def change_under_hold(bench, rows, newest, number):
    """The changes, while the import is held back, or it may end first on a fast emulator. Also says whether
    the import was unfinished when the hold began and the hold still stood when the last change was made."""
    bench.run_as("rm -f %s/held" % FOLDER)
    bench.send("data-hold", seconds=HOLD_SECONDS)
    bench.device.wait_for(lambda: held(bench), 120, 0.1)
    took, reused = change(bench, rows, newest, number)
    stood = held(bench) > 0
    finished = bench.answer("data-hold", HOLD_SECONDS + 120).get("importFinished")
    return took, reused, stood and finished == 0


def change(bench, rows, newest, number):
    """Read state, box, delete, delete the newest and add others. Says which of them took hold."""
    read_row, box_row, gone_row = rows
    sms(bench, "update", row=read_row, read=0)
    sms(bench, "update", row=box_row, type=2)
    sms(bench, "delete", row=gone_row)
    sms(bench, "delete", row=newest)
    reused = add(bench, number + 1)
    added = add(bench, number + 2)
    took = {
        "added": field(bench, added, "date") is not None,
        "readState": field(bench, read_row, "read") == 0,
        "box": field(bench, box_row, "type") == 2,
        "deleted": field(bench, gone_row, "date") is None,
        "idUsedAgain": reused == newest,
    }
    return took, reused


def judge_decision(bench, where, shown, reused, found, made):
    if made:
        judge_no_decision_moved(bench.verdict, where, shown, reused, found)
    else:
        name = where + ": no decision lands on another message"
        bench.verdict.not_shown(name, "the decision was not made")


def judge_changes(bench, where, took, reused, seconds, made):
    """The app is on the screen. It is given `seconds` to take the changes in by itself."""
    v = bench.verdict
    v.numbers(where + ": changes that took hold", took)
    judge_took(v, where, took)
    brought_up_to_date(v, where, app_brings_up_to_date(bench, where, seconds))
    found = bench.check()
    bench.judge(found, where)
    judge_decision(bench, where, bench.listed(), reused, found, made)


def targets(bench, count):
    """Ids of the newest filled SMS, three for each round."""
    lines = bench.query("content://sms/inbox", "_id")
    ids = sorted((int(line.rsplit("_id=", 1)[1]) for line in lines), reverse=True)
    return [ids[i : i + 3] for i in range(0, count * 3, 3)]


def changed_by_another_app(bench):
    # Large, so that the import is still running when the changes of the last part are made.
    bench.fill(SEARCH_SIZE)
    bench.fresh()
    bench.start_app_data()
    rows = targets(bench, 3)

    newest, made = prepare(bench, 10)
    bench.device.force_stop()
    took, reused = change(bench, rows[0], newest, 10)
    bench.open_app()
    judge_changes(bench, "app closed, then opened", took, reused, CHANGE_SECONDS, made)

    newest, made = prepare(bench, 20)
    open_started(bench)
    if bench.settle(CHANGE_SECONDS, "before the changes") is None:
        bench.verdict.not_shown("app open", "the app did not come up to date before the changes")
    else:
        took, reused = change(bench, rows[1], newest, 20)
        judge_changes(bench, "app open", took, reused, CHANGE_SECONDS, made)

    newest, made = prepare(bench, 30)
    bench.device.force_stop()
    bench.run_as("sh -c 'rm -f databases/derived.db*'")
    bench.open_app()
    bench.device.wait_for(lambda: bench.status().get("rows", 0) > 0, 120, 0.3)
    took, reused, during = change_under_hold(bench, rows[2], newest, 30)
    if during:
        judge_changes(bench, "during an import", took, reused, IMPORT_SECONDS, made)
    else:
        bench.verdict.not_shown("during an import", "the import or the hold had ended before the changes were made")


def twins_and_like_numbers(bench):
    bench.fill(SMALL)
    twins = bench.run("data-twins")
    bench.verdict.numbers("twins", twins)
    bench.filled += 4
    bench.fresh()
    bench.start_app_data()
    bench.run("data-act", kind="bin", id=twins["twins"][0])
    bench.run("data-act", kind="block", id=twins["home"])
    bench.run("data-stale-all")
    bench.run("data-rebuild")
    bench.run("data-pass")
    found, shown, _ = snapshot(bench, "after the rebuild")
    bench.judge(found, "after the rebuild")
    judge_twins(bench.verdict, shown, twins, bench.run("data-chats", id=twins["away"], other=twins["home"]))


def word_in_files(bench):
    """For each file of derived.db, the lines of it that hold the end of the removed message's word."""
    out = bench.ask_app("sh -c 'for f in databases/derived.db*; do echo \"$f $(grep -a -c %s $f)\"; done'" % WORD_END)
    return {line.split()[0]: int(line.split()[1]) for line in out.splitlines() if len(line.split()) == 2}


def search(bench):
    v = bench.verdict
    bench.fill(SEARCH_SIZE)
    v.numbers("probes added", bench.run("data-probes"))
    bench.filled += 16
    bench.fresh()
    bench.open_app()
    brought_up_to_date(v, "the import", app_brings_up_to_date(bench, "the import", IMPORT_SECONDS))
    bench.judge(bench.check(), "before the searches")
    found = bench.run("data-find")
    v.numbers("probes: target, near miss, complete", found)
    judge_probes(v, found)
    lists = bench.run("data-lists", 1800)
    v.numbers("lists and 20 searches, ms (not judged)", {k: x for k, x in lists.items() if k != "plan"})
    v.numbers("plan of the word query", lists["plan"])
    judge_search(v, lists)
    bench.device.force_stop()
    before = word_in_files(bench)
    in_index = bench.run("data-word", end=WORD_END)["nodes"]
    v.numbers("before the removal: the word's end in the files, nodes of the index with it", [before, in_index])
    seen = judge_word_before(v, before, in_index, found)
    bench.open_app()
    if bench.settle(CHANGE_SECONDS, "before the removal") is None:
        v.not_shown("the app cleans after a removal", "the app did not come up to date first")
        return
    # Removed while the app's own screen is on: what follows is the app's doing alone.
    bench.send("data-remove-probe")
    bench.answer("data-remove-probe")
    bench.filled -= 1
    began = bench.clock()
    after = word_in_files(bench)
    while any(after.values()) and bench.clock() - began < CLEAN_SECONDS:
        bench.sleep(1)
        after = word_in_files(bench)
    took = "%.1f s" % (bench.clock() - began)
    v.numbers("the word's end in the files after it", after)
    judge_word_gone(v, after, seen, took)
    judge_removed(v, bench.run("data-find", front=False))
