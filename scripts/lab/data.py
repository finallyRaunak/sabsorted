#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Proves the data layer on a test emulator: `data.py <proof> <serial> [--seed N]`.

Needs the debug build of the foss variant (`:app:assembleFossDebug`), and for `versions` its test APK
(`:app:assembleFossDebugAndroidTest`). The device is filled with made-up messages and left as it was
found. Ends with 0 only when every pass mark was shown to hold.
"""

import argparse
import sys
import time
import traceback
from pathlib import Path

import datachanges
import datakills
import dataother
import labkit
from databench import FOLDER, Bench, app_brings_up_to_date, decide, decided, snapshot
from datamarks import (
    Verdict,
    brought_up_to_date,
    fits,
    judge_all_show,
    judge_big_text,
    judge_decisions,
    judge_memory,
    judge_new_decision,
    judge_noticed,
    judge_peaks,
    judge_set_aside,
    judge_user_untouched,
)

SIZES = (10_000, 50_000)
DECIDED_SIZE = 2_000
# Time for the app to make the rows of the decided messages again by itself.
REBUILD_SECONDS = 600
# A trial run of the script itself: few messages and few kills, to see that it works. Not a result.
TRIAL_STATUS = 2
TRIAL_NOTICE = "TRIAL RUN: the sizes are not those of the proof, and nothing here is a result"
TRIAL_MESSAGES = 1_500
TRIAL_KILLS = 3

# Each zero byte reads as "00", which becomes two characters: a text of 3 MB.
BIG_TEXT = "replace(hex(zeroblob(1572864)),'00','a ')"
STORE_FILES = (
    "/data/user_de/0/com.android.providers.telephony/databases/mmssms.db",
    "/data/data/com.android.providers.telephony/databases/mmssms.db",
)


# Large imports.


def live_store_file(bench):
    """There is a second, empty database of the same name: the store is the one with the most rows."""
    counts = {}
    for path in STORE_FILES:
        out = bench.ask("su 0 sqlite3 %s 'select count(*) from sms' 2>/dev/null || true" % path).strip()
        counts[path] = int(out) if out.isdigit() else 0
    return max(counts, key=counts.get)


def put_big_text(bench):
    """One SMS with a 3 MB text in the middle, written into the store's own file. Needs root. Returns how
    many such SMS there are then, or None when it could not be put in."""
    if not bench.rooted:
        return None
    try:
        now = int(bench.clock() * 1000) - 365 * 86_400_000
        sql = (
            "insert into sms(thread_id,address,date,date_sent,type,read,seen,body) "
            "select thread_id,address,%d,%d,1,1,1,%s from sms order by _id desc limit 1;" % (now, now, BIG_TEXT)
        )
        path = live_store_file(bench)
        bench.shell('su 0 sqlite3 %s "%s"' % (path, sql), 300)
        return int(bench.ask("su 0 sqlite3 %s 'select count(*) from sms where length(body)>=3000000'" % path).strip())
    except (labkit.LabError, ValueError):
        return None


def remove_big_text(bench):
    """Above the ids of the start only: the store may hold such a message that this run did not make."""
    where = "_id>%d and length(body)>=3000000" % bench.before["sms"]
    bench.shell("content delete --uri content://sms --where '%s'" % where, 600)


def open_chats(bench, lone, label):
    """Numbers without a judgement. A chat that holds no message is not one that was opened."""
    took = bench.run("data-open-chats", 3600, id=lone)
    bench.verdict.numbers(label, took)
    name = label + ": the chats that were timed are there"
    bench.verdict.mark(name, took.get("oldChatMessages") == 1 and took.get("newestChatMessages", 0) > 0)
    bench.verdict.mark(label + ": both were archived and taken back", took.get("archived") == 1)


def large_imports(bench):
    v, peaks = bench.verdict, {}
    for size in SIZES:
        bench.empty()
        bench.fill(size)
        judge_big_text(v, size, put_big_text(bench))
        lone = bench.run("data-lone")["id"]
        bench.filled += 1
        bench.fresh()
        open_chats(bench, lone, "%d, no rows: opening and archiving a chat, ms (not judged)" % size)
        bench.fresh()
        bench.open_lab()
        bench.send("data-memory", seconds=36_000)
        bench.sleep(2)
        began = bench.clock()
        bench.start_app_data()
        v.numbers("seconds of the import and one pass (not judged)", round(bench.clock() - began))
        bench.run_as("touch %s/stop" % FOLDER)
        samples = bench.answer("data-memory", 60)
        kb = (bench.read("samples.json") or samples).get("kb", [])
        v.numbers("memory KB, every 2 s", kb)
        lists = bench.run("data-lists", 3600)
        v.numbers("%d: lists, tabs and searches, ms (not judged)" % size, {k: x for k, x in lists.items() if k != "plan"})
        open_chats(bench, lone, "%d, after the import: opening and archiving a chat, ms (not judged)" % size)
        bench.judge(bench.check(), str(size))
        peaks[size] = judge_memory(v, size, kb)
        remove_big_text(bench)
    judge_peaks(v, peaks, SIZES)


# Damage.


def size_of(bench, path):
    return int(bench.ask_app("stat -c %%s %s" % path).strip())


def noise_block(bench, path, size, block):
    """Writes the device's own random bytes over block number `block` of `size` bytes. The file is put
    together anew and copied over itself: `dd` on Android 8 cannot write into the middle of a file."""
    before = "dd if=%s bs=%d count=%d; " % (path, size, block) if block else ""
    parts = before + "dd if=/dev/urandom bs=%d count=1; dd if=%s bs=%d skip=%d" % (size, path, size, block + 1)
    bench.run_as("sh -c '{ %s; } > %s.noise && cat %s.noise > %s && rm %s.noise'" % (parts, path, path, path, path))


def damage(bench, path, how, root):
    """With the app stopped. The noise is the device's own random bytes."""
    if how == "deleted":
        bench.run_as("sh -c 'rm -f %s %s-wal %s-shm %s-journal'" % (path, path, path, path))
    elif how == "header overwritten":
        noise_block(bench, path, 100, 0)
    elif how == "a middle page overwritten":
        # The first page of the main table: not the header's, and one that reading the table must meet.
        noise_block(bench, path, 4096, root - 1)
    else:
        bench.run_as("truncate -s %d %s" % (size_of(bench, path) // 2, path))


def stop_clean(bench):
    """Returns the first page of each database's main table."""
    done = bench.run("data-checkpoint")
    if done.get("busy") != 0:
        raise labkit.LabError("The databases could not be checkpointed")
    bench.device.force_stop()
    return {"derived": done["messageRoot"], "user": done["decisionRoot"]}


def derived_damaged(bench):
    v = bench.verdict
    chosen = decided(bench, DECIDED_SIZE)
    for how in ("deleted", "header overwritten", "a middle page overwritten", "cut in half"):
        before = snapshot(bench, "before: " + how)
        v.mark(how + ": fits before the damage", fits(before[0]))
        lost_at = bench.status()["derivedLostAt"]
        roots = stop_clean(bench)
        damage(bench, "databases/derived.db", how, roots["derived"])
        bench.open_app()
        took = app_brings_up_to_date(bench, how, REBUILD_SECONDS)
        if bench.status()["derivedLostAt"] == lost_at:
            # Damage in a page that a start does not read is met later, by whoever reads it.
            bench.check(how + ": first read")
            bench.open_app()
            took = app_brings_up_to_date(bench, how, REBUILD_SECONDS)
        brought_up_to_date(v, how, took)
        noticed = judge_noticed(v, how, lost_at, bench.status()["derivedLostAt"])
        after = snapshot(bench, "after: " + how)
        bench.judge(after[0], how)
        judge_decisions(v, how, before, after, chosen, noticed)
        judge_user_untouched(v, how, before, after)


def sums(bench, pattern):
    """The sha256 of each file that `find` gives, by name."""
    out = bench.ask_app("sh -c 'for f in $(find %s -type f 2>/dev/null); do sha256sum $f; done'" % pattern)
    return {line.split()[1].rsplit("/", 1)[1]: line.split()[0] for line in out.splitlines() if line.strip()}


def aside_folders(bench):
    return set(bench.ask_app("sh -c 'ls files/damaged 2>/dev/null || true'").split())


def decisions_damaged(bench):
    v = bench.verdict
    decided(bench, DECIDED_SIZE)
    for number, how in enumerate(("header overwritten", "a middle page overwritten", "cut in half")):
        if number:
            decide(bench, bench.seed + number)
        time_before = bench.status()["userDataSetAsideAt"]
        roots = stop_clean(bench)
        folders = aside_folders(bench)
        damage(bench, "databases/user.db", how, roots["user"])
        broken = sums(bench, "databases/user.db")
        bench.open_app()
        took = app_brings_up_to_date(bench, how, REBUILD_SECONDS)
        new = sorted(aside_folders(bench) - folders)
        kept = sums(bench, "files/damaged/" + new[-1]) if new else {}
        time_after = bench.status()["userDataSetAsideAt"]
        if not judge_set_aside(
            v, how, broken.get("user.db"), kept.get("user.db"), time_before, time_after, new[-1:] and new[-1]
        ):
            continue
        brought_up_to_date(v, how, took)
        found = bench.check()
        bench.judge(found, how)
        judge_all_show(v, how, found)
        answer = bench.run("data-decide", seed=bench.seed + 100 + number)
        bench.run("data-pass")
        judge_new_decision(v, how, answer, bench.check("after a new decision"))


PROOFS = {
    "large-imports": large_imports,
    "import-killed": datakills.killed_during_import,
    "rebuild-killed": datakills.killed_during_rebuild,
    "catch-up-killed": datakills.killed_during_catch_up,
    "derived-damaged": derived_damaged,
    "user-damaged": decisions_damaged,
    "store-changed": datachanges.changed_by_another_app,
    "twins": datachanges.twins_and_like_numbers,
    "search": datachanges.search,
    "versions": dataother.schema_versions,
    "way-in": dataother.way_in_stays_free,
    "access-lost": dataother.access_lost,
}
# Fills nothing and needs no role.
NEEDS_NO_DATA = {"versions"}


def make_trial():
    global SIZES, DECIDED_SIZE
    SIZES, DECIDED_SIZE = (TRIAL_MESSAGES, 2 * TRIAL_MESSAGES), TRIAL_MESSAGES
    datakills.KILL_SIZE = datakills.ACT_SIZE = TRIAL_MESSAGES
    datachanges.SEARCH_SIZE = dataother.SEARCH_SIZE = TRIAL_MESSAGES
    datakills.KILLS = TRIAL_KILLS


def where_in_the_script(error):
    """File names and line numbers only: the lines of code would be harmless, the values are not shown."""
    frames = traceback.extract_tb(error.__traceback__)
    return " < ".join("%s:%d" % (Path(frame.filename).name, frame.lineno) for frame in reversed(frames))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("proof", choices=list(PROOFS))
    parser.add_argument("serial")
    parser.add_argument("--seed", type=int, default=None)
    parser.add_argument("--trial", action="store_true", help="try the script with few messages; not a result")
    args = parser.parse_args(argv)
    # Line by line into a file too, so that a run that takes long can be followed.
    sys.stdout.reconfigure(line_buffering=True)
    if args.trial:
        make_trial()
        print(TRIAL_NOTICE)
    seed = args.seed if args.seed is not None else int(time.time()) % 1_000_000
    verdict = Verdict(prefix="TRIAL " if args.trial else "")
    try:
        bench = Bench(labkit.Device(args.serial), verdict, seed)
        print("%s on %s, seed %d" % (args.proof, args.serial, seed))
        began = time.monotonic()
        if args.proof in NEEDS_NO_DATA:
            PROOFS[args.proof](bench)
        else:
            bench.set_up()
            print("  Android API %d" % bench.api)
            try:
                PROOFS[args.proof](bench)
            finally:
                bench.tear_down()
        print("  seconds: %d" % (time.monotonic() - began))
    except Exception as error:  # noqa: BLE001 - only the type and our own words are printed.
        verdict.not_shown("the proof ran to its end", "%s at %s" % (labkit.why(error), where_in_the_script(error)))
    if args.trial:
        print(TRIAL_NOTICE)
        return TRIAL_STATUS
    return verdict.exit_code()


if __name__ == "__main__":
    sys.exit(main())
