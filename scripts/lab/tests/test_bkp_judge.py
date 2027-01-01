"""The judge of backup, restore, removal and XML, on made-up lists of what the store holds."""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import bkp_judge  # noqa: E402


def message(number, row, date=1_000, box="1", text=None, parts=(), kind="sms", address="+915550000001"):
    body = "msg %06d made up" % number if number is not None else "made up"
    return bkp_judge.message(kind, row, address, date, box, body if text is None else text, parts)


NOTHING = {"lost": [], "doubled": [], "changed": [], "extra": []}


def found(**over):
    return dict(NOTHING, **over)


class JudgeTest(unittest.TestCase):
    def setUp(self):
        self.before = [message(1, 10), message(2, 11), message(3, 12, parts=[("image/png", "aa")], kind="mms")]

    def test_the_same_messages_under_other_row_ids_are_the_same(self):
        after = [message(3, 22, parts=[("image/png", "aa")], kind="mms"), message(1, 20), message(2, 21)]

        self.assertEqual(NOTHING, bkp_judge.judge(self.before, after))

    def test_a_lost_one(self):
        self.assertEqual(found(lost=[2]), bkp_judge.judge(self.before, [self.before[0], self.before[2]]))

    def test_a_double(self):
        self.assertEqual(found(doubled=[1]), bkp_judge.judge(self.before, self.before + [message(1, 30)]))

    def test_a_double_that_differs_is_still_a_double(self):
        self.assertEqual(found(doubled=[1]), bkp_judge.judge(self.before, self.before + [message(1, 30, date=2_000)]))

    def test_a_changed_date_box_address_text_or_picture(self):
        for changed in (message(1, 10, date=1_001), message(1, 10, box="2"),
                        message(1, 10, address="+915550000002"), message(1, 10, text="msg 000001 made")):
            self.assertEqual(found(changed=[1]), bkp_judge.judge(self.before, [changed] + self.before[1:]))
        other = message(3, 12, parts=[("image/png", "bb")], kind="mms")

        self.assertEqual(found(changed=[3]), bkp_judge.judge(self.before, self.before[:2] + [other]))

    def test_twins_count_as_many_as_there_were(self):
        twins = [message(4, 1), message(4, 2)]

        self.assertEqual(NOTHING, bkp_judge.judge(twins, [message(4, 7), message(4, 8)]))
        self.assertEqual(found(lost=[4]), bkp_judge.judge(twins, [message(4, 7)]))
        self.assertEqual(found(doubled=[4]), bkp_judge.judge(twins, twins + [message(4, 9)]))

    def test_an_extra(self):
        self.assertEqual(found(extra=[9]), bkp_judge.judge(self.before, self.before + [message(9, 40)]))

    def test_one_with_no_number_is_named_by_kind_and_row(self):
        plain = message(None, 5)

        self.assertEqual(found(lost=["s5"]), bkp_judge.judge([plain], []))
        self.assertEqual(found(extra=["s5"]), bkp_judge.judge([], [plain]))

    def test_an_arrival_is_there_exactly_once(self):
        new = message(8, 50, date=5)

        self.assertEqual(NOTHING, bkp_judge.judge(self.before, self.before + [new], arrived=[8]))
        self.assertEqual(found(lost=[8]), bkp_judge.judge(self.before, self.before, arrived=[8]))
        self.assertEqual(found(doubled=[8]),
                         bkp_judge.judge(self.before, self.before + [new, message(8, 51)], arrived=[8]))

    def test_no_finding_says_a_text(self):
        findings = bkp_judge.judge(self.before, [message(None, 60, text="secret words")])

        self.assertNotIn("secret", repr(findings))
        self.assertNotIn("secret", repr(message(1, 1, text="secret words")))


class BetweenTest(unittest.TestCase):
    """The store right after a death: part of the work may be done, and nothing may be worse than before or after."""

    def test_half_of_a_restore_is_right(self):
        kept, coming = message(1, 1), message(2, 2)

        self.assertEqual(NOTHING, bkp_judge.judge_between([kept], [kept, coming], [kept]))
        self.assertEqual(NOTHING, bkp_judge.judge_between([kept], [kept, coming], [kept, coming]))
        self.assertEqual(found(lost=[1]), bkp_judge.judge_between([kept], [kept, coming], [coming]))
        self.assertEqual(found(doubled=[2]),
                         bkp_judge.judge_between([kept], [kept, coming], [kept, coming, message(2, 3)]))

    def test_a_wrong_row_of_a_message_still_to_come_is_told(self):
        coming = message(2, 2)

        self.assertEqual(found(changed=[2]), bkp_judge.judge_between([], [coming], [message(2, 3, date=5)]))

    def test_a_removal_may_be_half_done(self):
        kept, going = message(1, 1), message(2, 2)

        self.assertEqual(NOTHING, bkp_judge.judge_between([kept, going], [kept], [kept]))
        self.assertEqual(found(lost=[1]), bkp_judge.judge_between([kept, going], [kept], [going]))

    def test_an_unfinished_row_that_was_not_there_before_is_named(self):
        old, new = message(1, 4, box="3", kind="mms"), message(2, 9, box="3", kind="mms")

        self.assertEqual([2], bkp_judge.unfinished([old], [old, new, message(3, 10)]))
        self.assertEqual(["m8"], bkp_judge.unfinished([], [message(None, 8, box="3", kind="mms")]))

    def test_the_draft_of_a_picture_being_written_is_left_out(self):
        draft = message(2, 9, box="3", kind="mms")

        self.assertEqual(NOTHING, bkp_judge.judge_between([], [message(2, 2, kind="mms")], [draft]))
        self.assertEqual(found(extra=[2]), bkp_judge.judge([], [draft]))


class AlertTest(unittest.TestCase):
    ROWS = {("sms", 1): 11, ("sms", 2): 12}

    def test_one_alert_of_a_new_message_is_right(self):
        findings = bkp_judge.judge_alerts([("SMS:1:1", True), ("SMS:1:1", False)], self.ROWS, arrived=[11])

        self.assertEqual({"alerted_twice": [], "alerted_old": [], "silent": []}, findings)

    def test_alerted_twice(self):
        self.assertEqual([11], bkp_judge.judge_alerts([("SMS:1:1", True), ("SMS:1:1", True)], self.ROWS,
                                                      arrived=[11])["alerted_twice"])
        rows = {("sms", 1): 11, ("sms", 3): 11}
        self.assertEqual([11], bkp_judge.judge_alerts([("SMS:1:1", True), ("SMS:3:1", False)], rows,
                                                      arrived=[11])["alerted_twice"])

    def test_a_message_that_only_came_back_is_not_alerted(self):
        self.assertEqual([12], bkp_judge.judge_alerts([("SMS:2:1", False)], self.ROWS)["alerted_old"])
        self.assertEqual(["s9"], bkp_judge.judge_alerts([("SMS:9:1", True)], self.ROWS)["alerted_old"])

    def test_the_summary_is_no_message(self):
        self.assertEqual([], bkp_judge.judge_alerts([("SUMMARY", True)], self.ROWS)["alerted_old"])

    def test_a_new_message_with_no_alert(self):
        self.assertEqual([11], bkp_judge.judge_alerts([], self.ROWS, arrived=[11])["silent"])


if __name__ == "__main__":
    unittest.main()
