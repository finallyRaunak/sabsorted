#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""The device under a proof: its store as another app sees it, its SMS role and its clock, and how it is
made ready and left as it was. Part of `databench.Bench`."""

import time
from pathlib import Path

import labkit
from receive import PERMISSIONS, SMS_ROLE, role_holder

PKG = labkit.PACKAGE
APK = Path(__file__).resolve().parents[2] / "app/build/outputs/apk/foss/debug/app-foss-debug.apk"
CLOCK_SLACK = 60
DELIVER = "android.provider.Telephony.SMS_DELIVER"


def other_sms_app(receivers):
    """The first package but ours in what `cmd package query-receivers --brief` prints, or ""."""
    for line in receivers.splitlines():
        package, slash, _ = line.strip().partition("/")
        if slash and " " not in package and package != PKG:
            return package
    return ""


class OnDevice:
    # How the store is read; `set_up` finds out whether the shell is let into it. What changes the store is
    # always the shell's: the provider drops what root writes, without saying.
    reader = "content"

    # The store, as another app.

    def query(self, uri, projection, where=None):
        """The lines of the rows. A query that failed raises: it is not an empty store."""
        command = "%s query --uri %s --projection %s" % (self.reader, uri, projection)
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
            # Before Android 10 a role that is only cleared goes straight back to the app: another one is named.
            named = package or other_sms_app(self.ask("cmd package query-receivers --brief -a " + DELIVER))
            self.shell("settings put secure sms_default_application " + (named or "null"))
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

    def find_reader(self):
        """Android 8 does not let the shell read messages; root is let in."""
        probe = "content query --uri content://sms --projection _id --where '_id=0'"
        refused = "Permission Denial" in self.ask(probe + " 2>&1")
        if refused and not self.rooted:
            raise labkit.LabError("The shell may not read the store, and there is no root")
        self.reader = "su 0 content" if refused else "content"

    def set_up(self, apk=APK):
        """Installs the debug build when there is one, takes the role and notes how the device was."""
        self.api = int(self.ask("getprop ro.build.version.sdk").strip())
        self.rooted = self.can_root()
        self.verdict.numbers("kills made by", "kill -9 as root" if self.rooted else "am force-stop (no root)")
        self.set_clock()
        self.find_reader()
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
        # Asked again: another emulator may have taken the port since the start.
        labkit.guard(self.device.serial, self.device._runner)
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
