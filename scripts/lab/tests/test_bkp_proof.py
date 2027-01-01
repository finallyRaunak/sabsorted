"""The pieces of the backup proof: the open header of a made-up file, where the process is ended, and what makes
a folder of backups whole."""

import re
import struct
import sys
import types
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import bkp_header  # noqa: E402
import bkp_marker  # noqa: E402
import bkp_proof  # noqa: E402
import bkp_store  # noqa: E402
import labkit  # noqa: E402


def made(kdf=1, hint=b"", length=None):
    """A header as docs/data-model.md lays it out, and a little after it."""
    salt = b"s" * (16 if kdf else 32)
    body = struct.pack(">BBIIBB", kdf, 0x13 if kdf else 0, 65536 if kdf else 0, 3 if kdf else 0, 4 if kdf else 0,
                       len(salt)) + salt
    body += struct.pack(">BBQB", 1, 1, 1_800_000_000_000, 5) + b"1.0.0" + struct.pack(">H", len(hint)) + hint
    body += b"k" * 32
    total = length or 11 + len(body)
    return b"SSBAK" + struct.pack(">HI", 1, total) + body + b"\x00" * 60


class HeaderTest(unittest.TestCase):
    def test_what_is_open_is_read_and_no_salt_or_key(self):
        head = bkp_header.read(made())

        self.assertEqual({"version": 1, "kdf": 1, "memory_kib": 65536, "iterations": 3, "lanes": 4, "cipher": 1,
                          "compression": 1, "created_at": 1_800_000_000_000, "hint_bytes": 0}, head)
        self.assertEqual(0, bkp_header.read(made(kdf=0))["kdf"])

    def test_a_file_that_is_cut_or_is_no_backup(self):
        for data in (b"", b"SSBAK", made()[:40], b"PK" + made(), made(length=5000), made(length=12)):
            with self.assertRaises(labkit.LabError):
                bkp_header.read(data)


class PlacesTest(unittest.TestCase):
    CALLS = ["S.s", "A.a", "B.b", "A.a", "C.c", "A.a", "D.d", "E.e", "L.l"]

    def test_five_spread_from_the_first_to_the_last_call_of_the_work(self):
        self.assertEqual([("before", "A.a", 1), ("after", "A.a", 2), ("before", "C.c", 1), ("after", "A.a", 3),
                          ("before", "E.e", 1)], bkp_proof.places(self.CALLS, 1, 8))

    def test_a_short_work_has_each_call_once(self):
        self.assertEqual([("before", "A.a", 1), ("after", "B.b", 1)], bkp_proof.places(self.CALLS, 1, 3))
        self.assertEqual([], bkp_proof.places(self.CALLS, 3, 3))


def state(**over):
    records = [{"seq": 1, "verified": 1, "protected": 0, "messages": 310, "bytes": 900},
               {"seq": 2, "verified": 1, "protected": 1, "messages": 310, "bytes": 1000}]
    found = {"unverified": 0, "records": records,
             "files": [{"bytes": 900, "record": 1}, {"bytes": 1000, "record": 2}]}
    return dict(found, **over)


HEAD = {"kdf": 1, "hint_bytes": 0}


class WholeTest(unittest.TestCase):
    def faults(self, found=None, on_disk=2, pulled=1000, head=HEAD, messages=310):
        return bkp_proof.faults(found or state(), on_disk, pulled, head, messages)

    def test_two_checked_files_and_nothing_else(self):
        self.assertEqual([], self.faults())

    def test_each_thing_that_is_wrong_is_named(self):
        cut = state(files=[{"bytes": 900, "record": 1}, {"bytes": 10, "record": 2}])
        gone = state(files=[{"bytes": 900, "record": 1}])
        unchecked = state(unverified=1, records=state()["records"] + [{"seq": 3, "verified": 0}])
        for fault, arguments in (("unverified record", {"found": unchecked}),
                                 ("unverified not told", {"found": {"records": [], "files": []}}),
                                 ("no verified backup", {"found": state(records=[], files=[]), "on_disk": 0}),
                                 ("file of a record missing or cut", {"found": cut}),
                                 ("file of a record missing or cut", {"found": gone, "on_disk": 1}),
                                 ("file without a record", {"on_disk": 3}),
                                 ("pulled file differs", {"pulled": 999}),
                                 ("header does not fit", {"head": {"kdf": 0, "hint_bytes": 0}}),
                                 ("message count", {"messages": 311})):
            self.assertIn(fault, self.faults(**arguments), fault)


class PatternTest(unittest.TestCase):
    def test_the_made_up_numbers_are_searched_for_and_not_the_emulators_own(self):
        for number in ("+15550000001", "+15550000002", "+447700900123"):
            self.assertTrue(re.search(bkp_marker.PATTERN, number), number)
        # An emulator's own number, which the app keeps in phone_state.
        self.assertIsNone(re.search(bkp_marker.PATTERN, "+15555215554"))


class SettledTest(unittest.TestCase):
    def settled(self, *answers):
        left = list(answers)
        bench = types.SimpleNamespace(clock=lambda: 0, sleep=lambda seconds: None)
        with mock.patch("bkp_device.ask", lambda *a, **k: left.pop(0) if len(left) > 1 else left[0]):
            return bkp_proof._settled(bench)

    def test_a_backup_still_to_be_made_again_is_waited_for(self):
        # Dropped and not yet started again: nothing is unverified, and the next file is about to appear.
        waiting = {"unverified": 0, "backup": "WAITING"}
        running = {"unverified": 1, "backup": "RUNNING"}

        self.assertEqual("NONE", self.settled(waiting, running, {"unverified": 0, "backup": "NONE"})["backup"])


class SecretTest(unittest.TestCase):
    FOUND = {"log": [], "jobs": "", "files": ["databases/derived.db"], "names": [], "shared": [], "secret": [],
             "work": ["no_backup/androidx.work.workdb"], "app_lines": 3}

    def test_the_passphrase_may_be_in_no_file_not_even_a_database(self):
        self.assertFalse(bkp_marker.judged(self.FOUND)["leaked"])
        self.assertTrue(bkp_marker.judged(dict(self.FOUND, secret=["databases/user.db"]))["leaked"])

    def test_how_many_files_of_workmanager_were_searched_is_told(self):
        self.assertEqual(1, bkp_marker.judged(self.FOUND)["work_files"])



class PictureBytesTest(unittest.TestCase):
    def written(self, rooted):
        bench = types.SimpleNamespace(rooted=rooted, said=[])
        bench.shell = bench.said.append
        with mock.patch("bkp_store._database", return_value=[{"_id": 7, "_data": "/made/up/PART_1", "ct": "i"}]):
            bkp_store._write_part(bench, 7, "made up")
        return bench.said[0]

    def test_as_root_into_the_file_and_without_through_the_provider(self):
        # The provider's own write fails for the shell on Android 11 and leaves the file empty.
        self.assertIn("su 0", self.written(True))
        self.assertIn("/made/up/PART_1", self.written(True))
        self.assertIn("content write --uri content://mms/part/7", self.written(False))


if __name__ == "__main__":
    unittest.main()
