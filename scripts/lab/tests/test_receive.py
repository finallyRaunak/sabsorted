#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for receive.py. A stand-in phone answers for adb, so no device is needed."""

import re
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import labkit  # noqa: E402
import receive  # noqa: E402

PKG = labkit.PACKAGE


class Phone:
    """Behaves like the Lab on an emulator, as far as the script can see. Faults are switches."""

    serial = "emulator-5554"

    def __init__(self, api=30, **faults):
        self.api = api
        self.faults = faults
        self.crashes, self.box = 0, False
        self.rows = []
        self.alerts = []  # (id, tag, text)
        self.log = []
        self.records = []
        self.held = []  # (sender, text, arrival)
        self.reserve = []
        self.armed = []
        self.refused = set()
        self.holder = "com.google.android.apps.messaging"
        self.next_id = 100
        self.commands = []
        self.shells = []
        self.sent = 0
        self.alive = False
        self.recovered = False
        self.clock = 1_800_000_000
        self.started_at = self.clock
        self.pin = None
        self.locked = False
        self.waiting = []  # Sent while locked.
        self.full = False
        self.probes = 0
        self.keeping = False  # The loop that keeps the disk full.
        self.keepers = []  # (messages sent when it started, its script)
        self.idle = False
        self.bucket = "10"
        self.bucket = "10"
        self.blocked = False
        self.settings = False  # The app's notification settings screen is open.
        self.summary = []

        self.pdus = 0

    def faulty(self, name):
        # The first message of a script is its control: faults start after it.
        return self.sent > 1 and self.faults.get(name)

    def event(self, step, area="RECEIVE", record_id=0, value=0):
        self.records.append(labkit.Event(0, 0, 1, area, step, record_id, value))

    def events(self):
        if self.faults.get("log_unreadable") and self.sent > 1:
            raise labkit.LabError("The event log could not be read")
        return list(self.records)

    def command(self, name, /, **args):
        self.commands.append((name, args))
        if name == "arm":
            self.armed.append(args["point"])
        if name == "refuse":
            for key, on in args.items():
                (self.refused.add if on else self.refused.discard)(key)
        if name == "recover":
            self.recover()
        if name == "held":
            self.event("RESULT", record_id=1, value=len(self.held))
            self.event("RESULT", record_id=2, value=len(self.reserve))
        if name == "alerts":
            self.post_many(args["count"], args["protect"])
        self.event("RESULT", area="PROBE")

    def post_many(self, count, protect):
        rows = []
        for number in range(1, count + 1):
            text = receive.CODE_TEXT if number == count else "Made-up note number %d" % number
            rows.append(self.row("AX-DEMOCO-S", text, self.clock * 1000 + number))
        own, rest = (rows[:39] + rows[-1:], rows[39:-1]) if protect else (rows[:49], rows[49:])
        self.alerts = [(1, "SMS:%d:%d" % (r["_id"], r["date"]), "made up") for r in own]
        if protect:
            self.summary = ["SMS:%d:%d" % (r["_id"], r["date"]) for r in rest]
            told = len(rest) - bool(self.faults.get("summary_undercounts"))
            self.alerts.append((1, "SUMMARY", "%d new messages" % told))
        self.event("RESULT", record_id=1, value=len(own))
        self.event("LISTED_LATE", record_id=rows[-1]["_id"], value=2)

    def console(self, command):
        if command.startswith("sms pdu"):
            self.pdus += 1
            if self.faults.get("raw_late") and self.pdus >= 2:
                self.log.append(self.delivery_line())
            return "OK"
        _, kind, sender, text = command.split(" ", 3)
        assert kind == "send", command
        self.sent += 1
        if self.faulty("never_arrives"):
            return "OK"
        if not (self.faulty("no_modem_line") or (self.faulty("modem_sees_one") and self.waiting)):
            self.log.append("D RILJ    : [UNSL]< UNSOL_RESPONSE_NEW_SMS [PHONE0]")
        if self.sent == 4 and self.faults.get("modem_misses_one"):
            self.log.pop()
            return "OK"
        if self.box:
            return "OK"  # Android skips an app that it takes for crashing.
        if self.faulty("not_handed") or (self.faults.get("one_not_handed") and self.sent == 3):
            return "OK"  # The modem had it; Android never gave it to the app.
        if self.locked:
            self.waiting.append((sender, text))
        elif not (self.full and self.faults.get("refuses_when_full")):
            self.deliver(sender, text)
        if self.faulty("leaves_idle") or (self.faults.get("leaves_idle_at_the_end") and self.sent == 6):
            self.idle = False
        return "OK"

    def delivery_line(self):
        return "D GsmInboundSmsHandler: Delivering SMS to: %s %s.lab.receive.X" % (PKG, PKG)

    def keep_limit(self):
        """As the app at Android's limit: the oldest alert gives way and the summary counts it."""
        own = [alert for alert in self.alerts if alert[1].startswith("SMS:")]
        if len(own) <= self.faults.get("keeps", len(own)):
            return
        victim = own[-2] if self.faults.get("newer_gives_way") else own[0]
        self.alerts.remove(victim)
        if not self.faults.get("not_counted"):
            self.summary.append(victim[1])
            self.alerts = [a for a in self.alerts if a[1] != "SUMMARY"]
            told = len(self.summary) - bool(self.faults.get("stale_summary"))
            self.alerts.append((1, "SUMMARY", "%d new messages" % told))

    def deliver(self, sender, text):
        if self.holder not in (PKG, ""):
            # Another app is the SMS app: the row is its own.
            if not self.faults.get("other_saves_nothing"):
                row = self.row(sender, text, self.clock * 1000 + self.sent)
                row["creator"] = PKG if self.faults.get("other_reads_ours") else self.holder
            return
        if not self.faulty("line_rolled_out"):
            self.log.append(self.delivery_line())
        if not self.alive:
            # A process started by a delivery recovers once, after it.
            self.alive = self.recovered = True
        if self.armed and self.sent > 1 and not self.faults.get("kill_not_fired"):
            self.event("KILLED", value=1)
        self.armed = []
        if self.faulty("loss"):
            return
        arrived = self.clock * 1000 + self.sent
        if self.faulty("date_not_moved"):
            arrived = self.started_at * 1000 + self.sent
        if {"store", "file", "reserve"} <= self.refused:
            pieces = [text[i : i + 1024] for i in range(0, len(text), 1024)]
            if not self.blocked:
                for key in (arrived, arrived + 500)[: 2 if self.faults.get("copy_twice") else 1]:
                    self.alerts += [(n, "LAST:%d" % key, piece) for n, piece in enumerate(pieces, 1)]
            return
        if "store" in self.refused:
            (self.reserve if "file" in self.refused else self.held).append((sender, text, arrived))
            self.alerts.append((1, "HELD:%d" % arrived, text))
            if self.faulty("extra_summary"):
                self.alerts.append((1, "SUMMARY", "1 new message"))
            return
        self.save(sender, text, arrived)
        if self.faulty("double"):
            self.save(sender, text, arrived + 500)

    def row(self, sender, text, arrived):
        self.next_id += 1
        row = {"_id": self.next_id, "address": sender, "date": arrived, "date_sent": 4, "seen": 1, "read": 0,
               "body": text, "creator": PKG}
        self.rows.append(row)
        return row

    def save(self, sender, text, arrived=None):
        arrived = arrived or self.clock * 1000 + self.sent
        row = self.row(sender, text, arrived)
        if self.faulty("no_alert"):
            return
        # Of two messages, the second gets no alert of its own and something else stands in.
        if self.sent == 3 and self.faults.get("first_told_twice"):
            self.alerts.append((1, "HELD:%d" % (arrived - 1), ""))
            return
        if self.sent == 3 and self.faults.get("summary_stands_in"):
            self.alerts.append((1, "SUMMARY", "1 new message"))
            return
        if not (self.sent == 3 and self.faults.get("one_never_alerted")):
            self.event("ALERTED", record_id=row["_id"], value=5000)
        self.alerts.append((1, "SMS:%d:%d" % (row["_id"], arrived), text))
        self.keep_limit()
        if self.faulty("alert_twice"):
            self.alerts.append((1, "HELD:%d" % arrived, ""))

    def recover(self):
        if "store" not in self.refused:
            held, self.held, self.reserve = self.held + self.reserve, [], []
            for sender, text, arrived in held:
                self.row(sender, text, arrived)

    def open(self):
        if not self.alive:
            self.alive, self.recovered = True, False
        # An app that recovers once per process does nothing when opened while it lives.
        if not (self.recovered and self.faults.get("recovers_once")):
            self.recover()
        self.recovered = True

    def reboot(self):
        self.alive = False
        self.log, self.alerts = [], []
        self.locked = self.pin is not None

    def unlock(self):
        self.locked = False
        waiting, self.waiting = self.waiting, []
        for sender, text in waiting:
            self.deliver(sender, text)

    def dumpsys_notification(self, texts):
        lines = ["Current Notification Manager state:", "  Notification List:"]
        for alert_id, tag, text in self.alerts:
            lines.append(
                "    NotificationRecord(0x1: pkg=%s user=UserHandle{0} id=%d tag=%s importance=3 key=k)"
                % (PKG, alert_id, tag)
            )
            if texts:
                lines.append("        android.text=String (%s)" % text)
        return "\n".join(lines) + "\n"

    def clear_log(self, buffers, sleep=None):
        self.shell("logcat %s -c" % buffers)

    def shell(self, command, timeout=60):
        self.shells.append(command)
        if self.faults.get("adb_gone") and self.sent > 1 and "content query" in command:
            raise labkit.LabError("adb ended with status 1")
        if self.faults.get("adb_drops") and self.sent > 1 and "content query" in command:
            del self.faults["adb_drops"]  # Once.
            raise labkit.LabError("adb ended with status 1")
        if command.startswith("content query"):
            one = re.search(r"content://sms/(\d+) --projection _id:creator$", command)
            if one:
                row = next(r for r in self.rows if r["_id"] == int(one.group(1)))
                creator = "NULL" if self.faults.get("no_creator") else row["creator"]
                return "Row: 0 _id=%d, creator=%s\n" % (row["_id"], creator)
            if not self.rows:
                return "No result found.\n"
            if command.endswith("--projection _id"):
                return "".join("Row: %d _id=%d\n" % (i, r["_id"]) for i, r in enumerate(self.rows))
            return "".join(
                "Row: %d _id=%d, address=%s, date=%d, date_sent=%d, seen=%d, read=%d, body=%s\n"
                % (i, r["_id"], r["address"], r["date"], r["date_sent"], r["seen"], r["read"], r["body"])
                for i, r in enumerate(self.rows)
            )
        if command == "id -u":
            return "0\n" if self.faults.get("rooted") else "2000\n"
        if "content delete" in command:
            # Android answers 0 to a delete from uid 0 and does nothing.
            ignored = self.faults.get("rooted") and not command.startswith("su 2000 ")
            if not (ignored or self.faults.get("delete_ignored")):
                record_id = int(re.search(r"content://sms/(\d+)", command).group(1))
                self.rows = [r for r in self.rows if r["_id"] != record_id]
            return ""
        if command.startswith("dumpsys notification"):
            return self.dumpsys_notification("--noredact" in command)
        if command.startswith("logcat") and " -d" in command:
            return "\n".join(self.log) + "\n"
        if command.startswith("logcat") and " -c" in command:
            self.log = []
        if command.startswith("dumpsys role"):
            return "  roles=[\n    {\n      name=android.app.role.SMS\n      holders=%s\n    }\n" % self.holder
        if command == "pm list packages":
            return "package:com.google.android.apps.messaging\n"
        if command.startswith("cmd role add-role-holder"):
            self.holder = command.split()[4]
        if command.startswith("am start -W -n"):
            self.open()
        if command.startswith("am force-stop"):
            self.alerts = []
            self.alive = False
        if command.startswith("am kill"):
            self.alive = False
            self.box = self.box and bool(self.faults.get("box_stays"))
        if command.startswith("am crash") and not self.faults.get("crash_ignored"):
            self.crashes += 1
            self.log.append("E AndroidRuntime: Process: %s, PID: 4321" % PKG)
            self.box = self.crashes == self.faults.get("box_at_crash")
        if command == "dumpsys window windows":
            return "  Window{1 u0 Application Error: %s}\n" % PKG if self.box else ""
        if command.startswith("pidof"):
            return "4321\n" if self.alive or self.faults.get("unkillable") else "\n"
        if command.startswith("run-as"):
            return self.run_as(command)
        if command.startswith("df "):
            return "Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/x 9 1 1000000 1% /data\n"
        if command.startswith("dumpsys package"):
            return "  android.permission.POST_NOTIFICATIONS: granted=%s\n" % str(not self.blocked).lower()
        # Before Android 13 the appop blocks nothing: only the switch on the settings screen does.
        if command.startswith("am start -W -a android.settings.APP_NOTIFICATION_SETTINGS"):
            self.settings = True
        if command == "input keyevent 3":
            self.settings = False
        if command.startswith("pm revoke") and "POST_NOTIFICATIONS" in command:
            self.blocked = not self.faults.get("block_fails")
        if command.startswith("pm grant") and "POST_NOTIFICATIONS" in command:
            self.blocked = False
        if command.startswith("appops get com.android.shell"):
            return "WRITE_SMS: %s\n" % self.faults.get("shell_mode", "deny")
        if command == "getprop ro.crypto.type":
            return "file\n"
        if command.startswith("am get-started-user-state"):
            return "RUNNING_LOCKED\n" if self.locked else "RUNNING_UNLOCKED\n"
        if command.startswith("locksettings set-pin"):
            self.pin = command.split()[-1]
        if command.startswith("locksettings clear"):
            if self.faults.get("pin_stays"):
                return "Error\n"
            self.pin, self.locked = None, False
            return "Lock credential cleared\n"
        if command.startswith("input text") and self.pin and self.pin in command:
            self.unlock()
        if command == "date +%s":
            return "%d\n" % self.clock
        if command.startswith("su 0 date -u @") and not self.faults.get("clock_stuck"):
            self.clock = int(command.split("@")[1].split()[0])
        if command == "settings get global auto_time":
            return "1\n"
        if command == "dumpsys deviceidle force-idle":
            self.idle = True
        if command == "dumpsys deviceidle unforce":
            self.idle = False
        if command == "dumpsys deviceidle get deep":
            return "IDLE\n" if self.idle else "ACTIVE\n"
        if command.startswith("am get-standby-bucket"):
            return self.bucket + "\n"
        if command.startswith("am set-standby-bucket"):
            name = command.split()[-1]
            self.bucket = {"active": "10", "rare": "40", "restricted": "45"}.get(name, name)
        if command.startswith("uiautomator") and self.settings:
            switch = ('<node text="" class="android.widget.Switch" resource-id="com.android.settings:id/switch_widget" '
                      'checked="%s" enabled="true" bounds="[900,300][1000,360]" />' % str(not self.blocked).lower())
            return '<?xml version="1.0"?><hierarchy>%s</hierarchy>' % ("" if self.faults.get("no_switch") else switch)
        if command.startswith("input tap") and self.settings:
            stuck = self.faults.get("unblock_fails") and self.blocked
            if not (self.faults.get("block_fails") or stuck):
                self.blocked = not self.blocked
            return ""
        if command.startswith("uiautomator"):
            return ('<?xml version="1.0"?><hierarchy><node text="Clear all" resource-id="x" package="p" '
                    'bounds="[0,0][10,10]" /></hierarchy>')
        if command.startswith("input tap") and not self.faults.get("not_dismissable"):
            self.alerts = []
        return ""

    def run_as(self, command):
        if "rm -rf" in command:
            self.records, self.held, self.reserve, self.armed, self.refused = [], [], [], [], set()
            self.full = self.keeping = False
        elif "nohup" in command:
            self.keeping = True
            self.keepers.append((self.sent, command))
        elif "files/lab/filler" in command and "if=/dev/zero" in command:
            self.full = True
        elif "files/lab/probe" in command and "if=/dev/zero" in command:
            self.probes += 1
            freed = (self.faults.get("space_comes_back") and self.probes > 1) or (
                self.faults.get("frees_space") and not self.keeping
            )
            return "" if self.full and not freed else "WROTE\n"
        elif "rm -f files/lab/keep" in command:
            self.full = self.keeping = False
        elif "cat files/lab/summary" in command:
            return "\n".join(["1"] + self.summary) + "\n"
        elif "ls " in command:
            return "".join("%d.held\n" % i for i in range(len(self.held)))
        return ""

    def force_stop(self):
        self.shell("am force-stop " + PKG)


class Clock:
    def __init__(self):
        self.time = 0.0

    def now(self):
        return self.time

    def sleep(self, seconds):
        self.time += seconds


class BenchTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "report.md"
        self.said = []

    def bench(self, phone, runs=1, **options):
        clock = Clock()
        self.clock = clock
        return receive.Bench(
            phone, self.path, runs=runs, sleep=clock.sleep, now=clock.now, say=self.said.append,
            host_free=lambda: 10**12, **options
        )

    def send_hindi_as_text(self, bench, phone):
        """As on an emulator where raw messages arrive: the fake takes the text, not the PDUs."""

        def send_pdus(run, message, pdus):
            run.sent.append(message)
            bench.used_senders.add(message.sender)
            phone.console("sms send %s %s" % (message.sender, message.body))

        bench.raw = True
        bench.send_pdus = send_pdus

    def run_case(self, spec, runs=1, options=None, **faults):
        if self.path.exists():
            self.path.unlink()
        phone = Phone(**faults)
        self.phone = phone
        options = dict(options or {})
        hindi = options.pop("hindi", False)
        bench = self.bench(phone, runs, **options)
        if hindi:
            self.send_hindi_as_text(bench, phone)
        bench.setup()
        try:
            bench.run(spec)
        finally:
            bench.teardown()
        return [
            [cell.strip() for cell in line.strip("|\n ").split("|")]
            for line in self.path.read_text(encoding="utf-8").splitlines()[2:]
        ]

    def only_row(self, spec, **faults):
        rows = self.run_case(spec, **faults)
        self.assertEqual(1, len(rows), rows)
        return rows[0]

    def assertFailed(self, row):
        self.assertEqual(("1 of 1", "0"), (row[2], row[3]), row)

    def assertUnfinished(self, row, why):
        self.assertEqual(("0 of 1 (did not finish)", "0"), (row[2], row[3]), row)
        self.assertTrue(any(why in line for line in self.said), self.said)

    # The control case: one message, one row, one alert.

    def test_one_row_and_one_alert_pass(self):
        row = self.only_row("A16:control")

        self.assertEqual(("1 of 1", "1"), (row[2], row[3]), row)
        self.assertEqual("1, 1, 0, 0, 0, 1, 0, 1", row[4])

    def test_the_pass_waits_the_whole_window(self):
        self.only_row("A16:control")

        self.assertGreaterEqual(self.clock.time, receive.WINDOW)

    def test_a_loss_is_shown(self):
        row = self.only_row("A16:control", loss=True)

        self.assertFailed(row)
        self.assertEqual("1", row[4].split(", ")[3], row)

    def test_a_double_fails(self):
        row = self.only_row("A16:control", double=True)

        self.assertFailed(row)
        self.assertEqual("2", row[4].split(", ")[0], row)

    def test_a_missing_alert_fails(self):
        self.assertFailed(self.only_row("A16:control", no_alert=True))

    def test_an_alert_twice_fails(self):
        row = self.only_row("A16:control", alert_twice=True)

        self.assertFailed(row)
        self.assertEqual("2", row[4].split(", ")[1], row)

    def test_adb_dropped_is_did_not_finish(self):
        self.assertUnfinished(self.only_row("A16:control", adb_drops=True), "LabError")

    def test_an_unread_log_is_did_not_finish(self):
        self.assertUnfinished(self.only_row("A16:control", log_unreadable=True), "LabError")

    def test_a_message_that_never_reached_the_app_is_not_a_loss(self):
        self.assertUnfinished(self.only_row("A16:control", never_arrives=True), "never reached the app")

    def test_a_kill_that_did_not_fire_is_not_survived(self):
        rows = self.run_case("A16:before_save-process", kill_not_fired=True)

        for row in rows:
            self.assertUnfinished(row, "the kill never fired")

    def test_a_loss_is_shown_even_when_the_kill_did_not_fire(self):
        rows = self.run_case("A16:before_save-process", kill_not_fired=True, loss=True)

        self.assertFailed(rows[0])

    def test_a_kill_is_recorded_before_and_after_opening(self):
        rows = self.run_case("A16:before_save-process")

        self.assertEqual(3, len(rows), rows)
        self.assertIn("before opening", rows[0][0])
        self.assertIn("after opening", rows[1][0])
        self.assertIn("after a fresh start of the process", rows[2][0])
        self.assertEqual(["1", "1", "1"], [row[3] for row in rows])

    def test_what_was_seen_before_opening_stays_when_opening_fails(self):
        phone = Phone()
        bench = self.bench(phone)
        bench.setup()

        def broken():
            raise labkit.LabError("adb ended with status 1")

        bench.open_lab = broken
        bench.run("A16:before_save-process")
        rows = self.path.read_text(encoding="utf-8").splitlines()[2:]

        self.assertIn("| 1 of 1 | 1 |", rows[0])
        self.assertIn("did not finish", rows[1])

    def test_a_held_message_is_stored_once_the_store_takes_again(self):
        rows = self.run_case("A16:during_refusal-process")

        self.assertEqual("0, 1, 1, 0", ", ".join(rows[0][4].split(", ")[:4]), rows)
        self.assertEqual("1, 1, 0, 0", ", ".join(rows[1][4].split(", ")[:4]), rows)

    def test_a_loss_where_nothing_is_judged_is_counted(self):
        rows = self.run_case("A16:killed_twice-process", loss=True)

        self.assertIn("not judged", rows[1][0])
        self.assertEqual("1", rows[1][4].split(", ")[3], rows)

    def test_the_gap_of_a1_is_not_run_twice(self):
        self.assertFalse([c for c in receive.CASES["A1"] if c.startswith(("before_save", "during_refusal"))])

        rows = self.run_case("A16:before_save-process")

        self.assertIn("also the counted numbers of A1", rows[0][0])

    def test_a_loss_after_a_kill_is_shown_when_androids_line_has_rolled_out(self):
        rows = self.run_case("A16:before_save-process", loss=True, line_rolled_out=True)

        self.assertFailed(rows[0])

    # Removing rows

    def test_rows_are_removed_as_the_shell_user_when_adb_is_root(self):
        self.run_case("A16:control", rooted=True)

        self.assertEqual([], self.phone.rows)

    def test_the_script_stops_when_rows_stay(self):
        with self.assertRaises(receive.Stop):
            self.run_case("A16:control", delete_ignored=True)

        self.assertEqual(1, self.phone.sent)

    def test_the_script_stops_when_the_rows_cannot_be_read_to_remove_them(self):
        with self.assertRaises(receive.Stop):
            self.run_case("A16:control", adb_gone=True)

    # An alert belongs to its message

    def test_two_alerts_for_one_message_and_none_for_the_other_fail(self):
        for stand_in in ("first_told_twice", "summary_stands_in"):
            with self.subTest(stand_in=stand_in):
                rows = self.run_case("A16:two_back_to_back", **{stand_in: True})

                self.assertEqual(["0", "0", "0"], [row[3] for row in rows], rows)

    def test_a1_needs_an_alert_of_the_message_itself(self):
        rows = self.run_case("A1:after_save-process", no_alert=True)

        self.assertEqual("0", rows[1][3], rows)

    def test_a_held_message_allows_no_other_alert(self):
        rows = self.run_case("A16:during_refusal-process", extra_summary=True)

        self.assertEqual("0", rows[0][3], rows)

    # Opening the Lab

    def test_opening_and_a_fresh_start_are_told_apart(self):
        rows = self.run_case("A16:during_refusal-process", recovers_once=True)

        self.assertEqual("0, 1, 1, 0", ", ".join(rows[1][4].split(", ")[:4]), rows)
        self.assertEqual("1, 1, 0, 0", ", ".join(rows[2][4].split(", ")[:4]), rows)
        self.assertEqual(["0", "1"], [rows[1][3], rows[2][3]])

    def test_a_process_that_does_not_end_is_did_not_finish(self):
        with self.assertRaises(receive.Unfinished):
            self.bench(Phone(unkillable=True)).cold()

    # The third look

    def test_a_case_that_is_all_there_looks_after_a_fresh_start_once(self):
        rows = self.run_case("A16:before_save-process", runs=3)

        self.assertEqual(["3 of 3", "3 of 3", "1 of 1"], [row[2] for row in rows], rows)
        self.assertIn("had in 1 of 3 runs", rows[2][0])

    def test_a_case_with_something_missing_after_opening_looks_every_time(self):
        rows = self.run_case("A16:during_refusal-process", runs=3, recovers_once=True)

        self.assertEqual("3 of 3", rows[2][2], rows)
        self.assertIn("had in 3 of 3 runs", rows[2][0])

    # A18: who saved a row

    def test_a18_tells_our_row_from_another_apps(self):
        row = self.run_case("A18:creator", runs=3)[0]

        self.assertEqual(("3 of 3", "3"), (row[2], row[3]), row)
        self.assertEqual("1, 1, 1", row[4].split("; ")[0])
        self.assertEqual([], self.phone.rows)

    def test_a18_fails_when_the_other_row_reads_as_ours_or_ours_does_not(self):
        for fault, numbers in (("other_reads_ours", "1, 0, 2"), ("no_creator", "0, 0, 3")):
            row = self.only_row("A18:creator", **{fault: True})

            self.assertEqual(("0", numbers), (row[3], row[4]), row)

    def test_a18_gives_the_role_back_and_says_when_the_other_app_saved_nothing(self):
        self.assertUnfinished(self.only_row("A18:creator", other_saves_nothing=True), "saved no row")

    def test_a18_reads_no_more_than_the_id_and_the_creator(self):
        self.only_row("A18:creator")

        asked = [c for c in self.phone.shells if c.endswith("--projection _id:creator")]
        self.assertEqual(2, len(asked), asked)

    # A20: a message that comes after a crash

    def test_a20_passes_when_a_message_after_a_crash_is_saved(self):
        open_box, closed = self.run_case("A20:once")

        self.assertEqual(("1", "0, 1, 1, 0"), (open_box[3], open_box[4]), open_box)
        self.assertEqual(("1", "2, 2, 0"), (closed[3], closed[4]), closed)

    def test_a20_counts_a_message_lost_behind_the_box(self):
        open_box, closed = self.run_case("A20:once", box_at_crash=1)

        self.assertEqual(("0", "1, 0, 0, 1"), (open_box[3], open_box[4]), open_box)
        self.assertEqual(("0", "1, 1, 1"), (closed[3], closed[4]), closed)

    def test_a20_does_not_finish_when_the_box_stays_open(self):
        open_box, closed = self.run_case("A20:once", box_at_crash=1, box_stays=True)

        self.assertEqual("0", open_box[3], open_box)
        self.assertUnfinished(closed, "did not close")

    def test_a20_puts_the_crash_box_setting_back(self):
        self.run_case("A20:once", box_at_crash=1)

        changes = [c for c in self.phone.shells if "hide_error_dialogs" in c and "get" not in c]
        self.assertEqual("settings put global hide_error_dialogs 1", changes[2], changes)

    def test_a20_again_crashes_the_app_twice(self):
        self.assertEqual("0", self.run_case("A20:again", box_at_crash=2)[0][3])

    def test_a20_does_not_finish_without_a_crash(self):
        self.assertUnfinished(self.run_case("A20:once", crash_ignored=True)[0], "did not crash")

    # A19: more codes than the limit

    def test_a19_passes_when_the_newest_codes_show_and_the_rest_are_counted(self):
        row = self.only_row("A19:codes", keeps=24)

        self.assertEqual("1", row[3], row)
        self.assertEqual("30, 30, 24, 24, 0, 1, 6, 6, 0, 1, 6, 30", row[4])

    def test_a19_sends_five_more_than_the_limit_of_the_version(self):
        self.assertEqual(30, int(self.only_row("A19:codes")[4].split(", ")[0]))

    def test_a19_fails_when_an_older_code_shows_past_a_newer_one(self):
        row = self.only_row("A19:codes", keeps=24, newer_gives_way=True)

        self.assertEqual("0", row[3], row)
        self.assertNotEqual("0", row[4].split(", ")[4], row)

    def test_a19_fails_when_a_code_is_neither_showing_nor_counted(self):
        row = self.only_row("A19:codes", keeps=24, not_counted=True)

        self.assertEqual("0", row[3], row)
        self.assertEqual("6", row[4].split(", ")[8], row)

    def test_a19_fails_when_the_summary_shows_a_stale_number(self):
        row = self.only_row("A19:codes", keeps=24, stale_summary=True)

        self.assertEqual(("0", "5"), (row[3], row[4].split(", ")[10]), row)

    def test_a19_fails_when_the_limit_hid_nothing(self):
        self.assertEqual("0", self.only_row("A19:codes")[3])

    def test_a19_fails_when_a_code_never_alerted(self):
        row = self.only_row("A19:codes", keeps=24, one_never_alerted=True)

        self.assertEqual(("0", "29"), (row[3], row[4].split(", ")[11]), row)

    def test_a18_puts_the_app_back_as_it_was_prepared(self):
        self.only_row("A18:creator")

        shells = self.phone.shells
        other = min(i for i, c in enumerate(shells)
                    if c.startswith("cmd role add-role-holder") and c.endswith("apps.messaging"))
        read = next(i for i, c in enumerate(shells) if c.endswith("--projection _id:creator"))
        self.assertTrue(any(c.startswith("pm grant") for c in shells[other:read]))

    def test_the_new_cases_are_listed(self):
        self.assertEqual((3, 1), (receive.CASES["A18"]["creator"][1], receive.CASES["A19"]["codes"][1]))

    # The modem had it and the app did not

    def test_a_message_never_handed_over_fails_the_run_and_names_the_loss(self):
        rows = self.run_case("A16:before_save-process", not_handed=True)

        self.assertEqual(["1 of 1"] * 3, [row[2] for row in rows], rows)
        self.assertEqual(["0"] * 3, [row[3] for row in rows], rows)
        self.assertTrue(all(row[4].startswith("lost=1 sent=1 modem=1 handed=0 rows=0") for row in rows), rows)

    def test_one_of_five_not_handed_over_is_a_loss(self):
        row = self.only_row("A15:idle", one_not_handed=True)

        self.assertEqual(("1 of 1", "0"), (row[2], row[3]), row)
        self.assertTrue(row[4].startswith("lost=1 sent=5 modem=5 handed=4 rows=4"), row)

    def test_a_loss_never_passes_where_no_row_is_the_rule(self):
        rows = self.run_case("A5:blocked", options=dict(hindi=True), not_handed=True)

        self.assertEqual(("0", "lost=1"), (rows[0][3], rows[0][4][:6]), rows)

    def test_without_the_modem_line_it_is_did_not_finish(self):
        self.assertUnfinished(self.only_row("A16:control", not_handed=True, no_modem_line=True), "never reached")

    def test_a_loss_is_recorded_when_the_modem_count_is_only_partly_there(self):
        row = self.only_row("A15:idle", one_not_handed=True, modem_misses_one=True)

        self.assertEqual(("1 of 1", "0"), (row[2], row[3]), row)
        self.assertTrue(row[4].startswith("lost=1 sent=5 modem=4 handed=3 rows=3"), row)

    def test_one_part_of_a_long_text_at_the_modem_is_not_the_message(self):
        for row in self.run_case("A16:long-process", not_handed=True):
            self.assertEqual("0 of 1 (did not finish)", row[2], row)

    def test_an_exact_repeat_that_android_drops_is_no_loss(self):
        row = self.run_case("A6:identical_same_sent_time", options=dict(hindi=True), one_not_handed=True)[0]

        self.assertEqual(("1 of 1", "1", "2, 1, 1, 1"), (row[2], row[3], row[4][:10]), row)

    def test_an_exact_repeat_case_with_neither_handed_over_is_a_loss(self):
        row = self.run_case("A6:identical_same_sent_time", options=dict(hindi=True), not_handed=True)[0]

        self.assertEqual(("0", "lost=2"), (row[3], row[4][:6]), row)

    # Runs

    def test_fewer_runs_than_the_rule_asks_make_a_trial(self):
        self.assertIn("trial", self.only_row("A16:control")[0])

        self.assertNotIn("trial", self.run_case("A16:control", runs=20)[0][0])

    def test_a_case_can_be_continued(self):
        row = self.run_case("A16:control", runs=20, options=dict(runs_from=19))[0]

        self.assertEqual("2 of 2", row[2], row)
        self.assertIn("runs 19 to 20", row[0])

    def test_setup_needs_the_alert_too(self):
        phone = Phone(no_alert=True)
        phone.sent = 1  # So that the control is faulty.

        with self.assertRaises(receive.Stop):
            self.bench(phone).setup()

    def test_what_was_changed_is_put_back(self):
        self.run_case("A15", shell_mode="ignore")

        self.assertIn("appops set com.android.shell WRITE_SMS ignore", self.phone.shells[-8:])
        self.assertEqual("10", self.phone.bucket)

    # Raw messages and the alphabet

    def test_one_slow_raw_message_does_not_decide(self):
        self.assertTrue(self.bench(Phone(raw_late=True)).raw_arrives())

    def test_a_long_text_in_english_says_that_hindi_was_not_measured(self):
        rows = self.run_case("A5:dismiss")

        self.assertTrue(all("Hindi not measured" in row[0] for row in rows), rows)
        self.assertIn("Hindi not measured", self.run_case("A16:long-process")[0][0])

    # A3

    def test_a3_passes_with_two_messages_held_over_a_restart(self):
        self.assertEqual("1", self.only_row("A3:locked")[3])
        self.assertIsNone(self.phone.pin)

    def test_a3_needs_both_messages_at_the_modem_while_locked(self):
        self.assertUnfinished(self.only_row("A3:locked", modem_sees_one=True), "while locked")

    def test_a3_says_when_the_pin_stays(self):
        with self.assertRaises(receive.Stop):
            self.run_case("A3:locked", pin_stays=True)

    # A4

    def test_a4b_passes_when_every_message_that_reached_the_app_is_a_row(self):
        recorded, judged = self.run_case("A4:full_at_once")

        self.assertEqual(("1 of 1", "0"), (recorded[2], recorded[3]), recorded)
        self.assertEqual("1000000, 1000000, 3, 3, 3, 0, 0", recorded[4])
        self.assertEqual("1", judged[3])
        self.assertFalse(self.phone.full)

    def test_a4_keeps_the_disk_full_while_the_messages_are_sent(self):
        rows = self.run_case("A4:full_at_once", frees_space=True)

        self.assertEqual("1", rows[1][3], rows)
        # Started after setup's one message and before the first of the run, and ended.
        self.assertEqual([1], [sent for sent, _ in self.phone.keepers])
        self.assertFalse(self.phone.keeping)

    def test_the_loop_that_keeps_the_disk_full_ends_by_itself(self):
        self.run_case("A4:reserve_full")

        script = self.phone.keepers[0][1]
        self.assertIn("$(date +%s)+" + str(receive.KEEP_SECONDS), script)
        self.assertIn("-lt $end", script)
        self.assertIn("[ -e files/lab/keep ]", script)
        self.assertGreater(receive.KEEP_SECONDS, 75 + 3 + receive.WINDOW)

    def test_the_loop_is_ended_when_the_run_breaks_off(self):
        self.run_case("A4:full_at_once", adb_drops=True)

        self.assertTrue(self.phone.keepers)
        self.assertFalse(self.phone.keeping)
        self.assertFalse(self.phone.full)

    def test_a4b_records_what_it_saw_when_the_disk_did_not_stay_full(self):
        recorded, judged = self.run_case("A4:full_at_once", space_comes_back=True)

        self.assertEqual("1000000, 1000000, 3, 3, 3, 0, 4", recorded[4])
        self.assertUnfinished(judged, "did not stay full")

    def test_a4b_a_message_android_refused_is_a_number_and_no_pass(self):
        recorded, judged = self.run_case("A4:full_at_once", refuses_when_full=True)

        self.assertEqual(("1 of 1", "0"), (recorded[2], recorded[3]), recorded)
        self.assertEqual("1000000, 1000000, 3, 3, 0, 3, 0", recorded[4])
        self.assertUnfinished(judged, "no message reached")

    def test_a4b_a_message_that_reached_the_app_and_is_nowhere_is_a_loss(self):
        recorded, judged = self.run_case("A4:full_at_once", loss=True)

        self.assertEqual("1000000, 1000000, 3, 3, 3, 0, 0", recorded[4])
        self.assertFailed(judged)
        self.assertEqual("3", judged[4].split(", ")[-1])

    def test_a4b_counts_refused_only_when_the_modem_got_all(self):
        rows = self.run_case("A4:full_at_once", refuses_when_full=True, no_modem_line=True)

        self.assertUnfinished(rows[0], "modem")

    def test_a4_reserve_measures_what_reached_the_app(self):
        judged, refused = self.run_case("A4:reserve_full")

        self.assertEqual(("1 of 1", "1", "1, 1, 0, 1"), (judged[2], judged[3], judged[4]), judged)
        self.assertEqual("0 of 0", refused[2], refused)

    def test_a4_reserve_is_not_judged_when_android_refused_the_message(self):
        judged, refused = self.run_case("A4:reserve_full", refuses_when_full=True)

        self.assertEqual("0 of 0", judged[2], judged)
        self.assertIn("had in 0 of 1", judged[0])
        self.assertIn("Android refused it, the reserve was not needed", refused[0])
        self.assertEqual(("1 of 1", "0", "1, 0, 0, 0"), (refused[2], refused[3], refused[4]), refused)

    def test_a4_reserve_without_the_modem_line_is_did_not_finish(self):
        for row in self.run_case("A4:reserve_full", refuses_when_full=True, no_modem_line=True):
            self.assertUnfinished(row, "never reached the phone")

    def test_a4_reserve_fails_when_the_message_reached_the_app_and_is_nowhere(self):
        judged, refused = self.run_case("A4:reserve_full", loss=True)

        self.assertFailed(judged)
        self.assertEqual("0 of 0", refused[2], refused)

    def test_a4_reserve_is_did_not_finish_when_the_disk_did_not_stay_full(self):
        judged, _ = self.run_case("A4:reserve_full", space_comes_back=True)

        self.assertUnfinished(judged, "did not stay full")

    # A5

    def test_a5_passes_when_the_pieces_join_and_go(self):
        rows = self.run_case("A5:dismiss", options=dict(hindi=True))

        self.assertEqual(["1", "1"], [row[3] for row in rows], rows)
        self.assertEqual("1, 3, 3000, 3000, 1", rows[0][4])

    def test_a5_a_copy_shown_twice_fails_and_is_counted_as_two_sets(self):
        row = self.run_case("A5:dismiss", copy_twice=True)[0]

        self.assertEqual(("0", "2, 6, 6000, 3000, 0"), (row[3], row[4]), row)

    def test_a5_alerts_that_were_not_dismissed_are_did_not_finish(self):
        rows = self.run_case("A5:dismiss", not_dismissable=True)

        self.assertUnfinished(rows[1], "not dismissed")

    def test_a5_reads_the_block_back(self):
        self.assertEqual("1", self.run_case("A5:blocked", options=dict(hindi=True))[0][3])
        self.assertUnfinished(self.only_row("A5:blocked", block_fails=True), "could not be blocked")

    def test_a5_turns_notifications_off_on_the_settings_screen_and_on_again(self):
        self.only_row("A5:blocked")

        taps = [command for command in self.phone.shells if command == "input tap 950 330"]
        self.assertEqual((2, False), (len(taps), self.phone.blocked))

    def test_a5_says_when_the_settings_screen_has_no_switch(self):
        self.assertUnfinished(self.only_row("A5:blocked", no_switch=True), "no switch")

    def test_an_english_a5_never_adds_to_passed(self):
        for case in ("dismiss", "blocked"):
            rows = self.run_case("A5:" + case)

            self.assertEqual({"0"}, {row[3] for row in rows}, rows)

    def test_a5_says_when_the_switch_stays_off(self):
        with self.assertRaises(receive.Stop):
            self.run_case("A5:blocked", unblock_fails=True)

    # A13

    def test_a13_passes_when_the_time_moved_a_day(self):
        for case in ("forward", "back"):
            rows = self.run_case("A13:" + case)

            self.assertEqual(["1", "1"], [row[3] for row in rows], rows)

    def test_a13_a_time_that_did_not_move_is_did_not_finish(self):
        rows = self.run_case("A13:forward", date_not_moved=True)

        self.assertUnfinished(rows[0], "moved")

    # A15

    def test_a15_that_left_idle_at_the_last_message_is_did_not_finish(self):
        self.assertUnfinished(self.only_row("A15:idle", leaves_idle_at_the_end=True), "left idle")

    def test_a15_passes_when_idle_throughout(self):
        self.assertEqual("1", self.only_row("A15:idle")[3])

    def test_a15_that_left_idle_is_did_not_finish(self):
        self.assertUnfinished(self.only_row("A15:idle", leaves_idle=True), "left idle")

    # A17

    def test_a17_passes_when_the_summary_says_what_it_stands_for(self):
        rows = self.run_case("A17:limit")

        self.assertEqual(["1", "1"], [row[3] for row in rows], rows)
        self.assertIn("recorded, not judged", rows[0][0])
        self.assertEqual(["1", "2", "49"], rows[0][4].split(", ")[-3:], rows)

    def test_a17_fails_when_the_summary_says_less(self):
        rows = self.run_case("A17:limit", summary_undercounts=True)

        self.assertEqual("0", rows[1][3], rows)

    def test_only_rows_of_the_run_are_removed(self):
        phone = Phone()
        phone.save("+915550999999", "Made-up older message")
        phone.rows[0]["address"] = "AX-DEMOCO-S"
        bench = self.bench(phone)
        bench.setup()
        bench.run("A16:control")
        bench.teardown()

        self.assertEqual(["Made-up older message"], [r["body"] for r in phone.rows])

    def test_the_role_goes_back_to_who_had_it(self):
        self.run_case("A16:control")

        self.assertEqual("com.google.android.apps.messaging", self.phone.holder)

    def test_output_holds_no_text_and_no_number(self):
        self.run_case("A16:control", double=True)

        everything = self.path.read_text(encoding="utf-8") + "\n".join(self.said)
        self.assertNotIn("+915550", everything)
        self.assertNotIn("Made-up test", everything)


class ParseTest(unittest.TestCase):
    def test_reads_rows_with_line_breaks_in_the_text(self):
        output = (
            "Row: 0 _id=7, address=AX-DEMOCO-S, date=10, date_sent=9, seen=0, read=1, body=one, two=3\nthree\n"
            "Row: 1 _id=8, address=NULL, date=11, date_sent=0, seen=1, read=0, body=\n"
        )

        rows = receive.parse_inbox(output)

        self.assertEqual([7, 8], [r.id for r in rows])
        self.assertEqual("one, two=3\nthree", rows[0].body)
        self.assertEqual((0, 1), (rows[0].seen, rows[0].read))

    def test_a_failed_query_is_not_an_empty_one(self):
        self.assertEqual([], receive.parse_inbox("No result found.\n"))
        with self.assertRaises(labkit.LabError):
            receive.parse_inbox("Error while accessing provider\n")

    def test_reads_the_role_holder_of_both_layouts(self):
        for dump in (
            "  name=android.app.role.DIALER\n  holders=a.b\n  name=android.app.role.SMS\n  holders=c.d\n",
            "{ name=android.app.role.SMS holders=c.d }",
        ):
            self.assertEqual("c.d", receive.role_holder(dump))
        self.assertEqual("", receive.role_holder("  name=android.app.role.SMS\n  fallback_enabled=true\n"))

    def test_reads_tags_and_texts_of_notifications(self):
        dump = (
            "Current Notification Manager state:\n  Notification List:\n"
            "    NotificationRecord(0x1: pkg=%s user=UserHandle{0} id=2 tag=LAST:5 importance=4 key=k)\n"
            "      extras={\n        android.text=String (abc (d) e)\n      }\n"
            "    NotificationRecord(0x2: pkg=%s user=UserHandle{0} id=2147483647 tag=ranker_group importance=4 key=k)\n"
            "  Other section\n"
        ) % (PKG, PKG)

        records = receive.notification_records(dump)

        self.assertEqual([(2, "LAST:5", "abc (d) e")], records)

    def test_no_dump_is_not_no_alerts(self):
        with self.assertRaises(labkit.LabError):
            receive.notification_records("")

    def test_every_case_is_listed_with_its_runs(self):
        self.assertEqual(
            {"A%d" % n for n in range(1, 21)} | {"STORE"}, set(receive.CASES)
        )


if __name__ == "__main__":
    unittest.main()
