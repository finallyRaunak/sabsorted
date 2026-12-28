#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Cuts the power of a test emulator while the Lab commits numbers, and looks what survived.

The script starts the emulator itself, kills that one process at a random moment, starts it again
and asks the app for the highest number it finds. A number counts as acknowledged when this script
had read it before the kill.

    python3 scripts/lab/powercut.py --avd SabLab_26 --mode off --report cuts.md

One start does one mode and stays under ten minutes. Start it again with the same report until the
mode has its --runs finished cuts. Run `off` as well as `full`: the verdict on `full` says whether
the control lost anything.

Modes: `full` and `file` must keep everything. `off` (SQLite without flushes) is the control and
`file-nodirsync` is a measurement: for those two a loss is only reported as seen or not seen.

Killing the emulator process models a guest that loses power after its disk took the writes. It
does not model a disk that loses or reorders what it had acknowledged: the writes the emulator had
handed to the computer stay in the computer's cache.

Worst case for one start: about 18 minutes, when something hangs. No further cut begins that is not
expected to end within 540 s (the first always runs), waits for a starting emulator end at 560 s, a
call to adb or a wait that is running then ends at its own limit, an emulator that does not come
back after a cut is given four minutes for a second try, and ending the emulator takes up to two
minutes more. That counts one hung call: an adb that answers every call slowly can take
longer. Without trouble a start stays under ten minutes.

Exit status: 0 done, 1 something acknowledged was lost in `full` or `file`, 2 did not finish, or
nothing is shown.
"""

import argparse
import os
import re
import select
import shlex
import signal
import socket
import subprocess
import sys
import tempfile
import time
from collections import namedtuple
from pathlib import Path
from random import Random

import labkit

# Mode to what the loop must report before its first commit: for a database, 10 for
# journal_mode=TRUNCATE plus its `synchronous` value. The order is the app's order of the modes,
# whose position it reports too.
MODES = {"full": 12, "off": 10, "file": -1, "file-nodirsync": -1}
MUST_KEEP = ("full", "file")
ENOUGH = 20
# The fewest finished cuts that answer the question.
C5_CUTS = 10
# The app's own limit of commits, set out of reach, so that only the seconds end a loop.
MAX_COMMITS = 2_000_000_000
ACTIVITY = labkit.PACKAGE + "/.lab.LabActivity"
CHECKS = {0: "ok", 1: "not ok", 2: "missing", 3: "error of unknown kind"}
TABLE = "| Mode | API | Cut | Result | Acknowledged | Found | Check |\n|---|---|---|---|---|---|---|\n"
NOT_OURS = "the process is not the emulator that was started, so nothing was killed"
# A row of the report: mode, API level, number of the cut and what came of it.
ROW = re.compile(r"^\| ([a-z-]+) \| (\d+) \| \d+ \| ([^|]+) \|", re.MULTILINE)
OUTCOMES = {"kept": False, "no loss in this cut": False, "loss or damage": True, "a loss was seen": True}
STOP_SIGNALS = (signal.SIGTERM, signal.SIGHUP)
ALL_SIGNALS = (signal.SIGINT, *STOP_SIGNALS)
# A cut with acknowledged numbers that the app was never asked about, or never answered for. The next
# start of the loop deletes them, so no later cut makes up for it.
UNANSWERED = "unanswered"
UNANSWERED_OUTCOME = "did not finish: not checked after the cut"

Settings = namedtuple(
    "Settings",
    "avd port emulator delay ack_seconds boot_seconds gone_seconds interval emulator_args report "
    "stall_seconds budget_seconds",
)


class Abort(Exception):
    """The run cannot go on: what a further cut would show could not be trusted."""


class Stopped(BaseException):
    """The script was told to end."""


def stop(number, frame):
    raise Stopped("told to stop by signal %d" % number)


def say(text, end="\n"):
    """Prints if anybody still reads. A closed pipe must not change what the run finds."""
    try:
        print(text, end=end, flush=True)
    except OSError:
        # Also for the flush that Python does as it ends: failing, that one would exit with 120.
        sys.stdout = open(os.devnull, "w", encoding="utf-8")


def lost_in(result):
    return result["check"] != 0 or result["found"] < result["acknowledged"]


def process_command_line(pid):
    result = subprocess.run(["ps", "-ww", "-o", "command=", "-p", str(pid)], capture_output=True, text=True)
    return result.stdout.strip()


def names_avd(command_line, avd):
    words = command_line.split()
    return "@" + avd in words or any(pair == ("-avd", avd) for pair in zip(words, words[1:]))


class Cutter:
    def __init__(self, settings, runner=labkit.run_adb, popen=subprocess.Popen, ps=process_command_line, random=None):
        if not re.fullmatch(re.escape(labkit.AVD_PREFIX) + r"[A-Za-z0-9_.-]+", settings.avd):
            raise labkit.Refused("The AVD name does not start with " + labkit.AVD_PREFIX)
        self.settings = settings
        self.serial = "emulator-%d" % settings.port
        self.runner = runner
        self.popen = popen
        self.ps = ps
        self.random = random or Random()
        self.process = None
        self.device = None
        self.log = None
        self.ours = True
        self.left_behind = False
        self.latest = float("inf")

    def until(self, seconds):
        """A deadline that does not pass the end of the time this start has."""
        return min(time.monotonic() + seconds, self.latest)

    # The emulator process.

    def listed(self):
        lines = self.runner(["devices"], timeout=30).splitlines()
        return any(line.split()[:1] == [self.serial] for line in lines)

    def start(self, arguments):
        """Starts the emulator. A signal that arrives meanwhile is acted on once the process is recorded."""
        # Held by handlers, not by a signal mask: the emulator would inherit a mask.
        held = []
        before = {number: signal.getsignal(number) for number in ALL_SIGNALS}
        before = {number: handler for number, handler in before.items() if callable(handler)}
        for number in before:
            signal.signal(number, lambda received, frame: held.append(received))
        try:
            self.process = self.popen(arguments, stdout=self.log, stderr=subprocess.STDOUT)
        finally:
            for number, handler in before.items():
                signal.signal(number, handler)
        for number in held:
            before[number](number, None)

    def answers_as_ours(self):
        """Whether the port is answered by the AVD asked for while the process started here still runs."""
        if self.process.poll() is not None:
            return False
        lines = self.runner(["-s", self.serial, "emu", "avd", "name"], timeout=30).splitlines()
        return bool(lines) and lines[0].strip() == self.settings.avd

    def boot(self):
        if self.listed():
            raise labkit.Refused("%s is in use already; pick another --port" % self.serial)
        arguments = [self.settings.emulator, "-avd", self.settings.avd, "-port", str(self.settings.port)]
        arguments += ["-no-window", "-no-audio", "-no-snapshot", *self.settings.emulator_args]
        self.device = None
        self.start(arguments)
        deadline = self.until(self.settings.boot_seconds)
        while not self.booted():
            if self.process.poll() is not None:
                raise Abort("the emulator ended by itself while starting")
            if time.monotonic() >= deadline:
                raise Abort("the emulator did not start in time")
            time.sleep(self.settings.interval)
        device = labkit.Device(self.serial, self.runner)
        if self.process.poll() is not None:
            raise Abort("the emulator ended by itself while starting")
        if not self.answers_as_ours():
            raise labkit.Refused("%s is not answered by the AVD asked for" % self.serial)
        self.device = device

    def booted(self):
        def ask(command):
            return self.runner(["-s", self.serial, "shell", command], timeout=10).strip()

        try:
            # The second: the user's storage is unlocked, so the app's files can be read.
            return ask("getprop sys.boot_completed") == "1" and "RUNNING_UNLOCKED" in ask("am get-started-user-state 0")
        except (labkit.LabError, subprocess.TimeoutExpired):
            return False

    def kill(self):
        """Kills the process started here, after checking once more that it is still that one."""
        if self.process.poll() is not None:
            return False
        if not names_avd(self.ps(self.process.pid), self.settings.avd):
            self.ours = False
            raise Abort(NOT_OURS)
        self.process.kill()
        self.process.wait(timeout=30)
        return True

    def wait_until_gone(self):
        deadline = time.monotonic() + self.settings.gone_seconds
        while self.listed():
            if time.monotonic() >= deadline:
                self.left_behind = True
                raise Abort("%s is still there after the kill: the process started was not the emulator" % self.serial)
            time.sleep(self.settings.interval)

    def shut_down(self):
        """Ends the emulator this run started, if it still runs, and says so if one may be left."""
        if not self.process:
            return
        if self.process.poll() is None and self.ours:
            try:
                # `emu kill` goes by the port, so only to an emulator known to be the one started here.
                if self.answers_as_ours():
                    self.runner(["-s", self.serial, "emu", "kill"], timeout=30)
                    self.process.wait(timeout=30)
            except (labkit.LabError, subprocess.TimeoutExpired, OSError):
                pass
            if self.process.poll() is None:
                try:
                    self.kill()
                except (Abort, subprocess.TimeoutExpired, OSError) as error:
                    say(error)
        if self.process.poll() is None or self.left_behind:
            say("An emulator may still be running: AVD %s, process id %d" % (self.settings.avd, self.process.pid))

    # The app.

    def events(self, step):
        """Retries, because adb drops for a moment now and then."""
        deadline = self.until(self.settings.boot_seconds)
        while True:
            try:
                return [e for e in self.device.events() if e.area == "STORAGE" and e.step == step]
            except (labkit.LabError, subprocess.TimeoutExpired):
                if time.monotonic() >= deadline:
                    raise Abort("the event log could not be read")
                time.sleep(self.settings.interval)

    def shell(self, command):
        try:
            return self.device.shell(command)
        except labkit.LabError:
            return ""

    def prepare(self, apk):
        if apk:
            self.runner(["-s", self.serial, "install", "-r", apk], timeout=300)
        if "package:" not in self.shell("pm path " + labkit.PACKAGE):
            raise Abort("the app is not installed; pass --apk")
        # So that the install itself is not what a cut takes away.
        self.device.shell("sync")

    # One cut.

    def await_cut(self, server, result):
        """Reads acknowledgements until it is time to cut. Returns why not to count the cut, or None.

        The last number read is kept in `result` as it comes, so that an abort does not lose it."""
        connection = None
        buffer = b""
        result["acknowledged"] = 0
        cut_at = None
        give_up = time.monotonic() + self.settings.ack_seconds
        delay = self.random.uniform(*self.settings.delay)
        last = None
        try:
            while True:
                if self.process.poll() is not None:
                    return "the emulator ended by itself"
                if time.monotonic() >= (give_up if cut_at is None else cut_at):
                    # Nothing is read after this: what counts was read before the kill.
                    stalled = last is not None and time.monotonic() - last > self.settings.stall_seconds
                    if not self.kill():
                        return "the emulator ended by itself"
                    return "the loop stalled before the cut" if stalled else None
                source = connection or server
                if not select.select([source], [], [], self.settings.interval)[0]:
                    continue
                if connection is None:
                    connection = server.accept()[0]
                    continue
                data = connection.recv(65536)
                if not data:
                    ended = self.process.poll() is not None
                    ended = not self.kill() or ended
                    return "the emulator ended by itself" if ended else "the loop ended before the cut"
                *lines, buffer = (buffer + data).split(b"\n")
                if lines:
                    result["acknowledged"] = int(lines[-1])
                    last = time.monotonic()
                    cut_at = cut_at or time.monotonic() + delay
        finally:
            if connection:
                connection.close()

    def boot_after_cut(self):
        """Starts the emulator again, and once more if it does not come up: its data is not yet checked."""
        try:
            self.boot()
        except Abort as error:
            say("After the cut %s. Trying once more, without wiping." % error)
            self.shut_down()
            self.wait_until_gone()
            # Its own time: a first try late in a start has had little.
            self.latest = max(self.latest, time.monotonic() + self.settings.boot_seconds)
            self.boot()

    def cut(self, mode, result):
        """Fills `result` as it goes, so that an abort keeps what is known."""
        boot_id = self.device.shell("cat " + labkit.BOOT_ID).strip()
        opened = len(self.events("OPENED"))
        self.shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")
        # Without the Lab on screen Android may freeze the loop. `am` can fail and still exit with 0.
        if "Status: ok" not in self.device.shell("am start -W -n " + ACTIVITY):
            raise Abort("the Lab did not come on screen")
        with socket.socket() as server:
            server.bind(("127.0.0.1", 0))
            server.listen(1)
            port = server.getsockname()[1]
            self.device.command("commit-loop", mode=mode, port=port, seconds=60, max=MAX_COMMITS)
            reason = self.await_cut(server, result)
        self.wait_until_gone()
        self.boot_after_cut()
        restarted = self.device.shell("cat " + labkit.BOOT_ID).strip() != boot_id
        result["restarted"] = restarted
        # Read before the check, so that nothing can fail between its answer and the verdict.
        settings = self.events("OPENED")
        verified = len(self.events("VERIFIED"))
        self.device.command("commit-check", mode=mode)
        found = self.events("VERIFIED")
        if len(found) == verified + 1:
            result["found"], result["check"] = found[-1].id, found[-1].value
        expected = (list(MODES).index(mode), MODES[mode])
        as_asked = len(settings) > opened and (settings[-1].id, settings[-1].value) == expected

        # A loss that was really seen stands, whatever else was wrong with the cut.
        if restarted and as_asked and "check" in result and lost_in(result):
            return None
        if reason:
            return reason
        if result["acknowledged"] < ENOUGH:
            return "only %d acknowledged" % result["acknowledged"]
        if not restarted:
            return "the device did not restart"
        if not as_asked:
            return "the loop did not report the settings asked for"
        if "check" not in result:
            return "the check did not answer"
        return None

    # A whole run.

    def write(self, text):
        with open(self.settings.report, "a", encoding="utf-8") as report:
            report.write(text)
        say(text, end="")

    def earlier(self, api):
        """For each mode, what the report holds for this API level: lost, kept, unanswered or None."""
        path = Path(self.settings.report)
        cuts = {mode: [] for mode in MODES}
        for mode, level, outcome in ROW.findall(path.read_text(encoding="utf-8") if path.exists() else ""):
            if mode in cuts and int(level) == api:
                unanswered = outcome.startswith(UNANSWERED_OUTCOME)
                cuts[mode].append(UNANSWERED if unanswered else OUTCOMES.get(outcome))
        return cuts

    def lost_before(self, mode):
        """Whether the report holds a loss of this mode. For a start that never learns the API level."""
        path = Path(self.settings.report)
        text = path.read_text(encoding="utf-8") if path.exists() else ""
        return any(found == mode and OUTCOMES.get(outcome) for found, _, outcome in ROW.findall(text))

    def row(self, mode, api, number, unfinished, result):
        lost = None
        if unfinished and result.get("acknowledged", 0) > 0 and "check" not in result:
            lost, outcome = UNANSWERED, "%s (%s)" % (UNANSWERED_OUTCOME, unfinished)
        elif unfinished:
            outcome = "did not finish: " + unfinished
        else:
            lost = lost_in(result)
            if mode in MUST_KEEP:
                outcome = "loss or damage" if lost else "kept"
            else:
                outcome = "a loss was seen" if lost else "no loss in this cut"
        check = result.get("check")
        check = "-" if check is None else CHECKS.get(check, "SQLite error %d" % -check)
        cells = (mode, api, number, outcome, result.get("acknowledged", "-"), result.get("found", "-"), check)
        self.write("| %s |\n" % " | ".join(map(str, cells)))
        return lost

    def summary(self, mode, cuts, runs, control):
        finished = [lost for lost in cuts if isinstance(lost, bool)]
        lost, count = sum(finished), len(finished)
        silent = cuts.count(UNANSWERED)
        unfinished = len(cuts) - count - silent
        note = " (%d more did not finish)" % unfinished if unfinished else ""
        silence = "%d cut(s) not checked after the cut" % silent
        status = 0 if count >= runs else 2
        if mode in MUST_KEEP and lost:
            text, status = "failed: loss or damage in %d of %d cuts" % (lost, count), 1
        elif mode in MUST_KEEP and silent:
            # What the app could not say may be the loss that is looked for.
            text = "not shown: %s (%d of %d cuts finished); a new report is needed" % (silence, count, runs)
            status = 2
        elif not count or (mode in MUST_KEEP and status):
            text = "did not finish: %d of %d cuts" % (count, runs)
        elif mode == "full":
            shown = "and the control lost data" if True in control else None
            shown = shown or "but this method was not shown able to catch a loss"
            text = "kept, %s (%d cuts)" % (shown, count)
        elif mode in MUST_KEEP:
            text = "passed: nothing acknowledged was missing in %d cuts" % count
        elif lost:
            text = "a loss was seen in %d of %d cuts" % (lost, count)
        else:
            text = "no loss was seen, so this test cannot show that it would catch one"
        if count and count < C5_CUTS:
            text += ", too few for C5"
        if silent and not text.startswith("not shown"):
            note += " (%s)" % silence
        self.write("\n%s: %s%s\n" % (mode, text, note))
        return status

    def cuts_of(self, mode, api, done, runs, started):
        """Cuts until the mode has its runs, or the next cut might not fit in the time. Adds to `done`."""
        longest = time.monotonic() - started
        missing = runs - sum(isinstance(lost, bool) for lost in done)
        for attempt in range(max(missing, 0)):
            began = time.monotonic()
            if attempt and began - started + longest > self.settings.budget_seconds:
                say("Stopping to stay in time: start again with the same report to go on.")
                return
            result = {}
            try:
                if self.process.poll() is not None:
                    self.boot()
                unfinished = self.cut(mode, result)
            except (Abort, labkit.LabError, subprocess.TimeoutExpired, OSError, ValueError, Stopped) as error:
                done.append(self.row(mode, api, len(done) + 1, str(error), result))
                raise
            done.append(self.row(mode, api, len(done) + 1, unfinished, result))
            longest = max(longest, time.monotonic() - began)

    def run(self, mode, runs, apk=None):
        if runs < 1:
            raise labkit.Refused("--runs must be 1 or more")
        started = time.monotonic()
        # Twenty seconds more, for a cut that began in time.
        self.latest = started + max(self.settings.budget_seconds, self.settings.boot_seconds) + 20
        before = {number: signal.getsignal(number) for number in ALL_SIGNALS}
        for number in STOP_SIGNALS:
            signal.signal(number, stop)
        stopped = False
        api = None
        cuts = {}
        with tempfile.NamedTemporaryFile(prefix="powercut-", suffix=".log", delete=False) as log:
            self.log = log
            say("Emulator output: " + log.name)
            try:
                self.boot()
                self.prepare(apk)
                api = self.device.api
                cuts = self.earlier(api)
                data = re.search(r" type .*", self.shell("mount | grep ' /data '"))
                self.write("\nData partition:%s\n\n%s" % (data.group() if data else " not known", TABLE))
                self.cuts_of(mode, api, cuts[mode], runs, started)
                self.device.command("commit-clean")
            except (Abort, labkit.LabError, subprocess.TimeoutExpired, OSError, ValueError, Stopped) as error:
                # A refusal before the first row is for the caller to report.
                if isinstance(error, labkit.Refused) and api is None:
                    raise
                say("Stopped: %s" % error)
                stopped = True
            finally:
                # A second signal must not end the script while it ends the emulator.
                for number in ALL_SIGNALS:
                    signal.signal(number, signal.SIG_IGN)
                try:
                    self.shut_down()
                finally:
                    for number, handler in before.items():
                        signal.signal(number, handler)
        status = 1 if api is None and mode in MUST_KEEP and self.lost_before(mode) else 2
        if api is not None:
            status = self.summary(mode, cuts[mode], runs, cuts["off"])
            # The verdict on `full` depends on the control, so a later control states it again.
            if mode == "off" and cuts["full"]:
                full = self.summary("full", cuts["full"], runs, cuts["off"])
                if full == 1 or UNANSWERED in cuts["full"]:
                    status = full
        # A loss that was seen stays a loss, however the run ended.
        return status if status == 1 or not stopped else 2


def default_emulator():
    for sdk in (os.environ.get("ANDROID_HOME"), Path.home() / "Library/Android/sdk", Path.home() / "Android/Sdk"):
        if sdk and os.path.exists(os.path.join(sdk, "emulator", "emulator")):
            return os.path.join(sdk, "emulator", "emulator")
    return "emulator"


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--avd", required=True, help="an AVD whose name starts with " + labkit.AVD_PREFIX)
    parser.add_argument("--runs", type=int, default=C5_CUTS, help="finished cuts the report should hold")
    parser.add_argument("--mode", action="append", required=True, choices=list(MODES), help="one of them")
    parser.add_argument("--apk", help="install this debug APK first")
    parser.add_argument("--report", required=True, help="Markdown file the rows are added to and counted from")
    parser.add_argument("--port", type=int, default=5580, help="console port of the emulator this starts")
    parser.add_argument("--emulator", default=default_emulator())
    parser.add_argument(
        "--emulator-args", default="", help='more emulator options, with "=": --emulator-args="-feature -ModemSimulator"'
    )
    args = parser.parse_args(argv)
    if len(args.mode) > 1:
        parser.error("one --mode for each start")
    settings = Settings(
        avd=args.avd, port=args.port, emulator=args.emulator, delay=(1.0, 8.0), ack_seconds=30,
        boot_seconds=240, gone_seconds=30, interval=0.05, emulator_args=shlex.split(args.emulator_args),
        report=args.report, stall_seconds=1.0, budget_seconds=540,
    )
    try:
        return Cutter(settings).run(args.mode[0], args.runs, args.apk)
    except (labkit.LabError, subprocess.TimeoutExpired, OSError, ValueError) as error:
        say("Stopped: %s" % error)
        return 2


if __name__ == "__main__":
    sys.exit(main())
