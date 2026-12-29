#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""What the proofs of the data layer share: the app on a test emulator, its `data-*` commands, the
emulator's store as another app sees it, and the judging of pass marks.

Everything printed is a number, an id, a seed or a state. Never text, a sender or a number.
"""

import json
import random
import time
from pathlib import Path

import labkit
from receive import PERMISSIONS, SMS_ROLE, role_holder

PKG = labkit.PACKAGE
FOLDER = "files/lab/data"
APK = Path(__file__).resolve().parents[2] / "app/build/outputs/apk/foss/debug/app-foss-debug.apk"
# The databases and everything that goes with them. The notes of what was filled stay.
APP_DATA = "databases no_backup files/datastore files/damaged"
SHOWING = ("INBOX", "ARCHIVE")
# What "equal to the store" means: no message without a row or with two, and the same date and print.
EQUAL_FAULTS = (
    "unread",
    "messagesWithoutRow",
    "rowsWithoutMessage",
    "rowsDoubled",
    "dateDiffers",
    "printDiffers",
)


class Verdict:
    """Pass marks. Only a mark that was shown to hold counts: one that could not be looked at fails the run."""

    PASS, FAIL, NOT_SHOWN = "PASS", "FAIL", "NOT SHOWN"

    def __init__(self, out=print):
        self.out = out
        self.marks = []

    def _add(self, state, name, detail):
        self.marks.append((state, name))
        self.out("%s  %s%s" % (state, name, "  [%s]" % detail if detail else ""))

    def mark(self, name, holds, detail=""):
        self._add(self.PASS if holds else self.FAIL, name, detail)
        return holds

    def not_shown(self, name, why):
        self._add(self.NOT_SHOWN, name, why)

    def numbers(self, label, values):
        self.out("  %s: %s" % (label, json.dumps(values, separators=(",", ":"))))

    def exit_code(self):
        return 0 if self.marks and all(state == self.PASS for state, _ in self.marks) else 1


def equal_to_store(check):
    """Whether the numbers of `data-check` say so. A number that is not there counts against it."""
    return (
        all(check.get(name) == 0 for name in EQUAL_FAULTS)
        and check.get("rows") is not None
        and check.get("rows") == check.get("messagesInStore")
    )


def fits(check):
    return check.get("fits") == 1 and check.get("faults") == 0


def parse_listed(text):
    """"PLACE s12" lines as a place for each message. A message in two lists keeps both."""
    places = {}
    for line in text.splitlines():
        place, _, ref = line.partition(" ")
        if ref:
            places.setdefault(ref, set()).add(place)
    return places


def hidden(before, after):
    """The messages that showed and no longer do."""
    return sorted(ref for ref, at in before.items() if at & set(SHOWING) and not after.get(ref, set()) & set(SHOWING))


class Bench:
    def __init__(self, device, verdict, seed, sleep=time.sleep):
        self.device = device
        self.verdict = verdict
        self.seed = seed
        self.random = random.Random(seed)
        self.sleep = sleep
        self.api = None
        self.before = {}
        self.rooted = False

    def shell(self, command, timeout=120):
        return self.device.shell(command, timeout=timeout)

    def run_as(self, command, timeout=120):
        return self.shell("run-as %s %s" % (PKG, command), timeout)

    # The app and its commands.

    def open_app(self):
        """The Lab on the screen, so that the process is there and is not frozen."""
        self.shell("input keyevent 224; wm dismiss-keyguard; am start -n %s/.lab.LabActivity" % PKG)

    def pid(self):
        return self.shell("pidof %s || true" % PKG).strip()

    def read(self, name):
        """A file of numbers of the Lab, or None when there is none."""
        text = self.run_as("sh -c 'cat %s/%s 2>/dev/null || true'" % (FOLDER, name))
        return json.loads(text) if text.strip() else None

    def text(self, path):
        return self.run_as("cat " + path)

    def send(self, command, /, **args):
        """Starts a command. Its answer is read with `answer`."""
        self.run_as("rm -f %s/%s.json" % (FOLDER, command))
        self.device.command(command, **args)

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

    def run(self, command, /, seconds=300, **args):
        self.open_app()
        self.send(command, **args)
        return self.answer(command, seconds)

    def start_app_data(self, seconds=3600):
        """What opening the app does, up to the end of an import that is due, then one pass."""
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
        self.verdict.mark(where + ": equal to the store", equal_to_store(found))
        self.verdict.mark(where + ": the whole check fits", fits(found))

    def listed(self):
        return parse_listed(self.text(FOLDER + "/listed.txt"))

    def status(self):
        return self.run("data-status")

    def fill(self, count, **args):
        answer = self.run("data-fill", 3600, count=count, seed=self.seed, **args)
        self.verdict.numbers("fill", answer)
        if answer.get("added") != count:
            raise labkit.LabError("The store took only a part of the messages")

    def fresh(self):
        """The app without its databases. The store is not touched."""
        self.device.force_stop()
        self.run_as("rm -rf " + APP_DATA)

    def empty(self):
        self.run("data-empty", 3600)

    # The store, as another app.

    def highest(self, kind):
        ids = self.shell("content query --uri content://%s --projection _id" % kind)
        return max([int(line.rsplit("_id=", 1)[1]) for line in ids.splitlines() if "_id=" in line], default=0)

    def rows_above(self, kind, highest):
        out = self.shell("content query --uri content://%s --projection _id --where '_id>%d'" % (kind, highest))
        return [int(line.rsplit("_id=", 1)[1]) for line in out.splitlines() if "_id=" in line]

    # The SMS role.

    def holder(self):
        if self.api >= 29:
            return role_holder(self.shell("dumpsys role"))
        value = self.shell("settings get secure sms_default_application").strip()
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

    def can_root(self):
        return self.shell("su 0 id -u 2>/dev/null || true").strip() == "0"

    def kill_words(self):
        """Ends the process `$x` at once. The shell may not signal an app's process: root does it where
        there is root, and a force stop, which ends it with SIGKILL too, where there is none."""
        return "su 0 kill -9 $x" if self.rooted else "am force-stop " + PKG

    def set_up(self, apk=APK):
        """Installs the debug build when there is one, takes the role and notes how the device was."""
        self.api = self.device.api
        self.rooted = self.can_root()
        self.verdict.numbers("kills made by", "kill -9 as root" if self.rooted else "am force-stop (no root)")
        if Path(apk).exists():
            self.device._adb("install", "-r", "-g", str(apk), timeout=300)
        self.before["holder"] = self.holder()
        self.shell("appops set com.android.shell WRITE_SMS allow")
        self.before["sms"] = self.highest("sms")
        self.before["mms"] = self.highest("mms")
        self.open_app()
        self.device.command("enable")
        self.grant()
        self.give_role(PKG)
        self.shell("svc power stayon true")
        self.fresh()
        self.empty()

    def tear_down(self):
        """The store as it was: what the Lab filled, then whatever else is above the ids of the start."""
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


# Decisions, and where every message shows.


def decided(bench, size):
    """Messages, the import and one of every decision."""
    bench.fill(size)
    bench.fresh()
    bench.start_app_data()
    answer = bench.run("data-decide", seed=bench.seed)
    bench.verdict.numbers("decisions", answer)
    if answer.get("failed") or answer.get("missing"):
        raise labkit.LabError("Not every decision could be made")
    bench.run("data-pass")


def snapshot(bench, label):
    """What the decisions are and where every message shows."""
    found = bench.check(label)
    return found, bench.listed(), bench.run("data-digest")


def same_as_before(bench, before, after, where, digest="decisions"):
    v = bench.verdict
    (_, places, digests), (found, now, later) = before, after
    bench.judge(found, where)
    v.mark(
        where + ": every decision is there and applied",
        found.get("decisionsNotApplied") == 0 and digests[digest] is not None and digests[digest] == later[digest],
    )
    v.mark(where + ": nothing that showed is hidden", bool(places) and not hidden(places, now), len(hidden(places, now)))
    # Not a mark: a message may move where it shows. The counts say what did.
    moves = {}
    for ref, at in places.items():
        if now.get(ref) != at:
            move = "%s>%s" % ("+".join(sorted(at)), "+".join(sorted(now.get(ref, {"none"}))))
            moves[move] = moves.get(move, 0) + 1
    v.numbers(where + ": messages that moved", moves)
