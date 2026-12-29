# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import data  # noqa: E402
import databench  # noqa: E402
import datakills  # noqa: E402
import datamore  # noqa: E402
import labkit  # noqa: E402


def check(**changed):
    numbers = {name: 0 for name in databench.EQUAL_FAULTS}
    numbers.update(rows=10, messagesInStore=10, fits=1, faults=0)
    numbers.update(changed)
    return numbers


class JudgingTest(unittest.TestCase):
    def test_clean_numbers_are_equal_to_the_store_and_fit(self):
        self.assertTrue(databench.equal_to_store(check()))
        self.assertTrue(databench.fits(check()))

    def test_each_kind_of_difference_is_not_equal(self):
        for name in databench.EQUAL_FAULTS:
            self.assertFalse(databench.equal_to_store(check(**{name: 1})), name)
        self.assertFalse(databench.equal_to_store(check(rows=9)))

    def test_numbers_that_are_not_there_count_against(self):
        self.assertFalse(databench.equal_to_store({}))
        self.assertFalse(databench.fits({}))
        missing = check()
        del missing["unread"]
        self.assertFalse(databench.equal_to_store(missing))

    def test_only_shown_marks_pass(self):
        verdict = databench.Verdict(out=lambda line: None)
        self.assertEqual(1, verdict.exit_code())
        verdict.mark("a", True)
        self.assertEqual(0, verdict.exit_code())
        verdict.not_shown("b", "not looked at")
        self.assertEqual(1, verdict.exit_code())

    def test_a_failed_mark_fails(self):
        verdict = databench.Verdict(out=lambda line: None)
        verdict.mark("a", False)
        self.assertEqual(1, verdict.exit_code())

    def test_hidden_is_what_showed_and_no_longer_does(self):
        before = databench.parse_listed("INBOX s1\nARCHIVE s2\nSPAM s3\nINBOX s4\n")
        after = databench.parse_listed("ARCHIVE s1\nSPAM s2\nSPAM s3\n")
        self.assertEqual(["s2", "s4"], databench.hidden(before, after))

    def test_quarters_need_enough_samples(self):
        self.assertIsNone(data.quarters([1] * 7))
        self.assertEqual((4, 8), data.quarters([1, 2, 3, 4, 5, 6, 7, 8]))


class KillTest(unittest.TestCase):
    def test_kills_count_once_a_later_run_finds_the_work_unfinished(self):
        kills = datakills.Kills()
        kills.killed()
        kills.killed()
        self.assertEqual(0, kills.counted)
        kills.seen(True)
        self.assertEqual(2, kills.counted)

    def test_a_kill_after_the_end_does_not_count(self):
        kills = datakills.Kills()
        kills.killed()
        kills.seen(False)
        kills.seen(True)
        self.assertEqual(0, kills.counted)

    def test_an_import_that_began_again_is_seen(self):
        states = [{"positionMs": -1}, {"positionMs": 50}, {"positionMs": 40}]
        self.assertTrue(datakills.never_rises(states, "positionMs"))
        self.assertFalse(datakills.never_rises(states + [{"positionMs": 90}], "positionMs"))
        self.assertFalse(datakills.never_falls([{"rows": 5}, {"rows": 4}], "rows"))

    def test_an_act_is_whole_nothing_or_part(self):
        none = {"bigMarked": 0, "bigBlocked": 0}
        self.assertEqual("nothing", datakills.act_outcome(none, none, "spam-chat", 100))
        self.assertEqual("whole", datakills.act_outcome(none, {**none, "bigMarked": 100}, "spam-chat", 100))
        self.assertEqual("part", datakills.act_outcome(none, {**none, "bigMarked": 60}, "spam-chat", 100))
        self.assertEqual("whole", datakills.act_outcome({**none, "bigBlocked": 1}, none, "block", 100))


class SearchTest(unittest.TestCase):
    def test_the_plan_must_name_the_index_and_read_no_table_through(self):
        good = ["SEARCH m USING INDEX i (a<?)", "SCAN search_index VIRTUAL TABLE INDEX 5:"]
        self.assertTrue(datamore.plan_uses_index(good))
        self.assertFalse(datamore.plan_uses_index(good + ["SCAN m"]))
        self.assertFalse(datamore.plan_uses_index(["SEARCH m USING INDEX i"]))
        self.assertFalse(datamore.plan_uses_index([]))


class ProofTest(unittest.TestCase):
    def test_there_is_one_proof_for_each_number(self):
        self.assertEqual(["P%d" % n for n in range(1, 13)], sorted(data.PROOFS, key=lambda name: int(name[1:])))

    def test_a_phone_is_refused_before_anything_is_sent_to_it(self):
        sent = []
        with self.assertRaises(labkit.Refused):
            labkit.Device("R5CT000000", runner=lambda args, timeout=60: sent.append(args))
        self.assertEqual([], sent)


if __name__ == "__main__":
    unittest.main()
