#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for powercut.py. A stand-in emulator, process list and adb; only the socket is real."""

import io
import os
import random
import re
import signal
import socket
import subprocess
import sys
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import labkit  # noqa: E402
import powercut  # noqa: E402

AVD = "SabLab_26"
SERIAL = "emulator-5580"
LEFT_BEHIND = "An emulator may still be running: AVD SabLab_26, process id 4242"


class Process:
    """A stand-in: no real process is started or ended."""

    pid = 4242

    def __init__(self, world):
        self.world = world
        self.status = None

    def poll(self):
        return self.status

    def kill(self):
        self.world.kills.append(self.pid)
        self.status = -9
        self.world.stopped()

    def wait(self, timeout=None):
        return self.status


class World:
    """An emulator with an app in it, as far as powercut.py can tell."""

    def __init__(self, sends=30, found=30, verdict=0, opened=None, opened_mode=None):
        self.sends, self.found, self.verdict = sends, found, verdict
        self.opened, self.opened_mode = opened, opened_mode
        self.avd = AVD
        self.command_line = "/sdk/qemu/qemu-system-aarch64-headless -avd %s -no-window" % AVD
        self.start_answer = "Starting: Intent\nStatus: ok\nComplete\n"
        # A signal whose installed handler is called while the loop starts. None is sent.
        self.told_to_stop_by = None
        # After this many starts of the emulator, the commit command fails.
        self.refuses_after = None
        self.process = None
        self.started = []
        self.kills = []
        self.events = []
        self.commands = []
        self.boots = 0
        self.running = False
        self.stays_listed = False
        self.dies_while_committing = False
        self.answers_check = True
        self.check_fails = False
        # The event log cannot be read any more once the check has answered.
        self.log_lost_after_check = False
        self.checked = 0
        self.boot_completes = True
        # Which starts of the emulator, counted from 1, never finish booting.
        self.dead_boots = ()
        self.told_to_stop_at_check = None
        # From this start on, what comes over the socket is not a number.
        self.garbled_from = None
        self.emulator_kills = 0
        self.lines = []
        # Called while the emulator process is being started, and by `emu kill`.
        self.while_starting = None
        self.while_ending = None
        self.ended_at_once = False
        self.sockets = []

    def popen(self, arguments, **_):
        self.started.append(arguments)
        self.process = Process(self)
        self.running = True
        self.boots = None if self.boots is None else self.boots + 1
        if self.ended_at_once:
            self.process.status = 1
        if self.while_starting:
            self.while_starting()
        return self.process

    def ps(self, pid):
        return self.command_line

    def stopped(self):
        self.running = self.stays_listed
        for connection in self.sockets:
            connection.close()

    def event(self, step, record_id, value):
        self.events.append("1,2,3,STORAGE,%s,%d,%d;\n" % (step, record_id, value))

    def adb(self, arguments, timeout=60):
        line = " ".join(arguments)
        if line == "devices":
            return "List of devices attached\n" + (SERIAL + "\tdevice\n" if self.running else "")
        if "avd name" in line:
            return self.avd + "\nOK\n"
        self.lines.append(line)
        if "emu kill" in line:
            self.emulator_kills += 1
            if self.while_ending:
                self.while_ending()
            self.process.status = 0
            self.stopped()
            return "OK\n"
        if not self.running:
            raise labkit.LabError("offline")
        if "boot_completed" in line:
            return "1\n" if self.boot_completes and self.boots not in self.dead_boots else "0\n"
        if "get-started-user-state" in line:
            return "RUNNING_UNLOCKED\n"
        if "boot_id" in line:
            return "boot-%s\n" % self.boots
        if "ro.build.version.sdk" in line:
            return "26\n"
        if "pm path" in line:
            return "package:/data/app/base.apk\n"
        if "run-as" in line:
            if self.log_lost_after_check and self.checked:
                self.checked += 1
                if self.checked > 2:
                    raise labkit.LabError("adb ended with status 1")
            return "".join(self.events) + "read-ok\n" if self.events else "no-file\n"
        if "am start" in line:
            if isinstance(self.start_answer, Exception):
                raise self.start_answer
            return self.start_answer
        if "--es cmd commit-loop" in line:
            if self.refuses_after is not None and self.boots > self.refuses_after:
                raise labkit.LabError("adb ended with status 1")
            self.commit_loop(line)
        if "--es cmd commit-check" in line and self.told_to_stop_at_check:
            number = self.told_to_stop_at_check
            signal.getsignal(number)(number, None)
        if "--es cmd commit-check" in line and self.check_fails:
            raise labkit.LabError("adb ended with status 1")
        if "--es cmd commit-check" in line and self.answers_check:
            self.event("VERIFIED", self.found, self.verdict)
            self.checked = 1
        return ""

    def commit_loop(self, line):
        port = int(re.search(r"--ei port (\d+)", line).group(1))
        mode = re.search(r"--es mode (\S+)", line).group(1)
        self.commands.append(mode)
        number = list(powercut.MODES).index(mode) if self.opened_mode is None else self.opened_mode
        self.event("OPENED", number, powercut.MODES[mode] if self.opened is None else self.opened)
        if self.told_to_stop_by:
            signal.getsignal(self.told_to_stop_by)(self.told_to_stop_by, None)
        if self.dies_while_committing:
            self.process.status = 1
            self.running = False
            return
        connection = socket.create_connection(("127.0.0.1", port))
        self.sockets.append(connection)
        # The last line is cut short: it was not read whole, so it does not count.
        if self.garbled_from and self.boots >= self.garbled_from:
            connection.sendall(b"not a number\n")
            return
        connection.sendall(("".join("%d\n" % n for n in range(1, self.sends + 1)) + "999").encode())


class Case(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.report = self.folder / "cuts.md"

    def fresh_report(self):
        self.report = self.folder / ("%d.md" % len(list(self.folder.iterdir())))

    def cutter(self, world, **changes):
        settings = dict(
            avd=AVD, port=5580, emulator="/sdk/emulator", delay=(0.05, 0.05), ack_seconds=0.5,
            boot_seconds=0.5, gone_seconds=0.2, interval=0.01, emulator_args=[], stall_seconds=1.0,
            budget_seconds=60,
        )
        settings.update(changes)
        self.addCleanup(world.stopped)
        return powercut.Cutter(
            powercut.Settings(report=self.report, **settings),
            runner=world.adb, popen=world.popen, ps=world.ps, random=random.Random(1),
        )

    def run_mode(self, world, mode="full", runs=1, **changes):
        with redirect_stdout(io.StringIO()) as out:
            status = self.cutter(world, **changes).run(mode, runs)
        return status, out.getvalue()


class RefusalTest(Case):
    def test_a_name_that_is_not_a_lab_avd_starts_nothing(self):
        for avd in ("Medium_Phone", "", "sablab_26", "SabLab_26 -wipe-data"):
            world = World()
            with self.assertRaises(labkit.Refused):
                self.cutter(world, avd=avd)
            self.assertEqual([], world.started)

    def test_a_port_that_is_taken_is_left_alone(self):
        world = World()
        world.running = True

        with self.assertRaises(labkit.Refused):
            self.run_mode(world)

        self.assertEqual(([], []), (world.started, world.kills))

    def test_the_emulator_answering_with_another_avd_is_refused(self):
        world = World()
        world.avd = "Medium_Phone"

        with self.assertRaises(labkit.Refused):
            self.run_mode(world)

    def test_fewer_than_one_run_is_refused(self):
        world = World()

        with self.assertRaises(labkit.Refused):
            self.run_mode(world, runs=0)

        self.assertEqual([], world.started)


class CutTest(Case):
    def test_it_starts_headless_with_the_extra_options(self):
        world = World()

        self.run_mode(world, emulator_args=["-feature", "-ModemSimulator"])

        self.assertEqual(
            ["/sdk/emulator", "-avd", AVD, "-port", "5580", "-no-window", "-no-audio", "-no-snapshot",
             "-feature", "-ModemSimulator"],
            world.started[0],
        )

    def test_everything_acknowledged_is_there(self):
        world = World(sends=30, found=31)

        status, out = self.run_mode(world, runs=10)

        self.assertEqual(0, status)
        self.assertEqual([4242] * 10, world.kills)
        self.assertEqual(11, len(world.started))
        self.assertIn("| full | 26 | 1 | kept | 30 | 31 | ok |", self.report.read_text())
        self.assertIn("full: kept, but this method was not shown able to catch a loss (10 cuts)\n", out)
        self.assertNotIn("too few", out)

    def test_a_missing_commit_is_a_failure(self):
        status, out = self.run_mode(World(sends=30, found=29))

        self.assertEqual(1, status)
        self.assertIn("| loss or damage | 30 | 29 | ok |", self.report.read_text())
        self.assertIn("full: failed", out)

    def test_damage_is_a_failure_and_is_named(self):
        for verdict, word in ((1, "not ok"), (2, "missing"), (3, "error of unknown kind"), (-11, "SQLite error 11")):
            self.fresh_report()

            status, _ = self.run_mode(World(verdict=verdict))

            self.assertEqual(1, status)
            self.assertIn("| loss or damage | 30 | 30 | %s |" % word, self.report.read_text())

    def test_the_control_is_never_passed_or_failed(self):
        status, out = self.run_mode(World(found=12), mode="off")
        self.assertEqual(0, status)
        self.assertIn("off: a loss was seen in 1 of 1 cuts", out)

        self.fresh_report()
        status, out = self.run_mode(World(), mode="off")
        self.assertEqual(0, status)
        self.assertIn("off: no loss was seen, so this test cannot show that it would catch one", out)
        for word in ("passed", "failed"):
            self.assertNotIn(word, out + self.report.read_text())

    def test_full_names_what_the_control_showed(self):
        self.run_mode(World(found=12), mode="off")

        _, out = self.run_mode(World())

        self.assertIn("full: kept, and the control lost data (1 cuts), too few for C5", out)

    def test_a_control_without_a_loss_shows_nothing_about_full(self):
        self.run_mode(World(), mode="off")

        _, out = self.run_mode(World())

        self.assertIn("full: kept, but this method was not shown able to catch a loss", out)

    def test_a_control_run_later_states_full_again(self):
        self.run_mode(World())

        _, out = self.run_mode(World(found=12), mode="off")

        self.assertIn("full: kept, and the control lost data", out)

    def test_a_second_start_continues_the_count(self):
        self.run_mode(World(), runs=2)
        world = World()

        status, out = self.run_mode(world, runs=5)

        self.assertEqual((0, 3), (status, len(world.kills)))
        self.assertIn("| full | 26 | 5 | kept |", self.report.read_text())
        self.assertIn("(5 cuts)", out)

    def test_an_unfinished_cut_is_made_up_by_the_next_start(self):
        self.run_mode(World(sends=19))
        world = World()

        status, _ = self.run_mode(world)

        self.assertEqual((0, 1), (status, len(world.kills)))

    def test_a_loss_from_an_earlier_start_still_counts(self):
        self.run_mode(World(found=29))

        status, out = self.run_mode(World(), runs=2)

        self.assertEqual(1, status)
        self.assertIn("full: failed: loss or damage in 1 of 2 cuts", out)

    def test_it_starts_no_cut_that_would_pass_its_time(self):
        world = World()

        status, out = self.run_mode(world, runs=3, budget_seconds=0)

        self.assertEqual((2, 1), (status, len(world.kills)))
        self.assertIn("start again with the same report", out)
        self.assertIn("full: did not finish: 1 of 3 cuts", out)

    def test_no_acknowledgement_did_not_finish(self):
        status, out = self.run_mode(World(sends=0))

        self.assertEqual(2, status)
        self.assertIn("did not finish: only 0 acknowledged", self.report.read_text())
        self.assertIn("full: did not finish", out)

    def test_fewer_than_twenty_did_not_finish(self):
        status, _ = self.run_mode(World(sends=19))

        self.assertEqual(2, status)
        self.assertIn("did not finish: only 19 acknowledged", self.report.read_text())

    def test_a_loop_that_stalled_before_the_cut_did_not_finish(self):
        status, _ = self.run_mode(World(), delay=(0.3, 0.3), stall_seconds=0.1)

        self.assertEqual(2, status)
        self.assertIn("did not finish: the loop stalled before the cut", self.report.read_text())

    def test_an_emulator_that_ends_by_itself_is_not_killed(self):
        world = World()
        world.dies_while_committing = True

        status, _ = self.run_mode(world)

        self.assertEqual(2, status)
        self.assertEqual([], world.kills)
        self.assertIn("did not finish: the emulator ended by itself", self.report.read_text())

    def test_a_lab_that_does_not_come_on_screen_stops_the_run(self):
        for answer in ("Error: Activity class does not exist.\n", labkit.LabError("adb ended with status 1")):
            world = World()
            world.start_answer = answer

            status, out = self.run_mode(world)

            self.assertEqual(2, status)
            self.assertEqual([], world.commands)
            self.assertIn("Stopped: ", out)

    def test_a_loss_seen_before_an_abort_keeps_its_status(self):
        world = World(found=29)
        world.refuses_after = 2

        status, out = self.run_mode(world, runs=3)

        self.assertEqual(1, status)
        self.assertIn("full: failed: loss or damage in 2 of 2 cuts", out)

    def test_an_earlier_loss_keeps_its_status_when_the_emulator_does_not_start(self):
        for mode, expected in (("full", 1), ("off", 2)):
            self.fresh_report()
            self.run_mode(World(found=29), mode=mode)
            world = World()
            world.boot_completes = False

            status, out = self.run_mode(world, mode=mode, runs=2)

            self.assertEqual(expected, status)
            self.assertIn("did not start in time", out)

    def test_a_pid_that_belongs_to_another_program_is_not_killed(self):
        for command_line in ("/usr/bin/python3 other.py", "qemu -avd SabLab_260", "qemu -avd Medium_Phone", ""):
            self.fresh_report()
            world = World()
            world.command_line = command_line

            status, out = self.run_mode(world)

            self.assertEqual(2, status)
            self.assertEqual([], world.kills)
            self.assertIn("not the emulator that was started", out)
            self.assertIn(LEFT_BEHIND, out)

    def test_an_emulator_still_there_after_the_kill_stops_the_run(self):
        world = World()
        world.stays_listed = True

        status, out = self.run_mode(world, runs=3)

        self.assertEqual(2, status)
        self.assertEqual(1, len(world.started))
        self.assertIn("still there after the kill", out)
        self.assertIn(LEFT_BEHIND, out)

    def test_being_told_to_stop_ends_the_emulator(self):
        for number in (signal.SIGTERM, signal.SIGHUP):
            self.fresh_report()
            before = signal.getsignal(number)
            world = World()
            world.told_to_stop_by = number

            status, out = self.run_mode(world, runs=3)

            self.assertEqual(2, status)
            self.assertIsNotNone(world.process.status)
            self.assertFalse(world.running)
            self.assertNotIn("may still be running", out)
            self.assertEqual(before, signal.getsignal(number))

    def test_a_check_that_does_not_answer_did_not_finish(self):
        world = World()
        world.answers_check = False

        status, _ = self.run_mode(world)

        self.assertEqual(2, status)
        self.assertIn("did not finish: not checked after the cut (the check did not answer)", self.report.read_text())

    def test_a_loop_with_other_settings_than_asked_did_not_finish(self):
        # A full connection under "off", another journal under "full", and the report of another mode.
        for mode, changes in (("off", {"opened": 12}), ("full", {"opened": 2}), ("file", {"opened_mode": 3})):
            self.fresh_report()

            status, _ = self.run_mode(World(**changes), mode=mode)

            self.assertEqual(2, status)
            self.assertIn("did not finish: the loop did not report the settings asked for", self.report.read_text())


class UnfinishedCutTest(Case):
    """A cut that does not count can still have shown a loss."""

    def test_a_loss_after_a_stalled_loop_is_a_loss(self):
        status, out = self.run_mode(World(found=29), delay=(0.3, 0.3), stall_seconds=0.1)

        self.assertEqual(1, status)
        self.assertIn("| loss or damage | 30 | 29 | ok |", self.report.read_text())
        self.assertIn("full: failed: loss or damage in 1 of 1 cuts", out)

    def test_damage_with_too_few_acknowledged_is_a_loss(self):
        status, _ = self.run_mode(World(sends=19, found=19, verdict=1))

        self.assertEqual(1, status)
        self.assertIn("| loss or damage | 19 | 19 | not ok |", self.report.read_text())

    def test_a_loss_with_another_loop_setting_does_not_count(self):
        status, _ = self.run_mode(World(found=29, opened=10))

        self.assertEqual(2, status)
        self.assertNotIn("loss or damage", self.report.read_text())

    def test_a_loss_without_a_restart_does_not_count(self):
        world = World(found=29)
        world.boots = None

        status, _ = self.run_mode(world)

        self.assertEqual(2, status)
        self.assertIn("did not finish: the device did not restart", self.report.read_text())

    def test_a_loss_is_kept_when_the_log_cannot_be_read_after_the_check(self):
        world = World(found=29)
        world.log_lost_after_check = True

        status, _ = self.run_mode(world)

        self.assertEqual(1, status)
        self.assertIn("| loss or damage | 30 | 29 | ok |", self.report.read_text())

    def test_the_loop_is_given_a_limit_it_cannot_reach(self):
        world = World()

        self.run_mode(world)

        commands = [line for line in world.lines if "--es cmd commit-loop" in line]
        self.assertIn("--ei max 2000000000", commands[0])

    def test_an_emulator_found_ended_at_the_cut_was_not_cut(self):
        world = World()
        cutter = self.cutter(world)
        kill = cutter.kill

        def ended_just_before():
            world.process.status = 1
            world.running = False
            return kill()

        cutter.kill = ended_just_before
        with redirect_stdout(io.StringIO()):
            status = cutter.run("full", 1)

        self.assertEqual((2, []), (status, world.kills))
        self.assertIn("did not finish: the emulator ended by itself", self.report.read_text())

    def test_a_check_that_never_answers_is_named_and_never_done(self):
        for mode in ("full", "file"):
            self.fresh_report()
            world = World()
            world.answers_check = False
            self.run_mode(world, mode=mode)

            status, out = self.run_mode(World(), mode=mode, runs=10)

            self.assertEqual(2, status)
            self.assertIn("%s: not shown: 1 cut(s) not checked after the cut" % mode, out)
            self.assertNotIn("kept,", out)
            self.assertNotIn("passed", out)

    def test_a_check_that_fails_after_the_restart_is_one_that_never_answered(self):
        world = World()
        world.check_fails = True

        status, out = self.run_mode(world)

        self.assertEqual(2, status)
        self.assertIn("| did not finish: not checked after the cut", self.report.read_text())
        self.assertIn("full: not shown: 1 cut(s) not checked after the cut", out)


class UncheckedCutTest(Case):
    """Acknowledged numbers that nobody looked for afterwards: the next start deletes them."""

    def assert_never_done(self, mode="full"):
        status, out = self.run_mode(World(), mode=mode, runs=10)

        self.assertEqual(2, status)
        self.assertIn("%s: not shown: 1 cut(s) not checked after the cut" % mode, out)
        self.assertIn("a new report is needed", out)
        self.assertNotIn("kept,", out)
        self.assertNotIn("passed", out)

    def test_an_emulator_that_does_not_come_back_is_not_made_up_later(self):
        for mode in ("full", "file"):
            self.fresh_report()
            world = World()
            world.dead_boots = (2, 3)

            status, _ = self.run_mode(world, mode=mode)

            self.assertEqual((2, 3), (status, len(world.started)))
            self.assertIn("| did not finish: not checked after the cut", self.report.read_text())
            self.assert_never_done(mode)

    def test_a_second_try_to_start_that_comes_up_is_checked(self):
        for found, expected, row in ((30, 0, "| kept | 30 | 30 |"), (29, 1, "| loss or damage | 30 | 29 |")):
            self.fresh_report()
            world = World(found=found)
            world.dead_boots = (2,)

            status, out = self.run_mode(world)

            self.assertEqual((expected, 3), (status, len(world.started)))
            self.assertIn(row, self.report.read_text())
            self.assertIn("once more", out)
            self.assertNotIn("-wipe-data", str(world.started))

    def test_an_abort_while_the_loop_runs_leaves_the_cut_unchecked(self):
        world = World()
        world.command_line = "/usr/bin/python3 other.py"
        self.run_mode(world)
        world.stopped()

        self.assert_never_done()

    def test_a_stop_between_the_restart_and_the_check_needs_a_new_report(self):
        for number in (signal.SIGTERM, signal.SIGHUP):
            self.fresh_report()
            world = World()
            world.told_to_stop_at_check = number

            status, out = self.run_mode(world)

            self.assertEqual(2, status)
            self.assertIn("a new report is needed", out)
            self.assert_never_done()

    def test_a_control_start_that_restates_an_unchecked_full_does_not_exit_0(self):
        world = World()
        world.answers_check = False
        self.run_mode(world)

        status, out = self.run_mode(World(found=12), mode="off")

        self.assertEqual(2, status)
        self.assertIn("full: not shown", out)


class ClosedPipeTest(unittest.TestCase):
    def test_printing_to_a_closed_pipe_does_not_change_the_exit_status(self):
        """In a child process, because the status in question is the interpreter's own."""
        folder = str(Path(__file__).resolve().parents[1])
        code = "import sys; sys.path.insert(0, %r); import powercut; powercut.say('a'); powercut.say('b')" % folder
        read, write = os.pipe()
        os.close(read)
        try:
            result = subprocess.run([sys.executable, "-c", code], stdout=write, stderr=subprocess.PIPE, timeout=30)
        finally:
            os.close(write)

        self.assertEqual(0, result.returncode)


class OwnEmulatorTest(Case):
    def test_another_lab_emulator_on_the_port_is_not_taken_over(self):
        world = World()
        world.avd = "SabLab_37"

        with self.assertRaises(labkit.Refused):
            self.run_mode(world)

        self.assertEqual((0, [4242]), (world.emulator_kills, world.kills))

    def test_an_emulator_that_answers_while_ours_has_ended_is_left_alone(self):
        world = World()
        world.ended_at_once = True

        status, out = self.run_mode(world)

        self.assertEqual((2, 0, []), (status, world.emulator_kills, world.kills))
        self.assertIn("ended by itself", out)

    def test_emu_kill_is_not_sent_once_the_port_answers_with_another_name(self):
        world = World()
        cutter = self.cutter(world)
        cuts_of = cutter.cuts_of

        def then_another_takes_the_port(*arguments):
            cuts_of(*arguments)
            world.avd = "SabLab_37"

        cutter.cuts_of = then_another_takes_the_port
        with redirect_stdout(io.StringIO()):
            cutter.run("full", 1)

        self.assertEqual(0, world.emulator_kills)
        self.assertEqual([4242, 4242], world.kills)


class ExitStatusTest(Case):
    def test_an_error_of_the_computer_is_not_a_loss(self):
        for error in (ConnectionResetError("reset"), OSError("made up")):
            self.fresh_report()
            world = World()
            world.start_answer = error

            status, out = self.run_mode(world)

            self.assertEqual(2, status)
            self.assertIn("Stopped: ", out)
            self.assertFalse(world.running)

    def test_an_emulator_that_cannot_be_started_is_not_a_loss(self):
        def missing(*_, **__):
            raise FileNotFoundError("no emulator")

        cutter = self.cutter(World())
        cutter.popen = missing

        with redirect_stdout(io.StringIO()):
            status = cutter.run("full", 1)

        self.assertEqual(2, status)

    def test_a_recorded_loss_stays_1_after_an_acknowledgement_that_is_no_number(self):
        world = World(found=29)
        world.garbled_from = 2

        status, out = self.run_mode(world, runs=3)

        self.assertEqual(1, status)
        self.assertIn("full: failed: loss or damage in 1 of 1 cuts", out)

    def test_the_report_is_written_although_nothing_can_be_printed(self):
        class Gone(io.StringIO):
            def write(self, text):
                raise BrokenPipeError("nobody reads")

        with redirect_stdout(Gone()):
            status = self.cutter(World(found=29)).run("full", 1)

        self.assertEqual(1, status)
        self.assertIn("| loss or damage | 30 | 29 | ok |", self.report.read_text())
        self.assertIn("full: failed", self.report.read_text())

    def test_a_control_start_that_restates_a_failed_full_does_not_exit_0(self):
        self.run_mode(World(found=29))

        status, out = self.run_mode(World(found=12), mode="off")

        self.assertEqual(1, status)
        self.assertIn("full: failed", out)


class SignalTest(Case):
    """No signal is sent: the handler that is installed at that moment is called."""

    def test_a_stop_while_the_emulator_is_being_started_still_ends_it(self):
        for number in (signal.SIGTERM, signal.SIGHUP):
            self.fresh_report()
            before = signal.getsignal(number)
            world = World()
            world.while_starting = lambda: signal.getsignal(number)(number, None)

            status, out = self.run_mode(world)

            self.assertEqual(2, status)
            self.assertFalse(world.running)
            self.assertNotIn("may still be running", out)
            self.assertEqual(before, signal.getsignal(number))

    def test_the_stop_signals_and_the_interrupt_are_ignored_while_the_emulator_is_ended(self):
        seen = {}
        numbers = (signal.SIGINT, signal.SIGTERM, signal.SIGHUP)
        before = [signal.getsignal(number) for number in numbers]
        world = World()
        world.while_ending = lambda: seen.update({number: signal.getsignal(number) for number in numbers})

        self.run_mode(world)

        self.assertEqual({number: signal.SIG_IGN for number in numbers}, seen)
        self.assertEqual(before, [signal.getsignal(number) for number in numbers])


class ArgumentTest(unittest.TestCase):
    def test_help_states_the_worst_case_for_one_start(self):
        with self.assertRaises(SystemExit), redirect_stdout(io.StringIO()) as out:
            powercut.main(["--help"])

        self.assertIn("Worst case for one start", out.getvalue())

    def test_one_mode_and_a_report_are_asked_for(self):
        base = ["--avd", AVD]
        for arguments in (["--report", "x"], ["--mode", "full"], ["--mode", "full", "--mode", "off", "--report", "x"]):
            with self.assertRaises(SystemExit), redirect_stderr(io.StringIO()):
                powercut.main(base + arguments)


if __name__ == "__main__":
    unittest.main()
