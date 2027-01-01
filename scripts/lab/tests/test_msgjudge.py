"""Each test of the first six classes is of made-up data that the marks once took for a pass."""

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import msgjudge  # noqa: E402
import msgmarks  # noqa: E402
import msgrun  # noqa: E402


def sent_send(**over):
    found = {"radio": 1, "parts": 1, "state": "SENT", "sends": 1, "places": 1, "rows": 1, "cut": []}
    return dict(found, **over)


class CountedMessageTest(unittest.TestCase):
    """C1."""

    def test_the_summary_does_not_excuse_a_message_that_had_no_post(self):
        # One message was posted and then gave way to the summary, which counts it alone. Another never
        # had a post.
        found = msgmarks.census([1, 2], {10: 1, 11: 2}, posted={10}, listed=set(), counted=1)

        self.assertEqual([1, 2], found["silent"])

    def test_as_many_not_listed_as_the_summary_counts_is_told(self):
        found = msgmarks.census([1, 2], {10: 1, 11: 2}, posted={10, 11}, listed={11}, counted=1)

        self.assertEqual([], found["silent"])


class MessageThatNeverCameTest(unittest.TestCase):
    """C2."""

    NOTHING = {"look_ups_or_inserts": 0, "held": 0, "alerts": 0}

    def test_no_notice_at_all_shows_nothing(self):
        self.assertIsNone(msgjudge.other_app_notice(self.NOTHING, rows_after=0))
        self.assertIs(True, msgjudge.other_app_notice(self.NOTHING, rows_after=1))
        self.assertIs(False, msgjudge.other_app_notice(self.NOTHING, rows_after=2))

    def test_a_message_that_is_nowhere_after_a_permission_is_back_is_a_fail(self):
        result = {"crashes": 0, "goes_on": True, "rows_after": 0, "cut": []}

        self.assertIs(False, msgjudge.withdrawn_message(result))
        self.assertIs(True, msgjudge.withdrawn_message(dict(result, rows_after=1)))


class SentByItselfTest(unittest.TestCase):
    """C3."""

    BASE = {"crashes": 0, "goes_on": True, "radio_away": 0, "radio_after": 0, "places": 1, "rows_while_away": 0,
            "cut": [], "answered": True}

    def test_a_send_that_goes_by_itself_once_all_is_back_is_a_fail(self):
        self.assertIs(True, msgjudge.withdrawn_send(self.BASE, "role"))
        self.assertIs(False, msgjudge.withdrawn_send(dict(self.BASE, radio_after=1), "role"))

    def test_a_text_that_is_gone_is_a_fail(self):
        self.assertIs(False, msgjudge.withdrawn_send(dict(self.BASE, places=0), "sms permission"))

    def test_a_script_command_that_never_ran_shows_nothing(self):
        self.assertIsNone(msgjudge.withdrawn_send(dict(self.BASE, places=0, answered=False), "sms permission"))


class MarkerPathsTest(unittest.TestCase):
    """C5."""

    RAN = {"calls": {"receive": 3, "send": 3, "picture": 3}, "picture_requests": 1, "send_state": "SENT",
           "fetched": 1}

    def test_a_path_that_never_ran_shows_nothing(self):
        self.assertEqual([], msgjudge.paths_missing(self.RAN))
        self.assertEqual(["picture_requests"], msgjudge.paths_missing(dict(self.RAN, picture_requests=0)))
        self.assertEqual(["calls of send"],
                         msgjudge.paths_missing(dict(self.RAN, calls=dict(self.RAN["calls"], send=0))))

    def test_an_error_that_was_not_forced_is_not_a_pass(self):
        clean = {"leaked": False, "unproven": False}

        self.assertIsNone(msgjudge.marker(clean, rule_met=False))
        self.assertIs(True, msgjudge.marker(clean, rule_met=True))


class LateDoubleTest(unittest.TestCase):
    """I1."""

    def test_a_double_that_comes_after_the_first_clean_look_is_seen(self):
        looks = iter([{"doubled": []}, {"doubled": [1]}])
        now = [0]

        def sleep(seconds):
            now[0] += seconds

        found = msgmarks.settled(lambda: next(looks), lambda f: not f["doubled"], seconds=30, quiet=10,
                                 clock=lambda: now[0], sleep=sleep)

        self.assertEqual([1], found["doubled"])
        self.assertEqual(10, now[0])


class DoublesAndEmptyMessagesTest(unittest.TestCase):
    """I3."""

    def test_two_sends_of_one_tap_are_a_fail(self):
        self.assertTrue(msgjudge.send_right(sent_send()))
        self.assertFalse(msgjudge.send_right(sent_send(sends=2)))

    def test_a_text_that_was_typed_and_is_nowhere_is_a_fail(self):
        nowhere = sent_send(radio=0, radio_own=0, state=None, sends=0, places=0)
        self.assertIs(False, msgjudge.send_death(nowhere, fired=True, typed=True))
        self.assertIsNone(msgjudge.send_death(nowhere, fired=True, typed=False))
        self.assertIs(True, msgjudge.send_death(sent_send(), fired=True, typed=True))
        self.assertIsNone(msgjudge.send_death(sent_send(), fired=False, typed=True))
        self.assertIs(False, msgjudge.send_death(sent_send(sends=2), fired=True, typed=False))

    def test_a_message_cut_short_is_a_fail(self):
        self.assertFalse(msgjudge.send_right(sent_send(cut=[1])))
        self.assertEqual([1], msgmarks.cut({10: (1, 22)}, {1: 374}))
        self.assertEqual([], msgmarks.cut({10: (1, 374), 11: (2, 5)}, {1: 374}))

    def test_two_sent_picture_rows_are_a_fail(self):
        found = {"requests": [1], "content": [True], "state": "SENT", "sends": 1, "drafts": 0, "rows_sent": 1}

        self.assertTrue(msgjudge.picture_send_right(found))
        self.assertFalse(msgjudge.picture_send_right(dict(found, content=[False])))
        self.assertFalse(msgjudge.picture_send_right(dict(found, rows_sent=2)))
        self.assertFalse(msgjudge.picture_send_right(dict(found, sends=2)))
        self.assertFalse(msgjudge.picture_send_right(dict(found, rows_sent=0)))

    def test_a_row_without_its_parts_is_not_whole(self):
        expected = [("image/png", 70), ("text/plain", 34)]

        self.assertFalse(msgjudge.whole([], expected))
        self.assertFalse(msgjudge.whole([("text/plain", 34), ("image/png", 0)], expected))
        self.assertTrue(msgjudge.whole([("application/smil", 9), ("text/plain", 34), ("image/png", 70)], expected))


class SendTest(unittest.TestCase):
    def test_a_request_of_another_shows_nothing(self):
        log = "\n".join(
            (
                "D RILJ    : [1]> SEND_SMS [PHONE0]",
                "D RIL_ImsSms: sendText",
                "D RILJ    : [2]> SEND_SMS_EXPECT_MORE [PHONE0]",
                "D RILJ    : [3]> SEND_SMS [PHONE0]",
                "D RILJ    : [4]> SEND_SMS [PHONE0]",
            )
        )

        self.assertEqual((4, 2), (msgmarks.radio_sends(log), msgmarks.app_sends(log)))
        self.assertIsNone(msgjudge.send_right(sent_send(radio=2, radio_own=1)))
        self.assertTrue(msgjudge.send_right(sent_send(radio_own=1)))

    def test_sent_needs_every_part(self):
        self.assertFalse(msgjudge.send_right(sent_send(parts=3, radio=1)))
        self.assertTrue(msgjudge.send_right(sent_send(parts=3, radio=3)))

    def test_sending_is_never_a_pass_and_needs_the_job_that_ends_the_wait(self):
        waiting = sent_send(radio=0, state="SENDING")

        self.assertFalse(msgjudge.send_right(waiting))
        self.assertIsNone(msgjudge.send_right(dict(waiting, result_wait=True)))
        # Handed over, and the process ended before all of what Android tells of it was written.
        self.assertIsNone(msgjudge.send_right(dict(waiting, result_wait=True, radio=1)))
        self.assertFalse(msgjudge.send_right(dict(waiting, radio=1)))
        self.assertFalse(msgjudge.send_right(dict(waiting, result_wait=True, radio=2)))


    def test_a_place_that_cannot_be_read_shows_nothing(self):
        self.assertIsNone(msgjudge.send_right(sent_send(places=None)))


class BurstTest(unittest.TestCase):
    GOOD = {"clean": True, "codes": 6, "on_codes_channel": 6, "sounded": 6, "covered": True, "crashes": 0,
            "median": 500, "plain_median": 200}

    def test_the_marks(self):
        self.assertIs(True, msgjudge.burst(self.GOOD))
        self.assertIsNone(msgjudge.burst(dict(self.GOOD, sounded=1)))
        self.assertIsNone(msgjudge.burst(dict(self.GOOD, covered=False)))
        self.assertIsNone(msgjudge.burst(dict(self.GOOD, plain_median=None)))
        self.assertIs(False, msgjudge.burst(dict(self.GOOD, median=1300)))
        self.assertIs(False, msgjudge.burst(dict(self.GOOD, clean=False, covered=False)))

    def test_a_plain_burst_has_nothing_to_compare_with(self):
        plain = {k: v for k, v in self.GOOD.items() if k != "plain_median"}

        self.assertIs(True, msgjudge.burst(plain))


class LogTest(unittest.TestCase):
    LINES = "\n".join(
        (
            "01-01 00:00:00.000 10140  1701  2067 W ArrayMap: key zq7",
            "01-01 00:00:00.000  2000  1800  1800 D Shell   : zq7",
            "01-01 00:00:00.000 u0_a179  1900  1900 I Ours: nothing",
        )
    )

    def test_any_line_fails_but_the_shell_s_which_shows_nothing(self):
        found = msgjudge.log_lines(self.LINES, "zq7", app={"10179", "u0_a179"}, names={"1701": "made.up"})

        self.assertEqual([("made.up", "ArrayMap", False), ("1800", "Shell", True)],
                         [(f["process"], f["tag"], f["not_ours"]) for f in found])
        self.assertEqual({"leaked": True, "unproven": True}, msgjudge.log_verdict(found))
        self.assertEqual({"leaked": False, "unproven": True}, msgjudge.log_verdict(found[1:]))
        self.assertNotIn("key", json.dumps(found))


class RunTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "results.json"

    def run_of(self, stamp="a"):
        return msgrun.Run(self.path, seconds=60, stamp=stamp, out=lambda line: None)

    def test_another_build_starts_afresh(self):
        self.run_of().case("a", lambda: {"pass": True})

        self.assertEqual({}, self.run_of("b").cases)
        self.assertEqual(["a"], list(self.run_of("a").cases))

    def test_a_case_that_raised_stays_counted(self):
        def breaks():
            raise ValueError("no")

        with self.assertRaises(ValueError):
            self.run_of().case("a", breaks)
        run = self.run_of()
        run.case("a", lambda: {"pass": True})

        line, code = run.summary(complete=True)
        self.assertIn("1 raised", line)
        self.assertEqual(1, code)
        self.assertEqual(1, run.cases["a"]["raised_before"])

    def test_a_part_leaves_the_other_cases(self):
        run = msgrun.Run(self.path, seconds=60, out=lambda line: None, part=(2, 2))
        for key in "abcd":
            run.case(key, lambda: {"pass": True})
        run.case("learn", lambda: {"pass": True}, always=True)

        self.assertEqual(["b", "d", "learn"], sorted(run.cases))

    def test_a_part_alone_is_not_the_whole_proof(self):
        run = self.run_of()
        run.case("a", lambda: {"pass": True})

        self.assertEqual(4, run.summary(complete=True, part=True)[1])


if __name__ == "__main__":
    unittest.main()
