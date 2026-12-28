#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Sending experiments B1 to B5 and B9, on a test emulator only.

    send.py --serial emulator-5554 --report results.md [--runs 5] B1 B2 B3 B4 B5 B9

The debug build must be installed. The script takes the SMS role and the permissions itself.
While it counts sends on the radio it switches the dialer off, and on again at the end.
It sends only to a made-up number, and prints ids, counts and states only.

B9 with --quick-reply places a made-up call: then a person picks "reply with a message" on the
call screen.
"""

import argparse
import re
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ElementTree
from collections import namedtuple

import labkit
import pdu

NUMBER = "+915550000001"
# The order of SendState and DeliveryResult in the app.
STATES = ("DRAFT", "UNDO_WAIT", "SENDING", "SENT", "DELIVERED", "FAILED", "UNKNOWN")
DELIVERY = ("UNKNOWN", "PENDING", "DELIVERED", "NOT_DELIVERED")
SIM_GONE = 3

UNDO_SECONDS = 10
WAYS = ("home", "screen", "recents", "other", "rotate")
COMPOSE = labkit.PACKAGE + "/.lab.send.LabComposeActivity"
SEND_BUTTON = "lab_compose_send_button"
TITLE = "lab_compose_title_text"
PERMISSIONS = ("SEND_SMS", "READ_SMS", "RECEIVE_SMS", "READ_PHONE_STATE", "READ_PHONE_NUMBERS")
# The request the radio log shows for each SMS handed to the modem, one line a part. The same part
# also shows as an AT command, which is not counted. Matched here, not by the device's grep, which
# reads a word boundary as the letter b.
RADIO_SEND = re.compile(r"\bRILJ\b.*\]\s*>\s*(?:RIL_REQUEST_)?(?:IMS_)?SEND_SMS(?:_EXPECT_MORE)?(?![A-Z_])")
RADIO_LOG_SIZE = "8M"
RADIO_BROKEN = "radio count not working on this device"
# Its visual voicemail sends SMS of its own, which the radio log does not tell apart from ours.
DIALER = "com.android.dialer"
# What the main log says when such a voicemail sender, whichever package it is in, goes to send one.
ACTIVATING = "CONFIG_ACTIVATING"
# The voice registration state in `dumpsys telephony.registry`, in its old and new forms.
SERVICE_STATE = re.compile(r"mServiceState=\{?(?:mVoiceRegState=)?(\d+)")
IN_SERVICE = 0
BOOT_ID = "/proc/sys/kernel/random/boot_id"

State = namedtuple("State", "sends boxes draft pid")


class Unfinished(Exception):
    """A run that tested nothing, or whose outcome could not be read. It is never a pass."""


class Stop(Exception):
    """No later result could be trusted, so the script ends."""


def count_radio_sends(log):
    return sum(1 for line in log.splitlines() if RADIO_SEND.search(line))


def lost_service(dump):
    """True only when the registry says the phone is not in service."""
    state = SERVICE_STATE.search(dump)
    return state is not None and int(state.group(1)) != IN_SERVICE


def send_id(events):
    """The id of this run's send: the first that was saved after the run began."""
    waiting = STATES.index("UNDO_WAIT")
    return next((e.id for e in events if e.step == "COMMITTED" and e.value == waiting), None)


def results_of(events, record_id):
    """(part, code) of each result of one send."""
    return [part_of(e.value) for e in events if e.step == "SENT_RESULT" and e.id == record_id]


def accepted(results):
    return any(code == 0 for _, code in results)


def hand_overs(events):
    return sum(e.step == "HANDED_OVER" and e.value == 0 for e in events)


def rotation(dump):
    """The screen's rotation while the Lab's screen is on it, or None."""
    try:
        root = ElementTree.fromstring(dump[dump.index("<?xml") :].encode("utf-8"))
    except (ValueError, ElementTree.ParseError):
        return None
    ours = any(node.get("resource-id") == TITLE for node in root.iter("node"))
    return root.get("rotation") if ours else None


def part_of(value):
    """The part number and result code written in a SENT_RESULT or DELIVERY_RESULT value."""
    return value % 1_000_000 // 1_000, value % 1_000


def judge_after_stop(state, early, handed, radio, parts):
    """B2: never shown as failed or left waiting when it may have gone, and never sent twice."""
    return state in ("SENT", "DELIVERED", "UNKNOWN") and early != "FAILED" and handed == 1 and radio <= parts


def judge_undo(way, handed, radio, draft, saved):
    """B3: leaving keeps a draft and hands nothing over. Turning the screen is not leaving."""
    if way == "rotate":
        return handed == 1 and radio == 1 and draft == 0 and saved == 0
    return handed == 0 and radio == 0 and draft > 0 and saved >= 1


def centre(dump, tag):
    """The middle of the enabled node with this resource id in a uiautomator dump, or None."""
    try:
        root = ElementTree.fromstring(dump[dump.index("<?xml") :].encode("utf-8"))
    except (ValueError, ElementTree.ParseError):
        return None
    for node in root.iter("node"):
        if node.get("resource-id") == tag and node.get("enabled") == "true":
            left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds", "")))
            return (left + right) // 2, (top + bottom) // 2
    return None


class Bench:
    def __init__(self, device, report, runs, sleep=time.sleep, now=time.monotonic, say=print):
        self.device = device
        self.report = report
        self.runs = runs
        self.sleep = sleep
        self.now = now
        self.say = say
        # Set once a count above zero shows that radio sends can be counted here.
        self.radio_proven = False
        self.dialer_disabled = False

    # What is asked of the device. Whatever cannot be read raises, and is never read as nothing.

    def events(self):
        """All records, or None while adb cannot read them."""
        try:
            return self.device.events()
        except (labkit.LabError, subprocess.TimeoutExpired):
            return None

    def all_events(self):
        events = self.wait(lambda: self._boxed(), 60)
        if events is None:
            raise Unfinished("the event log could not be read")
        return events[0]

    def _boxed(self):
        # In a tuple, so that an empty log counts as read.
        events = self.events()
        return None if events is None else (events,)

    def mark(self):
        return len(self.all_events())

    def since(self, mark):
        return self.all_events()[mark:]

    def wait(self, check, seconds, interval=0.5):
        """The first true value of `check`, or None when the time is up."""
        deadline = self.now() + seconds
        while True:
            result = check()
            if result:
                return result
            if self.now() >= deadline:
                return None
            self.sleep(interval)

    def wait_events(self, mark, enough, seconds):
        def check():
            events = self.events()
            if events is None:
                return None
            return events[mark:] if enough(events[mark:]) else None

        return self.wait(check, seconds)

    def wait_results(self, mark, parts, seconds):
        def all_in(new):
            return len(results_of(new, send_id(new))) >= parts

        return self.wait_events(mark, all_in, seconds)

    def command(self, name, **args):
        """False when adb failed. What the app did is then read from its log, not guessed."""
        try:
            self.device.command(name, **args)
            return True
        except (labkit.LabError, subprocess.TimeoutExpired):
            return False

    def state(self, limit=600):
        """What the app holds after recovery."""
        mark = self.mark()
        self.command("send-state", number=NUMBER, limit=limit)
        events = self.wait_events(mark, lambda new: any(e.step == "VERIFIED" for e in new), 30)
        if events is None:
            raise Unfinished("the app did not tell its state")
        events = [e for e in events if e.area == "SEND"]
        sends = {e.id: (STATES[e.value % 100], e.value // 100) for e in events if e.step == "FOUND"}
        boxes = {e.id: e.value for e in events if e.step == "OPENED"}
        last = next(e for e in events if e.step == "VERIFIED")
        return State(sends, boxes, last.value, last.pid)

    def only_send(self, state):
        if len(state.sends) != 1:
            raise Unfinished("the app holds %d sends, not one" % len(state.sends))
        ((shown, reason),) = state.sends.values()
        return shown, reason

    def clear_radio(self):
        self.device.clear_log("-b radio", sleep=self.sleep)
        self.device.clear_log("-b main", sleep=self.sleep)

    def radio_sends(self):
        if ACTIVATING in self.device.shell("logcat -b main -d"):
            raise Unfinished("voicemail guard: %s in the log, so another app sent an SMS of its own" % ACTIVATING)
        return count_radio_sends(self.device.shell("logcat -b radio -d"))

    def surplus(self, radio, handed, parts):
        """
        The count guard: more on the radio than the parts this run handed over. It names no other
        sender, so the run is not thrown out: it keeps its numbers and does not pass.
        """
        if radio <= handed * parts:
            return False
        self.say("count guard: %d radio sends for %d handed-over parts" % (radio, handed * parts))
        return True

    def check_radio(self, results, radio):
        """A part was accepted, so the radio log must show a send."""
        if radio:
            self.radio_proven = True
        elif accepted(results):
            if not self.radio_proven:
                raise Stop(RADIO_BROKEN)
            raise Unfinished("no send in the radio log, though a part was accepted")

    def prove_radio(self):
        """A send on purpose, before an experiment in which "nothing on the radio" is the answer."""
        if self.radio_proven:
            return
        self.reset()
        mark = self.mark()
        self.clear_radio()
        self.command("send", number=NUMBER, parts=1)
        self.wait_results(mark, 1, 40)
        events = self.since(mark)
        if not (accepted(results_of(events, send_id(events))) and self.radio_sends()):
            raise Stop(RADIO_BROKEN)
        self.radio_proven = True

    def reset(self):
        self.command("send-reset")

    def listed(self, options):
        return "package:" + DIALER in self.device.shell("pm list packages %s%s" % (options, DIALER)).split()

    def check_dialer_off(self):
        if not self.listed("-d "):
            raise Stop("the dialer could not be switched off, and its own SMS would be counted")

    def dialer_off(self):
        if not self.listed(""):
            return  # Not installed.
        self.dialer_disabled = True
        self.device.shell("pm disable-user --user 0 " + DIALER)
        self.check_dialer_off()

    def dialer_on(self):
        if not self.dialer_disabled:
            return
        for _ in range(3):
            try:
                self.device.shell("pm enable " + DIALER)
                self.dialer_disabled = False
                return
            except (labkit.LabError, subprocess.TimeoutExpired):
                self.sleep(5)
        self.say("The dialer is still off. Switch it on with: adb shell pm enable " + DIALER)

    def setup(self, counts_radio=False):
        if counts_radio:
            self.dialer_off()
        self.command("enable")
        if self.device.api >= 29:
            self.device.shell("cmd role add-role-holder android.app.role.SMS " + labkit.PACKAGE)
        else:
            self.device.shell("settings put secure sms_default_application " + labkit.PACKAGE)
        for permission in PERMISSIONS:
            self.device.shell("pm grant %s android.permission.%s" % (labkit.PACKAGE, permission))
        self.enlarge_radio_log()

    def enlarge_radio_log(self):
        """So that a run's lines do not roll out of the buffers before they are read."""
        try:
            self.device.shell("logcat -b radio -G " + RADIO_LOG_SIZE)
            self.device.shell("logcat -b main -G " + RADIO_LOG_SIZE)
        except labkit.LabError:
            self.say("The radio log buffer could not be enlarged")

    def attempts(self, name, runs, once):
        """Records what `once(run)` returns, (passed, raw numbers), for each run that finished."""
        with self.report.experiment(name, runs) as row:
            for run in range(1, runs + 1):
                try:
                    passed, raw = once(run)
                except (Unfinished, labkit.LabError, subprocess.TimeoutExpired, TimeoutError) as error:
                    # Only our own reasons are printed: another error can quote a command.
                    why = str(error) if isinstance(error, Unfinished) else type(error).__name__
                    self.say("%s: run %d did not finish: %s" % (name, run, why))
                    continue
                row.record(passed, *raw)
                self.say("%s: run %d, passed %d, %s" % (name, run, passed, ", ".join(map(str, raw))))

    # B1

    def b1(self):
        for hindi in (False, True):
            for parts in (1, 3):
                self.one_b1(hindi, parts)

    def one_b1(self, hindi, parts):
        """Raw: results, distinct part numbers, radio sends."""

        def once(run):
            self.reset()
            mark = self.mark()
            self.clear_radio()
            self.command("send", number=NUMBER, hindi=hindi, parts=parts)
            if self.wait_results(mark, parts, 40) is None:
                raise Unfinished("not every result arrived")
            self.sleep(2)  # A result too many would show by now.
            events = self.since(mark)
            results = results_of(events, send_id(events))
            numbers = {part for part, _ in results}
            radio = self.radio_sends()
            self.check_radio(results, radio)
            self.surplus(radio, hand_overs(events), parts)
            passed = (
                hand_overs(events) == 1
                and len(results) == parts
                and numbers == set(range(1, parts + 1))
                and all(code == 0 for _, code in results)
                and radio == parts
            )
            return passed, (len(results), len(numbers), radio)

        self.attempts("B1 %s, %d part(s)" % ("Hindi" if hindi else "English", parts), self.runs, once)

    # B2

    def b2(self):
        for way in ("kill", "force stop", "reboot"):
            self.one_b2(way)

    def boot_id(self):
        return self.device.shell("cat " + BOOT_ID).strip()

    def one_b2(self, way, parts=3):
        """Raw: results before the stop, results in all, state, state once the wait is over, radio."""

        def once(run):
            self.reset()
            boot = self.boot_id() if way == "reboot" else ""
            mark = self.mark()
            self.clear_radio()
            if way == "force stop":
                # One shell line, so that as few results as possible arrive before the stop.
                words = ["am", "broadcast", "-f", "32", "-n", labkit.RECEIVER, "--es", "cmd", "send"]
                words += ["--es", "number", NUMBER, "--ei", "parts", str(parts), "--ez", "kill", "true"]
                self.device.shell("%s; am force-stop %s" % (shlex.join(words), labkit.PACKAGE))
            else:
                self.command("send", number=NUMBER, parts=parts, kill=True)
            events = self.since(mark)
            record_id = send_id(events)
            before = len(results_of(events, record_id))
            radio = 0
            if way == "reboot":
                # The restart empties the radio log, so it is read first.
                radio = self.wait(self.radio_sends, 5) or 0
                self.device.reboot()
                if self.boot_id() == boot:
                    raise Unfinished("the device did not restart")
                # The size set before does not last past a restart.
                self.enlarge_radio_log()
                if self.dialer_disabled:
                    self.check_dialer_off()
            # What has not arrived by now is given its full time to.
            if self.wait_results(mark, parts, 15) is not None:
                self.sleep(3)
            first = self.state()
            last = self.state(limit=0)
            self.sleep(5)  # A send that recovery started late shows by now.
            # Read after recovery, so that anything it sent again is counted.
            radio += self.radio_sends()
            events = self.since(mark)
            record_id = send_id(events)
            handed = next((e for e in events if e.step == "HANDED_OVER" and e.id == record_id), None)
            if handed is None:
                raise Unfinished("nothing was handed over")
            if not (any(e.step == "KILLED" for e in events) or first.pid != handed.pid):
                raise Unfinished("the process was never stopped")
            results = results_of(events, record_id)
            self.check_radio(results, radio)
            if not radio:
                raise Unfinished("no send in the radio log")
            early, _ = self.only_send(first)
            state, _ = self.only_send(last)
            self.surplus(radio, hand_overs(events), parts)
            passed = judge_after_stop(state, early, hand_overs(events), radio, parts)
            return passed, (before, len(results), STATES.index(early), STATES.index(state), radio)

        self.attempts("B2 %s after hand-over" % way, self.runs, once)

    # B3

    def b3(self, ways=WAYS):
        self.prove_radio()
        for way in ways:
            self.one_b3(way)

    def one_b3(self, way):
        """Raw: hand-overs, sends on the radio, length of the draft, drafts saved by leaving."""

        def once(run):
            outcome = self.leave_once(way)
            self.surplus(outcome[1], outcome[0], 1)
            return judge_undo(way, *outcome), outcome

        self.attempts("B3 leaving: %s" % way, self.runs, once)

    def leave_once(self, way):
        self.reset()
        self.command("send-config", undo=UNDO_SECONDS)
        self.command("send-draft", number=NUMBER, parts=1)
        # A fresh screen each time.
        self.device.shell(
            "am start -W -f 0x10008000 -n %s -a android.intent.action.SENDTO -d smsto:%s" % (COMPOSE, NUMBER)
        )
        button = self.wait(lambda: centre(self.dump(), SEND_BUTTON), 30)
        if button is None:
            raise Unfinished("the Send button did not show")
        turned_from = rotation(self.dump()) if way == "rotate" else None
        self.clear_radio()
        mark = self.mark()
        self.device.shell("input tap %d %d" % button)
        waiting = STATES.index("UNDO_WAIT")
        if self.wait_events(mark, lambda new: any(e.step == "COMMITTED" and e.value == waiting for e in new), 5) is None:
            raise Unfinished("the tap started no send")
        try:
            self.leave(way)
            if way == "rotate":
                if turned_from is None or not self.wait(lambda: rotation(self.dump()) not in (None, turned_from), 8):
                    raise Unfinished("the screen did not turn")
                if self.wait_results(mark, 1, UNDO_SECONDS + 10) is not None:
                    self.sleep(2)
            else:
                self.sleep(UNDO_SECONDS + 3)  # "Nothing was sent" needs the whole time.
        finally:
            self.come_back(way)
        events = self.since(mark)
        record_id = send_id(events)
        radio = self.radio_sends()
        if way == "rotate":
            self.check_radio(results_of(events, record_id), radio)
        saved = sum(e.step == "DRAFT_SAVED" and e.id == record_id for e in events)
        return hand_overs(events), radio, self.state().draft, saved

    def dump(self):
        try:
            return self.device.shell("uiautomator dump /sdcard/lab-ui.xml >/dev/null && cat /sdcard/lab-ui.xml")
        except (labkit.LabError, subprocess.TimeoutExpired):
            return ""

    def leave(self, way):
        if way == "home":
            self.device.shell("input keyevent 3")
        elif way == "screen":
            self.device.shell("input keyevent 223")
        elif way == "other":
            self.device.shell("am start -a android.settings.SETTINGS")
        elif way == "rotate":
            self.device.shell("settings put system accelerometer_rotation 0; settings put system user_rotation 1")
        else:
            self.swipe_away()

    def swipe_away(self):
        self.device.shell("input keyevent 187")
        self.sleep(2)
        width, height = map(int, re.findall(r"(\d+)x(\d+)", self.device.shell("wm size"))[-1])
        if self.device.api < 28:
            # Recents is a column of cards there, each dismissed sideways.
            swipe = (width // 2, height // 2, width - 10, height // 2)
        else:
            swipe = (width // 2, height * 6 // 10, width // 2, height // 20)
        self.device.shell("input swipe %d %d %d %d 200" % swipe)
        self.sleep(1)
        if "LabComposeActivity" in self.device.shell("dumpsys activity recents"):
            raise Unfinished("the app was not swiped away")

    def come_back(self, way):
        if way == "screen":
            self.device.shell("input keyevent 224; wm dismiss-keyguard")
        elif way == "rotate":
            self.device.shell("settings put system user_rotation 0")
        self.device.shell("input keyevent 3")

    # B4

    def b4(self):
        for parts in (1, 3):
            self.one_b4(parts)
        self.b4_statuses()

    def one_b4(self, parts):
        """
        Passed: a result arrived for every part. Raw: sent results, delivery reports that arrived
        in 20 s. No report is a number, not a pass or a failure: the emulator may make none.
        """

        def once(run):
            self.reset()
            mark = self.mark()
            self.clear_radio()
            self.command("send", number=NUMBER, parts=parts, delivery=True)
            self.wait_results(mark, parts, 40)
            events = self.since(mark)
            record_id = send_id(events)
            if record_id is None or not hand_overs(events):
                raise Unfinished("nothing was handed over")

            def reports_in(new):
                return sum(e.step == "DELIVERY_RESULT" and e.id == record_id for e in new) >= parts

            self.wait_events(mark, reports_in, 20)
            events = self.since(mark)
            results = results_of(events, record_id)
            radio = self.radio_sends()
            self.check_radio(results, radio)
            surplus = self.surplus(radio, hand_overs(events), parts)
            reports = sum(e.step == "DELIVERY_RESULT" and e.id == record_id for e in events)
            passed = not surplus and len(results) == parts
            passed = passed and {part for part, _ in results} == set(range(1, parts + 1))
            return passed, (len(results), reports)

        self.attempts("B4 reports asked for, %d part(s)" % parts, self.runs, once)

    def b4_statuses(self):
        """Raw: the status built into the report, the status read, what it was read to mean."""
        cases = ((0, "DELIVERED"), (31, "DELIVERED"), (32, "PENDING"), (63, "PENDING"))
        cases += ((64, "NOT_DELIVERED"), (127, "NOT_DELIVERED"))

        # A built report is logged with what it means as its id; a real one with the send's.
        def built(new):
            return [e for e in new if e.step == "DELIVERY_RESULT" and e.id < len(DELIVERY)]

        def once(run):
            status, meaning = cases[run - 1]
            mark = self.mark()
            self.command("send-status", pdu=pdu.status_report(NUMBER, 1, status))
            events = self.wait_events(mark, built, 15)
            if events is None:
                raise Unfinished("status %d was not read" % status)
            read = built(events)[0]
            return read.value == status and DELIVERY[read.id] == meaning, (status, read.value, read.id)

        self.attempts("B4 reading built reports", len(cases), once)

    # B5

    def b5(self):
        self.prove_radio()
        for way in ("flight mode", "no signal"):
            self.one_b5(way)
        self.b5_missing_sim()

    def network(self, way, off):
        if way == "no signal":
            state = "unregistered" if off else "home"
            self.device.console("gsm voice " + state)
            self.device.console("gsm data " + state)
        elif self.device.api >= 30:
            self.device.shell("cmd connectivity airplane-mode " + ("enable" if off else "disable"))
        else:
            self.device.shell("su 0 settings put global airplane_mode_on %d" % off)
            self.device.shell(
                "su 0 am broadcast -a android.intent.action.AIRPLANE_MODE --ez state %s" % str(off).lower()
            )

    def restore_network(self, way):
        for _ in range(3):
            try:
                self.network(way, False)
                return
            except (labkit.LabError, subprocess.TimeoutExpired):
                self.sleep(5)
        raise Stop("the network could not be switched back on")

    def prove_no_service(self, way):
        if way == "flight mode" and self.device.shell("settings get global airplane_mode_on").strip() != "1":
            raise Unfinished("flight mode did not switch on")
        if not self.wait(lambda: lost_service(self.device.shell("dumpsys telephony.registry")), 30):
            raise Unfinished("the phone did not lose service")

    def one_b5(self, way):
        """Raw: state, reason, result code, hand-overs and radio sends after the network came back."""

        def once(run):
            self.reset()
            try:
                self.network(way, True)
                self.prove_no_service(way)
                mark = self.mark()
                self.command("send", number=NUMBER, parts=1)
                self.wait_results(mark, 1, 60)
                events = self.since(mark)
                self.clear_radio()
                later = self.mark()
            finally:
                self.restore_network(way)
            record_id = send_id(events)
            if record_id is None:
                raise Unfinished("no send was saved")
            self.sleep(30)  # "Nothing was sent by itself" needs the whole time.
            shown, reason = self.only_send(self.state())
            codes = [code for _, code in results_of(events, record_id)]
            again = sum(e.step == "HANDED_OVER" for e in self.since(later))
            radio = self.radio_sends()
            self.surplus(radio, again, 1)
            passed = shown == "FAILED" and again == 0 and radio == 0
            return passed, (STATES.index(shown), reason, codes[0] if codes else -1, again, radio)

        self.attempts("B5 %s" % way, self.runs, once)

    def b5_missing_sim(self):
        """A chosen SIM that is not there. Raw: state, reason, hand-overs."""

        def once(run):
            self.reset()
            mark = self.mark()
            self.command("send", number=NUMBER, parts=1, sub=999)
            shown, reason = self.only_send(self.state())
            events = self.since(mark)
            if send_id(events) is None:
                raise Unfinished("no send was saved")
            handed = sum(e.step == "HANDED_OVER" for e in events)
            passed = shown == "FAILED" and reason == SIM_GONE and handed == 0
            return passed, (STATES.index(shown), reason, handed)

        self.attempts("B5 chosen SIM not present", 1, once)

    # B9

    def found(self, mark, wanted, seconds):
        def read(new):
            return {e.id for e in new if e.area == "PROBE" and e.step == "FOUND"} >= wanted

        events = self.wait_events(mark, read, seconds)
        if events is None:
            raise Unfinished("the app did not answer")
        return {e.id: e.value for e in events if e.area == "PROBE" and e.step == "FOUND"}

    def b9(self, quick_reply=False):
        """Raw: SIMs seen, then country, own number and telephony's country readable: 1, 0, -1 not."""

        def once(run):
            mark = self.mark()
            self.command("send-sim")
            found = self.found(mark, {1, 2, 3, 4}, 30)
            return True, (found[4], found[1], found[2], found[3])

        self.attempts("B9 SIM country and own number", 1, once)
        if quick_reply:
            self.b9_quick_reply()

    def b9_quick_reply(self):
        """Raw: the quick reply names a subscription (1 or 0), names a slot (1 or 0)."""

        def once(run):
            self.reset()
            mark = self.mark()
            self.device.console("gsm call " + NUMBER)
            self.say("On the call screen, choose to reply with a message and pick one. Waiting 120 s.")
            try:
                found = self.found(mark, {5, 6}, 120)
            finally:
                try:
                    self.device.console("gsm cancel " + NUMBER)
                except labkit.LabError:
                    pass  # The reply already ended the call.
            return True, (found[5], found[6])

        self.attempts("B9 quick reply names the SIM", 1, once)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--serial", required=True)
    parser.add_argument("--report", required=True)
    parser.add_argument("--runs", type=int, default=5)
    parser.add_argument("--ways", default=",".join(WAYS), help="ways of leaving for B3")
    parser.add_argument("--quick-reply", action="store_true", help="B9: place a call for a person to answer")
    parser.add_argument("experiments", nargs="+", choices=("B1", "B2", "B3", "B4", "B5", "B9"))
    args = parser.parse_args(argv)
    try:
        device = labkit.Device(args.serial)
    except labkit.LabError as error:
        print("Refused: %s" % error, file=sys.stderr)
        return 2
    bench = Bench(device, labkit.Report(args.report, device.api), args.runs, say=lambda line: print(line, flush=True))
    # B9 counts nothing on the radio, and its quick reply needs the dialer's call screen.
    counting = [name for name in args.experiments if name != "B9"]
    try:
        try:
            bench.setup(counts_radio=bool(counting))
            for experiment in counting:
                if experiment == "B3":
                    bench.b3(args.ways.split(","))
                else:
                    getattr(bench, experiment.lower())()
        finally:
            bench.dialer_on()
        if "B9" in args.experiments:
            bench.b9(args.quick_reply)
    except (Stop, Unfinished) as error:
        print("Stopped: %s" % error, file=sys.stderr)
        return 3
    return 0


if __name__ == "__main__":
    sys.exit(main())
