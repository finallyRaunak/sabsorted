#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""The proofs for schema versions, for the way in staying free and for lost access."""

import subprocess
from pathlib import Path

from databench import FOLDER, PKG, app_brings_up_to_date
from datachanges import add, sms, targets
from datamarks import brought_up_to_date
from datamarks_runs import (
    judge_access_gone,
    judge_given_back,
    judge_lists_measured,
    judge_new_threads,
    judge_no_row_removed,
    judge_rows_after,
    judge_threads_seen,
    judge_versions,
    judge_way_in,
)

ROOT = Path(__file__).resolve().parents[2]
TEST_APKS = ROOT / "app/build/outputs/apk/androidTest/foss/debug"
APKS = ROOT / "app/build/outputs/apk/foss/debug"
DEVICE_TEST = "com.itoolverse.sabsorted.data.DecisionSchemaVersionsTest"
DEVICE_TESTS = 2
SEARCH_SIZE = 10_000
IMPORT_SECONDS = 3600


def device_test(bench):
    """What the instrumented test printed, or None when there is no test APK to run."""
    apks = list(APKS.glob("*.apk")), list(TEST_APKS.glob("*.apk"))
    if not all(apks):
        return None
    for found in apks:
        bench.device._adb("install", "-r", "-t", str(found[0]), timeout=600)
    runner = "%s.test/androidx.test.runner.AndroidJUnitRunner" % PKG
    try:
        return bench.shell("am instrument -w -e class %s %s" % (DEVICE_TEST, runner), 600)
    finally:
        bench.shell("pm uninstall %s.test" % PKG)


def schema_versions(bench):
    command = [str(ROOT / "gradlew"), "-p", str(ROOT), "-q", ":app:testFossDebugUnitTest"]
    command += ["--tests", "*.SchemaVersionsTest"]
    # The output is left out: it is long, and the report of the test has it.
    status = subprocess.run(command, capture_output=True, timeout=900).returncode
    judge_versions(bench.verdict, status, device_test(bench), DEVICE_TESTS)


def open_during_import(bench):
    """The app's own screen on a phone without rows, once its import has begun."""
    bench.fresh()
    bench.open_app()
    bench.device.wait_for(lambda: bench.status().get("rows", 0) > 0, 120, 0.5)



def way_in(bench):
    way = bench.run("data-way-in", 120, front=False, count=20)
    bench.filled += way.get("saved", 0)
    return way


def way_in_stays_free(bench):
    v = bench.verdict
    # Twice as many as elsewhere, so that the import still runs when the hold begins on a fast emulator.
    bench.fill(2 * SEARCH_SIZE)

    open_during_import(bench)
    way = way_in(bench)
    v.numbers("way in during an import, nothing held", way)
    # Unfinished when the saving began: the lists were read right after it.
    judge_lists_measured(v, way, way.get("importFinished") == 0)

    open_during_import(bench)
    bench.run_as("rm -f %s/held" % FOLDER)
    bench.send("data-hold", seconds=5)
    bench.device.wait_for(lambda: bench.ask_app("ls " + FOLDER).split().count("held"), 120, 0.1)
    way = way_in(bench)
    hold = bench.answer("data-hold", 120)
    v.numbers("way in during an import, both databases and the writer lock held", way)
    judge_way_in(v, way, hold, hold.get("importFinished") == 0)
    brought_up_to_date(v, "after the hold", app_brings_up_to_date(bench, "after the hold", IMPORT_SECONDS))
    found = bench.check()
    bench.judge(found, "after the hold")
    judge_rows_after(v, found, bench.listed(), way.get("ids", []))


def crashes(bench):
    return sum(PKG in line for line in bench.ask("logcat -d -b crash").splitlines())


def lose(bench, what):
    if what == "role":
        bench.give_role("")
    else:
        bench.shell("pm revoke %s android.permission.READ_SMS" % PKG)


def on_screen(bench):
    lines = bench.ask("dumpsys activity activities").splitlines()
    return any("ResumedActivity" in line and PKG + "/" in line for line in lines)


def thread_ids(bench):
    """The thread of each SMS in the store, by "s12"."""
    rows = (dict(word.split("=", 1) for word in line.replace(",", "").split() if "=" in word)
            for line in bench.query("content://sms", "_id:thread_id"))
    return {"s" + row["_id"]: int(row["thread_id"]) for row in rows}


def changed_threads(before, after):
    return {ref for ref, thread in before.items() if after.get(ref, thread) != thread}


def access_lost(bench):
    v = bench.verdict
    bench.fill(SEARCH_SIZE)
    changed_while_idle = []
    for what in ("role", "permission"):
        for when in ("during an import", "while idle"):
            where = what + " taken away " + when
            bench.device.clear_log("-b crash")
            if when == "while idle":
                bench.fresh()
                bench.open_app()
                if bench.settle(IMPORT_SECONDS, where) is None:
                    v.not_shown(where, "the import did not end")
                    continue
            else:
                open_during_import(bench)
            before = bench.status()
            threads = thread_ids(bench)
            # As a person does: away to the settings, and back.
            bench.leave_app()
            lose(bench, what)
            gone = bench.status()
            if when == "during an import" and gone.get("importFinished") != 0:
                v.not_shown(where, "the import had ended")
            judge_access_gone(v, where, gone)
            added = add(bench, 40)
            sms(bench, "delete", row=targets(bench, 1)[0][2])
            bench.open_app()
            bench.sleep(10)
            shown_app = on_screen(bench)
            without = bench.status()
            v.numbers(where + ": rows before, gone, with the app open", [s["rows"] for s in (before, gone, without)])
            if shown_app:
                judge_no_row_removed(v, where, before, gone, without)
            else:
                v.not_shown(where + ": no row removed while access is gone", "the app was not on the screen")
            bench.leave_app()
            bench.grant()
            bench.give_role(PKG)
            bench.open_app()
            took = app_brings_up_to_date(bench, where, IMPORT_SECONDS)
            brought_up_to_date(v, where + ", given back", took)
            bench.judge(bench.check(), where + ", given back")
            shown = bench.listed()
            judge_given_back(v, where, shown, added, crashes(bench))
            changed = changed_threads(threads, thread_ids(bench))
            judge_new_threads(v, where + ", given back", changed, shown)
            if when == "while idle":
                changed_while_idle.append(len(changed))
    judge_threads_seen(v, changed_while_idle)
