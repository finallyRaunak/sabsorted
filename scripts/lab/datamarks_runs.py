#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""The pass marks about runs: kills, another app's changes, search, the way in and lost access."""

# Kills.


def judge_hits(v, where, hits, made, wanted):
    """`hits` are the kills that state read afterwards shows to have met the work."""
    name = "%s: at least %d kills that met the work" % (where, wanted)
    if hits >= wanted:
        v.mark(name, True, "%d of %d" % (hits, made))
    else:
        v.not_shown(name, "%d of %d" % (hits, made))


def resume_faults(states):
    """In the states of one import, in order: how often rows or the position were doubled, lost or
    went back, and how many pairs of states could be compared."""
    faults = {"doubled": 0, "rows lost": 0, "position lost": 0, "position went back": 0}
    faults["doubled"] = sum(1 for s in states if s.get("doubled") != 0)
    rows = [s["rows"] for s in states if "rows" in s]
    faults["rows lost"] = sum(1 for a, b in zip(rows, rows[1:]) if b < a)
    last, pairs = None, 0
    for state in states:
        if not state.get("hasPosition"):
            if last is not None and state.get("importFinished") == 0:
                faults["position lost"] += 1
            continue
        if last is not None:
            pairs += 1
            # The import goes from new to old, so a later time means it began again.
            faults["position went back"] += state["positionMs"] > last
        last = state["positionMs"]
    return faults, pairs


def judge_resume(v, faults, pairs):
    v.mark("no row doubled after any kill", faults.get("doubled") == 0, faults.get("doubled"))
    if pairs < 2:
        v.not_shown("each start goes on from the saved position", "%d states to compare" % pairs)
        return
    v.mark("rows are never lost between starts", faults["rows lost"] == 0, faults["rows lost"])
    back = faults["position lost"] + faults["position went back"]
    v.mark("each start goes on from the saved position", back == 0, back)


def judge_finished(v, where, unfinished, rounds):
    name = where + ": the work is done to the end after the last start of each round"
    v.mark(name, rounds > 0 and unfinished == 0, "%d of %d rounds not done" % (unfinished, rounds))


def judge_no_old_rows(v, where, check):
    v.mark(where + ": no row is left on the old version", check.get("oldVersion") == 0, check.get("oldVersion"))


def judge_catch_up(v, kind, tally):
    """`tally` counts the starts after a kill, and among them what did not hold."""
    starts = tally["starts"]
    if not starts:
        v.not_shown(kind + ": the catch-up is done after every start", "no start")
        return
    v.mark(kind + ": the catch-up is done after every start", tally["not applied"] == 0, tally["not applied"])
    v.mark(kind + ": the act is wholly there or not at all", tally["part"] == 0, tally["part"])
    name = kind + ": the check fits after every kill in the middle of the catch-up"
    if tally["checked"]:
        v.mark(name, tally["not fitting"] == 0, "%d of %d" % (tally["not fitting"], tally["checked"]))
    else:
        v.not_shown(name, "no kill met it")


# Another app's changes.


def judge_took(v, where, took):
    """A change the store did not take proves nothing."""
    for name, held in took.items():
        if not held:
            v.not_shown(where + ": the change " + name, "the store did not do it")


def judge_no_decision_moved(v, where, shown, reused, check):
    """`reused` is the new message that took the id of one in the bin."""
    entry = shown.get("s%d" % reused, {})
    clean = check.get("notesNotOfTheirRow") == 0 and check.get("decisionsNotApplied") == 0
    v.mark(
        where + ": no decision lands on another message",
        entry.get("places") == {"INBOX"} and entry.get("star") == "0" and clean,
    )


def judge_twins(v, shown, twins, chats):
    def places(ref):
        return shown.get(ref, {}).get("places", set())

    one, two = twins["twins"]
    v.mark("the binned twin is in the bin", places(one) == {"BIN"})
    v.mark("the other twin still shows", places(two) in ({"INBOX"}, {"ARCHIVE"}))
    v.mark("the blocked number is blocked", places(twins["home"]) == {"BLOCKED"})
    v.mark("the other number still shows", places(twins["away"]) in ({"INBOX"}, {"ARCHIVE"}))
    v.mark("the other number has its own chat", chats.get("rows") == 2 and chats.get("same") == 0)


# Search.


def judge_probes(v, found):
    for name, result in found.items():
        if isinstance(result, dict):
            numbers = (result.get("target"), result.get("near"), result.get("complete"))
            v.mark(name + ": finds its message and no near miss", numbers == (1, 0, 1), numbers)


def judge_removed(v, found):
    result = found.get("removed", {})
    v.mark("the removed message is not found", (result.get("target"), result.get("complete")) == (0, 1))


def plan_uses_index(plan):
    """The word match goes by the virtual table's index and reads no table from end to end."""
    return any("VIRTUAL TABLE INDEX" in line for line in plan) and not any(
        line.startswith("SCAN ") and "VIRTUAL TABLE" not in line for line in plan
    )


def judge_search(v, lists):
    v.mark("20 searches were timed", len(lists.get("searchMs", [])) == 20)
    v.mark("the word match goes by the index", plan_uses_index(lists.get("plan", [])))


def judge_word_before(v, files, in_index, found):
    """Before the removal: the way of looking must find the word, or finding nothing later says nothing."""
    result = found.get("removed", {})
    seen = result.get("target") == 1 and any(files.values()) and in_index > 0
    if seen:
        v.mark("the word is found before the removal, by the search and in the index's own form", True)
    else:
        v.not_shown("the word is found before the removal", (result.get("target"), sum(files.values()), in_index))
    return seen


def judge_word_gone(v, files, seen_before, took):
    name = "the app itself left the removed word in no byte of derived.db and its log"
    if not seen_before:
        v.not_shown(name, "the way of looking did not find it before")
    else:
        # A list without the database itself says nothing.
        v.mark(name, "databases/derived.db" in files and not any(files.values()), took)


# Schema versions.


def judge_versions(v, jvm_status, device_output, tests):
    name = "the unit test over every schema file, with its made-up schema without a migration"
    v.mark(name, jvm_status == 0, "gradle ended with %d" % jvm_status if jvm_status else "")
    name = "the same on the device with Android's build of the library"
    if device_output is None:
        v.not_shown(name, "no test APK: build :app:assembleFossDebugAndroidTest")
    else:
        v.mark(name, "OK (%d tests)" % tests in device_output and "FAILURES" not in device_output)


# The way in.


def judge_lists_measured(v, way, during_import):
    """Numbers without a judgement: how long the lists take while an ordinary import runs."""
    name = "the lists are read during an ordinary import, nothing held"
    numbers = (way.get("firstPageMs"), way.get("chatMs"))
    if during_import and None not in numbers:
        v.mark(name, way.get("listed") == way.get("asked"), "first page %d ms, chat %d ms" % numbers)
    else:
        v.not_shown(name, "the import had ended" if not during_import else "no times")


def judge_way_in(v, way, hold, during_import):
    name = "the hold was while an import ran"
    if during_import:
        v.mark(name, hold.get("held") == 1)
    else:
        v.not_shown(name, "the import had ended")
    v.mark("20 saved", way.get("saved") == 20, way.get("saved"))
    v.mark("each save and check under 500 ms", 0 <= way.get("slowestMs", -1) < 500, way.get("slowestMs"))
    v.mark("none waited for the hold", way.get("duringHold") == 20, way.get("duringHold"))
    v.mark(
        "all 20 in the lists at once",
        way.get("listed") == 20 and way.get("heldWhenListed") == 1,
        "listed %s, first page %s ms, chat %s ms, hold still on: %s"
        % (way.get("listed"), way.get("firstPageMs"), way.get("chatMs"), way.get("heldWhenListed")),
    )


def judge_rows_after(v, check, shown, ids):
    v.mark("all 20 have rows afterwards", check.get("messagesWithoutRow") == 0 and all(i in shown for i in ids))


# Lost access.


def judge_access_gone(v, where, gone):
    v.mark(where + ": the app sees that access is gone", gone.get("access") == 0)


def judge_no_row_removed(v, where, before, gone, without):
    rows = [state.get("rows", -1) for state in (before, gone, without)]
    v.mark(where + ": no row removed while access is gone", 0 < rows[0] <= rows[1] <= rows[2], rows)


def judge_given_back(v, where, shown, added, crashes):
    v.mark(where + ": the message of that time is listed", "s%d" % added in shown)
    v.mark(where + ": no crash", crashes == 0, crashes)


def judge_new_threads(v, where, changed, shown):
    """`changed` are the messages, as "s12", to which the store gave another thread while access was gone."""
    v.numbers(where + ": thread ids that changed", len(changed))
    if changed:
        unsorted = sum(shown.get(ref, {}).get("cat", "-") == "-" for ref in changed)
        v.mark(where + ": messages whose thread id changed are listed as sorted", not unsorted, unsorted)


def judge_threads_seen(v, idle):
    """`idle` counts the changed ids of each case with the import ended, where every one of them had a row."""
    if not any(idle):
        v.not_shown("a thread id changed while access was gone", "none did, so nothing is shown of such messages")
