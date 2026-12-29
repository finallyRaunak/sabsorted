#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for backup.py. A stand-in runner answers for adb, so no device is needed."""

import contextlib
import io
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import backup  # noqa: E402
import labkit  # noqa: E402

FOLDER = "ls -1 /sdcard/Documents/SabSorted"
JOBS_26 = "  JOB #u0a81/7: 3f1 com.itoolverse.sabsorted/androidx.work.impl.background.systemjob.SystemJobService\n"
JOBS_36 = "  JOB @androidx.work.systemjobscheduler@u0a190/0: 8c1 com.itoolverse.sabsorted/androidx.work.impl.X\n"
JOBS_37 = (
    "  JOB androidx.work.systemjobscheduler:u0a190/0: cff0f37 "
    "#Worker#@androidx.work.systemjobscheduler@com.itoolverse.sabsorted/androidx.work.impl.X\n"
    "  JOB #u0a12/3: 111 com.other/.Service\n"
)


def node(text="", rid="", desc="", bounds="[0,0][2,2]", package="com.android.documentsui", inside=""):
    return (
        '<node text="%s" resource-id="%s" class="android.widget.TextView" package="%s" content-desc="%s" '
        'clickable="true" enabled="%s" bounds="%s">%s</node>'
    ) % (text, rid, package, desc, "false" if package == "com.other" else "true", bounds, inside)


def listing(list_id, *titles):
    """A list of the picker, its rows 100 apart from the top."""
    rows = "".join(
        node(text=title, rid="android:id/title", bounds="[0,%d][100,%d]" % (100 * i, 100 * i + 100))
        for i, title in enumerate(titles)
    )
    return node(rid="com.android.documentsui:id/" + list_id, inside=rows)


def screen(*nodes):
    return "<?xml version='1.0' ?><hierarchy>%s</hierarchy>" % "".join(nodes)


class Lab:
    """Two emulators' worth of adb: it keeps an event log per device and answers Lab commands."""

    def __init__(self, api=37, script=None):
        self.api = api
        self.calls = []
        self.logs = {}
        self.files = {}
        self.script = script or {}
        self.clock = 0

    def add(self, serial, step, record_id=0, value=0, area="BACKUP", pid=50):
        self.clock += 1
        line = "%d,%d,%d,%s,%s,%d,%d;\n" % (self.clock, self.clock, pid, area, step, record_id, value)
        self.logs[serial] = self.logs.get(serial, "") + line

    def __call__(self, args, timeout=None):
        serial, words = args[1], args[2:]
        line = " ".join(words)
        self.calls.append((serial, line))
        if "avd name" in line:
            return "SabLab_%d\nOK\n" % self.api
        if "ro.build.version.sdk" in line:
            return "%d\n" % self.api
        for key, act in self.script.items():
            if key in line:
                answer = act(self, serial, line)
                if answer is not None:
                    return answer
        if "run-as" in line and "events.csv" in line:
            return self.logs.get(serial, "") + "read-ok\n"
        if FOLDER in line:
            return "".join(name + "\n" for name in self.files.get(serial, []))
        return ""

    def lines(self, serial=None):
        return [line for used, line in self.calls if serial in (None, used)]

    def first(self, part, serial=None):
        return next(i for i, line in enumerate(self.lines(serial)) if part in line)


def writes(digest=99):
    def act(lab, serial, line):
        name = "sabsorted-backup-2026-12-28-0905-%d.ssbak" % len(lab.files.get(serial, []))
        lab.files.setdefault(serial, []).append(name)
        lab.add(serial, "WRITTEN", 201, digest)
        lab.add(serial, "VERIFIED", 201, digest)
        return ""

    return act


class Case(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.report = self.folder / "report.md"

    def run_quietly(self, function, *args, **kwargs):
        with contextlib.redirect_stdout(io.StringIO()) as out:
            function(*args, **kwargs)
        return out.getvalue()

    def rows(self):
        return [line for line in self.report.read_text().splitlines()[2:]]

    def device(self, lab, serial="emulator-5554"):
        return labkit.Device(serial, runner=lab)


class ParsingTest(unittest.TestCase):
    def test_job_ids_on_old_and_new_android(self):
        self.assertEqual([(None, 7)], backup.job_ids(JOBS_26))
        self.assertEqual([("androidx.work.systemjobscheduler", 0)], backup.job_ids(JOBS_36))
        self.assertEqual([("androidx.work.systemjobscheduler", 0)], backup.job_ids(JOBS_37 + JOBS_37))

    def test_the_button_of_the_system_picker(self):
        xml = screen(
            node(text="SabSorted", bounds="[0,0][10,10]"),
            node(text="SELECT", rid="android:id/button1", bounds="[100,200][300,260]"),
        )

        self.assertEqual(("tap", 200, 230), backup.next_step(xml, backup.Picker()))
        self.assertIsNone(backup.next_step(screen(node(text="Documents", bounds="[0,0][1,1]")), backup.Picker()))
        self.assertIsNone(backup.next_step("not a dump", backup.Picker()))

    def test_folders_of_the_list_come_before_the_button(self):
        button = node(text="SELECT", bounds="[0,900][100,1000]")
        storage_root = screen(listing("dir_list", "Alarms", "Documents"), button)
        documents = screen(listing("dir_list", "SabSorted"), button)
        inside = screen(listing("dir_list", "sabsorted-backup-2026-12-28-0905.ssbak"), button)

        self.assertEqual(("tap", 50, 150), backup.next_step(storage_root, backup.Picker()))
        self.assertEqual(("tap", 50, 50), backup.next_step(documents, backup.Picker()))
        self.assertEqual(("tap", 50, 950), backup.next_step(inside, backup.Picker()))

    def test_from_recent_to_the_internal_storage_on_android_8(self):
        picker = backup.Picker(("Lab phone", "Internal storage"))
        toolbar = (node(desc="Show roots", bounds="[0,0][10,10]"), node(desc="More options", bounds="[90,0][100,10]"))
        recent = screen(*toolbar)
        drawer = screen(*toolbar, listing("roots_list", "Downloads"))

        self.assertEqual(("back",), backup.next_step(drawer, picker))
        self.assertEqual(("tap", 95, 5), backup.next_step(recent, picker))
        menu = screen(node(text="Show internal storage", bounds="[0,0][40,40]"))
        self.assertEqual(("tap", 20, 20), backup.next_step(menu, picker))
        self.assertEqual(("tap", 5, 5), backup.next_step(recent, picker))
        drawer = screen(*toolbar, listing("roots_list", "Downloads", "Lab phone"))
        self.assertEqual(("tap", 50, 150), backup.next_step(drawer, picker))

    def test_a_menu_that_already_shows_the_storage_is_closed(self):
        picker = backup.Picker()

        menu = screen(node(text="Hide internal storage", bounds="[0,0][40,40]"))

        self.assertEqual(("back",), backup.next_step(menu, picker))
        self.assertTrue(picker.storage_shown)

    def test_a_screen_is_described_without_any_text(self):
        xml = screen(
            node(text="+915550000001 made up", desc="made up secret", rid="x:id/a", package="com.other"),
            node(text="made up name", desc="Show roots", rid="y:id/b", package="com.android.documentsui"),
        )

        lines = backup.describe_screen(xml)

        self.assertEqual(2, len(lines))
        self.assertIn("x:id/a", lines[0])
        self.assertIn("class=android.widget.TextView clickable=true enabled=false", lines[0])
        self.assertIn("desc=Show roots", lines[1])
        for secret in ("made up", "5550"):
            self.assertNotIn(secret, "".join(lines))

    def test_opens_are_read_by_way(self):
        event = lambda step, record_id, value: labkit.Event(1, 1, 1, "BACKUP", step, record_id, value)  # noqa: E731

        ways = backup.by_way(
            [event("FOUND", 1, 0), event("FOUND", 2, -1), event("FOUND", 3, 2), event("OPENED", 201, 5),
             event("ERROR", 4, 6)]
        )

        self.assertEqual((0, None, None), ways[1])
        self.assertEqual((-1, None, None), ways[2])
        self.assertEqual((2, (201, 5), None), ways[3])
        self.assertEqual((None, None, 6), ways[4])


class UnattendedTest(Case):
    def lab(self, verifies=True, ends_with="kill -9", adj=900, worker=51, api=37):
        """The process 50 ends at the command `ends_with`; the work then runs as `worker`."""
        alive = [True]

        def schedule(lab, serial, line):
            alive[0] = True
            lab.add(serial, "RESULT", area="PROBE", pid=50)
            return ""

        def kill(lab, serial, line):
            if ends_with and ends_with in line:
                alive[0] = False
            return ""

        def run(lab, serial, line):
            if verifies:
                name = "sabsorted-backup-2026-12-28-0905-%d.ssbak" % len(lab.files.get(serial, []))
                lab.files.setdefault(serial, []).append(name)
                lab.add(serial, "VERIFIED", 201, 99, pid=worker)
            return ""

        adjustments = iter([0, 0])
        return Lab(api=api, script={
            "--es cmd backup_schedule": schedule,
            "pidof": lambda *a: "50\n" if alive[0] else "",
            "oom_score_adj": lambda *a: "%d\n" % next(adjustments, adj),
            "am kill": kill,
            "kill -9": kill,
            "dumpsys jobscheduler": lambda *a: JOBS_37,
            "cmd jobscheduler run": run,
        })

    def c1(self, lab, runs=1, seconds=1):
        return self.run_quietly(
            backup.c1, self.device(lab), self.report, runs=runs, seconds=seconds, pause=lambda _: None,
        )

    def test_the_app_is_gone_and_the_screen_off_when_the_job_is_forced(self):
        lab = self.lab()

        self.c1(lab, runs=2)

        order = [lab.first(part) for part in (
            "--es cmd enable", "--es cmd backup_schedule", "KEYCODE_HOME", "kill -9", "KEYCODE_SLEEP",
            "cmd jobscheduler run",
        )]
        self.assertEqual(sorted(order), order)
        # Android 17 records it as a stop by the user, and the forced run is then dropped.
        self.assertFalse(any("am kill" in line for line in lab.lines()))
        self.assertIn(
            "cmd jobscheduler run -f -n androidx.work.systemjobscheduler com.itoolverse.sabsorted 0",
            " ".join(lab.lines()),
        )
        self.assertIn("KEYCODE_WAKEUP", lab.lines()[-1])
        self.assertIn("| 2 of 2 | 2 |", self.rows()[0])

    def test_am_kill_is_enough_before_android_12(self):
        lab = self.lab(ends_with="am kill", api=30)

        self.c1(lab)

        self.assertFalse(any("kill -9" in line for line in lab.lines()))
        self.assertIn("| 1 of 1 | 1 |", self.rows()[0])

    def test_where_am_kill_does_nothing_the_app_kills_itself_once_it_is_cached(self):
        lab = self.lab(api=26)

        self.c1(lab)

        lines = lab.lines()
        self.assertEqual(3, sum("oom_score_adj" in line for line in lines[: lab.first("am kill")]))
        self.assertEqual(5, sum("am kill" in line for line in lines))
        self.assertIn("shell run-as com.itoolverse.sabsorted kill -9 50", lines)
        self.assertLess(lab.first("kill -9"), lab.first("cmd jobscheduler run"))
        self.assertIn("| 1 of 1 | 1 |", self.rows()[0])

    def test_a_process_that_stays_did_not_finish_and_no_work_is_started(self):
        for adj, reason in ((900, "did not end"), (100, "still in use")):
            self.report = self.folder / ("stays%d.md" % adj)
            lab = self.lab(ends_with="", adj=adj)

            out = self.c1(lab)

            self.assertIn(reason, out)
            self.assertIn("0 of 1 (did not finish)", self.rows()[0])
            self.assertFalse(any("cmd jobscheduler run" in line for line in lab.lines()))
        self.assertFalse(any("kill -9" in line for line in lab.lines()))

    def test_work_in_the_old_process_did_not_finish(self):
        lab = self.lab(worker=50)

        out = self.c1(lab)

        self.assertIn("old process", out)
        self.assertIn("0 of 1 (did not finish)", self.rows()[0])

    def test_a_job_that_never_writes_did_not_finish(self):
        lab = self.lab(verifies=False)

        self.c1(lab, seconds=0.05)

        self.assertIn("0 of 1 (did not finish)", self.rows()[0])
        self.assertIn("KEYCODE_WAKEUP", lab.lines()[-1])


class ReinstallTest(Case):
    def test_finds_after_a_reinstall_and_after_a_pick(self):
        def find(lab, serial, line):
            lab.add(serial, "FOUND", 1, 0)
            lab.add(serial, "FOUND", 2, -1)
            return ""

        def tap(lab, serial, line):
            lab.add(serial, "RESULT", 8, 2)
            lab.add(serial, "FOUND", 3, 1)
            lab.add(serial, "OPENED", 201, 99)
            return ""

        xml = '<node text="USE THIS FOLDER" bounds="[0,0][20,20]" />'
        lab = Lab(script={
            "--es cmd backup_write": writes(),
            "--es cmd backup_find": find,
            "uiautomator dump": lambda *a: xml,
            "input tap": tap,
        })

        self.run_quietly(backup.c2, self.device(lab), self.report, "/tmp/app.apk", seconds=1)

        order = [lab.first(part) for part in (
            "--es cmd backup_write", "uninstall com.itoolverse.sabsorted", "install /tmp/app.apk",
        )]
        self.assertEqual(sorted(order), order)
        after = lab.lines()[lab.first("install /tmp/app.apk"):]
        self.assertLess(
            next(i for i, line in enumerate(after) if "cmd enable" in line),
            next(i for i, line in enumerate(after) if "cmd backup_find" in line),
        )
        self.assertIn("LabRestoreActivity", " ".join(after))
        rows = self.rows()
        self.assertIn("| 1 of 1 | 0 | 0, 0, 0 |", rows[0])
        self.assertIn("-1 could not look", rows[1])
        self.assertIn("| 1 of 1 | 0 | -1, 0, 0 |", rows[1])
        self.assertIn("| 1 of 1 | 1 | 1, 201, 0 |", rows[2])

    def test_another_folder_is_neither_found_nor_not_found(self):
        def tap(lab, serial, line):
            lab.add(serial, "RESULT", 8, 0)
            lab.add(serial, "FOUND", 3, 0)
            return ""

        xml = '<node text="USE THIS FOLDER" bounds="[0,0][20,20]" />'
        lab = Lab(script={"--es cmd backup_write": writes(), "uiautomator dump": lambda *a: xml, "input tap": tap})

        out = self.run_quietly(backup.c2, self.device(lab), self.report, "/tmp/app.apk", seconds=1)

        self.assertIn("another folder", out)
        self.assertIn("0 of 1 (did not finish)", self.rows()[2])

    def test_a_way_that_cannot_look_is_not_zero_files(self):
        def find(lab, serial, line):
            lab.add(serial, "ERROR", 2, 104)
            return ""

        lab = Lab(script={"--es cmd backup_write": writes(), "--es cmd backup_find": find})

        out = self.run_quietly(
            backup.c2, self.device(lab), self.report, "/tmp/app.apk", seconds=0.05, by_hand=0.05,
        )

        self.assertIn("could not look", out)
        self.assertIn("| -1, 0, 104 |", self.rows()[1])

    def test_prints_the_manual_steps_when_the_picker_cannot_be_driven(self):
        lab = Lab(script={"--es cmd backup_write": writes()})

        out = self.run_quietly(
            backup.c2, self.device(lab), self.report, "/tmp/app.apk", seconds=0.05, by_hand=0.05,
        )

        self.assertIn("Use this folder", out)
        self.assertIn("Show internal storage", out)
        self.assertIn("No screen could be read", out)
        self.assertIn("did not finish", self.rows()[2])

    def test_prints_the_screen_without_its_text_when_a_control_does_not_appear(self):
        xml = screen(node(text="made up name", rid="x:id/odd"))
        lab = Lab(script={"--es cmd backup_write": writes(), "uiautomator dump": lambda *a: xml})

        out = self.run_quietly(
            backup.c2, self.device(lab), self.report, "/tmp/app.apk", seconds=0.05, by_hand=0.05,
        )

        self.assertIn("x:id/odd", out)
        self.assertNotIn("made up name", out)


class OtherPhoneTest(Case):
    def lab(self, read_digest, wrong=5):
        def pull(lab, serial, line):
            Path(line.split()[-1]).write_bytes(b"made up")
            return ""

        def open_file(lab, serial, line):
            if "wrong" in line:
                if wrong:
                    lab.add(serial, "ERROR", 4, wrong)
            else:
                lab.add(serial, "OPENED", 201, read_digest)
            return ""

        return Lab(script={"--es cmd backup_write": writes(), "pull": pull, "--es cmd backup_open": open_file})

    def test_the_file_goes_to_the_other_emulator_and_is_compared(self):
        for digest, passed in ((99, 1), (98, 0)):
            self.report = self.folder / ("report%d.md" % digest)
            lab = self.lab(digest)

            self.run_quietly(
                backup.c3, self.device(lab), self.device(lab, "emulator-5556"), self.report, self.folder / "out",
            )

            self.assertIn("| 1 of 1 | %d | 201, 99, 201, %d, 5 |" % (passed, digest), self.rows()[0])
        other = lab.lines("emulator-5556")
        self.assertTrue(any(line.startswith("push ") for line in other))
        self.assertTrue(any("run-as com.itoolverse.sabsorted" in line and "restore.ssbak" in line for line in other))

    def test_the_wrong_passphrase_has_to_be_refused_as_such(self):
        for wrong in (0, 6):
            self.report = self.folder / ("wrong%d.md" % wrong)
            lab = self.lab(99, wrong)

            self.run_quietly(
                backup.c3, self.device(lab), self.device(lab, "emulator-5556"), self.report, self.folder / "out",
            )

            self.assertIn("| 1 of 1 | 0 |", self.rows()[0])

    def test_no_backup_file_inside_the_repository(self):
        lab = self.lab(99)

        with self.assertRaises(ValueError):
            backup.c3(self.device(lab), self.device(lab, "emulator-5556"), self.report, backup.REPOSITORY / "x")


class TimingTest(Case):
    def test_each_timing_starts_a_new_process_and_an_oom_is_a_result(self):
        answers = iter([{1: 900, 2: 80000, 3: 120000, 4: 196608, 5: 42}, None])

        def time_key(lab, serial, line):
            values = next(answers)
            if values is None:
                lab.add(serial, "RESULT", 4, 98304)
                lab.add(serial, "ERROR", 0, 100)
            else:
                for metric, value in values.items():
                    lab.add(serial, "RESULT", metric, value)
            return ""

        lab = Lab(script={"--es cmd backup_timing": time_key})

        self.run_quietly(backup.c4, self.device(lab), self.report, runs=2)

        self.assertEqual(2, sum("am force-stop" in line for line in lab.lines()))
        self.assertIn("| 2 of 2 | 1 | 900, 80000, 120000, 196608, 42, 0, 0, 0, 0, 98304, 0, 100 |", self.rows()[0])

    def test_a_memory_limit_is_set_and_put_back(self):
        limits = iter([196608, 98304, 196608])

        def time_key(lab, serial, line):
            lab.add(serial, "RESULT", 4, next(limits))
            lab.add(serial, "RESULT", 5, 42)
            return ""

        lab = Lab(api=26, script={
            "getprop dalvik.vm.heapgrowthlimit": lambda *a: "192m\n",
            "getprop sys.boot_completed": lambda *a: "1\n",
            "--es cmd backup_timing": time_key,
        })

        self.run_quietly(backup.c4, self.device(lab), self.report, runs=1, heaps=[96, 128])

        sets = [line for line in lab.lines() if "setprop dalvik.vm.heapgrowthlimit" in line]
        self.assertEqual(["96m", "128m", "192m"], [line.split()[-1] for line in sets])
        self.assertIn("C4 key, heap limit set to 96 MB", self.rows()[1])
        self.assertIn("| 1 of 1 | 1 |", self.rows()[1])
        # 192 MB was logged where 128 MB was asked for: the limit was not real.
        self.assertIn("| 1 of 1 | 0 |", self.rows()[2])


class TimeoutTest(Case):
    """A TimeoutExpired carries the whole command line, so no traceback may show one."""

    def hang(self, *args):
        raise subprocess.TimeoutExpired(["adb", "shell", "made up passphrase"], 60)

    def test_a_run_that_hangs_did_not_finish(self):
        lab = Lab(script={"--es cmd backup_schedule": self.hang, "--es cmd backup_write": self.hang})

        out = self.run_quietly(backup.c1, self.device(lab), self.report, runs=1, seconds=0.05)
        out += self.run_quietly(
            backup.c3, self.device(lab), self.device(lab, "emulator-5556"), self.report, self.folder / "out",
        )

        self.assertIn("did not finish", out)
        self.assertNotIn("passphrase", out)

    def test_anywhere_else_the_script_ends_with_a_plain_line(self):
        with mock.patch.object(backup.labkit, "Device", side_effect=self.hang):
            with self.assertRaises(SystemExit) as ended:
                backup.main(["c2", "--serial", "emulator-5554", "--report", str(self.report)])

        self.assertIn("did not finish", str(ended.exception))
        self.assertNotIn("passphrase", str(ended.exception))


if __name__ == "__main__":
    unittest.main()
