"""The damaged and hostile files of the last proofs, and what is read out of `dumpsys meminfo`."""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import bkp_files  # noqa: E402


class DamageTest(unittest.TestCase):
    DATA = bytes(range(256)) * 20

    def test_one_byte_changed_and_cuts_at_ten_places(self):
        found = dict(bkp_files.damaged(self.DATA))

        self.assertEqual(11, len(found))
        changed = found.pop("one byte")
        self.assertEqual(len(self.DATA), len(changed))
        self.assertEqual(1, sum(a != b for a, b in zip(self.DATA, changed)))
        self.assertEqual(10, len({len(each) for each in found.values()}))
        self.assertTrue(all(0 < len(each) < len(self.DATA) and self.DATA.startswith(each)
                            for each in found.values()))


class HostileTest(unittest.TestCase):
    def test_three_kinds(self):
        found = dict(bkp_files.hostile(depth=1000, value=10_000))

        self.assertEqual({"entity", "deep", "endless"}, set(found))
        self.assertIn(b"<!ENTITY", found["entity"])
        self.assertEqual(1000, found["deep"].count(b"<a>"))
        self.assertGreater(len(found["endless"]), 10_000)
        self.assertTrue(found["endless"].rstrip().endswith(b"aaa"))


class MemoryTest(unittest.TestCase):
    def test_the_total_in_kilobytes_of_both_forms(self):
        self.assertEqual(51234, bkp_files.pss("  TOTAL PSS:    51234   TOTAL RSS: 9  TOTAL SWAP (KB): 0"))
        self.assertEqual(4321, bkp_files.pss("   Native Heap 1\n        TOTAL     4321     12\n"))
        self.assertEqual(0, bkp_files.pss("No process found for: x"))


if __name__ == "__main__":
    unittest.main()
