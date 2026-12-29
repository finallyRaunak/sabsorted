#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""The proofs that `data.py` runs for another app's changes, twins, search, versions, the way in and
lost access."""

import shlex
import subprocess
import time
from pathlib import Path

import labkit
from databench import FOLDER, PKG

ROOT = Path(__file__).resolve().parents[2]
SEARCH_SIZE = 10_000
SMALL = 300
THERE = "+915550090%03d"


def sms(bench, verb, row=None, **values):
    """A change made as another app. `row` is an id of the store."""
    words = ["content", verb, "--uri", "content://sms" + ("/%d" % row if row else "/inbox")]
    for name, value in values.items():
        kind = "s" if isinstance(value, str) else "i" if -(2**31) <= value < 2**31 else "l"
        words += ["--bind", "%s:%s:%s" % (name, kind, value)]
    bench.shell(shlex.join(words))


def field(bench, row, name):
    """One number of a row of the store, or None when the row is not there."""
    out = bench.shell("content query --uri content://sms/%d --projection %s" % (row, name))
    return int(out.rsplit(name + "=", 1)[1].strip()) if name + "=" in out else None


def add(bench, number):
    before = bench.highest("sms")
    sms(bench, "insert", address=THERE % number, body="Made-up note %d." % number, date=int(time.time() * 1000))
    new = bench.rows_above("sms", before)
    if len(new) != 1:
        raise labkit.LabError("The shell could not add to the store")
    return new[0]


def prepare(bench, number):
    """The newest message, put in the bin: the decision that must not move to the one that takes its id."""
    newest = add(bench, number)
    bench.run("data-pass")
    bench.run("data-act", kind="bin", id="s%d" % newest)
    return newest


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


def judge_changes(bench, where, took, reused):
    v = bench.verdict
    v.numbers(where + ": changes that took hold", took)
    for name, held in took.items():
        if not held:
            v.not_shown(where + ": the change " + name, "the store did not do it")
    bench.run("data-pass")
    found = bench.check()
    bench.judge(found, where + ", one pass")
    at = bench.listed().get("s%d" % reused, set())
    v.mark(
        where + ": no decision lands on another message",
        at == {"INBOX"} and found.get("notesNotOfTheirRow") == 0 and found.get("decisionsNotApplied") == 0,
    )


def targets(bench, count):
    """Ids of the newest filled SMS, three for each round."""
    out = bench.shell("content query --uri content://sms/inbox --projection _id --sort '_id DESC'")
    ids = [int(line.rsplit("_id=", 1)[1]) for line in out.splitlines() if "_id=" in line]
    return [ids[i : i + 3] for i in range(0, count * 3, 3)]


def changed_by_another_app(bench):
    # Large, so that the import is still running when the changes of the last part are made.
    bench.fill(SEARCH_SIZE)
    bench.fresh()
    bench.start_app_data()
    rows = targets(bench, 3)

    newest = prepare(bench, 10)
    bench.device.force_stop()
    took, reused = change(bench, rows[0], newest, 10)
    bench.run("data-start", 600)
    judge_changes(bench, "app closed", took, reused)

    newest = prepare(bench, 20)
    # The app's own screen, which keeps its rows up to date while it is shown.
    bench.shell("am start -n %s/.MainActivity" % PKG)
    bench.sleep(2)
    took, reused = change(bench, rows[1], newest, 20)
    judge_changes(bench, "app open", took, reused)

    newest = prepare(bench, 30)
    bench.device.force_stop()
    bench.run_as("sh -c 'rm -f databases/derived.db*'")
    bench.open_app()
    bench.send("data-start")
    bench.device.wait_for(lambda: bench.status().get("rows", 0) > 0, 120, 0.3)
    took, reused = change(bench, rows[2], newest, 30)
    during = bench.status().get("importFinished") == 0
    bench.answer("data-start", 3600)
    if during:
        judge_changes(bench, "during an import", took, reused)
    else:
        bench.verdict.not_shown("during an import", "the import had ended before the changes were made")


def same_chat(bench, one, other):
    return bench.run("data-chats", id=one, other=other)


def twins_and_like_numbers(bench):
    v = bench.verdict
    bench.fill(SMALL)
    twins = bench.run("data-twins")
    v.numbers("twins", twins)
    bench.fresh()
    bench.start_app_data()
    one, two = twins["twins"]
    bench.run("data-act", kind="bin", id=one)
    bench.run("data-act", kind="block", id=twins["home"])
    bench.run("data-stale-all")
    bench.run("data-rebuild")
    bench.run("data-pass")
    found = bench.check()
    bench.judge(found, "after the rebuild")
    places = bench.listed()
    v.mark("the binned twin is in the bin", places.get(one) == {"BIN"})
    v.mark("the other twin still shows", places.get(two, set()) in ({"INBOX"}, {"ARCHIVE"}))
    v.mark("the blocked number is blocked", places.get(twins["home"]) == {"BLOCKED"})
    v.mark("the other number still shows", places.get(twins["away"], set()) in ({"INBOX"}, {"ARCHIVE"}))
    chats = same_chat(bench, twins["away"], twins["home"])
    v.mark("the other number has its own chat", chats.get("rows") == 2 and chats.get("same") == 0)


def probe_marks(v, found, after_removal=False):
    for name, result in found.items():
        if not isinstance(result, dict):
            continue
        if after_removal and name == "removed":
            v.mark("the removed message is not found", result["target"] == 0 and result["complete"] == 1)
        elif not after_removal:
            v.mark(
                name + ": finds its message and no near miss",
                result["target"] == 1 and result["near"] == 0 and result["complete"] == 1,
                "%d %d %d" % (result["target"], result["near"], result["complete"]),
            )


def word_in_files(bench):
    """For each file of derived.db, the lines of it that hold the removed message's word."""
    out = bench.run_as(
        "sh -c 'for f in databases/derived.db*; do echo \"$f $(grep -a -c zqremovedword $f)\"; done'"
    )
    return {line.split()[0]: int(line.split()[1]) for line in out.splitlines() if len(line.split()) == 2}


def plan_uses_index(plan):
    """The word match goes by the virtual table's index and reads no table from end to end."""
    return any("VIRTUAL TABLE INDEX" in line for line in plan) and not any(
        line.startswith("SCAN ") and "VIRTUAL TABLE" not in line for line in plan
    )


def search(bench):
    v = bench.verdict
    bench.fill(SEARCH_SIZE)
    v.numbers("probes added", bench.run("data-probes"))
    bench.fresh()
    bench.start_app_data()
    bench.judge(bench.check(), "before the searches")
    found = bench.run("data-find")
    v.numbers("probes: target, near miss, complete", found)
    probe_marks(v, found)
    lists = bench.run("data-lists", 1800)
    v.numbers("lists and 20 searches, ms (not judged)", {k: x for k, x in lists.items() if k != "plan"})
    v.numbers("plan of the word query", lists["plan"])
    v.mark("20 searches were timed", len(lists.get("searchMs", [])) == 20)
    v.mark("the word match goes by the index", plan_uses_index(lists["plan"]))
    bench.run("data-checkpoint")
    before = word_in_files(bench)
    v.numbers("the word in the files before the removal", before)
    bench.run("data-remove-probe")
    bench.run("data-pass")
    bench.run("data-clean-index")
    probe_marks(v, bench.run("data-find"), after_removal=True)
    after = word_in_files(bench)
    v.numbers("the word in the files after it", after)
    if not any(before.values()):
        v.not_shown("the removed word is in no byte", "it was not found in the files before the removal either")
    else:
        v.mark("the removed word is in no byte", "databases/derived.db" in after and not any(after.values()))


def schema_versions(bench):
    v = bench.verdict
    command = [str(ROOT / "gradlew"), "-p", str(ROOT), "-q", ":app:testFossDebugUnitTest", "--tests", "*.SchemaVersionsTest"]
    # The output is left out: it is long, and the report of the test has it.
    status = subprocess.run(command, capture_output=True, timeout=900).returncode
    v.mark("the unit test over every schema file, with its made-up schema without a migration", status == 0, status)
    v.not_shown("the same on a device with Android's build of the library", "there is no instrumented test for it")


def way_in_stays_free(bench):
    v = bench.verdict
    bench.fill(SEARCH_SIZE)
    bench.fresh()
    bench.open_app()
    bench.send("data-start")
    bench.device.wait_for(lambda: bench.status().get("rows", 0) > 0, 120, 0.5)
    bench.send("data-hold", seconds=5)
    bench.device.wait_for(lambda: bench.run_as("ls " + FOLDER).split().count("held"), 120, 0.1)
    bench.send("data-way-in", count=20)
    way = bench.answer("data-way-in", 120)
    bench.answer("data-hold", 120)
    held_in_import = bench.status().get("importFinished") == 0
    v.numbers("way in", way)
    if held_in_import:
        v.mark("the hold was while an import ran", True)
    else:
        v.not_shown("the hold was while an import ran", "the import had ended")
    v.mark("20 saved", way.get("saved") == 20)
    v.mark("each save and check under 500 ms", 0 <= way.get("slowestMs", -1) < 500, way.get("slowestMs"))
    v.mark("none waited for the hold", way.get("duringHold") == 20, way.get("duringHold"))
    v.mark(
        "all 20 in the lists at once",
        way.get("listed") == 20 and way.get("heldWhenListed") == 1,
        "listed %s in %s ms, hold still on: %s" % (way.get("listed"), way.get("listedMs"), way.get("heldWhenListed")),
    )
    bench.answer("data-start", 3600)
    bench.run("data-pass")
    found = bench.check()
    bench.judge(found, "after the hold")
    places = bench.listed()
    v.mark("all 20 have rows afterwards", found.get("messagesWithoutRow") == 0 and all(i in places for i in way["ids"]))


def crashes(bench):
    return sum(PKG in line for line in bench.shell("logcat -d -b crash").splitlines())


def lose(bench, what):
    if what == "role":
        bench.give_role("")
    else:
        bench.shell("pm revoke %s android.permission.READ_SMS" % PKG)


def give_back(bench):
    bench.grant()
    bench.give_role(PKG)


def access_lost(bench):
    v = bench.verdict
    bench.fill(SEARCH_SIZE)
    for what in ("role", "permission"):
        for when in ("during an import", "while idle"):
            where = what + " taken away " + when
            bench.fresh()
            bench.device.clear_log("-b crash")
            bench.open_app()
            if when == "while idle":
                bench.start_app_data()
            else:
                bench.send("data-start")
                bench.device.wait_for(lambda: bench.status().get("rows", 0) > 0, 120, 0.3)
            before = bench.status()
            lose(bench, what)
            gone = bench.status()
            if when == "during an import" and gone.get("importFinished") != 0:
                v.not_shown(where, "the import had ended")
            v.mark(where + ": the app sees that access is gone", gone.get("access") == 0)
            added = add(bench, 40)
            sms(bench, "delete", row=targets(bench, 1)[0][2])
            bench.run("data-start", 600)
            bench.run("data-pass", 600)
            without = bench.status()
            v.numbers(where + ": rows before, gone, after a start", [before["rows"], gone["rows"], without["rows"]])
            v.mark(where + ": no row removed while access is gone", without["rows"] >= gone["rows"] >= before["rows"])
            give_back(bench)
            bench.start_app_data()
            found = bench.check()
            bench.judge(found, where + ", given back")
            v.mark(where + ": the message of that time has a row", "s%d" % added in bench.listed())
            v.mark(where + ": no crash", crashes(bench) == 0, crashes(bench))


PROOFS = {"P7": changed_by_another_app, "P8": twins_and_like_numbers, "P9": search, "P10": schema_versions, "P11": way_in_stays_free, "P12": access_lost}
