# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import data  # noqa: E402
import databench  # noqa: E402
import datakills  # noqa: E402
import datamarks  # noqa: E402
import labkit  # noqa: E402


class FakeDevice:
    """Answers each shell command from a list; an exception in the list is raised."""

    def __init__(self, *answers):
        self.answers = list(answers)
        self.sent = []

    def shell(self, command, timeout=60):
        self.sent.append(command)
        answer = self.answers.pop(0)
        if isinstance(answer, Exception):
            raise answer
        return answer


def bench(*answers, clock=lambda: 1_000.0):
    device = FakeDevice(*answers)
    verdict = datamarks.Verdict(out=lambda line: None)
    return databench.Bench(device, verdict, 1, sleep=lambda seconds: None, clock=clock), device


LOST = labkit.LabError("adb ended with status 255")


class ReadTest(unittest.TestCase):
    def test_a_read_is_tried_again_when_the_connection_failed(self):
        tried, device = bench(LOST, LOST, "7\n")
        self.assertEqual("7\n", tried.ask("cat x"))
        self.assertEqual(3, len(device.sent))

    def test_and_only_a_few_times_and_only_for_that(self):
        tried, device = bench(*[LOST] * 4)
        with self.assertRaises(labkit.LabError):
            tried.ask("cat x")
        self.assertEqual(4, len(device.sent))
        tried, device = bench(labkit.LabError("adb ended with status 1"), "no")
        with self.assertRaises(labkit.LabError):
            tried.ask("cat x")
        self.assertEqual(1, len(device.sent))

    def test_what_changes_something_is_sent_once(self):
        tried, device = bench(LOST, "")
        with self.assertRaises(labkit.LabError):
            tried.run_as("rm x")
        self.assertEqual(1, len(device.sent))

    def test_a_failed_query_is_not_an_empty_store(self):
        self.assertEqual(0, bench("No result found.\n")[0].highest("sms"))
        self.assertEqual(9, bench("Row: 0 _id=9\nRow: 1 _id=4\n")[0].highest("sms"))
        for output in ("", "Error while accessing provider:sms\n"):
            with self.assertRaises(labkit.LabError):
                bench(output)[0].highest("sms")


class ContentTest(unittest.TestCase):
    def test_a_shell_that_is_refused_goes_as_root(self):
        for answer, rooted, words in (("No result found.", True, "content"), ("Permission Denial", True, "su 0 content")):
            tried, _ = bench(answer)
            tried.rooted = rooted
            tried.find_reader()
            self.assertEqual(words, tried.reader)
        tried, _ = bench("Permission Denial")
        tried.rooted = False
        with self.assertRaises(labkit.LabError):
            tried.find_reader()


class ClockTest(unittest.TestCase):
    def test_a_clock_near_1970_is_set_where_there_is_root(self):
        tried, device = bench("5\n", "", "1000\n")
        tried.rooted = True
        tried.set_clock()
        self.assertIn("su 0 toybox date -u @1000", device.sent)

    def test_a_clock_that_stays_off_is_refused(self):
        for rooted, answers in ((True, ("5\n", "", "5\n")), (False, ("5\n",))):
            tried, _ = bench(*answers)
            tried.rooted = rooted
            with self.assertRaises(labkit.LabError):
                tried.set_clock()

    def test_a_right_clock_is_left_alone(self):
        tried, device = bench("990\n")
        tried.set_clock()
        self.assertEqual(1, len(device.sent))


class KillTest(unittest.TestCase):
    def test_what_a_kill_met(self):
        unfinished = {"importFinished": 0, "stale": 4}
        self.assertEqual("work", datakills.met("import", {"rows": 0}, {"rows": 5}, unfinished))
        self.assertEqual("early", datakills.met("import", {"rows": 5}, {"rows": 5}, unfinished))
        self.assertEqual("early", datakills.met("import", None, None, unfinished))
        self.assertEqual("finished", datakills.met("import", None, None, {"importFinished": 1}))
        self.assertEqual("work", datakills.met("rebuild", {"stale": 9}, {"stale": 4}, unfinished))
        self.assertEqual("early", datakills.met("rebuild", {"stale": 9}, {"stale": 9}, unfinished))
        self.assertEqual("finished", datakills.met("rebuild", None, None, {"stale": 0}))

    def test_the_delay_moves_towards_the_work(self):
        self.assertGreater(datakills.next_delay(1.0, "early"), 1.0)
        self.assertLess(datakills.next_delay(1.0, "finished"), 1.0)
        self.assertEqual(1.0, datakills.next_delay(1.0, "work"))

    def test_a_catch_up_is_met_between_the_save_and_its_end(self):
        start = {"lastChange": 3, "applied": 3}
        self.assertEqual("early", datakills.act_met(start, start))
        self.assertEqual("work", datakills.act_met(start, {"lastChange": 4, "applied": 3}))
        self.assertEqual("finished", datakills.act_met(start, {"lastChange": 4, "applied": 4}))

    def test_an_act_is_whole_nothing_or_part(self):
        none = {"bigMarked": 0, "bigBlocked": 0}
        self.assertEqual("nothing", datakills.act_outcome(none, none, "spam-chat", 100))
        self.assertEqual("whole", datakills.act_outcome(none, {**none, "bigMarked": 100}, "spam-chat", 100))
        self.assertEqual("part", datakills.act_outcome(none, {**none, "bigMarked": 60}, "spam-chat", 100))
        self.assertEqual("whole", datakills.act_outcome({**none, "bigBlocked": 1}, none, "block", 100))


class ChatTest(unittest.TestCase):
    def test_chats_that_hold_nothing_were_not_opened(self):
        for took, code in (((1, 9), 0), ((0, 9), 1), ((1, 0), 1), ((2, 9), 1)):
            tried, _ = bench()
            tried.run = lambda *a, **k: {"oldChatMessages": took[0], "newestChatMessages": took[1]}
            data.open_chats(tried, "s1", "x")
            self.assertEqual(code, tried.verdict.exit_code(), took)


class DamageTest(unittest.TestCase):
    def test_noise_goes_over_the_one_block_and_the_file_keeps_its_length(self):
        for how, root, size, at in (("header overwritten", 1, 100, 0), ("a middle page overwritten", 2, 4096, 4096)):
            with tempfile.TemporaryDirectory() as folder:
                path = Path(folder) / "x.db"
                path.write_bytes(bytes(3 * 4096))
                tried, _ = bench()
                tried.run_as = lambda command: subprocess.run(command, shell=True, check=True, capture_output=True)
                data.damage(tried, str(path), how, root)
                after = path.read_bytes()
                self.assertEqual(3 * 4096, len(after))
                self.assertEqual(bytes(at), after[:at])
                self.assertNotEqual(bytes(size), after[at : at + size])
                self.assertEqual(bytes(3 * 4096 - at - size), after[at + size :])
                self.assertEqual([path], list(Path(folder).iterdir()))


class SettleTest(unittest.TestCase):
    def test_behind_in_the_same_numbers_for_long_ends_the_wait(self):
        now = [0.0]

        def pass_time(seconds):
            now[0] += 60

        verdict = datamarks.Verdict(out=lambda line: None)
        tried = databench.Bench(FakeDevice(), verdict, 1, sleep=pass_time, clock=lambda: now[0])
        tried.run = lambda *a, **k: {"threadDiffers": 3, "ms": now[0]}
        self.assertIsNone(tried.settle(3600, "x"))
        self.assertLess(now[0], 600)


class ProofTest(unittest.TestCase):
    def test_each_proof_has_a_name_of_its_own(self):
        self.assertEqual(12, len(set(data.PROOFS.values())))

    def test_a_phone_is_refused_before_anything_is_sent_to_it(self):
        sent = []
        with self.assertRaises(labkit.Refused):
            labkit.Device("R5CT000000", runner=lambda args, timeout=60: sent.append(args))
        self.assertEqual([], sent)


if __name__ == "__main__":
    unittest.main()
