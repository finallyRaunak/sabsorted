"""The strict comparison of two stores: every field of a message, and which of them differ."""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import bkp_judge  # noqa: E402
import bkp_strict  # noqa: E402


def message(number, **changed):
    return dict({"kind": "sms", "number": number, "address": "a", "date": 1, "box": "1", "text": "t",
                 "read": "1", "seen": "1", "parts": []}, **changed)


class CompareTest(unittest.TestCase):
    def test_equal_stores_with_twins_have_no_finding(self):
        here = [message(1), message(1), message(2)]

        self.assertEqual({"lost": [], "extra": [], "differs": {}}, bkp_strict.compare(here, list(reversed(here))))

    def test_one_twin_gone_and_one_message_more(self):
        found = bkp_strict.compare([message(1), message(1)], [message(1), message(3)])

        self.assertEqual({"lost": [1], "extra": [3], "differs": {}}, found)

    def test_the_fields_that_differ_are_counted_by_name(self):
        before = [message(1), message(2, parts=[["a", "x"], ["b", "y"]])]
        after = [message(1, read="0", seen="0"), message(2, parts=[["b", "y"], ["a", "x"]])]

        found = bkp_strict.compare(before, after)

        self.assertEqual({"read": 1, "seen": 1, "parts": 1}, found["differs"])
        self.assertEqual(([], []), (found["lost"], found["extra"]))

    def test_seen_set_by_a_restore_is_told_apart_from_a_difference(self):
        before = [message(1, seen="0"), message(2, seen="1"), message(3, seen="0", read="0")]
        after = [message(1, seen="1"), message(2, seen="0"), message(3, seen="1", read="1")]

        found = bkp_strict.compare(before, after, restored=True)

        self.assertEqual(2, found["marked seen"])
        self.assertEqual({"seen": 1, "read": 1}, found["differs"])
        self.assertEqual([2, 3], found["which"])

    def test_who_a_message_is_leaves_out_what_opening_it_changes(self):
        self.assertEqual(bkp_strict.who(message(1, read="0", seen="0", row=4)), bkp_strict.who(message(1, row=9)))

    def test_the_judge_by_print_leaves_out_what_android_writes_for_no_recipient(self):
        with_token = bkp_judge.message("mms", 1, [("137", "a"), ("151", "insert-address-token")], 1, "1", "msg 000001")
        without = bkp_judge.message("mms", 1, [("137", "a")], 1, "1", "msg 000001")

        self.assertEqual(without.print, with_token.print)


if __name__ == "__main__":
    unittest.main()
