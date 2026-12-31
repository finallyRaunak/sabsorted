#!/usr/bin/env python3
"""Tests for labkit.py. A stand-in runner answers for adb, so no device is needed."""

import hashlib
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import labkit  # noqa: E402


class Adb:
    """Answers the adb arguments that contain a key, and keeps every call."""

    def __init__(self, avd="SabLab_26", answers=None):
        self.calls = []
        self.answers = {"avd name": avd + "\nOK\n", **(answers or {})}

    def __call__(self, args, timeout=None):
        self.calls.append(args)
        line = " ".join(args)
        for key, answer in self.answers.items():
            if key in line:
                return answer
        return ""


class GuardTest(unittest.TestCase):
    def test_accepts_a_lab_emulator(self):
        labkit.guard("emulator-5554", runner=Adb())

    def test_refuses_a_phone_without_talking_to_it(self):
        adb = Adb()

        with self.assertRaises(labkit.Refused):
            labkit.guard("R5CT123456X", runner=adb)
        with self.assertRaises(labkit.Refused):
            labkit.Device("R5CT123456X", runner=adb)

        self.assertEqual([], adb.calls)

    def test_refuses_another_emulator(self):
        for avd in ("Medium_Phone", "", "sablab_26"):
            with self.assertRaises(labkit.Refused):
                labkit.guard("emulator-5554", runner=Adb(avd=avd))

    def test_refuses_an_empty_serial(self):
        with self.assertRaises(labkit.Refused):
            labkit.guard("", runner=Adb())


class EventTest(unittest.TestCase):
    def test_parses_whole_records_only(self):
        text = (
            "100,1700000000000,42,RECEIVE,SAVED,7,0;\n"
            "not a record\n"
            "101,1700000000001,42,RECEIVE,SAVED,8,12\n"
            "102,1700000000002,43,MMS,RESULT,0,3;\n"
            "103,1700000000003,43,MMS,RESULT,0,4;"  # no newline yet
        )

        events = labkit.parse_events(text)

        self.assertEqual(
            [
                labkit.Event(100, 1700000000000, 42, "RECEIVE", "SAVED", 7, 0),
                labkit.Event(102, 1700000000002, 43, "MMS", "RESULT", 0, 3),
            ],
            events,
        )

    def events(self, answer):
        self.adb = Adb(answers={"run-as": answer})
        return labkit.Device("emulator-5554", runner=self.adb).events()

    def test_reads_through_run_as(self):
        events = self.events("1,2,3,SEND,RESULT,4,5;\nread-ok\n")

        self.assertEqual([labkit.Event(1, 2, 3, "SEND", "RESULT", 4, 5)], events)
        self.assertIn("run-as com.itoolverse.sabsorted", " ".join(self.adb.calls[-1]))

    def test_a_record_without_its_newline_stays_unread(self):
        self.assertEqual([], self.events("1,2,3,SEND,RESULT,4,5;read-ok\n"))

    def test_no_file_yet_is_no_events(self):
        self.assertEqual([], self.events("no-file\n"))

    def test_a_failed_read_is_not_an_empty_log(self):
        for answer in ("", "run-as: package not debuggable: x\n", "1,2,3,SEND,RESULT,4,5;\n"):
            with self.assertRaises(labkit.LabError):
                self.events(answer)


class DeviceTest(unittest.TestCase):
    def device(self, **answers):
        self.adb = Adb(answers=answers)
        return labkit.Device("emulator-5554", runner=self.adb)

    def test_command_is_a_broadcast_to_the_lab_receiver(self):
        self.device().command("seed", count=50, wait=True, label="a b")

        line = self.adb.calls[-1][-1]
        self.assertIn("am broadcast -f 32 -n com.itoolverse.sabsorted/.lab.LabCommandReceiver --es cmd seed", line)
        self.assertIn("--ei count 50", line)
        self.assertIn("--ez wait true", line)
        self.assertIn("--es label 'a b'", line)

    def test_clearing_a_busy_log_is_tried_again(self):
        calls, waits = [], []

        def runner(args, timeout=60):
            if args[-1] == "logcat -b main -c":
                calls.append(args[-1])
                if len(calls) < busy:
                    raise labkit.LabError("adb ended with status 1")
                return ""
            return "SabLab_26\n"

        device = labkit.Device("emulator-5554", runner=runner)
        busy = 3
        device.clear_log("-b main", sleep=waits.append)
        self.assertEqual((3, [1, 1]), (len(calls), waits))

        del calls[:]
        busy = 11
        with self.assertRaises(labkit.LabError):
            device.clear_log("-b main", sleep=waits.append)
        self.assertEqual(10, len(calls))

    def test_console_raises_on_ko(self):
        device = self.device(**{"sms pdu": "KO: bad\n"})

        with self.assertRaises(labkit.LabError):
            device.console("sms pdu 00")

    def test_sms_rows_ask_for_no_content(self):
        device = self.device(**{"content query": "Row: 0 _id=1, date=2, seen=0, read=1, sub_id=NULL\n"})

        self.assertEqual([{"_id": 1, "date": 2, "seen": 0, "read": 1, "sub_id": None}], device.sms_rows())
        line = self.adb.calls[-1][-1]
        self.assertIn("--projection _id:date:seen:read:sub_id", line)
        self.assertNotIn("body", line)

    def test_no_rows_is_an_empty_list(self):
        self.assertEqual([], self.device(**{"content query": "No result found.\n"}).sms_rows())

    def test_a_failed_query_is_not_no_rows(self):
        for answer in ("", "Error while accessing provider:sms\njava.lang.SecurityException\n",
                       "Row: 0 _id=1\nsomething else\n"):
            with self.assertRaises(labkit.LabError):
                self.device(**{"content query": answer}).mms_rows()

    def test_active_alerts_counts_only_our_current_ones_by_hashed_tag(self):
        record = "    NotificationRecord(0x1: pkg=%s user=UserHandle{0} id=%d tag=%s importance=3 key=x: Notification())\n"
        ours = "com.itoolverse.sabsorted"
        dump = (
            "Current Notification Manager state:\n"
            "  Notification List:\n"
            + record % (ours, 1, "sms one")
            + record % (ours, 2, "sms one")
            + record % ("com.other", 3, "x")
            + record % (ours, 4, "null")
            + "\n  mUsageStats:\n"
            + record % (ours, 5, "old")
        )

        alerts = self.device(**{"dumpsys notification": dump}).active_alerts()

        hashed = lambda tag: hashlib.sha256(tag.encode()).hexdigest()[:12]  # noqa: E731
        self.assertEqual({hashed("sms one"): 2, hashed("null"): 1}, alerts)

    def test_active_alerts_leaves_out_the_group_header_android_adds(self):
        record = "    NotificationRecord(0x04798605: pkg=%s user=UserHandle{0} id=%d tag=%s importance=3 key=x)\n"
        ours = "com.itoolverse.sabsorted"
        dump = (
            "  Notification List:\n"
            + record % (ours, 2147483647, "ranker_group")
            + record % (ours, 0, "0|%s|g:Aggregate_AlertingSection" % ours)
            + record % (ours, 1, "sms one")
        )

        alerts = self.device(**{"dumpsys notification": dump}).active_alerts()

        self.assertEqual({hashlib.sha256(b"sms one").hexdigest()[:12]: 1}, alerts)

    def test_wait_for(self):
        answers = iter([0, 0, 5])
        device = self.device()

        self.assertEqual(5, device.wait_for(lambda: next(answers), 5, interval=0))
        with self.assertRaises(TimeoutError):
            device.wait_for(lambda: False, 0, interval=0)


class Restarting:
    """Answers each read of the boot id, and of sys.boot_completed, with the next of its values."""

    def __init__(self, boot_ids, completed=("1",)):
        self.boot_ids = list(boot_ids)
        self.completed = list(completed)
        self.calls = []

    def __call__(self, args, timeout=None):
        self.calls.append(args)
        line = " ".join(args)
        if "avd name" in line:
            return "SabLab_26\nOK\n"
        if "boot_id" in line:
            return self._next(self.boot_ids)
        if "boot_completed" in line:
            return self._next(self.completed)
        return ""

    def _next(self, values):
        value = values.pop(0) if len(values) > 1 else values[0]
        if isinstance(value, Exception):
            raise value
        return value + "\n"

    def reads_of(self, word):
        return sum(word in " ".join(call) for call in self.calls)


class RebootTest(unittest.TestCase):
    def test_waits_for_a_new_boot_that_has_finished(self):
        gone = [labkit.LabError("offline"), subprocess.TimeoutExpired("adb", 10)]
        adb = Restarting(["old", "old", "old", *gone, "", "new"], completed=["0", labkit.LabError("x"), "1"])

        labkit.Device("emulator-5554", runner=adb).reboot(seconds=5, interval=0)

        # Before, twice unchanged, two failures, an empty one, then three reads of the new boot.
        self.assertEqual(9, adb.reads_of("boot_id"))
        self.assertEqual(3, adb.reads_of("boot_completed"))
        self.assertEqual(2, adb.reads_of("avd name"))

    def test_asks_for_root_again_when_it_was_on(self):
        class Rooted(Restarting):
            uid = "0"

            def __call__(self, args, timeout=None):
                line = " ".join(args)
                if line.endswith(" reboot"):
                    self.uid = "2000"
                if line.endswith(" root"):
                    self.uid = "0"
                answer = super().__call__(args, timeout)
                return self.uid + "\n" if line.endswith("id -u") else answer

        adb = Rooted(["old", "new"])

        labkit.Device("emulator-5554", runner=adb).reboot(seconds=5, interval=0)

        self.assertEqual("0", adb.uid)

    def test_raises_when_it_never_restarts(self):
        adb = Restarting(["old"])

        with self.assertRaises(TimeoutError):
            labkit.Device("emulator-5554", runner=adb).reboot(seconds=0.05, interval=0)


class ReportTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "report.md"

    def test_rows_and_an_unfinished_run(self):
        report = labkit.Report(self.path, device_api=26)
        with report.experiment("kill before save", runs=2) as row:
            row.record(True, 10)
            row.record(False, 12.5)
        with self.assertRaises(KeyboardInterrupt):
            with report.experiment("store full", runs=3) as row:
                row.record(True, 1)
                raise KeyboardInterrupt
        # A second start adds to the same file.
        with labkit.Report(self.path, device_api=37).experiment("again", runs=1) as row:
            row.record(True)

        rows = [line for line in self.path.read_text().splitlines() if line.startswith("|")]
        self.assertEqual(
            [
                "| Experiment | Device API | Runs | Passed | Raw numbers |",
                "|---|---|---|---|---|",
                "| kill before save | 26 | 2 of 2 | 1 | 10, 12.5 |",
                "| store full | 26 | 1 of 3 (did not finish) | 1 | 1 |",
                "| again | 37 | 1 of 1 | 1 |  |",
            ],
            rows,
        )

    def test_a_row_is_on_disk_before_the_run_ends(self):
        with labkit.Report(self.path, device_api=26).experiment("long", runs=2) as row:
            row.record(True, 1)
            self.assertIn("1 of 2 (did not finish)", self.path.read_text())

    def test_raw_values_are_numbers(self):
        with labkit.Report(self.path, device_api=26).experiment("x", runs=1) as row:
            with self.assertRaises(TypeError):
                row.record(True, "text")


class RoleTest(unittest.TestCase):
    def test_reads_the_role_holder_of_both_layouts(self):
        for dump in (
            "  name=android.app.role.DIALER\n  holders=a.b\n  name=android.app.role.SMS\n  holders=c.d\n",
            "{ name=android.app.role.SMS holders=c.d }",
        ):
            self.assertEqual("c.d", labkit.role_holder(dump))
        self.assertEqual("", labkit.role_holder("  name=android.app.role.SMS\n  fallback_enabled=true\n"))


if __name__ == "__main__":
    unittest.main()
