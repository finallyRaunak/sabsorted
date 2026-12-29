#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""What the proofs of the data layer share: the app on a test emulator, its `data-*` commands and the
emulator's store as another app sees it.

Everything printed is a number, an id, a seed or a state. Never text, a sender or a number.
"""

import json
import random
import time
from pathlib import Path

import labkit
from datamarks import judge_check, parse_listed
from receive import PERMISSIONS, SMS_ROLE, role_holder

PKG = labkit.PACKAGE
FOLDER = "files/lab/data"
APK = Path(__file__).resolve().parents[2] / "app/build/outputs/apk/foss/debug/app-foss-debug.apk"
# The databases and everything that goes with them. The notes of what was filled stay.
APP_DATA = "databases no_backup files/datastore files/damaged"
# What adb ends with when the connection, not the command on the device, failed.
LOST = "status 255"
TRIES = 4
# Behind in the same numbers for this long is not on its way.
STUCK_SECONDS = 180
# Commands that only read: sent again when the connection failed while they were sent.
READS = ("data-status", "data-quick", "data-check", "data-digest")
CLOCK_SLACK = 60


class Bench:
    def __init__(self, device, verdict, seed, sleep=time.sleep, clock=time.time):
        self.device = device
        self.verdict = verdict
        self.seed = seed
        self.random = random.Random(seed)
        self.sleep = sleep
        self.clock = clock
        self.api = None
        self.rooted = False
        self.filled = 0
        self.before = {}

    def shell(self, command, timeout=120):
        return self.device.shell(command, timeout=timeout)

    def ask(self, command, timeout=120):
        """A read, tried again when the connection failed. Never for what starts or changes something."""
        for attempt in range(TRIES):
            try:
                return self.shell(command, timeout)
            except labkit.LabError as error:
                if LOST not in str(error) or attempt == TRIES - 1:
                    raise
                self.sleep(2 * (attempt + 1))

    def run_as(self, command, timeout=120):
        return self.shell("run-as %s %s" % (PKG, command), timeout)

    def ask_app(self, command, timeout=120):
        return self.ask("run-as %s %s" % (PKG, command), timeout)

    # The app and its commands.

    def wake(self):
        self.shell("input keyevent 224; wm dismiss-keyguard")

    def open_lab(self):
        """The Lab on the screen, so that the process is there and is not frozen. It starts no pass."""
        self.wake()
        self.shell("am start -n %s/.lab.LabActivity" % PKG)

    def open_app(self):
        """The app's own screen, which brings everything up to date by itself while it is on."""
        self.wake()
        self.shell("am start -n %s/.MainActivity" % PKG)

    def leave_app(self):
        self.shell("input keyevent 3")

    def pid(self):
        return self.ask("pidof %s || true" % PKG).strip()

    def end_app(self):
        """Ends the process at once, if there is one."""
        self.shell("x=$(pidof %s); [ -n \"$x\" ] && %s || true" % (PKG, self.kill_words()))

    def read(self, name):
        """A file of numbers of the Lab, or None when there is none."""
        text = self.ask_app("sh -c 'cat %s/%s 2>/dev/null || true'" % (FOLDER, name))
        return json.loads(text) if text.strip() else None

    def text(self, path):
        return self.ask_app("cat " + path)

    def send(self, command, /, **args):
        """Starts a command. Its answer is read with `answer`."""
        for attempt in range(TRIES):
            try:
                self.run_as("rm -f %s/%s.json" % (FOLDER, command))
                return self.device.command(command, **args)
            except labkit.LabError as error:
                if command not in READS or LOST not in str(error) or attempt == TRIES - 1:
                    raise
                self.sleep(2 * (attempt + 1))

    def answer(self, command, seconds=300):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            try:
                found = self.read(command + ".json")
            except ValueError:
                found = None  # Half written.
            if found is not None:
                if found.get("failed"):
                    raise labkit.LabError("%s failed: %s" % (command, found.get("thrown", "?")))
                return found
            self.sleep(0.3)
        raise labkit.LabError("%s gave no answer" % command)

    def run(self, command, /, seconds=300, front=True, **args):
        """With `front` the Lab is put on the screen first; without it what is on the screen stays."""
        if front:
            self.open_lab()
        self.send(command, **args)
        return self.answer(command, seconds)

    def status(self):
        return self.run("data-status", front=False)

    def settle(self, seconds, label):
        """Waits, changing nothing, until the rows have caught up with the store and the decisions.
        Returns the seconds it took, or None when they did not within `seconds`, or stopped getting closer."""
        began = since = self.clock()
        last = None
        while True:
            found = self.run("data-quick", 600, front=False)
            behind = {name: value for name, value in found.items() if value and name != "ms"}
            took = self.clock() - began
            if not behind:
                return took
            if behind != last:
                last, since = behind, self.clock()
            if took > seconds or self.clock() - since > STUCK_SECONDS:
                self.verdict.numbers(label + ": still behind", behind)
                return None
            self.sleep(1)

    def start_app_data(self, seconds=3600):
        """What opening the app does, by the Lab's commands: up to the end of an import that is due, and a pass."""
        started = self.run("data-start", seconds)
        if started.get("failedSteps"):
            raise labkit.LabError("A step of the start failed")
        self.run("data-pass", seconds)
        return started

    def check(self, label="check"):
        found = self.run("data-check", 3600)
        self.verdict.numbers(label, {k: v for k, v in found.items() if v or k in ("fits", "faults")})
        return found

    def judge(self, found, where):
        judge_check(self.verdict, where, found, self.filled)

    def listed(self):
        return parse_listed(self.text(FOLDER + "/listed.txt"))

    def fill(self, count, **args):
        answer = self.run("data-fill", 3600, count=count, seed=self.seed, **args)
        self.verdict.numbers("fill", answer)
        # More than asked is something else writing at the same time, which the marks on the store bear.
        if answer.get("added", 0) < count:
            raise labkit.LabError("The store took only a part of the messages")
        self.filled += count

    def fresh(self):
        """The app without its databases. The store is not touched."""
        self.device.force_stop()
        self.run_as("rm -rf " + APP_DATA)

    def empty(self):
        self.run("data-empty", 3600)
        self.filled = 0

    # The store, as another app.

    def query(self, uri, projection, where=None):
        """The lines of the rows. A query that failed raises: it is not an empty store."""
        command = "content query --uri %s --projection %s" % (uri, projection)
        out = self.ask(command + (" --where '%s'" % where if where else ""), 600)
        lines = [line for line in out.splitlines() if line.strip()]
        if lines == [labkit.NO_ROWS]:
            return []
        if not lines or not lines[0].startswith("Row: "):
            # The output is left out: an error can quote content.
            raise labkit.LabError("A query of the store failed")
        return [line for line in lines if line.startswith("Row: ")]

    def ids(self, kind, where=None):
        return [int(line.rsplit("_id=", 1)[1]) for line in self.query("content://" + kind, "_id", where)]

    def highest(self, kind):
        return max(self.ids(kind), default=0)

    def rows_above(self, kind, highest):
        return self.ids(kind, "_id>%d" % highest)

    # The SMS role.

    def holder(self):
        if self.api >= 29:
            return role_holder(self.ask("dumpsys role"))
        value = self.ask("settings get secure sms_default_application").strip()
        return "" if value == "null" else value

    def give_role(self, package):
        """To `package`, or away from the app when it is empty."""
        if self.api >= 29:
            verb, who = ("add", package) if package else ("remove", PKG)
            self.shell("cmd role %s-role-holder %s %s" % (verb, SMS_ROLE, who))
        else:
            self.shell("settings put secure sms_default_application " + (package or "null"))
            if package:
                self.shell("appops set %s WRITE_SMS allow" % package)
            if package != PKG:
                self.shell("appops set %s WRITE_SMS ignore" % PKG)
        end = time.monotonic() + 15
        # Taken away, the system may hand the role on to another app.
        while (self.holder() != package) if package else (self.holder() == PKG):
            if time.monotonic() >= end:
                raise labkit.LabError("The SMS role did not move")
            self.sleep(0.5)

    def grant(self):
        for permission in PERMISSIONS + (("POST_NOTIFICATIONS",) if self.api >= 33 else ()):
            self.shell("pm grant %s android.permission.%s" % (PKG, permission))

    # The device.

    def can_root(self):
        return self.ask("su 0 id -u 2>/dev/null || true").strip() == "0"

    def clock_off(self):
        return abs(int(self.ask("date +%s").strip()) - self.clock())

    def set_clock(self):
        """The made-up dates reach two years back from the device's clock, and the marks compare times:
        with a clock near 1970 they would be below zero. An emulator can start like that."""
        off = self.clock_off()
        if off > CLOCK_SLACK and self.rooted:
            self.shell("su 0 toybox date -u @%d" % self.clock())
            off = self.clock_off()
        if off > CLOCK_SLACK:
            raise labkit.LabError("The device's clock is more than a minute off and could not be set")

    def kill_words(self):
        """Ends the process `$x` at once. The shell may not signal an app's process: root does it where
        there is root, and a force stop, which ends it with SIGKILL too, where there is none."""
        return "su 0 kill -9 $x" if self.rooted else "am force-stop " + PKG

    def set_up(self, apk=APK):
        """Installs the debug build when there is one, takes the role and notes how the device was."""
        self.api = int(self.ask("getprop ro.build.version.sdk").strip())
        self.rooted = self.can_root()
        self.verdict.numbers("kills made by", "kill -9 as root" if self.rooted else "am force-stop (no root)")
        self.set_clock()
        if Path(apk).exists():
            self.device._adb("install", "-r", "-g", str(apk), timeout=600)
        self.before["holder"] = self.holder()
        self.shell("appops set com.android.shell WRITE_SMS allow")
        self.before["sms"] = self.highest("sms")
        self.before["mms"] = self.highest("mms")
        self.open_lab()
        self.device.command("enable")
        self.grant()
        self.give_role(PKG)
        self.shell("svc power stayon true")
        self.fresh()
        self.empty()

    def tear_down(self):
        """The store as it was: what the Lab filled, then whatever else is above the ids of the start."""
        # A command that a broken run left going would write beside the removal.
        self.device.force_stop()
        self.grant()
        self.give_role(PKG)
        self.empty()
        self.shell("appops set com.android.shell WRITE_SMS allow")
        left = 0
        for kind in ("sms", "mms"):
            self.shell("content delete --uri content://%s --where '_id>%d'" % (kind, self.before[kind]), 600)
            left += len(self.rows_above(kind, self.before[kind]))
        self.verdict.numbers("left in the store above the start", left)
        self.fresh()
        self.give_role(self.before["holder"])
        self.shell("appops set com.android.shell WRITE_SMS default")
        self.shell("svc power stayon false")


# Decisions, and what the lists show.


def decided(bench, size, **fill):
    """Messages, the import and one of every decision. Returns the decided messages, as "BIN s12"."""
    bench.fill(size, **fill)
    bench.fresh()
    bench.start_app_data()
    return decide(bench, bench.seed)


def decide(bench, seed):
    answer = bench.run("data-decide", seed=seed)
    bench.verdict.numbers("decisions", answer)
    if answer.get("failed") != 0 or answer.get("missing") != 0:
        raise labkit.LabError("Not every decision could be made")
    bench.run("data-pass")
    return answer["chosen"]


def snapshot(bench, label):
    """The check, what each message shows and the digests. Nothing here starts a pass."""
    found = bench.check(label)
    return found, bench.listed(), bench.run("data-digest")


def app_brings_up_to_date(bench, where, seconds, label=None):
    """Waits for the app, which is on the screen, to do it itself, then ends it."""
    took = bench.settle(seconds, label or where)
    bench.device.force_stop()
    return took
