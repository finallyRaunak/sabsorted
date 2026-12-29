# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Every pass mark holds for good numbers and does not hold for the fault it is about."""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import datamarks as marks  # noqa: E402
import datamarks_runs as runs  # noqa: E402


def check(**changed):
    numbers = {name: 0 for name in marks.EQUAL_FAULTS}
    numbers.update(rows=10, messagesInStore=10, fits=1, faults=0, notesWaiting=0, decisionsNotApplied=0)
    numbers.update(notesNotOfTheirRow=0, oldVersion=0, messagesInNoList=0, inBIN=0, inBLOCKED=0)
    numbers.update(messagesWithoutRow=0)
    numbers.update(changed)
    return numbers


def judged(judge, *args):
    """What each mark of one judgement said, by name."""
    verdict = marks.Verdict(out=lambda line: None)
    judge(verdict, *args)
    return {name: state for state, name in verdict.marks}


class Marks(unittest.TestCase):
    def holds(self, judge, *args):
        found = judged(judge, *args)
        self.assertTrue(found and set(found.values()) == {"PASS"}, found)

    def breaks(self, part, judge, *args, state="FAIL"):
        """The mark whose name holds `part` says `state`."""
        found = judged(judge, *args)
        self.assertEqual([state], [said for name, said in found.items() if part in name], found)


class VerdictTest(unittest.TestCase):
    def test_only_shown_marks_pass(self):
        verdict = marks.Verdict(out=lambda line: None)
        self.assertEqual(1, verdict.exit_code())
        verdict.mark("a", True)
        self.assertEqual(0, verdict.exit_code())
        verdict.not_shown("b", "not looked at")
        self.assertEqual(1, verdict.exit_code())

    def test_a_trial_says_so_on_each_mark_line(self):
        said = []
        verdict = marks.Verdict(out=said.append, prefix="TRIAL ")
        verdict.mark("a", True)
        verdict.mark("b", False)
        verdict.not_shown("c", "not looked at")
        self.assertEqual(["TRIAL PASS", "TRIAL FAIL", "TRIAL NOT SHOWN"], [line.split("  ")[0] for line in said])


class CheckMarks(Marks):
    def test_the_check(self):
        self.holds(marks.judge_check, "x", check(), 10)
        for name in marks.EQUAL_FAULTS:
            self.breaks("equal to the store", marks.judge_check, "x", check(**{name: 1}), 10)
        self.breaks("equal to the store", marks.judge_check, "x", check(rows=9), 10)
        self.breaks("equal to the store", marks.judge_check, "x", {}, 10)
        self.breaks("whole check", marks.judge_check, "x", check(fits=0, faults=1), 10)
        self.breaks("what was filled", marks.judge_check, "x", check(rows=0, messagesInStore=0), 10)
        self.breaks("what was filled", marks.judge_check, "x", check(), 0)

    def test_the_app_bringing_itself_up_to_date(self):
        self.holds(marks.brought_up_to_date, "x", 3.0)
        self.breaks("itself", marks.brought_up_to_date, "x", None)


def shown(*lines):
    return marks.parse_listed("\n".join(lines))


BEFORE = (
    "BIN s1 star=0 cat=GENERAL held=-",
    "INBOX s2 star=1 cat=MONEY held=-",
    "SPAM s3 star=0 cat=OFFERS held=SENDER",
    "SPAM s4 star=0 cat=OFFERS held=-",
    "INBOX s5 star=0 cat=ORDERS held=-",
)
CHOSEN = ["BIN s1", "STAR s2", "CORRECT_ONE s5"]


def snap(lines, digest="d", everything="e", **numbers):
    return check(**numbers), shown(*lines), {"decisions": digest, "everything": everything}


def after(changes, **more):
    lines = [changes.get(line.split()[1], line) for line in BEFORE]
    return snap([line for line in lines if line], **more)


class DecisionMarks(Marks):
    def judge(self, part, later, lost=False):
        self.breaks(part, marks.judge_decisions, "x", snap(BEFORE), later, CHOSEN, lost)

    def test_the_same_after_as_before_holds(self):
        self.holds(marks.judge_decisions, "x", snap(BEFORE), snap(BEFORE), CHOSEN, False)

    def test_a_note_that_came_loose(self):
        self.judge("came loose", snap(BEFORE, notesWaiting=1))

    def test_a_decision_gone_or_on_another_message(self):
        self.judge("is there", snap(BEFORE, digest="other"))
        self.judge("is there", snap(BEFORE, digest=None))

    def test_a_decision_not_applied(self):
        self.judge("is applied", snap(BEFORE, decisionsNotApplied=1))

    def test_a_decided_message_out_of_its_list_or_without_its_star_or_category(self):
        self.judge("decided message", after({"s1": "INBOX s1 star=0 cat=GENERAL held=-"}))
        self.judge("decided message", after({"s2": "INBOX s2 star=0 cat=MONEY held=-"}))
        self.judge("decided message", after({"s5": "INBOX s5 star=0 cat=GENERAL held=-"}))
        self.judge("decided message", after({"s2": None}))

    def test_no_decided_message_named_is_not_shown(self):
        self.breaks(
            "decided message", marks.judge_decisions, "x", snap(BEFORE), snap(BEFORE), [], False, state="NOT SHOWN"
        )

    def test_only_a_rules_hold_may_go_and_only_when_the_index_was_lost(self):
        freed = after({"s3": "INBOX s3 star=0 cat=OFFERS held=-"})
        self.holds(marks.judge_decisions, "x", snap(BEFORE), freed, CHOSEN, True)
        self.judge("no message moved", freed)
        self.judge("no message moved", after({"s4": "INBOX s4 star=0 cat=OFFERS held=-"}), lost=True)
        self.judge("no message moved", after({"s3": "BIN s3 star=0 cat=OFFERS held=-"}), lost=True)

    def test_what_showed_and_is_hidden(self):
        self.judge("hidden", after({"s5": "SPAM s5 star=0 cat=ORDERS held=-"}), lost=True)

    def test_user_db_touched(self):
        self.holds(marks.judge_user_untouched, "x", snap(BEFORE), snap(BEFORE))
        self.breaks("user.db", marks.judge_user_untouched, "x", snap(BEFORE), snap(BEFORE, everything="f"))
        self.breaks("user.db", marks.judge_user_untouched, "x", snap(BEFORE, everything=None), snap(BEFORE))


class DamageMarks(Marks):
    def test_the_loss_noticed(self):
        self.holds(marks.judge_noticed, "x", 0, 5)
        self.holds(marks.judge_noticed, "x", 5, 9)
        self.breaks("noticed", marks.judge_noticed, "x", 5, 5, state="NOT SHOWN")
        self.breaks("noticed", marks.judge_noticed, "x", 0, 0, state="NOT SHOWN")

    def test_set_aside(self):
        self.holds(marks.judge_set_aside, "x", "a", "a", 0, 5, "1")
        self.breaks("byte for byte", marks.judge_set_aside, "x", "a", "b", 0, 5, "1")
        self.breaks("byte for byte", marks.judge_set_aside, "x", None, None, 0, 5, "1")
        self.breaks("told anew", marks.judge_set_aside, "x", "a", "a", 5, 5, "2")
        self.breaks("told anew", marks.judge_set_aside, "x", "a", "a", 0, 0, "1")
        self.breaks("set aside", marks.judge_set_aside, "x", "a", "a", 0, 5, [], state="NOT SHOWN")

    def test_all_show_and_a_new_decision(self):
        self.holds(marks.judge_all_show, "x", check())
        for name in ("messagesInNoList", "inBIN", "inBLOCKED"):
            self.breaks("all messages", marks.judge_all_show, "x", check(**{name: 1}))
        good = {"done": 13, "failed": 0, "missing": 0}
        self.holds(marks.judge_new_decision, "x", good, check())
        for bad in ({"done": 0}, {"failed": 1}, {"missing": 1}):
            self.breaks("new decision", marks.judge_new_decision, "x", {**good, **bad}, check())
        self.breaks("new decision", marks.judge_new_decision, "x", good, check(decisionsNotApplied=1))


class MemoryMarks(Marks):
    def test_memory(self):
        self.holds(marks.judge_memory, 10, [5] * 8)
        self.breaks("last quarter", marks.judge_memory, 10, [5, 5, 5, 5, 5, 5, 7, 7])
        self.breaks("last quarter", marks.judge_memory, 10, [5] * 7, state="NOT SHOWN")
        self.holds(marks.judge_peaks, {1: 10, 5: 13}, (1, 5))
        self.breaks("peak", marks.judge_peaks, {1: 10, 5: 14}, (1, 5))
        self.breaks("peak", marks.judge_peaks, {1: 10, 5: None}, (1, 5), state="NOT SHOWN")

    def test_the_big_text(self):
        self.holds(marks.judge_big_text, 10, 1)
        self.breaks("3 MB", marks.judge_big_text, 10, 0)
        self.breaks("3 MB", marks.judge_big_text, 10, 2)
        self.breaks("3 MB", marks.judge_big_text, 10, None, state="NOT SHOWN")


def state(rows, position=None, **more):
    return {"rows": rows, "doubled": 0, "importFinished": 0, "hasPosition": position is not None,
            "positionMs": position or -1, **more}


class KillMarks(Marks):
    def resume(self, *states):
        def judge(v):
            runs.judge_resume(v, *runs.resume_faults(list(states)))

        return judge

    def test_enough_kills_that_met_the_work(self):
        self.holds(runs.judge_hits, "x", 25, 90, 25)
        self.breaks("met the work", runs.judge_hits, "x", 24, 90, 25, state="NOT SHOWN")

    def test_an_import_that_goes_on(self):
        self.holds(self.resume(state(0), state(5, 90), state(9, 60), state(9, 60), state(12, 10)))

    def test_each_way_of_not_going_on(self):
        good = (state(5, 90), state(9, 60), state(12, 30))
        self.breaks("doubled", self.resume(*good, state(13, 20, doubled=1)))
        self.breaks("never lost", self.resume(*good, state(11, 20)))
        self.breaks("saved position", self.resume(*good, state(12, 80)))
        self.breaks("saved position", self.resume(*good, state(12)))
        # A clock near 1970 gives times below zero, which are places like any other.
        self.breaks("saved position", self.resume(state(5, -90), state(9, -120), state(9, -50)))

    def test_too_few_states_are_not_shown(self):
        self.breaks("saved position", self.resume(state(5, 90), state(9, 60)), state="NOT SHOWN")

    def test_finished_and_rebuilt(self):
        self.holds(runs.judge_finished, "x", 0, 2)
        self.breaks("to the end", runs.judge_finished, "x", 1, 2)
        self.breaks("to the end", runs.judge_finished, "x", 0, 0)
        self.holds(runs.judge_no_old_rows, "x", check())
        self.breaks("old version", runs.judge_no_old_rows, "x", check(oldVersion=1))

    def test_the_catch_up(self):
        good = {"starts": 30, "not applied": 0, "part": 0, "checked": 25, "not fitting": 0}
        self.holds(runs.judge_catch_up, "x", good)
        self.breaks("after every start", runs.judge_catch_up, "x", {**good, "not applied": 1})
        self.breaks("wholly", runs.judge_catch_up, "x", {**good, "part": 1})
        self.breaks("check fits", runs.judge_catch_up, "x", {**good, "not fitting": 1})
        self.breaks("check fits", runs.judge_catch_up, "x", {**good, "checked": 0}, state="NOT SHOWN")
        self.breaks("every start", runs.judge_catch_up, "x", {**good, "starts": 0}, state="NOT SHOWN")


class ChangeMarks(Marks):
    def test_a_change_the_store_did_not_take(self):
        self.assertEqual({}, judged(runs.judge_took, "x", {"box": True}))
        self.breaks("box", runs.judge_took, "x", {"box": False}, state="NOT SHOWN")

    def test_a_decision_on_the_message_that_took_the_id(self):
        clean = shown("INBOX s9 star=0 cat=GENERAL held=-")
        self.holds(runs.judge_no_decision_moved, "x", clean, 9, check())
        for line in ("BIN s9 star=0 cat=GENERAL held=-", "INBOX s9 star=1 cat=GENERAL held=-"):
            self.breaks("another", runs.judge_no_decision_moved, "x", shown(line), 9, check())
        self.breaks("another", runs.judge_no_decision_moved, "x", {}, 9, check())
        self.breaks("another", runs.judge_no_decision_moved, "x", clean, 9, check(notesNotOfTheirRow=1))

    def test_twins(self):
        twins = {"twins": ["s1", "s2"], "home": "s3", "away": "s4"}
        places = {"s1": "BIN", "s2": "INBOX", "s3": "BLOCKED", "s4": "INBOX"}

        def listed(**changed):
            return shown(*["%s %s star=0 cat=X held=-" % (at, ref) for ref, at in {**places, **changed}.items()])

        own = {"rows": 2, "same": 0}
        self.holds(runs.judge_twins, listed(), twins, own)
        self.breaks("binned twin", runs.judge_twins, listed(s1="INBOX"), twins, own)
        self.breaks("other twin", runs.judge_twins, listed(s2="BIN"), twins, own)
        self.breaks("blocked number", runs.judge_twins, listed(s3="INBOX"), twins, own)
        self.breaks("other number still", runs.judge_twins, listed(s4="BLOCKED"), twins, own)
        self.breaks("own chat", runs.judge_twins, listed(), twins, {"rows": 2, "same": 1})


class SearchMarks(Marks):
    def test_probes(self):
        good = {"target": 1, "near": 0, "complete": 1}
        self.holds(runs.judge_probes, {"a": good, "ms": 3})
        for bad in ({"target": 0}, {"near": 1}, {"complete": 0}):
            self.breaks("a:", runs.judge_probes, {"a": {**good, **bad}})
        self.holds(runs.judge_removed, {"removed": {"target": 0, "complete": 1}})
        self.breaks("removed", runs.judge_removed, {"removed": {"target": 1, "complete": 1}})
        self.breaks("removed", runs.judge_removed, {})

    def test_the_plan_and_the_times(self):
        plan = ["SEARCH m USING INDEX i (a<?)", "SCAN search_index VIRTUAL TABLE INDEX 5:"]
        self.holds(runs.judge_search, {"searchMs": [1] * 20, "plan": plan})
        self.breaks("20 searches", runs.judge_search, {"searchMs": [1] * 19, "plan": plan})
        for bad in (plan + ["SCAN m"], ["SEARCH m USING INDEX i"], []):
            self.breaks("by the index", runs.judge_search, {"searchMs": [1] * 20, "plan": bad})

    def test_the_word_is_found_before_it_is_looked_for_after(self):
        files = {"databases/derived.db": 1, "databases/derived.db-wal": 0}
        found = {"removed": {"target": 1}}
        self.holds(runs.judge_word_before, files, 1, found)
        for args in (({"databases/derived.db": 0}, 1, found), (files, 0, found), (files, 1, {})):
            self.breaks("found before", runs.judge_word_before, *args, state="NOT SHOWN")

    def test_the_word_gone(self):
        gone = {"databases/derived.db": 0, "databases/derived.db-wal": 0}
        self.holds(runs.judge_word_gone, gone, True, "1 s")
        self.breaks("no byte", runs.judge_word_gone, {**gone, "databases/derived.db-wal": 1}, True, "")
        self.breaks("no byte", runs.judge_word_gone, {}, True, "")
        self.breaks("no byte", runs.judge_word_gone, gone, False, "", state="NOT SHOWN")


class ThreadMarks(Marks):
    def test_the_messages_of_a_new_thread_show_as_sorted(self):
        def listed(cat):
            return marks.parse_listed("INBOX s1 star=0 cat=%s held=-" % cat)

        self.holds(runs.judge_new_threads, "x", {"s1"}, listed("MONEY"))
        self.breaks("listed as sorted", runs.judge_new_threads, "x", {"s1"}, listed("-"))
        self.breaks("listed as sorted", runs.judge_new_threads, "x", {"s2"}, listed("MONEY"))
        self.assertEqual({}, judged(runs.judge_new_threads, "x", set(), listed("MONEY")))

    def test_a_run_in_which_no_thread_id_changed_shows_nothing_of_them(self):
        self.assertEqual({}, judged(runs.judge_threads_seen, [0, 8]))
        self.breaks("a thread id changed", runs.judge_threads_seen, [0, 0], state="NOT SHOWN")


class OtherMarks(Marks):
    def test_schema_versions(self):
        self.holds(runs.judge_versions, 0, "..\nOK (2 tests)", 2)
        self.breaks("unit test", runs.judge_versions, 1, "OK (2 tests)", 2)
        for output in ("FAILURES!!!\nTests run: 2", "OK (1 test)", ""):
            self.breaks("on the device", runs.judge_versions, 0, output, 2)
        self.breaks("on the device", runs.judge_versions, 0, None, 2, state="NOT SHOWN")

    def test_lists_during_an_import(self):
        way = {"asked": 20, "listed": 20, "firstPageMs": 5000, "chatMs": 9}
        self.holds(runs.judge_lists_measured, way, True)
        self.breaks("lists", runs.judge_lists_measured, {**way, "listed": 19}, True)
        self.breaks("lists", runs.judge_lists_measured, way, False, state="NOT SHOWN")
        self.breaks("lists", runs.judge_lists_measured, {}, True, state="NOT SHOWN")

    def test_the_way_in(self):
        way = {"saved": 20, "slowestMs": 60, "duringHold": 20, "listed": 20, "heldWhenListed": 1}
        held = {"held": 1}
        self.holds(runs.judge_way_in, way, held, True)
        for part, bad in (
            ("20 saved", {"saved": 19}),
            ("500 ms", {"slowestMs": 500}),
            ("500 ms", {"slowestMs": -1}),
            ("none waited", {"duringHold": 19}),
            ("at once", {"listed": 19}),
            ("at once", {"heldWhenListed": 0}),
        ):
            self.breaks(part, runs.judge_way_in, {**way, **bad}, held, True)
        self.breaks("while an import", runs.judge_way_in, way, {"held": 0}, True)
        self.breaks("while an import", runs.judge_way_in, way, held, False, state="NOT SHOWN")
        self.holds(runs.judge_rows_after, check(), {"s1": {}}, ["s1"])
        self.breaks("rows", runs.judge_rows_after, check(messagesWithoutRow=1), {"s1": {}}, ["s1"])
        self.breaks("rows", runs.judge_rows_after, check(), {}, ["s1"])

    def test_lost_access(self):
        self.holds(runs.judge_access_gone, "x", {"access": 0})
        self.breaks("access is gone", runs.judge_access_gone, "x", {"access": 1})

        def rows(a, b, c):
            return runs.judge_no_row_removed, "x", {"rows": a}, {"rows": b}, {"rows": c}

        self.holds(*rows(5, 6, 6))
        for bad in (rows(5, 4, 4), rows(5, 6, 5), rows(0, 0, 0)):
            self.breaks("no row removed", *bad)
        self.holds(runs.judge_given_back, "x", {"s4": {}}, 4, 0)
        self.breaks("is listed", runs.judge_given_back, "x", {}, 4, 0)
        self.breaks("crash", runs.judge_given_back, "x", {"s4": {}}, 4, 1)


if __name__ == "__main__":
    unittest.main()
