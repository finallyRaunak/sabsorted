"""The driver with a made-up device: how the store is read, which device is refused, what counts as not built,
what the marker search finds and what may be called passed."""

import contextlib
import io
import sys
import unittest
from unittest import mock
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import backupflow  # noqa: E402
import bkp_device  # noqa: E402
import bkp_flows  # noqa: E402
import bkp_judge  # noqa: E402
import bkp_marker  # noqa: E402
import bkp_store  # noqa: E402
import labkit  # noqa: E402


class StoreTest(unittest.TestCase):
    def test_a_provider_row_keeps_a_text_with_commas_and_lines(self):
        output = ("Row: 0 _id=4, type=1, date=100, address=+915550000001, body=msg 000001, a=b\nRow: 9 no\n"
                  "Row: 1 _id=5, type=2, date=200, address=NULL, body=\n")

        first, second = bkp_store.provider_rows(output, ("_id", "type", "date", "address", "body"))

        self.assertEqual("msg 000001, a=b\nRow: 9 no", first["body"])
        self.assertEqual(("5", None, ""), (second["_id"], second["address"], second["body"]))

    def test_a_failed_query_is_not_an_empty_store(self):
        self.assertEqual([], bkp_store.provider_rows(labkit.NO_ROWS + "\n", ("_id",)))
        for output in ("", "Error while accessing provider"):
            with self.assertRaises(labkit.LabError):
                bkp_store.provider_rows(output, ("_id",))

    def test_database_rows_are_read_back_from_hex(self):
        line = "4|1|100|%s|%s\n" % (b"AD-MADEUP".hex(), "msg 000001 | \u0928\nx".encode().hex())

        row, = bkp_store.database_rows(line, ("_id", "type", "date", "address", "body"), hexed=("address", "body"))

        self.assertEqual("AD-MADEUP", row["address"])
        self.assertEqual("msg 000001 | \u0928\nx", row["body"])
        with self.assertRaises(labkit.LabError):
            bkp_store.database_rows("Error: database is locked", ("_id",))

    def test_a_seeded_message_that_cannot_be_seen_stops_the_flow(self):
        seen = [bkp_judge.message("sms", 1, "a", 1, "1", "msg 000001")]

        bkp_store.all_seen(seen, [1])
        with self.assertRaises(labkit.LabError):
            bkp_store.all_seen(seen, [1, 1])


def emulator(name):
    sent = []

    def run(args, timeout=60):
        sent.append(args)
        return name + "\nOK\n"

    return sent, run


class SafetyTest(unittest.TestCase):
    def test_a_phone_is_sent_nothing(self):
        sent, run = emulator("SabLab_30")

        with self.assertRaises(labkit.Refused):
            bkp_device.safe_device("R58M123", run)
        self.assertEqual([], sent)

    def test_the_owners_emulator_is_only_asked_its_name(self):
        sent, run = emulator("Medium_Phone")

        with self.assertRaises(labkit.Refused):
            bkp_device.safe_device("emulator-5554", run)
        self.assertEqual([["-s", "emulator-5554", "emu", "avd", "name"]], sent)


class Bench:
    """The app of a build that answers `answers` to a command, and logs "no such command" to the others."""

    def __init__(self, answers, logs_unknown=True):
        self.answers, self.logs_unknown, self.unknown = answers, logs_unknown, 0

    def unknown_commands(self):
        return self.unknown

    def send(self, name, **args):
        if name not in self.answers:
            self.unknown += self.logs_unknown


class NotBuiltTest(unittest.TestCase):
    def test_a_lab_that_does_not_know_the_command(self):
        lab = Bench({})
        with self.assertRaises(bkp_device.NotBuilt):
            bkp_device.need(lab, ("backup",), ask=lambda bench, name, **a: bench.send(name),
                            unknown=Bench.unknown_commands)

    def test_no_answer_for_another_reason_is_not_called_not_built(self):
        lab = Bench({}, logs_unknown=False)
        with self.assertRaises(labkit.LabError) as raised:
            bkp_device.need(lab, ("backup",), ask=lambda bench, name, **a: None, unknown=Bench.unknown_commands)
        self.assertNotIsInstance(raised.exception, bkp_device.NotBuilt)

    def test_a_lane_that_is_not_joined(self):
        with self.assertRaises(bkp_device.NotBuilt):
            bkp_device.need(Bench({}), ("backup", "restore"),
                            ask=lambda bench, name, **a: {"backup": 1, "restore": 0}, unknown=Bench.unknown_commands)
        bkp_device.need(Bench({}), ("backup",), ask=lambda bench, name, **a: {"backup": 1},
                        unknown=Bench.unknown_commands)


CLEAN = {"lost": [], "doubled": [], "changed": [], "extra": [], "alerted_twice": [], "alerted_old": [],
         "silent": []}
MARKER = {"leaked": False, "seen": True}


class VerdictTest(unittest.TestCase):
    def test_passed_only_when_all_ran_and_all_is_right(self):
        self.assertIs(True, bkp_flows.verdict(CLEAN, MARKER, done=True, crashes=0))

    def test_any_finding_a_leak_a_crash_or_an_app_that_did_not_finish_is_a_fail(self):
        for findings in (dict(CLEAN, lost=[1]), dict(CLEAN, alerted_twice=[1]), dict(CLEAN, silent=[1])):
            self.assertIs(False, bkp_flows.verdict(findings, MARKER, done=True, crashes=0))
        self.assertIs(False, bkp_flows.verdict(CLEAN, dict(MARKER, leaked=True), done=True, crashes=0))
        self.assertIs(False, bkp_flows.verdict(CLEAN, MARKER, done=False, crashes=0))
        self.assertIs(False, bkp_flows.verdict(CLEAN, MARKER, done=True, crashes=1))

    def test_a_search_that_cannot_see_shows_nothing(self):
        self.assertIsNone(bkp_flows.verdict(CLEAN, dict(MARKER, seen=False), done=True, crashes=0))


class MarkerTest(unittest.TestCase):
    PLAIN = {"log": [], "jobs": "", "files": ["databases/derived.db"], "names": [], "shared": [], "app_lines": 3}

    def test_nothing_outside(self):
        self.assertEqual((False, True), (lambda f: (f["leaked"], f["seen"]))(bkp_marker.judged(self.PLAIN)))

    def test_a_marker_found_anywhere_outside_is_a_leak(self):
        line = {"uid": "10123", "process": "x", "tag": "t", "ours": True, "not_ours": False}
        for place, value in (("log", [line]), ("jobs", "extra " + bkp_marker.MARK),
                             ("files", ["databases/a.db", "files/notes.txt"]),
                             ("names", ["cache/%s.tmp" % bkp_marker.MARK]),
                             ("shared", ["/sdcard/Documents/SabSorted/sabsorted-backup-x.ssbak"])):
            self.assertTrue(bkp_marker.judged(dict(self.PLAIN, **{place: value}))["leaked"], place)

    def test_the_export_may_hold_it(self):
        found = dict(self.PLAIN, files=["databases/a.db", bkp_marker.EXPORT])

        self.assertFalse(bkp_marker.judged(found)["leaked"])

    def test_not_found_where_it_must_be_shows_nothing(self):
        self.assertFalse(bkp_marker.judged(dict(self.PLAIN, files=[]))["seen"])
        self.assertFalse(bkp_marker.judged(dict(self.PLAIN, app_lines=0))["seen"])


class CommandLineTest(unittest.TestCase):
    def run_main(self, argv):
        with contextlib.redirect_stdout(io.StringIO()) as out, contextlib.redirect_stderr(io.StringIO()):
            try:
                code = backupflow.main(argv)
            except SystemExit as error:
                code = error.code
        return code, out.getvalue()

    def test_a_refused_device_ends_with_2_and_is_not_passed(self):
        for argv in (["backup", "R58M123"], ["deaths", "restore", "R58M123"]):
            code, out = self.run_main(argv)
            self.assertEqual(2, code)
            self.assertNotIn("PASS", out)

    def test_words_that_are_no_flow_end_with_2(self):
        for argv in (["everything", "emulator-5554"], ["backup"], ["deaths", "emulator-5554"]):
            self.assertEqual(2, self.run_main(argv)[0])

    def test_the_exit_code_of_results(self):
        self.assertEqual(0, backupflow.exit_code([True, True], complete=True))
        self.assertEqual(1, backupflow.exit_code([True, False], complete=False))
        self.assertEqual(2, backupflow.exit_code([True, None], complete=True))
        self.assertEqual(2, backupflow.exit_code([], complete=True))
        self.assertEqual(4, backupflow.exit_code([True], complete=False))


class RestartedTest(unittest.TestCase):
    def test_no_answer_is_waited_for_from_a_process_that_replaced_the_one_asked(self):
        ticks, pids = [], iter(["100", "100", "200", "200", "200"])
        bench = mock.Mock()
        bench.pid.side_effect = lambda: next(pids, "200")
        bench.app_file.return_value = ""
        bench.clock.side_effect = lambda: len(ticks)
        bench.sleep.side_effect = ticks.append

        bkp_device.send(bench, "bkp-remove")

        self.assertIsNone(bkp_device.wait_for(bench, "bkp-remove", 90))
        self.assertLess(len(ticks), 5)


if __name__ == "__main__":
    unittest.main()
