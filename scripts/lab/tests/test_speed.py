#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for speed.py. A made-up phone answers for adb, with made-up logs, so no device is needed."""

import json
import re
import subprocess
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import speed  # noqa: E402

PKG = "com.itoolverse.sabsorted"
ZONE = timezone(timedelta(hours=5, minutes=30))


class Phone:
    """A runner for labkit that acts as an emulator with the Lab on it.

    Times are in milliseconds. `faults` maps the number of a measured delivery (1, 2, ...) to a set
    of words that spoil it.
    """

    def __init__(self, faults=None, radio=True, queue=True, clear="run-as"):
        self.faults = faults or {}
        self.radio = radio
        self.queue = queue
        self.clear = clear
        self.elapsed = 100_000
        self.offset = 1_800_000_000_000
        self.pid = None
        self.next_pid = 1000
        self.rows = []  # (id, text)
        self.events = []
        self.radio_lines = []
        self.broadcasts = []
        self.alerts = set()
        self.measured = 0
        self.sent = []
        self.calls = []
        self.force_stops = 0
        self.most_alerts = 0
        self.avd = "SabLab_30"
        self.apk = "a" * 64
        self.due = []  # [calls still to go, what happens then]
        self.sampled_before_second = []

    def after(self, calls, action):
        self.due.append([calls, action])

    def happen(self):
        for item in list(self.due):
            item[0] -= 1
            if item[0] <= 0:
                self.due.remove(item)
                item[1]()

    def wall(self):
        return self.elapsed + self.offset

    def log(self, step, record_id=0, value=0, area="RECEIVE"):
        self.events.append("%d,%d,%d,%s,%s,%d,%d;\n" % (
            self.elapsed * 1_000_000, self.wall(), self.pid, area, step, record_id, value))

    def start(self):
        self.next_pid += 1
        self.pid = self.next_pid

    def deliver(self, text):
        self.sent.append(text)
        warm_up = re.search(r"W\d+N\d+Z", text) is not None
        faults = set()
        if not warm_up:
            self.measured += 1
            faults = self.faults.get(self.measured, set())
        self.elapsed += 30
        if "stray-next" in self.faults.get(self.measured - 1, set()) and not warm_up:
            self.rows.append((len(self.rows) + 1, self.sent[-2]))
        if "lost" in faults:
            return
        handed = self.wall()
        if "not-kept" in faults:
            self.radio_lines.append(handed)
            return
        if self.radio and "no-radio" not in faults:
            self.radio_lines.append(handed)
        if self.queue:
            self.broadcasts.append(handed + 1)
        if "other-line" in faults:
            self.radio_lines.append(handed)
        if "replaced" in faults:
            self.pid = None  # Android ended the cached process between the check and the send.
        died = "died" in faults
        if died:
            self.pid = None  # The delivery's process died before saving.
            self.elapsed += 200
        cold = self.pid is None
        if cold:
            self.start()
            self.elapsed += 300
        self.elapsed += 20
        if "jump" in faults:
            self.offset += 3_600_000
        row = len(self.rows) + 1
        self.rows.append((row, text))
        self.elapsed += 40
        if "stale-second" in faults:
            self.log("SECOND_BROADCAST", value=1)
        arrival = self.wall()
        self.log("RECEIVED", arrival, len(text))
        self.elapsed += 5
        self.log("SAVED", row, 40_000)
        if "out-of-order" in faults:
            # The hand-over line is stamped after the save.
            self.radio_lines[-1] = self.wall() + 1
        if "no-alert" not in faults:
            self.elapsed += 100
            self.log("ALERTED", row, 145_000)
            self.alerts.add("SMS:%d" % row)
            self.most_alerts = max(self.most_alerts, len(self.alerts))
            self.log("SEEN_SET", row, 1)
        if "double" in faults:
            self.rows.append((row + 1, text))
        if died:
            self.log("SAVED_LATE", arrival)
        if cold:
            self.log("PROCESS_START", value=2 if died else 1)

        def second():
            if faults & {"late-double", "stale-second"}:
                self.rows.append((len(self.rows) + 1, text))
            self.log("SECOND_BROADCAST", value=0 if died else 1)

        if faults & {"late-double", "stale-second", "slow-second"}:
            self.after(6, second)
        else:
            second()

    def __call__(self, args, timeout=None):
        line = args[-1]
        self.calls.append(" ".join(args))
        self.elapsed += 10
        self.happen()
        if args[2:4] == ["emu", "avd"]:
            return self.avd + "\nOK\n"
        if line.startswith("pm path"):
            return "package:/data/app/x/base.apk\n"
        if line.startswith("sha256sum"):
            return self.apk + "  /data/app/x/base.apk\n"
        if args[2:5] == ["emu", "sms", "send"]:
            self.deliver(" ".join(args[6:]))
            return "OK\n"
        if "ro.build.version.sdk" in line:
            return "30\n"
        if "/proc/uptime" in line:
            uptime = "%.2f 1.00\n" % (self.elapsed / 1000)
            stamp = "%d.%03d000000 +0530\n" % divmod(self.wall(), 1000)
            return uptime + stamp + uptime + ("%d\n" % self.pid if self.pid else "")
        if line.startswith("pidof"):
            return "%d\n" % self.pid if self.pid else ""
        if line.startswith("am kill") or " kill -9 " in line:
            if not (line.startswith("am kill") and self.faults.get(self.measured + 1, set()) & {"unkillable"}):
                self.pid = None
            return ""
        if "events.csv" in line:
            return "".join(self.events) + "read-ok\n" if self.events else "no-file\n"
        if "content query" in line:
            wanted = re.search(r"%(\w+)%", line).group(1)
            found = [row for row, text in self.rows if wanted in text]
            return "".join("Row: %d _id=%d\n" % (i, row) for i, row in enumerate(found)) or "No result found.\n"
        if line.startswith("logcat"):
            return "".join(
                "  %d.%03d  900  950 D GsmInboundSmsHandler: Delivering SMS to: %s %s.lab.receive.LabSmsDeliverReceiver\n"
                % (*divmod(t, 1000), PKG, PKG) for t in self.radio_lines)
        if line.startswith("dumpsys activity broadcasts"):
            return "".join(
                "  Historical Broadcast foreground #%d:\n"
                "    BroadcastRecord{ab u0 android.provider.Telephony.SMS_DELIVER} to user 0\n"
                "    Intent { act=android.provider.Telephony.SMS_DELIVER cmp=%s/.lab.receive.LabSmsDeliverReceiver }\n"
                "    enqueueClockTime=%s dispatchClockTime=x\n"
                % (i, PKG, datetime.fromtimestamp(t / 1000, ZONE).strftime("%Y-%m-%d %H:%M:%S.") + "%03d" % (t % 1000))
                for i, t in enumerate(self.broadcasts))
        if line.startswith("dumpsys notification"):
            return "  Notification List:\n" + "".join(
                "    NotificationRecord(0x1: pkg=%s user=x id=1 tag=%s importance=3 key=x)\n" % (PKG, tag)
                for tag in sorted(self.alerts))
        if line.startswith("dumpsys meminfo"):
            self.sampled_before_second.append(bool(self.due))
            return "  TOTAL PSS:    %d            TOTAL RSS:    99999\n" % (30_000 + self.measured)
        if "service call notification" in line:
            if (self.clear == "run-as") == line.startswith("run-as") and self.clear != "force-stop":
                self.alerts.clear()
            return "Result: Parcel(00000000)\n"
        if line.startswith("am force-stop"):
            self.force_stops += 1
            self.alerts.clear()
            self.pid = None
            return ""
        if line.startswith("am broadcast"):
            if self.pid is None:
                self.start()
            return "Broadcast completed: result=0\n"
        raise AssertionError("unexpected call: " + line)


class Run(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name) / "out"

    def run_speed(self, phone, *extra, cold=3, warm=3, plain=0, load=1.0):
        lines = []
        argv = ["--serial", "emulator-5554", "--out", str(self.folder), "--cold", str(cold), "--warm", str(warm),
                "--plain", str(plain), "--timeout", "0.05", "--poll", "0", *extra]
        self.status = speed.main(argv, runner=phone, out=lines.append, load=lambda: (load, load, load))
        return "\n".join(lines)

    def results(self):
        return {p.stem: json.loads(p.read_text()) for p in self.folder.glob("*-*-*.json")}

    def statuses(self, mode="cold", kind="code"):
        found = self.results()
        return [found[name]["status"] for name in sorted(found) if name.startswith(mode + "-" + kind)]


class PercentileTest(unittest.TestCase):
    def test_nearest_rank(self):
        values = list(range(1, 101))
        self.assertEqual(95, speed.percentile(values, 95))
        self.assertEqual(19, speed.percentile(list(range(1, 21)), 95))
        self.assertEqual(7, speed.percentile([7], 95))
        self.assertEqual(9, speed.percentile([9, 1], 95))

    def test_summary(self):
        self.assertEqual({"n": 4, "median": 25, "p95": 40, "max": 40}, speed.summary([40, 10, 30, 20]))
        self.assertEqual({"n": 0}, speed.summary([]))


class ParseTest(unittest.TestCase):
    def test_radio_lines_of_our_delivery_only(self):
        text = (
            "--------- beginning of radio\n"
            "  1800000000.123  1  2 D GsmInboundSmsHandler: Delivering SMS to: %s %s.X\n"
            "  1800000001.000  1  2 D GsmInboundSmsHandler: Delivering SMS to: com.other com.other.X\n" % (PKG, PKG)
        )
        self.assertEqual([1_800_000_000_123], speed.parse_radio(text))

    def test_queue_times_need_milliseconds(self):
        block = (
            "    BroadcastRecord{1 u0 android.provider.Telephony.SMS_DELIVER} to user 0\n"
            "    Intent { cmp=%s/.lab.receive.LabSmsDeliverReceiver }\n" % PKG
        )
        exact = block + "    enqueueClockTime=2027-01-15 13:30:00.250 dispatchClockTime=x\n"
        coarse = block + "    enqueueClockTime=Fri Jan 15 13:30:00 GMT+05:30 2027 dispatchClockTime=x\n"

        self.assertEqual([1_800_000_000_250], speed.parse_queue(exact, "+0530"))
        self.assertEqual([], speed.parse_queue(coarse, "+0530"))

    def test_pss_of_new_and_old_android(self):
        self.assertEqual(123, speed.parse_pss("      TOTAL PSS:      123   TOTAL RSS: 5\n"))
        self.assertEqual(456, speed.parse_pss("        TOTAL      456    1    2\n TOTAL SWAP PSS: 9\n"))
        self.assertIsNone(speed.parse_pss("No process found\n"))


class GuardTest(Run):
    def test_refuses_a_busy_computer_before_touching_the_device(self):
        phone = Phone()

        text = self.run_speed(phone, load=4.5)

        self.assertEqual(2, self.status)
        self.assertEqual([], phone.calls)
        self.assertIn("4.5", text)

    def test_runs_on_a_busy_computer_when_told(self):
        text = self.run_speed(Phone(), "--any-load", load=4.5)

        self.assertEqual(0, self.status)
        self.assertIn("load", text)


class DeliveryTest(Run):
    def test_a_clean_run(self):
        phone = Phone()

        text = self.run_speed(phone, cold=3, warm=3, plain=2)

        for mode, kind, count in (("cold", "code", 3), ("cold", "plain", 2), ("warm", "code", 3), ("warm", "plain", 2)):
            self.assertEqual(["ok"] * count, self.statuses(mode, kind))
        first = self.results()["cold-code-0001"]
        # See Phone.deliver: the insert takes 40 ms, the log line 5 and the alert 100 more.
        self.assertEqual((first["saved_ms"] + 105, "radio"), (first["alert_ms"], first["source"]))
        self.assertEqual(first["saved_ms"] - 40, first["entry_ms"])
        warm = self.results()["warm-code-0001"]
        self.assertGreater(first["entry_ms"], warm["entry_ms"] + 200)
        self.assertIn("cold code: asked 3, run 3, finished 3, missing 0", text)
        # Three are too few for a verdict.
        self.assertIn("D1 cold code: trial", text)
        self.assertIn("D1 warm code: trial", text)
        self.assertIn("radio log 10, broadcast queue 0", text)

    def test_every_message_is_new_and_no_text_is_printed(self):
        phone = Phone()

        text = self.run_speed(phone, plain=2)

        self.assertEqual(len(phone.sent), len(set(phone.sent)))
        self.assertNotIn("Ref", text)
        for sent in phone.sent:
            self.assertNotIn(sent.split()[-1], text)
        codes = [s for s in phone.sent if "OTP" in s]
        self.assertTrue(codes and len(codes) < len(phone.sent))

    def test_a_lost_delivery_is_counted(self):
        text = self.run_speed(Phone({2: {"lost"}}))

        self.assertEqual(["ok", "not_saved", "ok"], self.statuses())
        self.assertIn("cold code: asked 3, run 3, finished 2, missing 1", text)
        self.assertIn("D1 cold code: FAIL", text)

    def test_says_whether_android_handed_a_lost_one_over(self):
        text = self.run_speed(Phone({1: {"lost"}, 3: {"not-kept"}}))

        self.assertIn("missing 2", text)
        self.assertIn("not saved although Android handed it over 1", text)

    def test_a_message_without_its_alert_is_missing(self):
        text = self.run_speed(Phone({1: {"no-alert"}}))

        self.assertEqual(["no_alert", "ok", "ok"], self.statuses())
        self.assertIn("finished 2, missing 1", text)
        self.assertIn("hand-over to saved (radio log): n 3", text)
        self.assertIn("hand-over to alert (radio log): n 2", text)

    def test_a_double_is_counted(self):
        text = self.run_speed(Phone({2: {"double"}}))

        self.assertEqual(["ok", "double", "ok"], self.statuses())
        self.assertIn("double 1", text)
        self.assertNotIn("PASS", text.split("D3 memory")[0])

    def test_an_out_of_order_pair_is_not_a_time(self):
        text = self.run_speed(Phone({2: {"out-of-order"}}, queue=False))

        # The only line lies after the save, so it cannot be this delivery's hand-over.
        self.assertEqual(["ok", "no_handover", "ok"], self.statuses())
        self.assertIn("no hand-over time 1", text)

    def test_times_that_run_backwards_are_refused(self):
        events = [speed.Event(1000 * 10**6, 5000, 7, "RECEIVE", "RECEIVED", 1, 3),
                  speed.Event(1001 * 10**6, 5001, 7, "RECEIVE", "SAVED", 1, 100),
                  speed.Event(1002 * 10**6, 4990, 7, "RECEIVE", "ALERTED", 1, 100)]
        before = speed.Probe(uptime=900, wall=4900, zone="+0530", pid=7)
        after = speed.Probe(uptime=1100, wall=5100, zone="+0530", pid=7)

        result = speed.classify("warm", before, after, [1], events, [4950], [])

        self.assertEqual("wrong_order", result["status"])
        self.assertNotIn("alert_ms", result)

    def test_two_hand_over_lines_are_not_guessed_between(self):
        self.run_speed(Phone({2: {"other-line"}}))

        self.assertEqual(["ok", "unpaired", "ok"], self.statuses())

    def test_a_clock_jump_throws_the_pair_away(self):
        text = self.run_speed(Phone({2: {"jump"}}))

        # Another is sent in the place of the spoiled one.
        self.assertEqual(["ok", "clock_jump", "ok", "ok"], self.statuses())
        self.assertNotIn("alert_ms", self.results()["cold-code-0002"])
        self.assertIn("clock jump 1", text)

    def test_a_loss_during_a_clock_jump_is_still_a_loss(self):
        self.run_speed(Phone({2: {"jump", "no-alert"}}))

        self.assertEqual(["ok", "no_alert", "ok"], self.statuses())
        self.assertNotIn("saved_ms", self.results()["cold-code-0002"])

    def test_a_process_that_would_not_die_is_not_cold(self):
        phone = Phone({2: {"unkillable"}})
        def runner(args, timeout=None):
            if " kill -9 " in args[-1] and phone.measured == 1:
                return ""
            return phone(args, timeout)

        text = self.run_speed(runner)

        self.assertEqual(["ok", "not_cold", "ok", "ok"], self.statuses())
        self.assertIn("not cold 1", text)

    def test_kill_9_when_am_kill_does_nothing(self):
        phone = Phone({2: {"unkillable"}})

        self.run_speed(phone)

        self.assertEqual(["ok"] * 3, self.statuses())
        self.assertTrue(any(" kill -9 " in call for call in phone.calls))

    def test_no_force_stop_to_make_a_run_cold(self):
        phone = Phone()

        self.run_speed(phone)

        self.assertEqual(0, phone.force_stops)

    def test_the_broadcast_queue_when_the_radio_log_says_nothing(self):
        text = self.run_speed(Phone(radio=False))

        self.assertEqual(["ok"] * 3, self.statuses())
        self.assertEqual("queue", self.results()["cold-code-0001"]["source"])
        self.assertIn("radio log 0, broadcast queue 6", text)

    def test_no_source_is_did_not_finish_never_zero(self):
        text = self.run_speed(Phone(radio=False, queue=False))

        self.assertEqual(["no_handover"] * 3, self.statuses())
        self.assertNotIn("saved_ms", self.results()["cold-code-0001"])
        self.assertIn("D1 cold code: DID NOT FINISH", text)
        self.assertIn("hand-over to alert: n 0", text)

    def test_memory_of_ten_cold_receives(self):
        text = self.run_speed(Phone(), cold=12, warm=0)

        samples = [r["pss_kb"] for r in self.results().values() if "pss_kb" in r]
        self.assertEqual(10, len(samples))
        self.assertIn("D3 memory right after receiving: n 10", text)
        self.assertIn("MiB", text)
        self.assertIn("PASS", text.split("D3 memory")[1])

    def test_the_verdict(self):
        fast, slow = speed.summary([499] * 100), speed.summary([2500] * 100)

        self.assertEqual("PASS", speed.verdict(100, 100, 100, 0, fast))
        self.assertEqual("FAIL", speed.verdict(100, 100, 100, 0, slow))
        self.assertEqual("FAIL", speed.verdict(3, 3, 2, 1, speed.summary([10, 10])))
        self.assertEqual("trial", speed.verdict(99, 99, 99, 0, speed.summary([10] * 99)))
        self.assertEqual("DID NOT FINISH", speed.verdict(3, 3, 0, 0, speed.summary([])))
        self.assertEqual("DID NOT FINISH", speed.verdict(200, 150, 150, 0, speed.summary([10] * 150)))
        self.assertTrue(speed.verdict(100, 100, 100, 0, fast, blocked="x").startswith("NO VERDICT"))
        self.assertTrue(speed.verdict(100, 100, 99, 1, fast, blocked="x").startswith("FAIL"))

    def test_a_hundred_are_needed_to_pass(self):
        text = self.run_speed(Phone(), cold=100, warm=0)

        self.assertEqual(0, self.status)
        self.assertIn("D1 cold code: PASS", text)

    def test_states_the_resolution(self):
        text = self.run_speed(Phone())

        self.assertIn("resolution: radio log 1 ms", text)
        self.assertIn("broadcast queue 1 ms", text)


class DoubleTest(Run):
    def test_a_second_row_from_the_second_broadcast(self):
        self.run_speed(Phone({2: {"late-double"}}))

        self.assertEqual(["ok", "double", "ok"], self.statuses())

    def test_an_earlier_second_broadcast_does_not_end_the_wait(self):
        self.run_speed(Phone({2: {"stale-second"}}))

        self.assertEqual(["ok", "double", "ok"], self.statuses())

    def test_a_row_no_result_accounts_for_blocks_a_pass(self):
        text = self.run_speed(Phone({1: {"stray-next"}}), cold=100, warm=0)

        self.assertIn("rows in the store that no result accounts for: 1", text)
        self.assertIn("D1 cold code: NO VERDICT", text)
        self.assertNotEqual(0, self.status)


class SavedLateTest(Run):
    def check(self, mode):
        phone = Phone({2: {"died"}})

        text = self.run_speed(phone, cold=3 if mode == "cold" else 0, warm=3 if mode == "warm" else 0)

        # Its own class, never replaced, with its times, and in the verdict.
        self.assertEqual(["ok", "saved_late", "ok"], self.statuses(mode))
        late = self.results()[mode + "-code-0002"]
        self.assertGreater(late["alert_ms"], self.results()[mode + "-code-0001"]["alert_ms"])
        self.assertIn("finished 3, missing 0", text)
        self.assertIn("saved by the second broadcast 1", text)
        self.assertIn("hand-over to alert (radio log): n 3", text)

    def test_cold(self):
        self.check("cold")

    def test_warm(self):
        self.check("warm")

    def test_a_process_replaced_after_the_check_is_kept_and_named(self):
        text = self.run_speed(Phone({2: {"replaced"}}), cold=0, warm=3)

        self.assertEqual(["ok", "process_changed", "ok"], self.statuses("warm"))
        self.assertIn("process changed after the check 1", text)
        self.assertIn("finished 3", text)

    def test_not_warm_means_no_process_before_the_send(self):
        events = [speed.Event(1000 * 10**6, 5000, 8, "RECEIVE", "RECEIVED", 1, 3),
                  speed.Event(1001 * 10**6, 5001, 8, "RECEIVE", "SAVED", 1, 100),
                  speed.Event(1002 * 10**6, 5002, 8, "RECEIVE", "ALERTED", 1, 100)]
        before = speed.Probe(uptime=900, wall=4900, zone="+0530", pid=None)
        after = speed.Probe(uptime=1100, wall=5100, zone="+0530", pid=8)

        result = speed.classify("warm", before, after, [1], events, [4950], [])

        self.assertEqual("not_warm", result["status"])


class SourceTest(Run):
    def test_two_sources_are_never_pooled(self):
        text = self.run_speed(Phone({2: {"no-radio"}}), cold=100, warm=0)

        self.assertIn("hand-over to alert (radio log): n 99", text)
        self.assertIn("hand-over to alert (broadcast queue): n 1", text)
        self.assertNotIn("): n 100", text)
        self.assertIn("D1 cold code: NO VERDICT (two hand-over sources)", text)


class SampleTest(Run):
    def test_memory_is_read_before_the_wait_for_the_rest(self):
        phone = Phone({1: {"slow-second"}})

        self.run_speed(phone, cold=1, warm=0)

        self.assertEqual([True], phone.sampled_before_second)


class OutputTest(Run):
    def test_a_time_out_names_no_command(self):
        phone = Phone()

        def runner(args, timeout=None):
            if "getprop" in args[-1]:
                raise subprocess.TimeoutExpired(["adb", "secret-words"], 60)
            return phone(args, timeout)

        text = self.run_speed(runner)

        self.assertEqual(2, self.status)
        self.assertNotIn("secret-words", text)
        self.assertIn("did not answer", text)

    def test_result_files_hold_no_marker(self):
        self.run_speed(Phone(), plain=1)

        for path in self.folder.glob("*.json"):
            self.assertNotRegex(path.read_text(), r"marker|[KW]\d+N\d+Z")
        first = self.results()["cold-code-0001"]
        self.assertEqual(("cold-code", 1), (first["series"], first["number"]))
        self.assertIn("run", first)


class AlertsTest(Run):
    def check(self, phone):
        text = self.run_speed(phone, cold=30, warm=30)
        self.assertLessEqual(phone.most_alerts, 21)
        self.assertEqual(["ok"] * 30, self.statuses("cold"))
        self.assertEqual(["ok"] * 30, self.statuses("warm"))
        return text

    def test_cleared_as_the_app(self):
        phone = Phone()
        self.check(phone)
        self.assertEqual(0, phone.force_stops)

    def test_cleared_as_the_shell(self):
        phone = Phone(clear="shell")
        self.check(phone)
        self.assertEqual(0, phone.force_stops)

    def test_force_stop_as_the_last_way_and_never_right_before_a_measured_delivery(self):
        phone = Phone(clear="force-stop")

        text = self.check(phone)

        self.assertGreater(phone.force_stops, 0)
        self.assertIn("force stop", text)
        sends = [c for c in phone.calls if "am force-stop" in c or " emu sms send " in c]
        for before, after in zip(sends, sends[1:]):
            if "force-stop" in before:
                self.assertRegex(after, r"W\d+N\d+Z")


class LeftOverTest(Run):
    def test_alerts_left_from_before_are_cleared_before_the_trial_message(self):
        phone = Phone()
        phone.alerts = {"old:%d" % n for n in range(45)}

        self.run_speed(phone)

        first_send = next(i for i, c in enumerate(phone.calls) if " emu sms send " in c)
        self.assertTrue(any("cancel" in c or "service call notification" in c for c in phone.calls[:first_send]))


def interrupt_at(phone, number, delivered):
    """Stops the script at a measured send, before or after the phone gets it."""
    deliver = phone.deliver

    def interrupted(text):
        measured = phone.measured + (not re.search(r"W\d+N", text))
        if measured == number and not delivered:
            raise KeyboardInterrupt
        deliver(text)
        if measured == number:
            raise KeyboardInterrupt

    phone.deliver = interrupted
    return lambda: setattr(phone, "deliver", deliver)


class ResumeTest(Run):
    def test_a_second_start_goes_on(self):
        phone = Phone()
        restore = interrupt_at(phone, 3, delivered=True)
        self.run_speed(phone, cold=4, warm=0)
        restore()
        sent = len(phone.sent)

        text = self.run_speed(phone, cold=4, warm=0)

        self.assertEqual(["ok"] * 4, self.statuses())
        self.assertEqual(1, len([s for s in phone.sent[sent:] if re.search(r"K\d+N", s)]))
        self.assertEqual(len(phone.sent), len(set(phone.sent)))
        self.assertIn("finished 4", text)

    def refused(self, change, **settings):
        phone = Phone()
        self.run_speed(phone, cold=2, warm=0)
        sent = len(phone.sent)
        change(phone)

        text = self.run_speed(phone, **{"cold": 2, "warm": 0, **settings})

        self.assertEqual(2, self.status)
        self.assertEqual(sent, len(phone.sent))
        return text

    def test_another_emulator_is_refused(self):
        self.assertIn("AVD", self.refused(lambda phone: setattr(phone, "avd", "SabLab_30b")))

    def test_another_build_is_refused(self):
        self.assertIn("build", self.refused(lambda phone: setattr(phone, "apk", "b" * 64)))

    def test_other_settings_are_refused(self):
        self.assertIn("settings", self.refused(lambda phone: None, cold=4))

    def test_a_delivery_cut_off_is_kept(self):
        phone = Phone()
        restore = interrupt_at(phone, 2, delivered=False)
        self.run_speed(phone, cold=3, warm=0)
        self.assertEqual(["ok", "sent"], self.statuses())
        restore()

        text = self.run_speed(phone, cold=3, warm=0)

        # Never arrived, so it is a loss and not a gap in the numbers.
        self.assertEqual(["ok", "not_saved", "ok"], self.statuses())
        self.assertIn("missing 1", text)

    def test_a_cut_off_delivery_that_arrived_is_judged_like_any_other(self):
        phone = Phone()
        restore = interrupt_at(phone, 2, delivered=True)
        self.run_speed(phone, cold=2, warm=0)
        restore()

        self.run_speed(phone, cold=2, warm=0)

        self.assertEqual(["ok", "ok"], self.statuses())
        self.assertEqual(self.results()["cold-code-0001"]["alert_ms"], self.results()["cold-code-0002"]["alert_ms"])

    def test_a_cut_off_delivery_without_its_hand_over_line_is_replaced(self):
        phone = Phone()
        restore = interrupt_at(phone, 2, delivered=True)
        self.run_speed(phone, cold=2, warm=0)
        restore()
        phone.radio_lines.clear()
        phone.broadcasts.clear()

        self.run_speed(phone, cold=2, warm=0)

        self.assertEqual(["ok", "interrupted", "ok"], self.statuses())

    def test_a_late_arrival_stays_missing_and_is_named(self):
        phone = Phone({1: {"lost"}})
        deliver = phone.deliver
        held = []

        def late(text):
            if phone.measured == 0 and not re.search(r"W\d+N", text):
                held.append(text)
            elif held:
                phone.rows.append((900, held.pop()))
            deliver(text)

        phone.deliver = late

        text = self.run_speed(phone, cold=2, warm=0)

        self.assertIn("missing 1", text)
        self.assertIn("arrived late 1", text)

    def test_five_losses_in_a_row_stop_the_run(self):
        phone = Phone({n: {"lost"} for n in range(1, 40)})

        text = self.run_speed(phone, cold=20, warm=0)

        self.assertEqual(5, len(self.statuses()))
        self.assertIn("asked 20, run 5", text)
        self.assertNotEqual(0, self.status)


if __name__ == "__main__":
    unittest.main()
