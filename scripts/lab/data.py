#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Proves the data layer on a test emulator: `data.py <P1..P12> <serial> [--seed N]`.

Needs the debug build of the foss variant (`:app:assembleFossDebug`). The device is filled with made-up
messages and left as it was found. Ends with 0 only when every pass mark was shown to hold.
"""

import argparse
import sys
import time

import datakills
import datamore
import labkit
from databench import FOLDER, Bench, Verdict, decided, fits, same_as_before, snapshot

SIZES = (10_000, 50_000)
DECIDED_SIZE = 2_000
# A trial run of the script itself: few messages and few kills, to see that it works. Not a result.
TRIAL_STATUS = 2
TRIAL_MESSAGES = 1_500
TRIAL_KILLS = 3

# Each zero byte reads as "00", which becomes two characters: a text of 3 MB.
BIG_TEXT = "replace(hex(zeroblob(1572864)),'00','a ')"
STORE_FILES = (
    "/data/user_de/0/com.android.providers.telephony/databases/mmssms.db",
    "/data/data/com.android.providers.telephony/databases/mmssms.db",
)


# Large imports.


def quarters(samples):
    """The highest sample of the second and of the last quarter, or None when there are too few."""
    size = len(samples)
    if size < 8:
        return None
    return max(samples[size // 4 : size // 2]), max(samples[3 * size // 4 :])


def live_store_file(bench):
    """There is a second, empty database of the same name: the store is the one with the most rows."""
    counts = {}
    for path in STORE_FILES:
        out = bench.shell("su 0 sqlite3 %s 'select count(*) from sms' 2>/dev/null || true" % path).strip()
        counts[path] = int(out) if out.isdigit() else 0
    return max(counts, key=counts.get)


def put_big_text(bench):
    """One SMS with a 3 MB text in the middle, written into the store's own file. Needs root."""
    if not bench.rooted:
        return False
    try:
        now = int(time.time() * 1000) - 365 * 86_400_000
        sql = (
            "insert into sms(thread_id,address,date,date_sent,type,read,seen,body) "
            "select thread_id,address,%d,%d,1,1,1,%s from sms order by _id desc limit 1;" % (now, now, BIG_TEXT)
        )
        path = live_store_file(bench)
        bench.shell('su 0 sqlite3 %s "%s"' % (path, sql), 300)
        size = bench.shell("su 0 sqlite3 %s 'select max(length(body)) from sms'" % path).strip()
        return int(size) >= 3_000_000
    except (labkit.LabError, ValueError):
        return False


def large_imports(bench):
    v, peaks = bench.verdict, {}
    for size in SIZES:
        bench.empty()
        bench.fill(size)
        big = put_big_text(bench)
        if not big:
            v.not_shown("%d: an SMS with a 3 MB text is among them" % size, "no root or the store refused it")
        bench.fresh()
        bench.open_app()
        bench.send("data-memory", seconds=36_000)
        bench.sleep(2)
        began = time.monotonic()
        bench.start_app_data()
        v.numbers("seconds of the import and one pass (not judged)", round(time.monotonic() - began))
        bench.run_as("touch %s/stop" % FOLDER)
        samples = bench.answer("data-memory", 60)
        kb = (bench.read("samples.json") or samples).get("kb", [])
        v.numbers("memory KB, every 2 s", kb)
        found = bench.check()
        bench.judge(found, str(size))
        parts = quarters(kb)
        if parts:
            v.mark("%d: last quarter at most 1.2 times the second" % size, parts[1] <= 1.2 * parts[0], "%d %d" % parts)
            peaks[size] = max(kb)
        else:
            v.not_shown("%d: memory stays flat" % size, "%d samples" % len(kb))
    if len(peaks) == 2:
        ratio = peaks[SIZES[1]] / peaks[SIZES[0]]
        v.mark("peak of 50,000 at most 1.3 times that of 10,000", ratio <= 1.3, "%.2f" % ratio)
    else:
        v.not_shown("peak of 50,000 against 10,000", "a run has too few samples")


# Damage.


def size_of(bench, path):
    return int(bench.run_as("stat -c %%s %s" % path).strip())


def root_page(bench, path, table):
    return int(bench.run_as("sqlite3 %s \"select rootpage from sqlite_master where name='%s'\"" % (path, table)))


def damage(bench, path, how, table):
    """With the app stopped. The noise is the device's own random bytes."""
    if how == "deleted":
        bench.run_as("sh -c 'rm -f %s %s-wal %s-shm %s-journal'" % (path, path, path, path))
    elif how == "header overwritten":
        bench.run_as("dd if=/dev/urandom of=%s bs=1 count=100 conv=notrunc" % path)
    elif how == "a middle page overwritten":
        # The first page of the main table: not the header's, and one that reading the table must meet.
        page = root_page(bench, path, table) - 1
        bench.run_as("dd if=/dev/urandom of=%s bs=4096 seek=%d count=1 conv=notrunc" % (path, page))
    else:
        bench.run_as("truncate -s %d %s" % (size_of(bench, path) // 2, path))


def stop_clean(bench):
    v = bench.run("data-checkpoint")
    if v.get("busy"):
        raise labkit.LabError("The databases could not be checkpointed")
    bench.device.force_stop()


def derived_damaged(bench):
    v = bench.verdict
    decided(bench, DECIDED_SIZE)
    for how in ("deleted", "header overwritten", "a middle page overwritten", "cut in half"):
        before = snapshot(bench, "before: " + how)
        v.mark(how + ": fits before the damage", fits(before[0]))
        lost_at = bench.status()["derivedLostAt"]
        stop_clean(bench)
        damage(bench, "databases/derived.db", how, "message")
        bench.start_app_data()
        state = bench.status()
        if state["derivedLostAt"] == lost_at:
            # Damage in a page that a start does not read is met later, by whoever reads it.
            v.numbers(how + ": not noticed at the start", state)
            bench.check("first read")
            bench.start_app_data()
            state = bench.status()
        noticed = state["derivedLostAt"] != lost_at
        if not noticed:
            v.not_shown(how + ": the loss is noticed", "no new time of loss: the damage may not have been met")
        else:
            v.mark(how + ": the loss is noticed", True)
        after = snapshot(bench, "after: " + how)
        same_as_before(bench, before, after, how)
        v.mark(how + ": nothing of user.db changed but the time of loss", before[2]["everything"] == after[2]["everything"])


def sums(bench, pattern):
    """The sha256 of each file that `find` gives, by name."""
    out = bench.run_as("sh -c 'for f in $(find %s -type f 2>/dev/null); do sha256sum $f; done'" % pattern)
    return {line.split()[1].rsplit("/", 1)[1]: line.split()[0] for line in out.splitlines() if line.strip()}


def decisions_damaged(bench):
    v = bench.verdict
    decided(bench, DECIDED_SIZE)
    for number, how in enumerate(("header overwritten", "a middle page overwritten", "cut in half")):
        if number:
            answer = bench.run("data-decide", seed=bench.seed + number)
            v.mark(how + ": decisions can be made again", answer.get("done", 0) > 0 and not answer.get("failed"))
        stop_clean(bench)
        folders = set(bench.run_as("sh -c 'ls files/damaged 2>/dev/null || true'").split())
        damage(bench, "databases/user.db", how, "message_decision")
        broken = sums(bench, "databases/user.db databases/user.db-journal")
        bench.start_app_data()
        new = sorted(set(bench.run_as("sh -c 'ls files/damaged 2>/dev/null || true'").split()) - folders)
        state = bench.status()
        if not new:
            v.not_shown(how + ": the damaged file is set aside", "no new folder: the damage may not have been met")
            continue
        kept = sums(bench, "files/damaged/" + new[-1])
        wanted = broken.get("user.db")
        v.mark(how + ": set aside byte for byte", wanted is not None and kept.get("user.db") == wanted)
        v.mark(how + ": the set-aside flag is set", state["userSetAside"] == 1)
        found = bench.check()
        bench.judge(found, how)
        v.mark(
            how + ": all messages show",
            found.get("messagesInNoList") == 0 and found.get("inBIN") == 0 and found.get("inBLOCKED") == 0,
        )
        answer = bench.run("data-decide", seed=bench.seed + 100 + number)
        bench.run("data-pass")
        later = bench.check("after a new decision")
        v.mark(how + ": a new decision is applied", answer.get("done", 0) > 0 and not answer.get("failed") and fits(later))


PROOFS = {"P1": large_imports, **datakills.PROOFS, "P5": derived_damaged, "P6": decisions_damaged, **datamore.PROOFS}
# Looks at no device but the schema files and one unit test.
NEEDS_NO_DATA = {"P10"}


def make_trial():
    global SIZES, DECIDED_SIZE
    SIZES, DECIDED_SIZE = (TRIAL_MESSAGES, 2 * TRIAL_MESSAGES), TRIAL_MESSAGES
    datakills.KILL_SIZE = datakills.ACT_SIZE = datamore.SEARCH_SIZE = TRIAL_MESSAGES
    datakills.KILLS = TRIAL_KILLS


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("proof", choices=sorted(PROOFS, key=lambda name: int(name[1:])))
    parser.add_argument("serial")
    parser.add_argument("--seed", type=int, default=None)
    parser.add_argument("--trial", action="store_true", help="try the script with few messages; not a result")
    args = parser.parse_args(argv)
    if args.trial:
        make_trial()
        print("TRIAL RUN: the sizes are not those of the proof, and nothing here is a result")
    seed = args.seed if args.seed is not None else int(time.time()) % 1_000_000
    verdict = Verdict()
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
        verdict.not_shown("the proof ran to its end", labkit.why(error))
    return TRIAL_STATUS if args.trial else verdict.exit_code()


if __name__ == "__main__":
    sys.exit(main())
