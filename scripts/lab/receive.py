#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Receive experiments A1 to A17 and the store probes, on a test emulator only.

    receive.py --serial emulator-5554 --report results.md [--runs N] [--runs-from N] A1 A16:control
    receive.py --list

Name an experiment to run all its cases, or EXPERIMENT:CASE for one. The debug build must be
installed; A9, A10, A11 and STORE also need the test APK, and A14 needs --apk.

A run ends passed, failed, or "did not finish" when it could not tell. A message counts as sent
only by what the phone shows. Output holds ids, counts and states only.
"""

import argparse
import os
import re
import shlex
import shutil
import subprocess
import sys
import time
import xml.etree.ElementTree as ElementTree
from collections import Counter, namedtuple
from pathlib import Path

import labkit
import pdu

PKG = labkit.PACKAGE
TEST_RUNNER = PKG + ".test/androidx.test.runner.AndroidJUnitRunner"
PROBE_CLASS = PKG + ".lab.StoreProbeTest"
ACTIVITY = PKG + "/.lab.LabActivity"
DELIVER_RECEIVER = "LabSmsDeliverReceiver"
MESSAGING_APPS = ("com.google.android.apps.messaging", "com.android.messaging")
SMS_ROLE = "android.app.role.SMS"

# The wait of a result that says "nothing came" or "no second one came", from the send.
WINDOW = 20
# The same, from the moment the Lab was opened.
OPEN_WINDOW = 10
AFTER_BOOT = 30
PIN = "1111"
# Left free by the first step of filling /data, before it is filled until writes fail.
MARGIN_KB = 64 * 1024
# Kept free on the computer, whose disk the emulator's image takes its space from.
HOST_KEEP_BYTES = 15 * 10**9
# The loop that keeps the disk full ends by itself after this long, also when adb no longer answers.
KEEP_SECONDS = 600
ALERTS = 60
CODE_TEXT = "Your OTP is 246810. Made up."
# The most characters of a plain SMS, and of each part of a longer one.
SINGLE_SMS, PART_OF_SMS = 160, 153
# How many notifications of one app Android keeps: fewer on versions 29 and 30.
LOW_LIMIT_APIS = (29, 30)
# Who a row's `creator` names, as A18 prints it.
THE_OTHER_APP, THIS_APP, NO_CREATOR, ANOTHER = 1, 2, 3, 4
# A raw message is tried this often before "raw messages do not arrive" holds for the session.
RAW_TRIES = 3
# The experiments for which the rule names a number of runs: fewer make a trial.
RULE_RUNS = ("A1", "A16")
# How far the row's time may be from "one day away" after the clock was set.
MOVED_SLACK_HOURS = 1

HELP_END = """
What a run of this script leaves changed on the emulator: the Lab's receivers stay enabled and its
permissions granted; the event log of the last run stays, the rest of the Lab's state is removed; the
log buffers were cleared and made 8 MB; the screen was woken. A14 leaves the app as a plain new
install. Put back: the SMS role, hide_error_dialogs, the shell's WRITE_SMS, the standby bucket,
automatic time, the screen lock and battery state, and A5's notification switch.
"""

A1_GAP = ("A1's before_save and during_refusal are the same steps as A16's: their counted numbers are "
          "the lost column of A16's rows of the same names.")

# What the Lab keeps between runs. Removed before each one.
STATE_FILES = ("events.csv", "armed", "refuse-*", "second", "incoming_hold", "reserve", "alert_floor", "summary",
               "keep", "filler", "probe")
PERMISSIONS = ("RECEIVE_SMS", "READ_SMS", "SEND_SMS", "RECEIVE_MMS", "RECEIVE_WAP_PUSH", "READ_PHONE_STATE",
               "READ_PHONE_NUMBERS", "READ_CONTACTS")

# Android's log: a delivery handed to the Lab, and a message arriving from the modem.
DELIVERED = re.compile(r"Delivering SMS to: %s\b" % re.escape(PKG))
MODEM = re.compile(r"UNSOL_RESPONSE_NEW_SMS\b|\bRILJ\b.*\]\s*<\s*(?:UNSOL_)?(?:RESPONSE_)?NEW_SMS\b")
RECORD = re.compile(r"\s*NotificationRecord\([^:]*: pkg=(\S+) .*? id=(-?\d+) tag=(.*?) importance=")
ALERT_TEXT = re.compile(r"\s*android\.text=\w+ \((.*)\)\s*$")
SOUND = re.compile(r"notification_alert\s*:\s*\[[^\]]*?%s[^\]]*,(\d),(\d),(\d)\]" % re.escape(PKG))
ROW_START = re.compile(r"^Row: \d+ ", re.MULTILINE)
ROW = re.compile(
    r"_id=(\d+), address=(.*?), date=(-?\d+), date_sent=(-?\d+), seen=(\d+), read=(\d+), body=(.*)", re.DOTALL
)
STEPS_OF_A_MESSAGE = ("RECEIVED", "SECOND_BROADCAST", "KILLED", "SAVED", "HELD", "RESERVED", "LAST_COPY")

Row = namedtuple("Row", "id address date date_sent seen read body")
Message = namedtuple("Message", "sender body")


class Unfinished(Exception):
    """A run that tested nothing, or whose outcome could not be read. It is never a pass."""


class NeverHanded(Unfinished):
    """The modem had a message and the app was never handed it: a loss, recorded as a failed run."""

    def __init__(self, seen, lost):
        super().__init__("the modem had a message that the app was never handed")
        self.numbers = "lost=%d sent=%d modem=%d handed=%d rows=%d held=%d alerts=%d" % (
            lost, seen.messages, seen.modem, seen.delivered, seen.rows, seen.held, len(seen.alerts))


class Stop(Exception):
    """No later result could be trusted, so the script ends."""


ADB_ERRORS = (labkit.LabError, subprocess.TimeoutExpired, TimeoutError)
# Whatever ends a run, or a step of putting things back, without its answer.
NO_ANSWER = ADB_ERRORS + (Unfinished, ValueError, IndexError, KeyError)


def parse_inbox(output):
    """The rows of `content query`, whose text column comes last and may hold line breaks."""
    if output.strip() == labkit.NO_ROWS:
        return []
    starts = [match.end() for match in ROW_START.finditer(output)]
    if not starts or not output.startswith("Row: "):
        # The output is left out: an error can quote content.
        raise labkit.LabError("The query of the inbox failed")
    rows = []
    for chunk in ROW_START.split(output)[1:]:
        match = ROW.fullmatch(chunk[:-1] if chunk.endswith("\n") else chunk)
        if not match:
            raise labkit.LabError("A row of the inbox could not be read")
        record_id, address, date, date_sent, seen, read, body = match.groups()
        rows.append(Row(int(record_id), address, int(date), int(date_sent), int(seen), int(read), body))
    return rows


def role_holder(dump):
    """The holder of the SMS role in `dumpsys role`, or "" when nothing holds it."""
    at = dump.find("name=" + SMS_ROLE)
    if at < 0:
        raise labkit.LabError("The roles could not be read")
    block = dump[at + 5 :].split("name=")[0]
    match = re.search(r"holders=([\w.]+)", block)
    return match.group(1) if match else ""


def notification_records(dump):
    """(id, tag, text) of each notification of the Lab. The text is None unless the dump has it."""
    if "Notification" not in dump:
        # An empty answer must not read as "no alerts".
        raise labkit.LabError("The notifications could not be read")
    records, listed, current = [], False, None
    for line in dump.splitlines():
        if line.strip() == "Notification List:":
            listed = True
            continue
        if listed and line.strip() and len(line) - len(line.lstrip()) <= 2:
            listed = False
        if not listed:
            continue
        match = RECORD.match(line)
        if match:
            current = None
            if match.group(1) == PKG and not labkit.is_group_header(int(match.group(2)), match.group(3)):
                current = len(records)
                records.append((int(match.group(2)), match.group(3), None))
            continue
        text = ALERT_TEXT.match(line)
        if text and current is not None:
            records[current] = records[current][:2] + (text.group(1),)
    return records


class Table:
    """The report. All rows of this script are written again after every record, so none is lost."""

    def __init__(self, path, api):
        self.path = Path(path)
        self.api = api

    def rows(self, names, runs):
        before = self.path.read_text(encoding="utf-8") if self.path.exists() else labkit.Report.HEADER
        group = _Rows(self, before, names, runs)
        group.write()
        return group


class _Rows:
    def __init__(self, table, before, names, runs):
        self.table = table
        self.before = before
        self.runs = runs
        self.rows = [{"name": name, "done": 0, "passed": 0, "raw": [], "of": runs, "counted": False} for name in names]

    def count_in_title(self, index):
        """This row is not looked at in every run: its title says in how many."""
        self.rows[index]["counted"] = True

    def skip(self, index):
        self.rows[index]["of"] -= 1
        self.write()

    def record(self, index, passed, *raw):
        if any(not isinstance(value, (int, float)) for value in raw):
            raise TypeError("Raw values are numbers only")
        self._add(index, passed, ", ".join(str(int(value) if isinstance(value, bool) else value) for value in raw))

    def fail(self, index, numbers):
        """A failed run whose numbers are named, as they are not those of this row's legend."""
        self._add(index, False, numbers)

    def _add(self, index, passed, numbers):
        row = self.rows[index]
        row["done"] += 1
        row["passed"] += bool(passed)
        row["raw"].append(numbers)
        self.write()

    def write(self):
        lines = []
        for row in self.rows:
            runs = "%d of %d" % (row["done"], row["of"])
            if row["done"] < row["of"]:
                runs += " (did not finish)"
            name = row["name"]
            if row["counted"]:
                name += " (had in %d of %d runs)" % (row["done"], self.runs)
            cells = (name, self.table.api, runs, row["passed"], "; ".join(row["raw"]))
            lines.append("| %s | %s | %s | %s | %s |\n" % cells)
        temporary = self.table.path.with_name(self.table.path.name + ".tmp")
        temporary.write_text(self.before + "".join(lines), encoding="utf-8")
        os.replace(temporary, self.table.path)


class Run:
    """What one run sent, and what was there before it."""

    def __init__(self, before_ids):
        self.before_ids = before_ids
        self.sent = []
        self.baseline = set()
        # Lines the modem logs beyond one for each message: a long text comes in parts.
        self.extra_parts = 0


class Seen:
    """One look at the phone, for the messages of a run."""

    def __init__(self, run, rows, alerts, held, events, log):
        new = [row for row in rows if row.id not in run.before_ids]
        senders = {m.sender for m in run.sent}
        expected = Counter(run.sent)
        mine = [row for row in new if row.address in senders]
        found = Counter(Message(row.address, row.body) for row in mine)
        self.messages = len(run.sent)
        self.rows = len(mine)
        # A row of ours whose text is not the one sent: the message is not there.
        self.altered = sum(count for message, count in found.items() if message not in expected)
        self.other = len(new) - len(mine)
        self.stored = sum(min(found[m], count) for m, count in expected.items())
        self.exact = all(found[m] == count for m, count in expected.items()) and not self.altered
        self.found = [row for row in mine if Message(row.address, row.body) in expected]
        self.alerts = [(i, tag) for i, tag in alerts if (i, tag) not in run.baseline]
        # An alert belongs to a message by the tag of its row, or of the time it was held under.
        self.row_alerts = [
            sum(tag.startswith("SMS:%d:" % row.id) or tag == "HELD:%d" % row.date for _, tag in self.alerts)
            for row in self.found
        ]
        self.held_alerts = sum(tag.startswith("HELD:") for _, tag in self.alerts)
        self.held = held
        self.lost = max(0, self.messages - self.stored - held)
        self.events = events
        self.kills = sum(e.step == "KILLED" for e in events)
        self.posts = sum(e.step == "ALERTED" for e in events)
        self.saved_late = sum(e.step == "SAVED_LATE" for e in events)
        self.delivered = sum(1 for line in log.splitlines() if DELIVERED.search(line))
        self.modem = sum(1 for line in log.splitlines() if MODEM.search(line))
        self.modem_messages = max(0, self.modem - run.extra_parts)

    def count(self, step):
        return sum(e.step == step for e in self.events)

    @property
    def trace_in_app(self):
        return bool(self.delivered or self.rows or self.held or self.alerts) or any(
            e.step in STEPS_OF_A_MESSAGE for e in self.events
        )

    def told(self):
        """Every message is a row, and each has an alert of its own."""
        return self.exact and all(count >= 1 for count in self.row_alerts)

    def once_each(self):
        """One row and one alert for every message, and nothing else."""
        return (
            self.exact
            and all(count == 1 for count in self.row_alerts)
            and len(self.alerts) == self.messages
        )


class Bench:
    def __init__(self, device, report, runs=None, apk=None, sleep=time.sleep, now=time.monotonic, say=print,
                 host_free=lambda: shutil.disk_usage(Path.home()).free, runs_from=1):
        self.device = device
        self.table = Table(report, device.api)
        self.runs = runs
        self.runs_from = runs_from
        self.apk = apk
        self.sleep = sleep
        self.now = now
        self.say = say
        self.host_free = host_free
        # Set once Android's log has shown a delivery of a message that was then saved.
        self.log_proven = False
        self.raw = None
        self.next_number = int(time.time()) % 800_000
        self.used_senders = set()
        self.holder_before = None
        self.dialogs_before = None
        self.shell_sms_before = None
        self.switch_tapped = False

    # The phone. Whatever cannot be read raises, and is never read as nothing.

    def shell(self, command, timeout=60):
        return self.device.shell(command, timeout=timeout)

    def run_as(self, script, timeout=60):
        return self.shell("run-as %s sh -c %s" % (PKG, shlex.quote(script)), timeout=timeout)

    def command(self, name, /, **args):
        mark = len(self.device.events())
        self.device.command(name, **args)
        answers = [e for e in self.device.events()[mark:] if e.area == "PROBE" and e.step in ("RESULT", "ERROR")]
        if not answers or answers[-1].step != "RESULT":
            raise Unfinished("the Lab command %s failed" % name)

    def inbox(self):
        return parse_inbox(
            self.shell("content query --uri content://sms/inbox --projection _id:address:date:date_sent:seen:read:body")
        )

    def notifications(self, text=False):
        return notification_records(self.shell("dumpsys notification" + (" --noredact" if text else "")))

    def alerts(self):
        return [(record_id, tag) for record_id, tag, _ in self.notifications()]

    def held(self):
        names = self.run_as("ls files/lab/incoming_hold 2>/dev/null; true")
        return sum(name.strip().endswith(".held") for name in names.splitlines())

    def android_log(self):
        return self.shell("logcat -b radio -b main -b system -d")

    def look(self, run):
        return Seen(run, self.inbox(), self.alerts(), self.held(), self.device.events(), self.android_log())

    def watch(self, run, seconds=WINDOW):
        """The phone after the whole wait, so that "nothing came" and "no second one" are true."""
        self.sleep(seconds)
        return self.look(run)

    def until(self, check, seconds, interval=0.5):
        """The first true value of `check`, or None when the time is up."""
        deadline = self.now() + seconds
        while True:
            result = check()
            if result or self.now() >= deadline:
                return result or None
            self.sleep(interval)

    def require_arrival(self, seen, phone_is_enough=False):
        """A message that never reached the phone says nothing about the app; one the modem had and
        the app was never handed is lost.

        With `phone_is_enough`, for cases that are only counted: the modem having it is enough, since
        a stopped app may be handed nothing, and that is the loss to count.
        """
        if phone_is_enough and seen.modem:
            return
        if not seen.trace_in_app:
            if seen.modem_messages:
                raise NeverHanded(seen, min(seen.lost, seen.modem_messages))
            if self.log_proven:
                raise Unfinished("the message never reached the app (Android's log)")
            raise Unfinished("no trace of the message, and Android's log cannot be read here")
        if seen.lost and self.log_proven:
            # A line of the app's own also shows that it was reached: Android's line may have rolled out.
            received = len({e.id for e in seen.events if e.step == "RECEIVED"})
            of_the_app = int(any(e.step in STEPS_OF_A_MESSAGE for e in seen.events))
            reached = max(seen.delivered, seen.stored + seen.held, received, of_the_app)
            never = seen.messages - reached
            if never > 0 and seen.modem_messages > reached:
                raise NeverHanded(seen, min(seen.lost, seen.modem_messages - reached))
            if never >= seen.lost:
                raise Unfinished("a message never reached the app (Android's log)")
        if seen.lost and seen.other:
            raise Unfinished("a new row has another sender than the one used")

    # Sending

    def message(self, text=None, sender=None):
        """A made-up message with its own sender and text, so that nothing counts as a repeat."""
        self.next_number += 1
        number = self.next_number % 1_000_000
        sender = sender or "+915550%06d" % number
        return Message(sender, text or "Made-up test %d" % number)

    def send(self, run, message=None):
        message = message or self.message()
        run.sent.append(message)
        self.used_senders.add(message.sender)
        if len(message.body) > SINGLE_SMS:
            run.extra_parts += (len(message.body) - 1) // PART_OF_SMS
        self.device.console("sms send %s %s" % (message.sender, message.body))
        return message

    def send_pdus(self, run, message, pdus):
        run.sent.append(message)
        self.used_senders.add(message.sender)
        run.extra_parts += len(pdus) - 1
        for part in pdus:
            self.device.console("sms pdu " + part)

    def long_message(self, hindi_length):
        """A long message and how to send it: raw Hindi where that arrives, else long plain text."""
        plain = self.message()
        if not self.raw_arrives():
            body = (plain.body + " made-up long line" * 200)[:hindi_length]
            return Message(plain.sender, body.rstrip()), None
        body = (plain.body + " यह एक बनावटी परीक्षण संदेश है" * 200)[:hindi_length].rstrip()
        parts = pdu.long_message(plain.sender, body, reference=self.next_number % 256)
        return Message(plain.sender, body), parts

    def send_long(self, run, hindi_length=200):
        message, parts = self.long_message(hindi_length)
        if parts is None:
            self.send(run, message)
        else:
            self.send_pdus(run, message, parts)
        return message

    def raw_arrives(self):
        """Some emulators answer OK to a raw message and drop it. A slow one must not decide."""
        if self.raw is None:
            arrived = False
            for _ in range(RAW_TRIES):
                run = self.reset(Run(set()))
                message = self.message()
                self.send_pdus(run, message, [pdu.deliver(message.sender, message.body.encode("utf-16-be"), pdu.UCS2)])
                # A raw message that reached the app and was not saved still arrived: that shows as a loss.
                arrived = bool(self.until(lambda: self._arrived(run), WINDOW))
                self.cleanup(run)
                if arrived:
                    break
            self.raw = arrived
        return self.raw

    def alphabet(self):
        """What a long text of this script is written in, for the title of its rows."""
        return "Hindi" if self.raw_arrives() else "English only: Hindi not measured"

    def _arrived(self, run):
        seen = self.look(run)
        return seen if seen.rows or seen.delivered else None

    # The state of the phone

    def reset(self, run=None, opener=None):
        """Stops the app, removes what the Lab keeps, and leaves it closed with the switches off."""
        self.shell("input keyevent 224; wm dismiss-keyguard")
        self.device.force_stop()
        self.run_as("cd files/lab 2>/dev/null && rm -rf %s; true" % " ".join(STATE_FILES))
        for buffers in ("-b radio -b main -b system", "-b events", "-b crash"):
            self.device.clear_log(buffers, sleep=self.sleep)
        # Opening it also takes it out of the stopped state, in which nothing is delivered.
        (opener or self.start_lab)()
        self.command("enable")
        self.command("prepare")
        self.cold()
        self.run_as("rm -f files/lab/events.csv")
        run = run or Run(set())
        run.before_ids = {row.id for row in self.inbox()}
        run.baseline = set(self.alerts())
        return run

    def start_lab(self):
        self.shell("am start -W -n " + ACTIVITY)

    def cold(self):
        """Ends the process without touching what it posted, as Android does to a closed app."""
        self.shell("input keyevent 3")
        self.sleep(1)
        self.shell("am kill " + PKG)
        self.sleep(1)
        pids = [p for p in self.shell("pidof %s; true" % PKG).split() if p.isdigit()]
        if pids:
            self.run_as("kill -9 %s; true" % " ".join(pids))
            self.sleep(1)
            if set(pids) & set(self.shell("pidof %s; true" % PKG).split()):
                raise Unfinished("the process could not be ended")

    def open_lab(self):
        """A person opens the app: whatever process it has stays."""
        self.shell("input keyevent 3")
        self.sleep(1)
        self.start_lab()

    def fresh_start(self):
        """The next start of the process, by opening the app."""
        self.cold()
        self.start_lab()

    def cleanup(self, run):
        """Removes the rows this run added, by their ids. Rows that stay end the script."""
        left = None
        for _ in range(3):
            try:
                left = self.added(run)
                if not left:
                    return
                # Android answers 0 to a delete by uid 0 and does nothing; uid 2000 is the shell's.
                user = "su 2000 " if self.shell("id -u").strip() == "0" else ""
                for record_id in left:
                    self.shell("%scontent delete --uri content://sms/%d" % (user, record_id))
                left = self.added(run)
                if not left:
                    return
            except ADB_ERRORS:
                self.sleep(5)
        if left is None:
            raise Stop("the rows of a run could not be read, so they may still be there")
        raise Stop("rows of a run are left behind, by id: %s" % ", ".join(map(str, left)))

    def added(self, run):
        return [r.id for r in self.inbox() if r.id not in run.before_ids and r.address in self.used_senders]

    def holder(self):
        if self.device.api >= 29:
            return role_holder(self.shell("dumpsys role"))
        value = self.shell("settings get secure sms_default_application").strip()
        return "" if value == "null" else value

    def give_role(self, package):
        if self.device.api >= 29:
            if package:
                self.shell("cmd role add-role-holder %s %s" % (SMS_ROLE, package))
            else:
                self.shell("cmd role remove-role-holder %s %s" % (SMS_ROLE, PKG))
        else:
            self.shell("settings put secure sms_default_application " + (package or "null"))
            if package:
                self.shell("appops set %s WRITE_SMS allow" % package)
            if package != PKG:
                self.shell("appops set %s WRITE_SMS ignore" % PKG)
        wanted = package or ""
        if not self.until(lambda: self.holder() == wanted, 15):
            raise Unfinished("the SMS role did not move")

    def other_app(self):
        installed = self.shell("pm list packages").split()
        found = [app for app in MESSAGING_APPS if "package:" + app in installed]
        if not found:
            raise Unfinished("the emulator has no other SMS app")
        return found[0]

    def grant(self):
        permissions = PERMISSIONS + (("POST_NOTIFICATIONS",) if self.device.api >= 33 else ())
        for permission in permissions:
            self.shell("pm grant %s android.permission.%s" % (PKG, permission))

    def prepare_app(self):
        # Before the role can be taken, the command `enable` must have run.
        self.command("enable")
        self.grant()
        self.give_role(PKG)

    def setup(self):
        """Takes the role, then sends one plain message to see that the Lab works and can be watched."""
        self.holder_before = self.holder()
        self.dialogs_before = self.shell("settings get global hide_error_dialogs").strip()
        mode = re.search(r"WRITE_SMS: (\w+)", self.shell("appops get com.android.shell WRITE_SMS; true"))
        self.shell_sms_before = mode.group(1) if mode else "default"
        # A crash asked for must not leave a dialog over the next run.
        self.shell("settings put global hide_error_dialogs 1")
        self.shell("input keyevent 224; wm dismiss-keyguard")
        self.shell("logcat -b radio -b main -b system -G 8M; true")
        self.prepare_app()
        # So that rows can be removed again by the shell.
        self.shell("appops set com.android.shell WRITE_SMS allow")
        run = self.reset()
        self.send(run)
        seen = self.until(lambda: self._saved(run), 30)
        if not seen:
            self.cleanup(run)
            raise Stop("a plain message did not end as a row with an alert: look at this before measuring anything")
        self.log_proven = seen.delivered > 0
        if not self.log_proven:
            self.say("Android's log shows no delivery line: a message with no trace ends as did not finish")
        self.cleanup(run)

    def _saved(self, run):
        seen = self.look(run)
        return seen if seen.stored and seen.told() else None

    def teardown(self):
        """The role, the settings and the Lab's switches as they were. Each step on its own."""
        steps = [
            self.device.force_stop,
            # The log stays, so that the last run can still be looked at.
            lambda: self.run_as("cd files/lab 2>/dev/null && rm -rf %s; true" % " ".join(STATE_FILES[1:])),
        ]
        if self.shell_sms_before is not None:
            steps.append(lambda: self.shell("appops set com.android.shell WRITE_SMS " + self.shell_sms_before))
        if self.holder_before is not None and self.holder_before != PKG:
            steps.append(lambda: self.give_role(self.holder_before))
        if self.dialogs_before in ("null", ""):
            steps.append(lambda: self.shell("settings delete global hide_error_dialogs"))
        elif self.dialogs_before is not None:
            steps.append(lambda: self.shell("settings put global hide_error_dialogs " + self.dialogs_before))
        for step in steps:
            try:
                step()
            except NO_ANSWER:
                self.say("A step of putting the emulator back failed")

    def restore(self, what, *commands):
        """Runs `commands` after an experiment changed the phone. The script ends if that fails."""
        for command in commands:
            for attempt in range(3):
                try:
                    command() if callable(command) else self.shell(command)
                    break
                except NO_ANSWER as error:
                    if attempt == 2:
                        raise Stop("%s could not be put back" % what) from error
                    self.sleep(5)

    # Runs

    def attempts(self, names, runs, once):
        """Calls `once(run, record)` for each run; what it records stays also if the run then ends."""
        group = self.table.rows(names, runs)
        for number in range(self.runs_from, self.runs_from + runs):
            run = Run(set())
            recorded = set()

            def record(index, passed, *raw):
                group.record(index, passed, *raw)
                recorded.add(index)
                numbers = ", ".join(str(int(value)) for value in raw)
                self.say("%s: run %d, passed %d, %s" % (names[index], number, passed, numbers))

            record.count_in_title, record.skip = group.count_in_title, group.skip
            try:
                once(run, record)
            except NeverHanded as loss:
                # Every row not yet judged fails: none of them may read as passed without this run.
                for index in range(len(names)):
                    if index not in recorded:
                        group.fail(index, loss.numbers)
                        self.say("%s: run %d, passed 0, %s" % (names[index], number, loss.numbers))
            except NO_ANSWER as error:
                # Only our own reasons are printed: another error can quote a command.
                why = str(error) if isinstance(error, Unfinished) else labkit.why(error)
                self.say("%s: run %d did not finish: %s" % (names[0], number, why))
            finally:
                if run.sent:
                    self.cleanup(run)

    def run(self, spec):
        experiment, _, only = spec.partition(":")
        if experiment not in CASES:
            raise Stop("no such experiment: " + experiment)
        cases = CASES[experiment]
        if only and only not in cases:
            raise Stop("no such case: " + spec)
        for name, case in cases.items():
            if only and name != only:
                continue
            method, runs, options = case
            self.say("%s:%s" % (experiment, name))
            title, asked = "%s %s" % (experiment, name), self.runs or runs
            count = asked - self.runs_from + 1
            if count < 1:
                raise Stop("%s has %d runs: none from %d on" % (title, asked, self.runs_from))
            if experiment in RULE_RUNS and asked < runs:
                title += ", trial"
            if self.runs_from > 1:
                title += ", runs %d to %d" % (self.runs_from, asked)
            runs = count
            try:
                getattr(self, method)(title, runs, **options)
            except NO_ANSWER as error:
                # Something before the first run, such as the trial of a raw message.
                self.table.rows([title + ": could not start"], runs)
                why = str(error) if isinstance(error, Unfinished) else labkit.why(error)
                self.say("%s: could not start: %s" % (title, why))

    # A1, A16: kills

    def kill_case(self, title, runs, point=None, kind="PROCESS", refuse=False, second=False, long=False,
                  count=1, stopped=False, judged=True, exact=True, open_after=True, also_a1=False):
        """Raw: rows, alerts, held, lost, saved late, posts, kills, deliveries Android logged.

        `exact` asks for one alert each (A16); without it at least one (A1).
        """
        expected_kills = 0 if point is None else 2 if second else 1
        legend = " [rows, alerts, held, lost, saved late, posts, kills, handed over]"
        if long:
            title += ", long text in " + self.alphabet()
        note = ", also the counted numbers of A1" if also_a1 else ""
        note += "" if judged else ": not judged, passed = runs with no loss"
        whens = ["before opening"]
        if open_after:
            whens += ["after opening", "after a fresh start of the process"]
        names = ["%s, %s%s%s" % (title, when, note, legend) for when in whens]

        def raw(seen):
            return (seen.rows, len(seen.alerts), seen.held, seen.lost, seen.saved_late, seen.posts, seen.kills,
                    seen.delivered)

        def check_kill(seen):
            # A loss is shown whether or not the kill fired; "survived" needs the kill.
            if seen.kills < expected_kills and not seen.lost and not seen.altered and seen.rows <= seen.messages:
                raise Unfinished("the kill never fired as often as asked")

        def passed(seen):
            if not judged:
                return seen.lost == 0
            return seen.once_each() if exact else seen.told()

        looked = []

        def once(run, record):
            self.reset(run)
            if refuse:
                self.command("refuse", store=True)
            if point:
                self.command("arm", point=point, kind=kind)
                if second:
                    self.command("arm", point="BEFORE_SAVE", kind=kind, second=True)
            self.cold()
            if stopped:
                self.device.force_stop()
            for _ in range(count):
                if long:
                    self.send_long(run)
                else:
                    self.send(run)
            seen = self.watch(run)
            self.require_arrival(seen, phone_is_enough=stopped)
            check_kill(seen)
            if refuse:
                # Saved is held: no row can exist while the store refuses.
                told = seen.held_alerts == len(seen.alerts) == count if exact else seen.held_alerts >= count
                record(0, seen.lost == 0 and (told or not judged), *raw(seen))
                if kind == "CRASH" and self.device.api < 28:
                    # The box of the crash is open there and takes every command with it: closed first.
                    self.cold()
                self.command("refuse", store=False)
            else:
                record(0, passed(seen), *raw(seen))
            if not open_after:
                return
            self.open_lab()
            seen = self.watch(run, OPEN_WINDOW)
            record(1, passed(seen), *raw(seen))
            # A fresh process is looked at once, and again wherever something is missing.
            record.count_in_title(2)
            if looked and (seen.once_each() if exact else seen.told()):
                record.skip(2)
                return
            self.fresh_start()
            seen = self.watch(run, OPEN_WINDOW)
            record(2, passed(seen), *raw(seen))
            looked.append(True)

        self.attempts(names, runs, once)

    # A2: what Android hands over again

    def a2(self, title, runs, way):
        """Raw before the restart: rows, second broadcasts, process starts, deliveries. After it:
        rows, new deliveries, new RECEIVED lines."""
        names = [title + ": recorded, not judged [rows, second broadcasts, process starts, deliveries]",
                 title + ", after a restart: recorded, not judged [rows, deliveries after it, received after it]"]

        def once(run, record):
            self.reset(run)
            if way != "force stop":
                self.command("arm", point="BEFORE_SAVE", kind="PROCESS")
                if way == "lost":
                    self.command("arm", point="BEFORE_SAVE", kind="PROCESS", second=True)
            self.cold()
            if way == "force stop":
                self.device.force_stop()
            self.send(run)
            seen = self.watch(run)
            self.require_arrival(seen, phone_is_enough=way == "force stop")
            if way != "force stop" and seen.kills < (2 if way == "lost" else 1) and not seen.lost:
                raise Unfinished("the kill never fired")
            record(0, True, seen.rows, seen.count("SECOND_BROADCAST"), seen.count("PROCESS_START"), seen.delivered)
            received = seen.count("RECEIVED")
            self.restart()
            later = self.watch(run, AFTER_BOOT)
            record(1, True, later.rows, later.delivered, later.count("RECEIVED") - received)

        self.attempts(names, runs, once)

    def restart(self):
        self.device.reboot()
        self.shell("logcat -b radio -b main -b system -G 8M; true")
        self.shell("input keyevent 224; wm dismiss-keyguard")

    # A3: before the first unlock

    def a3(self, title, runs):
        names = [title + " [rows locked (-1 unreadable), alerts locked, rows, alerts, deliveries locked, "
                 "modem lines locked]"]

        def once(run, record):
            if self.shell("getprop ro.crypto.type").strip() != "file":
                raise Unfinished("this emulator has no locked state: its storage is not encrypted by file")
            self.reset(run)
            try:
                self.shell("locksettings set-pin " + PIN)
                self.restart()
                if "LOCKED" not in self.user_state() or "UNLOCKED" in self.user_state():
                    raise Unfinished("the phone was not locked after the restart")
                for _ in range(2):
                    self.send(run)
                self.sleep(WINDOW)
                try:
                    rows_locked = sum(r.id not in run.before_ids for r in self.inbox())
                except labkit.LabError:
                    rows_locked = -1
                alerts_locked = len(self.alerts())
                locked_log = self.android_log().splitlines()
                delivered_locked = sum(1 for line in locked_log if DELIVERED.search(line))
                modem_locked = sum(1 for line in locked_log if MODEM.search(line))
                self.unlock()
                if not self.until(lambda: "UNLOCKED" in self.user_state(), 30):
                    raise Unfinished("the phone did not unlock")
                self.until(lambda: self.look(run).stored == 2, 60)
                seen = self.watch(run)
                if modem_locked < 2:
                    raise Unfinished("the modem did not show both messages while locked: %d line(s)" % modem_locked)
                self.require_arrival(seen)
                passed = seen.once_each() and alerts_locked == 0
                record(0, passed, rows_locked, alerts_locked, seen.rows, len(seen.alerts), delivered_locked,
                       modem_locked)
            finally:
                self.clear_pin()

        self.attempts(names, runs, once)

    def unlock(self):
        self.shell("input keyevent 224; wm dismiss-keyguard")
        # The PIN field needs a moment after a restart; keys before it are lost.
        self.sleep(3)
        self.shell("input text %s; input keyevent 66" % PIN)

    def clear_pin(self):
        by_hand = "the PIN %s is still set: adb shell locksettings clear --old %s" % (PIN, PIN)
        try:
            if "UNLOCKED" not in self.user_state():
                self.unlock()
                self.sleep(5)
            answer = self.shell("locksettings clear --old %s 2>&1; true" % PIN)
        except ADB_ERRORS as error:
            raise Stop(by_hand) from error
        if "cleared" not in answer:
            raise Stop(by_hand)

    def user_state(self):
        return self.shell("am get-started-user-state 0").strip()

    # A4: the store refuses, the disk is full

    def a4a(self, title, runs):
        names = [title + ", while refused [rows, held, alerts]", title + ", after [rows, held, alerts, lost]"]

        def once(run, record):
            self.reset(run)
            self.command("refuse", store=True)
            self.cold()
            self.send(run)
            seen = self.watch(run)
            self.require_arrival(seen)
            record(0, seen.held == 1 and len(seen.alerts) == 1 and not seen.rows, seen.rows, seen.held,
                   len(seen.alerts))
            self.command("refuse", store=False)
            self.command("recover")
            seen = self.watch(run, OPEN_WINDOW)
            record(1, seen.exact and seen.held == 0, seen.rows, seen.held, len(seen.alerts), seen.lost)

        self.attempts(names, runs, once)

    def free_kb(self):
        line = self.shell("df -k /data").strip().splitlines()[-1].split()
        return int(line[3])

    def fill(self):
        """Fills /data with one file of the Lab until writes fail, and keeps it full until `unfill`.
        Returns the free KB before and after."""
        before = self.free_kb()
        grow = before * 1024
        if self.host_free() - grow < HOST_KEEP_BYTES:
            raise Unfinished("the computer needs %d GB free for this: the image can grow by %.1f GB"
                             % ((grow + HOST_KEEP_BYTES) // 10**9 + 1, grow / 10**9))
        self.say("Filling /data: the emulator's image can grow by up to %.1f GB" % (grow / 10**9))
        first = max(0, before - MARGIN_KB) // 1024
        # The loop below runs while this file is there. It is made while there is room for it.
        self.run_as(": > files/lab/keep")
        self.run_as("dd if=/dev/zero of=files/lab/filler bs=1048576 count=%d 2>/dev/null; true" % first, timeout=600)
        for block in (65536, 4096):
            self.run_as("dd if=/dev/zero bs=%d >> files/lab/filler 2>/dev/null; true" % block, timeout=600)
        self.keep_full()
        self.sleep(2)
        if self.writes_succeed():
            raise Unfinished("the disk did not fill: writes still succeed")
        return before, self.free_kb()

    def writes_succeed(self):
        answer = self.run_as("dd if=/dev/zero of=files/lab/probe bs=4096 count=4 2>/dev/null && echo WROTE; "
                             "rm -f files/lab/probe; true")
        return "WROTE" in answer

    def keep_full(self):
        """Android frees space again by itself: a loop on the device keeps writing it back. It ends
        when its file is removed or its time is over, and then removes what was written."""
        loop = ("end=$(($(date +%%s)+%d)); "
                "while [ $(date +%%s) -lt $end ] && [ -e files/lab/keep ]; do "
                "dd if=/dev/zero bs=1048576 count=64 >> files/lab/filler 2>/dev/null; "
                "dd if=/dev/zero bs=4096 count=256 >> files/lab/filler 2>/dev/null; "
                "sleep 0.2; done; rm -f files/lab/filler files/lab/keep") % KEEP_SECONDS
        # Without a stream of its own left open, adb returns at once and the loop goes on.
        self.run_as("nohup sh -c %s >/dev/null 2>&1 </dev/null &" % shlex.quote(loop))

    def unfill(self):
        # First the loop, with time to end its last write: a file that is still written keeps its space.
        self.restore("the full disk (run-as %s rm files/lab/keep files/lab/filler)" % PKG,
                     lambda: self.run_as("rm -f files/lab/keep; sleep 2; "
                                         "rm -f files/lab/filler files/lab/probe"))

    def a4b(self, title, runs, wait=0):
        names = [title + ": Android, recorded, not judged: passed stays 0 [free KB, free KB full, sent, "
                         "the modem had, reached the app, refused by Android itself, writes that succeeded "
                         "while full]",
                 title + ": every message that reached the app ends as one row "
                         "[rows full, held full, alerts full, rows, held, last copy alerts, lost]"]

        def once(run, record):
            self.reset(run)
            try:
                before, full = self.fill()
                # Android notices low storage only some time later, and refuses from then on.
                self.sleep(wait)
                wrote = []
                for _ in range(3):
                    wrote.append(self.writes_succeed())
                    self.send(run)
                    self.sleep(1)
                self.sleep(WINDOW)
                seen_full = self._full_look(run)
                wrote.append(self.writes_succeed())
            finally:
                self.unfill()
            self.command("recover")
            seen = self.watch(run, OPEN_WINDOW)
            reached = min(3, max(seen.delivered, seen.stored + seen.held))
            if not self.log_proven and reached < 3:
                raise Unfinished("Android's log cannot tell refused messages from lost ones here")
            lost = max(0, reached - seen.stored - seen.held)
            modem = min(3, seen.modem_messages)
            # Refused by Android: only when the phone itself had all three.
            counted = reached == 3 or modem == 3
            if counted:
                record(0, False, before, full, 3, modem, reached, max(0, modem - reached), sum(wrote))
            # A loss is shown either way.
            if any(wrote) and not lost:
                raise Unfinished("the disk did not stay full until the messages were sent")
            if not reached:
                why = "" if counted else ", and the modem did not show all three"
                raise Unfinished("no message reached the app, so nothing is shown about it" + why)
            last = sum(tag.startswith("LAST:") for _, tag in seen.alerts)
            passed = seen.stored == reached and seen.rows == reached and not seen.altered
            record(1, passed, *seen_full, seen.rows, seen.held, last, lost)
            if not counted:
                raise Unfinished("the modem did not show all three, so what Android refused is not counted")

        self.attempts(names, runs, once)

    def a4_reserve(self, title, runs):
        names = [title + " [reached the app, reserve entries, held files, rows]",
                 title + ": Android refused it, the reserve was not needed, not judged "
                         "[the modem had, reached the app, rows, writes that succeeded while full]"]

        def once(run, record):
            record.count_in_title(0)
            record.count_in_title(1)
            self.reset(run)
            # Set before filling: a switch is itself a file.
            self.command("refuse", store=True, file=True)
            self.cold()
            try:
                self.fill()
                wrote = [self.writes_succeed()]
                self.send(run)
                self.sleep(WINDOW)
                wrote.append(self.writes_succeed())
            finally:
                self.unfill()
            self.command("held")
            counts = {e.id: e.value for e in self.device.events() if e.area == "RECEIVE" and e.step == "RESULT"}
            if set(counts) != {1, 2}:
                raise Unfinished("the Lab did not say what it holds")
            seen = self.look(run)
            at_once = bool(seen.delivered or seen.stored or counts[1] or counts[2] or seen.alerts)
            self.command("refuse", store=False, file=False)
            self.command("recover")
            after = self.watch(run, OPEN_WINDOW)
            if not (at_once or after.delivered or after.stored or after.held):
                if not after.modem_messages:
                    raise Unfinished("the message never reached the phone, so the reserve was not asked")
                if not self.log_proven:
                    raise Unfinished("Android's log cannot tell a refused message from a lost one here")
                record.skip(0)
                record(1, False, min(1, after.modem_messages), 0, after.rows, sum(wrote))
                return
            # A loss is shown either way.
            if any(wrote) and after.exact:
                raise Unfinished("the disk did not stay full until the message was sent")
            if not at_once and after.exact:
                raise Unfinished("the message reached the app only after the disk was freed")
            record.skip(1)
            passed = not any(wrote) and counts[2] == 1 and after.exact
            record(0, passed, 1, counts[2], counts[1], after.rows)

        self.attempts(names, runs, once)

    def _full_look(self, run):
        """Rows, held files and alerts while the disk is full. -1 where it cannot be read."""
        values = []
        for read in (lambda: sum(r.id not in run.before_ids for r in self.inbox()), self.held,
                     lambda: len(self.alerts())):
            try:
                values.append(read())
            except ADB_ERRORS:
                values.append(-1)
        return values

    # A5: the last copy

    def a5(self, title, runs, then):
        title += ", " + self.alphabet()
        names = [title + ", shown [sets, pieces, characters shown, characters sent, joined equal]",
                 title + ", " + then + " [pieces, rows, held, lost]"]
        if then == "notifications blocked":
            names = names[1:]

        def once(run, record):
            self.reset(run)
            self.command("refuse", store=True, file=True, reserve=True)
            self.cold()
            blocked = then == "notifications blocked"
            try:
                if blocked:
                    self.block_notifications(True)
                    if not self.notifications_blocked():
                        raise Unfinished("notifications could not be blocked")
                message = self.send_long(run, 3000)
                seen = self.watch(run)
                self.require_arrival(seen)
                sets, pieces, joined = self.last_copy()
                if blocked:
                    if pieces:
                        raise Unfinished("notifications could not be blocked")
                    # Matches RECV-6: it cannot be shown, and is lost.
                    record(0, self.raw and not seen.rows, pieces, seen.rows, seen.held, seen.lost)
                    return
                equal = joined == message.body
                # Without the Hindi text the rule is not measured: such a run never passes.
                record(0, self.raw and sets == 1 and equal, sets, pieces, len(joined), len(message.body), equal)
                if not pieces:
                    return
                if then == "dismissed":
                    self.clear_all()
                else:
                    self.restart()
                    self.sleep(AFTER_BOOT)
                seen = self.look(run)
                _, left, _ = self.last_copy()
                if then == "dismissed" and left:
                    raise Unfinished("the alerts were not dismissed")
                record(1, self.raw and not left and not seen.rows, left, seen.rows, seen.held, seen.lost)
            finally:
                if blocked:
                    self.restore("the notification permission", lambda: self.block_notifications(False))

        self.attempts(names, runs, once)

    def last_copy(self):
        """How many sets and pieces show, and the texts of all pieces joined, set after set."""
        records = [r for r in self.notifications(text=True) if r[1].startswith("LAST:")]
        records.sort(key=lambda r: (r[1], r[0]))
        if any(text is None for _, _, text in records):
            raise Unfinished("the text of an alert could not be read")
        return len({tag for _, tag, _ in records}), len(records), "".join(text for _, _, text in records)

    def notifications_blocked(self):
        """The block as Android tells it back."""
        if self.device.api >= 33:
            return "android.permission.POST_NOTIFICATIONS: granted=false" in self.shell("dumpsys package " + PKG)
        switch = self.notification_switch()
        self.shell("input keyevent 3")
        return not switch[0]

    def block_notifications(self, blocked):
        if self.device.api >= 33:
            self.shell("pm %s %s android.permission.POST_NOTIFICATIONS" % ("revoke" if blocked else "grant", PKG))
            return
        # Before Android 13 no shell command blocks them: the appop changes nothing that is read here.
        if not blocked and not self.switch_tapped:
            return  # Nothing was changed.
        on, place = self.notification_switch()
        if on == blocked:
            self.switch_tapped = True
            self.shell("input tap %d %d" % place)
            self.sleep(2)
        if not blocked:
            if not self.notification_switch()[0]:
                self.shell("input keyevent 3")
                raise Unfinished("notifications could not be turned on again")
            self.switch_tapped = False
        self.shell("input keyevent 3")

    def notification_switch(self):
        """Opens the app's notification settings: whether the switch at the top is on, and where it is."""
        self.shell("am start -W -a android.settings.APP_NOTIFICATION_SETTINGS "
                   "--es android.provider.extra.APP_PACKAGE " + PKG)
        for _ in range(3):
            self.sleep(2)
            try:
                nodes = list(self.screen().iter("node"))
            except (ValueError, ElementTree.ParseError):
                continue
            for node in nodes:
                if node.get("resource-id", "").endswith(":id/switch_widget"):
                    if node.get("enabled") == "false":
                        raise Unfinished("the switch on the app's notification settings screen cannot be changed")
                    return node.get("checked") == "true", self.middle(node)
        raise Unfinished("no switch on the app's notification settings screen: notifications cannot be turned off")

    def middle(self, node):
        left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds", "")))
        return (left + right) // 2, (top + bottom) // 2

    def screen(self):
        return ElementTree.fromstring(
            (lambda dump: dump[dump.index("<?xml") :])(
                self.shell("uiautomator dump /sdcard/lab-ui.xml >/dev/null && cat /sdcard/lab-ui.xml")
            ).encode("utf-8")
        )

    def find(self, match):
        """The middle of the first node `match` accepts, or None."""
        try:
            nodes = list(self.screen().iter("node"))
        except (ValueError, ElementTree.ParseError):
            return None
        for node in nodes:
            if match(node):
                return self.middle(node)
        return None

    def clear_all(self):
        def is_clear(node):
            return node.get("text", "").lower() == "clear all" or node.get("resource-id", "").endswith(
                (":id/dismiss_text", ":id/clear_all")
            )

        self.shell("cmd statusbar expand-notifications")
        try:
            for _ in range(5):
                self.sleep(2)
                button = self.find(is_clear)
                if button:
                    self.shell("input tap %d %d" % button)
                    self.sleep(3)
                    return
                self.shell("input swipe 500 1500 500 300 300")
            raise Unfinished("no button to clear the notifications was found")
        finally:
            self.shell("cmd statusbar collapse")

    # A6: kinds of message

    def a6(self, title, runs, shape):
        needs_raw = shape in ("long out of order", "identical, same sent time", "flash", "replace", "letter sender")
        if needs_raw and not self.raw_arrives():
            self.table.rows([title + ": not measured, raw messages do not arrive on this device"], 0)
            self.say(title + ": raw messages do not arrive on this device")
            return
        if shape == "long out of order":
            title += ", long text in Hindi"
        names = [title + " [sent, rows, rows with the full text, alerts, characters sent]"]

        def once(run, record):
            self.reset(run)
            self.cold()
            length = self.send_shape(run, shape)
            seen = self.watch(run)
            # Android may drop an exact repeat before the app: that one not handed over is no loss.
            if not (shape == "identical, same sent time" and seen.trace_in_app):
                self.require_arrival(seen)
            if shape == "identical, same sent time":
                # Android may drop an exact repeat: recorded, and only nothing at all is a failure.
                passed = seen.rows >= 1 and not seen.altered
            else:
                passed = seen.once_each()
            record(0, passed, seen.messages, seen.rows, seen.stored, len(seen.alerts), length)

        self.attempts(names, runs, once)

    def send_shape(self, run, shape):
        message = self.message()
        if shape == "long out of order":
            message, parts = self.long_message(180)
            if len(parts) != 3:
                raise Unfinished("the text did not make three parts")
            self.send_pdus(run, message, [parts[1], parts[2], parts[0]])
        elif shape == "identical":
            self.send(run, message)
            self.sleep(3)
            self.send(run, message)
        elif shape == "identical, same sent time":
            part = pdu.deliver(message.sender, message.body.encode("utf-16-be"), pdu.UCS2)
            self.send_pdus(run, message, [part])
            self.sleep(3)
            self.send_pdus(run, message, [part])
        elif shape == "flash":
            self.send_pdus(run, message, [pdu.flash(message.sender, message.body)])
        elif shape == "replace":
            self.send_pdus(run, message, [pdu.replace_type(message.sender, message.body)])
            self.sleep(3)
            second = self.message(sender=message.sender)
            self.send_pdus(run, second, [pdu.replace_type(second.sender, second.body)])
        elif shape == "letter sender":
            message = self.message(sender="AX-DEMOCO-S")
            data = message.body.encode("utf-16-be")
            # pdu.alphanumeric_sender refuses "-", which these sender codes have.
            packed = sum(ord(c) << (7 * i) for i, c in enumerate(message.sender))
            bits = 7 * len(message.sender)
            address = "%02XD0%s" % ((bits + 3) // 4, packed.to_bytes((bits + 7) // 8, "little").hex().upper())
            self.send_pdus(run, message, [pdu._incoming(address, data, pdu.UCS2)])
        else:
            message = self.message(sender="55501")
            self.send(run, message)
        return len(message.body)

    # A7: a silent update under one tag

    def a7(self, title, runs):
        names = [title + " [posts, sounds or vibrations, alerts showing, rows]"]

        def once(run, record):
            self.reset(run)
            self.command("arm", point="AFTER_ALERT", kind="PROCESS")
            self.cold()
            self.send(run)
            seen = self.watch(run)
            self.require_arrival(seen)
            if self.posts() < 2:
                self.command("recover")
                seen = self.watch(run, OPEN_WINDOW)
            posts = self.posts()
            if posts < 2:
                raise Unfinished("there was no second post to judge")
            log = self.shell("logcat -b events -d")
            sounds = sum("1" in match.group(1, 2) for match in map(SOUND.search, log.splitlines()) if match)
            if not sounds:
                raise Unfinished("Android recorded no sound even for the first post")
            passed = sounds == 1 and len(seen.alerts) == 1 and seen.exact
            record(0, passed, posts, sounds, len(seen.alerts), seen.rows)

        self.attempts(names, runs, once)

    def posts(self):
        log = self.shell("logcat -b events -d")
        return sum("notification_enqueue" in line and PKG in line and "SMS:" in line for line in log.splitlines())

    # A8: the role lost and regained

    def a8_regain(self, title, runs):
        names = [title + ", without the role [plain announced, code announced, rows, alerts]",
                 title + ", regained [rows, alerts, rows seen, crash lines]"]

        def once(run, record):
            other = self.other_app()
            self.reset(run)
            try:
                self.give_role(other)
                self.run_as("rm -f files/lab/events.csv")
                announced = []
                for text in (None, CODE_TEXT + " %d" % self.next_number):
                    before = sum(e.step == "SECOND_BROADCAST" for e in self.device.events())
                    self.send(run, self.message(text))
                    self.sleep(WINDOW)
                    announced.append(sum(e.step == "SECOND_BROADCAST" for e in self.device.events()) - before)
                seen = self.look(run)
                if not seen.rows:
                    raise Unfinished("the other app saved nothing, so nothing can be found again")
                record(0, True, announced[0], announced[1], seen.rows, len(seen.alerts))
            finally:
                self.restore("the SMS role", self.prepare_app)
            self.open_lab()
            seen = self.watch(run, OPEN_WINDOW)
            crashes = self.crash_lines()
            twice = any(count > 1 for count in seen.row_alerts) or len(seen.alerts) > seen.messages
            passed = seen.exact and not twice and not crashes
            record(1, passed, seen.rows, len(seen.alerts), sum(r.seen for r in seen.found), crashes)

        self.attempts(names, runs, once)

    def crash_lines(self):
        return sum(PKG in line for line in self.shell("logcat -b crash -d").splitlines())

    def a8_notify(self, title, runs):
        names = [title + " [alert shown without the role, crash lines]",
                 title + ", regained [rows, alerts, held]"]

        def once(run, record):
            other = self.other_app()
            self.reset(run)
            self.command("refuse", store=True)
            self.cold()
            self.send(run)
            seen = self.watch(run)
            self.require_arrival(seen)
            if seen.held != 1:
                raise Unfinished("the message was not held")
            # Its mark "alerted" is cleared, as a death before the alert leaves it.
            # Not with dd: Android 8's cannot write into a file without cutting it.
            self.run_as("for f in files/lab/incoming_hold/*.held; do "
                        "{ printf '\\000'; tail -c +2 \"$f\"; } > files/lab/unmarked && "
                        "cat files/lab/unmarked > \"$f\"; done; rm -f files/lab/unmarked; true")
            self.device.force_stop()
            try:
                self.give_role(other)
                self.command("recover")
                seen = self.watch(run, OPEN_WINDOW)
                shown = sum(tag.startswith("HELD:") for _, tag in seen.alerts)
                crashes = self.crash_lines()
                record(0, shown >= 1 and not crashes, shown, crashes)
            finally:
                self.restore("the SMS role", self.prepare_app)
            self.command("refuse", store=False)
            self.open_lab()
            seen = self.watch(run, OPEN_WINDOW)
            record(1, seen.exact and len(seen.alerts) <= 1, seen.rows, len(seen.alerts), seen.held)

        self.attempts(names, runs, once)

    # A20: a message that comes after a crash

    def a20(self, title, runs, crashes):
        """The app crashes with no message in hand, under the phone's own rules for its "has stopped"
        box. While that box is open Android may take the app for one that is still crashing."""
        names = [title + " [box shown, rows, alerts, lost]",
                 title + ", box closed: the message before it, and a new one [rows, alerts, lost]"]

        def once(run, record):
            self.reset(run)
            try:
                self.shell("settings delete global hide_error_dialogs")
                for _ in range(crashes):
                    self.open_lab()
                    self.shell("input keyevent 3")
                    self.sleep(1)
                    self.shell("am crash " + PKG)
                    self.sleep(4)
                crashed = self.shell("logcat -b crash -d").count("Process: " + PKG)
                if crashed < crashes:
                    raise Unfinished("the app did not crash as often as asked")
                box = self.crash_box()
                self.send(run)
                seen = self.watch(run)
                if not seen.modem_messages:
                    raise Unfinished("the message never reached the phone")
                record(0, seen.lost == 0, box, seen.rows, len(seen.alerts), seen.lost)
            finally:
                self.restore("the box of a crash", "settings put global hide_error_dialogs 1", self.cold)
            if self.crash_box():
                raise Unfinished("the box of the crash did not close")
            self.send(run)
            seen = self.watch(run)
            if seen.modem_messages < 2:
                raise Unfinished("the second message never reached the phone")
            record(1, seen.lost == 0, seen.rows, len(seen.alerts), seen.lost)

        self.attempts(names, runs, once)

    def crash_box(self):
        return int(("Application Error: " + PKG) in self.shell("dumpsys window windows"))

    # A12: another app changes nothing

    def a12(self, title, runs):
        names = [title + " [rows before, identical after, rows after, other app in front]"]

        def once(run, record):
            other = self.other_app()
            self.reset(run)
            for _ in range(5):
                self.send(run)
                self.sleep(1)
            seen = self.watch(run)
            self.require_arrival(seen)
            if seen.rows != 5:
                raise Unfinished("the five messages are not all there to begin with")
            before = {(r.id, r.address, r.body, r.date, r.date_sent) for r in seen.found}
            try:
                self.give_role(other)
                self.shell("monkey -p %s -c android.intent.category.LAUNCHER 1" % other)
                self.sleep(OPEN_WINDOW)
                front = self.shell("dumpsys activity activities | grep -E 'ResumedActivity' ; true")
                if other + "/" not in front:
                    raise Unfinished("the other app did not open")
                after = self.look(run)
                identical = len(before & {(r.id, r.address, r.body, r.date, r.date_sent) for r in after.found})
                record(0, identical == 5 and after.rows == 5, seen.rows, identical, after.rows, 1)
            finally:
                self.restore("the SMS role", "input keyevent 3", self.prepare_app)

        self.attempts(names, runs, once)

    # A13: the clock jumps

    def clock(self):
        return int(self.shell("date +%s").strip())

    def set_clock(self, seconds):
        if self.device.api >= 31:
            self.shell("cmd alarm set-time %d" % (seconds * 1000))
        else:
            self.shell("su 0 date -u @%d >/dev/null" % seconds)

    def a13(self, title, runs, shift):
        names = [title + " [rows, alerts, ms to the alert, hours the row's time moved]",
                 title + ", clock put back [rows, alerts, ms to the alert]"]

        def once(run, record):
            automatic = self.shell("settings get global auto_time").strip()
            start, begun = self.clock(), self.now()
            self.reset(run)
            try:
                self.shell("settings put global auto_time 0")
                self.set_clock(start + shift)
                if abs(self.clock() - (start + shift)) > 600:
                    raise Unfinished("the clock could not be set on this emulator")
                self.cold()
                self.send(run)
                seen = self.watch(run)
                self.require_arrival(seen)
                moved = round((seen.found[0].date / 1000 - start) / 3600) if seen.found else 0
                if seen.found and abs(moved - shift / 3600) > MOVED_SLACK_HOURS:
                    raise Unfinished("the message did not carry the moved time: moved %d hours" % moved)
                took = self.alert_millis(seen)
                record(0, seen.once_each() and 0 <= took < 10_000, seen.rows, len(seen.alerts), took, moved)
            finally:
                self.restore(
                    "the clock",
                    lambda: self.set_clock(start + int(self.now() - begun)),
                    "settings put global auto_time %s" % (automatic if automatic in ("0", "1") else "1"),
                )
            if abs(self.clock() - (start + int(self.now() - begun))) > 600:
                raise Stop("the clock is still wrong")
            again = self.reset()
            self.cold()
            try:
                self.send(again)
                seen = self.watch(again)
                self.require_arrival(seen)
                took = self.alert_millis(seen)
                record(1, seen.once_each() and 0 <= took < 10_000, seen.rows, len(seen.alerts), took)
            finally:
                self.cleanup(again)

        self.attempts(names, runs, once)

    def alert_millis(self, seen):
        """What the app measured by its own steady clock. -1 when it logged no alert."""
        return next((e.value // 1000 for e in seen.events if e.step == "ALERTED"), -1)

    # A14: installed as a downloaded file

    def a14(self, title, runs):
        if self.device.api < 33:
            self.table.rows([title + ": not measured, no package source below Android 13"], 0)
            return
        names = [title + ": recorded, not judged [packageSource, SMS permissions at install, "
                 "restricted op (1 allow, 0 other, -1 none), dialog shown, Lab listed, role held after tapping]"]

        def once(run, record):
            if not self.apk or not Path(self.apk).is_file():
                raise Unfinished("--apk must name the debug APK")
            remote = "/data/local/tmp/lab.apk"
            size = Path(self.apk).stat().st_size
            self.device._adb("push", str(Path(self.apk).resolve()), remote, timeout=300)
            try:
                self.shell("pm uninstall " + PKG)
                created = self.shell("pm install-create -t --package-source 4 -S %d" % size)
                session = re.search(r"\[(\d+)\]", created)
                if not session:
                    raise Unfinished("the package session with a downloaded file source was refused")
                number = session.group(1)
                self.shell("pm install-write -S %d %s base.apk %s" % (size, number, remote), timeout=300)
                if "Success" not in self.shell("pm install-commit " + number, timeout=300):
                    raise Unfinished("the install failed")
                record(0, True, *self.ask_for_role())
            finally:
                self.restore(
                    "the Lab (install the debug APK again)",
                    "pm uninstall %s; true" % PKG,
                    lambda: self.shell("pm install -t %s" % remote, timeout=300),
                    self.prepare_app,
                    "rm -f " + remote,
                )

        self.attempts(names, runs, once)

    def ask_for_role(self):
        dump = self.shell("dumpsys package " + PKG)
        source = re.search(r"packageSource=(\d+)", dump)
        granted = len(re.findall(r"android\.permission\.\w*SMS\w*: granted=true", dump))
        op = self.shell("appops get %s ACCESS_RESTRICTED_SETTINGS; true" % PKG)
        restricted = -1 if "ACCESS_RESTRICTED_SETTINGS:" not in op else int("allow" in op)
        self.command("enable")
        self.shell("am start -W -n " + ACTIVITY)
        self.sleep(3)
        button = self.find(lambda n: n.get("text") == "Make this the SMS app")
        if not button:
            raise Unfinished("the Lab's button was not found")
        self.shell("input tap %d %d" % button)
        self.sleep(3)
        dialog = self.find(lambda n: "permissioncontroller" in n.get("package", ""))
        label = self.find(lambda n: n.get("text") == "SabSorted Lab" and "permissioncontroller" in n.get("package", ""))
        self.picture("before")
        if label:
            self.shell("input tap %d %d" % label)
            self.sleep(1)
            confirm = self.find(lambda n: n.get("resource-id") == "android:id/button1")
            if confirm:
                self.shell("input tap %d %d" % confirm)
                self.sleep(3)
        self.picture("after")
        held = self.holder() == PKG
        self.shell("input keyevent 3")
        return (int(source.group(1)) if source else -1, granted, restricted, int(bool(dialog)), int(bool(label)),
                int(held))

    def picture(self, when):
        """A screenshot beside the report, for a person to read what Android showed."""
        target = self.table.path.with_name("a14-api%d-%s.png" % (self.device.api, when))
        self.shell("screencap -p /data/local/tmp/lab.png")
        self.device._adb("pull", "/data/local/tmp/lab.png", str(target.resolve()))
        self.shell("rm -f /data/local/tmp/lab.png")

    # A15: idle mode

    def deep_idle(self):
        return self.shell("dumpsys deviceidle get deep").strip() == "IDLE"

    def a15(self, title, runs):
        names = [title + " [rows, alerts, still idle at the end, standby bucket]"]

        def once(run, record):
            api = self.device.api
            self.reset(run)
            self.cold()
            if api >= 28:
                before = int(self.shell("am get-standby-bucket " + PKG).strip())
                # Below 10 is an exemption Android gives, which cannot be set.
                back = "am set-standby-bucket %s %s" % (PKG, before if before >= 10 else "active")
            else:
                inactive = "true" in self.shell("am get-inactive " + PKG)
                back = "am set-inactive %s %s" % (PKG, str(inactive).lower())
            try:
                self.shell("input keyevent 223")
                self.shell("dumpsys battery unplug")
                self.shell("dumpsys deviceidle force-idle")
                if api >= 28:
                    self.shell("am set-standby-bucket %s %s" % (PKG, "restricted" if api >= 30 else "rare"))
                else:
                    self.shell("am set-inactive %s true" % PKG)
                if not self.deep_idle():
                    raise Unfinished("the emulator did not go idle")
                bucket = int(self.shell("am get-standby-bucket " + PKG).strip()) if api >= 28 else -1
                idle_for_each = True
                for _ in range(5):
                    idle_for_each = self.deep_idle() and idle_for_each
                    self.send(run)
                    self.sleep(1)
                idle_for_each = self.deep_idle() and idle_for_each
                seen = self.watch(run, 30)
                self.require_arrival(seen)
                # A loss is shown either way.
                if not idle_for_each and not seen.lost:
                    raise Unfinished("the emulator left idle before a message arrived")
                passed = idle_for_each and seen.once_each()
                record(0, passed, seen.rows, len(seen.alerts), self.deep_idle(), bucket)
            finally:
                self.restore("battery and idle state", "dumpsys deviceidle unforce", "dumpsys battery reset",
                             back, "input keyevent 224; wm dismiss-keyguard")

        self.attempts(names, runs, once)

    # A17: more alerts than Android takes

    def a17(self, title, runs):
        legend = (" [rows, alerts showing, code showing, marked seen, seen but not covered, reported shown, "
                  "summary number, seen without own alert, rows without own alert, listed late, gave way for lateness, "
                  "limit found (-1: none)]")
        names = [title + ", unprotected: recorded, not judged" + legend, title + ", protected" + legend]

        def post(run, protect):
            self.used_senders.add("AX-DEMOCO-S")
            self.command("alerts", count=ALERTS, protect=protect)
            reported = next((e.value for e in self.device.events()
                             if e.area == "RECEIVE" and e.step == "RESULT" and e.id == 1), -1)
            self.sleep(WINDOW)
            rows = [r for r in self.inbox() if r.id not in run.before_ids and r.address == "AX-DEMOCO-S"]
            records = self.notifications(text=True)
            tags = [tag for _, tag, _ in records]
            summary = self.run_as("cat files/lab/summary 2>/dev/null; true").split("\n")[1:]
            counted = set(summary) if "SUMMARY" in tags else set()
            told = self.summary_number(records)

            def showing(row):
                return any(tag.startswith("SMS:%d:" % row.id) for tag in tags)

            codes = [r for r in rows if r.body == CODE_TEXT]
            seen = [r for r in rows if r.seen]
            uncovered = sum(
                not showing(r) and not any(tag.startswith("SMS:%d:" % r.id) for tag in counted) for r in seen
            )
            code = int(bool(codes) and showing(codes[0]))
            stands_for = sum(not showing(r) for r in seen)
            without = sum(not showing(r) for r in rows)
            late = [e.value for e in self.device.events() if e.step == "LISTED_LATE"]
            return (len(rows), len(tags), code, len(seen), uncovered, reported, told, stands_for, without,
                    len(late), sum(late))

        def once(run, record):
            for index, protect in enumerate((False, True)):
                self.reset(run)
                try:
                    raw = post(run, protect)
                    if raw[0] != ALERTS:
                        raise Unfinished("the Lab saved %d messages, not %d" % (raw[0], ALERTS))
                    _, showing, code, _, uncovered, _, told, stands_for, without = raw[:9]
                    # No fewer than the messages it stands for, no more than have no alert of their own.
                    right = code == 1 and uncovered == 0 and stands_for <= told <= without
                    # With no protection, fewer showing than posted is where Android stopped, its header included.
                    found = showing if not protect and showing < ALERTS else -1
                    record(index, not protect or right, *raw, found)
                finally:
                    self.cleanup(run)

        self.attempts(names, runs, once)

    def summary_number(self, records):
        """The number the summary shows, as a person reads it in the app's own words; 0 without one."""
        for _, tag, text in records:
            if tag == "SUMMARY":
                number = re.search(r"\d+", text or "")
                if not number:
                    raise Unfinished("the number of the summary could not be read")
                return int(number.group())
        return 0

    # A18: who saved a row

    def row_ids(self):
        output = self.shell("content query --uri content://sms/inbox --projection _id")
        ids = {int(found) for found in re.findall(r"^Row: \d+ _id=(\d+)", output, re.MULTILINE)}
        if not ids and output.strip() != labkit.NO_ROWS:
            raise labkit.LabError("The query of the inbox failed")
        return ids

    def creator(self, record_id):
        output = self.shell("content query --uri content://sms/%d --projection _id:creator" % record_id)
        found = re.search(r"\bcreator=([\w.]*)", output)
        if not found:
            raise Unfinished("who saved a row could not be read")
        return "" if found.group(1) == "NULL" else found.group(1)

    def a18(self, title, runs):
        names = [title + " [our row names this app, the other's row names the other app, the other's row: "
                 "1 the other app, 2 this app, 3 empty, 4 another]"]

        def new_row(run):
            before = self.row_ids()
            self.send(run)
            self.sleep(WINDOW)
            new = self.row_ids() - before
            return new.pop() if len(new) == 1 else None

        def once(run, record):
            other = self.other_app()
            self.reset(run)
            ours = new_row(run)
            if ours is None:
                self.require_arrival(self.look(run))
                raise Unfinished("our row did not appear")
            try:
                self.give_role(other)
                theirs = new_row(run)
            finally:
                self.restore("the SMS role", self.prepare_app)
            if theirs is None:
                raise Unfinished("the other SMS app saved no row")
            mine = self.creator(ours)
            named = self.creator(theirs)
            code = {PKG: THIS_APP, other: THE_OTHER_APP, "": NO_CREATOR}.get(named, ANOTHER)
            record(0, mine == PKG and code != THIS_APP, mine == PKG, code == THE_OTHER_APP, code)

        self.attempts(names, runs, once)

    # A19: more codes than the limit

    def a19(self, title, runs):
        names = [title + " [sent, rows, codes showing, newest showing with no gap, older showing past a gap, "
                 "last shows, not showing, not showing and counted, seen without cover, summary up, "
                 "summary number, alerted]"]

        def once(run, record):
            sent = (25 if self.device.api in LOW_LIMIT_APIS else 50) + 5
            self.reset(run)
            for _ in range(sent):
                # Each from its own sender and with its own code, so that none is a repeat of another.
                message = self.message()
                text = "Your OTP is %06d. Made up." % (self.next_number % 1_000_000)
                self.send(run, Message(message.sender, text))
                self.sleep(1)
            seen = self.watch(run)
            self.require_arrival(seen)
            tags = [tag for _, tag in seen.alerts]
            summary_up = "SUMMARY" in tags
            told = self.summary_number(self.notifications(text=True))
            alerted = seen.count("ALERTED")
            counted = self.run_as("cat files/lab/summary 2>/dev/null; true").split("\n")[1:] if summary_up else []
            rows = sorted(seen.found, key=lambda row: (row.date, row.id))
            showing = [any(tag.startswith("SMS:%d:" % row.id) or tag == "HELD:%d" % row.date for tag in tags)
                       for row in rows]
            covered = [any(tag.startswith("SMS:%d:" % row.id) for tag in counted) for row in rows]
            newest = 0
            while newest < len(showing) and showing[-1 - newest]:
                newest += 1
            older = sum(showing) - newest
            hidden = len(rows) - sum(showing)
            hidden_counted = sum(c and not s for s, c in zip(showing, covered))
            uncovered = sum(row.seen and not s and not c for row, s, c in zip(rows, showing, covered))
            last = bool(showing) and showing[-1]
            # With nothing hidden the limit was never met, and nothing about it is shown.
            passed = (seen.exact and len(rows) == sent and last and not older and hidden > 0
                      and hidden == hidden_counted == told and not uncovered and alerted == sent)
            record(0, passed, sent, len(rows), sum(showing), newest, older, last, hidden, hidden_counted,
                   uncovered, summary_up, told, alerted)

        self.attempts(names, runs, once)

    # A9 to A11 and the store probes

    def device_test(self, title, runs, method):
        names = [title + " (device test %s) [values it recorded, in the order printed]" % method]

        def once(run, record):
            if method == "insertWithoutRoleWritesNothing" and self.holder() == PKG:
                self.give_role(self.other_app())
            try:
                output = self.shell(
                    "am instrument -w -r -e class %s#%s %s" % (PROBE_CLASS, method, TEST_RUNNER), timeout=180
                )
            finally:
                self.restore("the SMS role", self.prepare_app)
            values = re.findall(r"LAB ([a-z0-9_]+)=(-?\d+)", output)
            for key, value in values:
                self.say("%s: %s=%s" % (title, key, value))
            if re.search(r"INSTRUMENTATION_STATUS_CODE: -[34]\b", output):
                raise Unfinished("the test was skipped")
            if "OK (1 test)" in output:
                record(0, True, *(int(value) for _, value in values))
            elif "FAILURES!!!" in output:
                record(0, False, *(int(value) for _, value in values))
            else:
                raise Unfinished("the test did not run: is the test APK installed?")

        self.attempts(names, runs, once)

    def contacts(self, title, runs):
        """Measured from outside: taking the permission away again ends the app's process."""
        names = [title + ": recorded, not judged [contacts granted before, contacts granted with the role]"]

        def once(run, record):
            other = self.other_app()
            try:
                self.give_role(other)
                self.shell("pm revoke %s android.permission.READ_CONTACTS" % PKG)
                before = self.contacts_granted()
                self.command("enable")
                self.give_role(PKG)
                self.sleep(5)
                record(0, True, before, self.contacts_granted())
            finally:
                self.restore("the SMS role", self.prepare_app)

        self.attempts(names, runs, once)

    def contacts_granted(self):
        match = re.search(r"android\.permission\.READ_CONTACTS: granted=(true|false)",
                          self.shell("dumpsys package " + PKG))
        if not match:
            raise Unfinished("the permission could not be read")
        return int(match.group(1) == "true")


def _kills():
    """A1 and A16: method, runs, options."""
    a1, a16 = {}, {}
    for point in ("BEFORE_SAVE", "DURING_REFUSAL"):
        for kind in ("PROCESS", "CRASH"):
            refused = point == "DURING_REFUSAL"
            a16["%s-%s" % (point.lower(), kind.lower())] = (
                "kill_case", 10, dict(point=point, kind=kind, refuse=refused, also_a1=True))
    for held in (False, True):
        for point in ("AFTER_SAVE", "BEFORE_ALERT", "AFTER_ALERT"):
            for kind in ("PROCESS", "CRASH"):
                name = ("held_" if held else "") + "%s-%s" % (point.lower(), kind.lower())
                a1[name] = ("kill_case", 5, dict(point=point, kind=kind, refuse=held, exact=False))
    for kind in ("PROCESS", "CRASH"):
        a16["long-%s" % kind.lower()] = ("kill_case", 10, dict(point="BEFORE_SAVE", kind=kind, long=True))
    a16["two_back_to_back"] = ("kill_case", 10, dict(point="BEFORE_SAVE", count=2))
    a16["control"] = ("kill_case", 20, dict(open_after=False))
    a16["force_stop"] = ("kill_case", 10, dict(stopped=True, judged=False))
    for kind in ("PROCESS", "CRASH"):
        a16["killed_twice-%s" % kind.lower()] = (
            "kill_case", 10, dict(point="BEFORE_SAVE", kind=kind, second=True, judged=False))
    return a1, a16


def _cases():
    a1, a16 = _kills()

    def probe(method):
        return ("device_test", 1, dict(method=method))

    return {
        "A1": a1,
        "A2": {
            "killed": ("a2", 3, dict(way="killed")),
            "lost": ("a2", 3, dict(way="lost")),
            "force_stop": ("a2", 3, dict(way="force stop")),
        },
        "A3": {"locked": ("a3", 1, {})},
        "A4": {
            "refused": ("a4a", 3, {}),
            "full_at_once": ("a4b", 1, {}),
            "full_noticed": ("a4b", 1, dict(wait=75)),
            "reserve_full": ("a4_reserve", 1, {}),
        },
        "A5": {
            "dismiss": ("a5", 1, dict(then="dismissed")),
            "reboot": ("a5", 1, dict(then="restarted")),
            "blocked": ("a5", 1, dict(then="notifications blocked")),
        },
        "A6": {
            name.replace(", ", "_").replace(" ", "_"): ("a6", 3, dict(shape=name))
            for name in ("long out of order", "identical", "identical, same sent time", "flash", "replace",
                         "letter sender", "short code")
        },
        "A7": {"update": ("a7", 3, {})},
        "A8": {"regain": ("a8_regain", 3, {}), "notify": ("a8_notify", 1, {})},
        "A9": {"seen": probe("seenIsKeptAsWritten")},
        "A10": {
            "sms": probe("wrongGuardRemovesNoSms"),
            "mms": probe("wrongGuardRemovesNoPictureMessage"),
            "sms_item": probe("itemAddressOfAnSms"),
            "mms_item": probe("itemAddressOfAPictureMessage"),
        },
        "A11": {"id_reuse": probe("idAfterDeletingTheHighest")},
        "A12": {"other_app": ("a12", 1, {})},
        "A13": {"forward": ("a13", 1, dict(shift=86_400)), "back": ("a13", 1, dict(shift=-86_400))},
        "A14": {"sideload": ("a14", 1, {})},
        "A15": {"idle": ("a15", 1, {})},
        "A16": a16,
        "A17": {"limit": ("a17", 1, {})},
        "A18": {"creator": ("a18", 3, {})},
        "A19": {"codes": ("a19", 1, {})},
        "A20": {"once": ("a20", 3, dict(crashes=1)), "again": ("a20", 3, dict(crashes=2))},
        "STORE": {
            "text": probe("textAddressAndTimeAreReadBackEqual"),
            "without_role": probe("insertWithoutRoleWritesNothing"),
            "contacts": ("contacts", 1, {}),
        },
    }


CASES = _cases()


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0], epilog=HELP_END + A1_GAP,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--serial")
    parser.add_argument("--report")
    parser.add_argument("--runs", type=int, help="runs of each case, instead of its own number")
    parser.add_argument("--runs-from", type=int, default=1,
                        help="continue a stopped case: its first run is this number, up to the runs asked")
    parser.add_argument("--apk", help="the debug APK, for A14")
    parser.add_argument("--list", action="store_true", help="show every case and its number of runs")
    parser.add_argument("experiments", nargs="*", metavar="EXPERIMENT[:CASE]")
    args = parser.parse_args(argv)
    if args.list:
        for experiment, cases in CASES.items():
            print("%s: %s" % (experiment, ", ".join("%s (%d)" % (name, case[1]) for name, case in cases.items())))
        print(A1_GAP)
        return 0
    if not (args.serial and args.report and args.experiments):
        parser.error("--serial, --report and an experiment are needed")
    for spec in args.experiments:
        experiment, _, case = spec.partition(":")
        if experiment not in CASES or (case and case not in CASES[experiment]):
            parser.error("no such experiment or case: " + spec)
    try:
        device = labkit.Device(args.serial)
        if args.runs_from < 1:
            parser.error("--runs-from starts at 1")
        bench = Bench(device, args.report, runs=args.runs, apk=args.apk, runs_from=args.runs_from,
                      say=lambda line: print(time.strftime("%H:%M:%S"), line, flush=True))
    except ADB_ERRORS as error:
        print("Refused: %s" % labkit.why(error), file=sys.stderr)
        return 2
    status = 0
    try:
        try:
            bench.setup()
            for spec in args.experiments:
                bench.run(spec)
        finally:
            bench.teardown()
    except Stop as error:
        print("Stopped: %s" % error, file=sys.stderr)
        status = 3
    except NO_ANSWER as error:
        print("Stopped: %s" % (error if isinstance(error, Unfinished) else labkit.why(error)), file=sys.stderr)
        status = 3
    return status


if __name__ == "__main__":
    sys.exit(main())
