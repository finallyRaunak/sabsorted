#!/usr/bin/env python3
"""Drives the debug-only Lab of the app on a test emulator.

Only an emulator whose AVD name starts with "SabLab_" is accepted. Nothing returned here holds
message text, a sender or a number: only ids, times, counts and states.
"""

import hashlib
import os
import re
import shlex
import shutil
import subprocess
import time
from collections import namedtuple
from pathlib import Path

PACKAGE = "com.itoolverse.sabsorted"
RECEIVER = PACKAGE + "/.lab.LabCommandReceiver"
EVENTS_FILE = "files/lab/events.csv"
NO_FILE = "no-file"
READ_OK = "read-ok"
NO_ROWS = "No result found."
# The header Android adds above a group of an app's alerts has this id, whatever its tag.
GROUP_HEADER_ID = 2**31 - 1
# Android 17 gives it a small id instead, and a tag with this in it; it shows from two alerts on.
GROUP_HEADER_TAG = "Aggregate_"


def is_group_header(alert_id, tag):
    return alert_id == GROUP_HEADER_ID or GROUP_HEADER_TAG in tag


SMS_ROLE = "android.app.role.SMS"
# What the debug build asks a person for. POST_NOTIFICATIONS comes with Android 13 and is added by its users.
PERMISSIONS = ("RECEIVE_SMS", "READ_SMS", "SEND_SMS", "RECEIVE_MMS", "RECEIVE_WAP_PUSH", "READ_PHONE_STATE",
               "READ_CONTACTS")

BOOT_ID = "/proc/sys/kernel/random/boot_id"
AVD_PREFIX = "SabLab_"

Event = namedtuple("Event", "elapsed_nanos wall_millis pid area step id value")

# A record is complete only with its closing ";" and newline, so a torn write is never read.
EVENT_LINE = re.compile(r"(\d+),(\d+),(\d+),([A-Z_]+),([A-Z_]+),(-?\d+),(-?\d+);")
ROW_VALUE = re.compile(r"(\w+)=(-?\d+|NULL)")
ALERT_LINE = re.compile(r"\s*NotificationRecord\([^:]*: pkg=(\S+) .*? id=(-?\d+) tag=(.*?) importance=")


class LabError(Exception):
    pass


class Refused(LabError):
    """The device is not a test emulator."""


def why(error):
    """What may be printed of an error: the type, and the text only of a LabError, whose messages
    are our own. Another error can quote a command, and with it content."""
    name = type(error).__name__
    return "%s: %s" % (name, error) if isinstance(error, LabError) else name


def _adb_path():
    candidates = [os.environ.get("ADB"), shutil.which("adb")]
    for sdk in (os.environ.get("ANDROID_HOME"), Path.home() / "Library/Android/sdk", Path.home() / "Android/Sdk"):
        if sdk:
            candidates.append(os.path.join(sdk, "platform-tools", "adb"))
    for candidate in candidates:
        if candidate and os.path.exists(candidate):
            return str(candidate)
    raise LabError("adb not found: set ADB or ANDROID_HOME")


def run_adb(args, timeout=60):
    result = subprocess.run([_adb_path(), *args], capture_output=True, text=True, errors="replace", timeout=timeout)
    if result.returncode != 0:
        # The output is left out: it can hold content.
        raise LabError("adb ended with status %d" % result.returncode)
    return result.stdout


def guard(serial, runner=run_adb):
    """Raises Refused unless `serial` is an emulator running a SabLab_ AVD."""
    if not serial.startswith("emulator-"):
        # Decided on the serial alone, so that nothing at all is sent to a phone.
        raise Refused("Not an emulator serial")
    lines = runner(["-s", serial, "emu", "avd", "name"]).splitlines()
    if not lines or not lines[0].strip().startswith(AVD_PREFIX):
        raise Refused("The AVD name does not start with " + AVD_PREFIX)


def parse_events(text):
    events = []
    for line in text.split("\n")[:-1]:
        match = EVENT_LINE.fullmatch(line.rstrip("\r"))
        if match:
            elapsed, wall, pid, area, step, record_id, value = match.groups()
            events.append(Event(int(elapsed), int(wall), int(pid), area, step, int(record_id), int(value)))
    return events


def role_holder(dump):
    """The holder of the SMS role in `dumpsys role`, or "" when nothing holds it."""
    at = dump.find("name=" + SMS_ROLE)
    if at < 0:
        raise LabError("The roles could not be read")
    block = dump[at + 5 :].split("name=")[0]
    match = re.search(r"holders=([\w.]+)", block)
    return match.group(1) if match else ""


class Device:
    def __init__(self, serial, runner=run_adb):
        guard(serial, runner)
        self.serial = serial
        self._runner = runner

    def _adb(self, *args, timeout=60):
        return self._runner(["-s", self.serial, *args], timeout=timeout)

    def shell(self, command, timeout=60):
        return self._adb("shell", command, timeout=timeout)

    def clear_log(self, buffers, sleep=time.sleep):
        """`logcat -c` for `buffers`, such as "-b main". Some emulators now and then end it with
        status 1 while the buffer is busy, so it is tried up to 10 times, a second apart."""
        for attempt in range(10):
            try:
                self.shell("logcat %s -c" % buffers)
                return
            except LabError:
                if attempt == 9:
                    raise
                sleep(1)

    def console(self, command):
        """Sends a command to the emulator console, such as `sms pdu <hex>`.

        OK does not prove delivery: some emulators drop raw messages and still answer OK. Confirm
        arrival from events() or sms_rows().
        """
        output = self._adb("emu", *command.split())
        if any(line.startswith("KO") for line in output.splitlines()):
            raise LabError("The emulator console answered KO")
        return output

    @property
    def api(self):
        return int(self.shell("getprop ro.build.version.sdk").strip())

    def command(self, name, /, **args):
        """Runs a Lab command and returns when its broadcast is done."""
        words = ["am", "broadcast", "-f", "32", "-n", RECEIVER, "--es", "cmd", name]
        for key, value in args.items():
            if isinstance(value, bool):
                words += ["--ez", key, "true" if value else "false"]
            elif isinstance(value, int):
                words += ["--ei" if -(2**31) <= value < 2**31 else "--el", key, str(value)]
            else:
                words += ["--es", key, str(value)]
        return self.shell(shlex.join(words))

    def events(self):
        """The records of the app's log. None yet is an empty list; a read that failed raises."""
        script = "if [ -e %s ]; then cat %s && echo %s; else echo %s; fi" % (EVENTS_FILE, EVENTS_FILE, READ_OK, NO_FILE)
        output = self.shell("run-as %s sh -c %s" % (PACKAGE, shlex.quote(script))).replace("\r\n", "\n")
        if output == NO_FILE + "\n":
            return []
        # The closing word shows that run-as and cat both worked.
        if not output.endswith(READ_OK + "\n"):
            raise LabError("The event log could not be read")
        return parse_events(output[: -len(READ_OK + "\n")])

    def _rows(self, uri):
        output = self.shell("content query --uri %s --projection _id:date:seen:read:sub_id" % uri)
        lines = [line for line in output.splitlines() if line.strip()]
        if lines == [NO_ROWS]:
            return []
        if not lines or not all(line.startswith("Row: ") for line in lines):
            # The output is left out: an error can quote content.
            raise LabError("The query of %s failed" % uri)
        return [
            {key: None if value == "NULL" else int(value) for key, value in ROW_VALUE.findall(line.split(" ", 2)[2])}
            for line in lines
        ]

    def sms_rows(self):
        return self._rows("content://sms")

    def mms_rows(self):
        return self._rows("content://mms")

    def active_alerts(self):
        """Shown notifications of the app: a count for each hashed tag."""
        counts = {}
        listed = False
        for line in self.shell("dumpsys notification").splitlines():
            if line.strip() == "Notification List:":
                listed = True
            elif listed and line.strip() and len(line) - len(line.lstrip()) <= 2:
                listed = False  # The next section.
            match = ALERT_LINE.match(line) if listed else None
            if match and match.group(1) == PACKAGE and not is_group_header(int(match.group(2)), match.group(3)):
                key = hashlib.sha256(match.group(3).encode()).hexdigest()[:12]
                counts[key] = counts.get(key, 0) + 1
        return counts

    def wait_for(self, predicate, seconds, interval=0.2):
        """Returns the first true value of `predicate`, or raises TimeoutError."""
        deadline = time.monotonic() + seconds
        while True:
            result = predicate()
            if result:
                return result
            if time.monotonic() >= deadline:
                raise TimeoutError("Not true within %s s" % seconds)
            time.sleep(interval)

    def force_stop(self):
        self.shell("am force-stop " + PACKAGE)

    def _boot_id(self):
        return self.shell("cat " + BOOT_ID, timeout=10).strip()

    def _is_root(self):
        try:
            return self.shell("id -u", timeout=10).strip() == "0"
        except (LabError, subprocess.TimeoutExpired):
            return False  # adb itself restarts when root is switched on.

    def reboot(self, seconds=180, interval=1):
        """Restarts the emulator and returns when the new boot has finished, or raises TimeoutError.

        `adb reboot` returns early, and for a while the old boot still answers as a booted device,
        so only a new boot id counts. A restart ends adb's root, which is asked for again if it was on.
        """
        before = self._boot_id()
        if not before:
            raise LabError("No boot id")
        root = self._is_root()
        self._adb("reboot")

        def restarted():
            try:
                if self._boot_id() in ("", before):
                    return False
                return self.shell("getprop sys.boot_completed", timeout=10).strip() == "1"
            except (LabError, subprocess.TimeoutExpired):
                return False  # Not yet: the device is going down or coming up.

        self.wait_for(restarted, seconds, interval)
        if root:
            self._adb("root")
            self.wait_for(self._is_root, 30, interval)
        guard(self.serial, self._runner)


class Report:
    """Appends Markdown rows of results. A row is rewritten after every run, so none is lost."""

    HEADER = "| Experiment | Device API | Runs | Passed | Raw numbers |\n|---|---|---|---|---|\n"

    def __init__(self, path, device_api):
        self.path = Path(path)
        self.device_api = device_api

    def experiment(self, name, runs):
        return _Row(self, name, runs)


class _Row:
    def __init__(self, report, name, runs):
        self.report = report
        self.name = name
        self.runs = runs
        self.done = 0
        self.passed = 0
        self.raw = []

    def __enter__(self):
        path = self.report.path
        self.before = path.read_text(encoding="utf-8") if path.exists() else ""
        if not self.before:
            self.before = Report.HEADER
        self._write()
        return self

    def __exit__(self, *error):
        # The row on disk already says how far the runs got.
        return False

    def record(self, passed, *raw):
        if any(not isinstance(value, (int, float)) for value in raw):
            raise TypeError("Raw values are numbers only")
        self.done += 1
        self.passed += bool(passed)
        self.raw += raw
        self._write()

    def _write(self):
        runs = "%d of %d" % (self.done, self.runs)
        if self.done < self.runs:
            runs += " (did not finish)"
        cells = (self.name, self.report.device_api, runs, self.passed, ", ".join(map(str, self.raw)))
        row = "| %s | %s | %s | %s | %s |\n" % cells
        temporary = self.report.path.with_name(self.report.path.name + ".tmp")
        temporary.write_text(self.before + row, encoding="utf-8")
        os.replace(temporary, self.report.path)
