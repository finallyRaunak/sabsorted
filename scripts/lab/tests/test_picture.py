#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for picture.py. A stand-in runner plays adb, the app's log and its store: no device."""

import contextlib
import io
import shlex
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import labkit  # noqa: E402
import mmsc  # noqa: E402
import picture  # noqa: E402
import send  # noqa: E402

_, PARTS, SIZE = mmsc.sample_message("T")
NOTICE = (130, 1, 0, 0, 0)
WHOLE = (132, 1, PARTS, SIZE, 1)
HIDDEN = (132, 3, 1, 10, 1)
HALF = (132, 1, 1, 10, 1)
READY, WAITING = 1, 0


class Clock:
    def __init__(self):
        self.seconds = 0.0

    def now(self):
        return self.seconds

    def sleep(self, seconds):
        self.seconds += seconds


class FakeApp:
    """What the app logs on a push and on each command, and the rows its store then holds."""

    def __init__(self, push=(), commands=None, states=(), server=None, requests=(), later=()):
        self.server = server
        # For each push and each mms-recover, how many requests reach the server.
        self.requests = list(requests)
        self.later = dict(later)  # Records that appear after the nth mms-state.
        self.looks = 0
        self.pushes = list(push)  # For each push, the records it leads to.
        self.commands = commands or {}
        self.states = list(states)  # For each mms-state, the rows. The last one stays.
        self.records = []
        self.shells = []
        self.sent = []  # The commands, by name.
        self.left = 0  # Rows a reset leaves behind.
        self.showing = []  # The tags of the alerts on the screen.
        self.blocked = False  # Android drops every post, without a word to the app.
        self.no_dump = False

    def __call__(self, args, timeout=None):
        line = " ".join(args)
        if "avd name" in line:
            return "SabLab_30\nOK\n"
        if args[2:4] == ["emu", "sms"]:
            # After the WAP ports: 00 03, the reference, how many parts and which this is.
            header = args[-1].upper().index("0B05040B8423F00003") + len("0B05040B8423F00003")
            total, part = args[-1][header + 2 : header + 4], args[-1][header + 4 : header + 6]
            if total == part and self.pushes:
                self.ask()
                for record in self.pushes.pop(0):
                    self.log(*record)
            return "OK\n"
        command = args[-1]
        self.shells.append(command)
        if "dumpsys notification" in command:
            if self.no_dump:
                return ""
            rows = "".join(
                "    NotificationRecord(0x1: pkg=%s user=UserHandle{0} id=1 tag=%s importance=3 key=k)\n"
                % (labkit.PACKAGE, tag)
                for tag in self.showing
            )
            return "Current Notification Manager state:\n  Notification List:\n" + rows
        if "run-as" in command:
            return "".join(self.records) + "read-ok\n"
        if "am broadcast" in command:
            words = shlex.split(command)
            name = words[words.index("cmd") + 1]
            self.sent.append(name)
            if name == "mms-reset":
                self.log("MMS", "RESULT", 2, self.left)
            elif name == "mms-state":
                rows = self.states.pop(0) if len(self.states) > 1 else (self.states or [[]])[0]
                for number, (kind, box, parts, size, people) in enumerate(rows, 1):
                    self.log("MMS", "FOUND", number, kind * 10 + box)
                    if kind == 132:
                        self.log("MMS", "VERIFIED", number, parts)
                        self.log("MMS", "OPENED", number, size)
                        self.log("MMS", "COMMITTED", number, people)
                self.log("MMS", "RESULT", 0, len(rows))
                self.looks += 1
                for record in self.later.get(self.looks, []):
                    self.log(*record)
            else:
                if name == "mms-recover":
                    self.ask()
                answers = self.commands.get(name, [])
                for record in answers:
                    self.log(*record)
        if "ro.build.version.sdk" in command:
            return "30\n"
        return ""

    def ask(self):
        """What the server's handler does for each request for the latest message."""
        for _ in range(self.requests.pop(0) if self.requests else 0):
            self.server._fetch(list(self.server._messages)[-1])

    def log(self, area, step, record_id=0, value=0):
        at = len(self.records)
        self.records.append("%d,%d,1,%s,%s,%d,%d;\n" % (at, at, area, step, record_id, value))
        if step == "ALERTED" and not self.blocked:
            # The same tag again replaces the alert.
            tag = "mms:%d:1800000000" % record_id
            if tag not in self.showing:
                self.showing.append(tag)


def mms(step, record_id=5, value=0):
    return ("MMS", step, record_id, value)


SAVED = [mms("NOTICE", value=1), mms("VERIFIED", value=31), mms("ALERTED")]
DONE = SAVED + [mms("FETCH_RESULT", value=200), mms("RECOVERED", value=READY)]
FAILED = SAVED + [mms("FETCH_RESULT", value=5500), mms("RECOVERED", value=WAITING)]
RETRIED = {"mms-recover": [mms("RECOVERED", value=WAITING), mms("RESULT", 1), mms("RECOVERED", value=READY)]}


class PictureScriptTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "report.md"
        self.said = []
        self.server = mmsc.Mmsc(slow_seconds=0.1).start()
        self.addCleanup(self.server.stop)

    def bench(self, app, runs=1):
        app.server = self.server
        clock = Clock()
        device = labkit.Device("emulator-5554", runner=app)
        report = labkit.Report(self.path, device_api=30)
        return picture.PictureBench(
            device, report, runs, self.server, sleep=clock.sleep, now=clock.now, say=self.said.append
        )

    def cells(self, name):
        rows = [[cell.strip() for cell in line.split("|")[1:-1]] for line in self.path.read_text().splitlines()[2:]]
        return next(row for row in rows if row[0] == name)

    def passed(self, name):
        return self.cells(name)[2:4]

    def test_rows_are_judged(self):
        def judged(rows):
            return picture.judge(dict(enumerate(rows)), PARTS, SIZE)

        self.assertEqual((0, 1, 0, 0), judged([WHOLE])[:4])
        self.assertEqual((0, 0, 1, 0), judged([NOTICE])[:4])
        self.assertEqual((0, 0, 1, 1), judged([NOTICE, HIDDEN])[:4])
        self.assertEqual((1, 0, 0, 0), judged([HALF])[:4])

    def test_a_normal_fetch_passes_with_one_whole_message(self):
        app = FakeApp(push=[DONE], states=[[WHOLE]], requests=[1])

        self.bench(app).one_b7("normal")

        self.assertEqual(["1 of 1", "1"], self.passed("B7 normal"))

    def test_half_a_message_shown_is_a_failure(self):
        for rows in ([HALF], [WHOLE, NOTICE], []):
            self.path.unlink(missing_ok=True)
            app = FakeApp(push=[DONE], states=[rows], requests=[1])

            self.bench(app).one_b7("normal")

            self.assertEqual(["1 of 1", "0"], self.passed("B7 normal"), rows)

    def test_a_failed_fetch_passes_when_the_notice_waits_and_a_retry_brings_it(self):
        for way in ("status", "cut"):
            app = FakeApp(push=[FAILED], commands=RETRIED, states=[[NOTICE], [WHOLE]], requests=[1, 1])

            self.bench(app).one_b7(way)

            self.assertEqual(["1 of 1", "1"], self.passed("B7 " + way))
            self.assertIn("mms-recover", app.sent)

    def test_an_answer_that_never_comes_is_looked_at_while_it_is_still_open(self):
        app = FakeApp(push=[FAILED], commands=RETRIED, states=[[NOTICE], [WHOLE]], requests=[1, 1])

        self.bench(app).one_b7("none")

        self.assertEqual(["1 of 1", "1"], self.passed("B7 none"))

    def test_a_store_that_was_not_emptied_tests_nothing(self):
        app = FakeApp(push=[DONE], states=[[WHOLE]])
        app.left = 2

        self.bench(app).one_b7("normal")

        self.assertEqual("0 of 1 (did not finish)", self.cells("B7 normal")[2])

    def test_a_notice_that_never_arrives_is_not_a_result(self):
        self.bench(FakeApp()).one_b7("normal")

        self.assertEqual("0 of 1 (did not finish)", self.cells("B7 normal")[2])

    def test_a_kill_that_did_not_happen_is_not_a_result(self):
        app = FakeApp(push=[DONE], states=[[WHOLE]])

        self.bench(app).one_b7("kill before writing")

        self.assertEqual("0 of 1 (did not finish)", self.cells("B7 kill before writing")[2])
        self.assertEqual("mms-arm", app.sent[-1])

    def test_a_kill_is_armed_and_the_app_recovers_by_command(self):
        app = FakeApp(
            push=[SAVED + [mms("KILLED", 0, 9)]],
            commands={"mms-recover": [mms("RECOVERED", value=READY), mms("RESULT", 1)]},
            states=[[NOTICE, HIDDEN], [WHOLE]],
            requests=[1],
        )

        self.bench(app).one_b7("kill between parts")

        self.assertEqual(["1 of 1", "1"], self.passed("B7 kill between parts"))
        self.assertTrue(any("--es point BETWEEN_PARTS" in line for line in app.shells))

    def test_a_kill_while_fetching_that_android_answers_needs_no_command(self):
        fetched = SAVED + [mms("KILLED", 0, 8), mms("RECOVERED", value=READY)]
        app = FakeApp(push=[fetched], states=[[WHOLE]], requests=[1])

        self.bench(app).one_b7("kill while fetching")

        self.assertEqual(["1 of 1", "1"], self.passed("B7 kill while fetching"))
        self.assertNotIn("mms-recover", app.sent)

    def did_not_finish(self, way, why):
        self.assertEqual("0 of 1 (did not finish)", self.cells("B7 " + way)[2])
        self.assertIn(why, "\n".join(self.said))
        self.path.unlink()
        self.said.clear()

    def test_a_server_that_was_never_asked_tests_nothing(self):
        for way in ("normal", "slow", "status", "cut", "none"):
            app = FakeApp(push=[FAILED], commands=RETRIED, states=[[NOTICE], [WHOLE]])

            self.bench(app).one_b7(way)

            self.did_not_finish(way, "the server was not asked")
            self.assertNotIn("mms-recover", app.sent)
        killed = FakeApp(push=[SAVED + [mms("KILLED", 0, 8)]], commands=RETRIED, states=[[NOTICE]])

        self.bench(killed).one_b7("kill while fetching")

        self.did_not_finish("kill while fetching", "the server was not asked")

    def test_a_retry_that_never_reaches_the_server_tests_nothing(self):
        for way in ("status", "cut", "none"):
            app = FakeApp(push=[FAILED], commands=RETRIED, states=[[NOTICE], [WHOLE]], requests=[1])

            self.bench(app).one_b7(way)

            self.did_not_finish(way, "the retry did not reach the server")

    def retried_after_a_kill(self, **more):
        commands = {"mms-recover": [mms("RECOVERED", value=WAITING), mms("RESULT", 1)]}
        app = FakeApp(push=[SAVED + [mms("KILLED", 0, 8)]], commands=commands, states=[[NOTICE], [WHOLE]], **more)
        fetches = []

        def command(name, real, **args):
            if args.get("fetch"):
                fetches.append(name)
                commands["mms-recover"] = [mms("RECOVERED", value=READY), mms("RESULT", 1)]
            return real(name, **args)

        bench = self.bench(app)
        real = bench.command
        bench.command = lambda name, **args: command(name, real, **args)
        bench.one_b7("kill while fetching")
        return fetches

    def test_a_kill_while_fetching_that_stays_waiting_is_fetched_again_and_must_complete(self):
        fetches = self.retried_after_a_kill(requests=[1, 0, 1])

        self.assertEqual(["mms-recover"], fetches)
        self.assertEqual(["1 of 1", "1"], self.passed("B7 kill while fetching"))

    def test_a_kill_while_fetching_that_never_completes_fails(self):
        commands = {"mms-recover": [mms("RECOVERED", value=WAITING), mms("RESULT", 1)]}
        app = FakeApp(push=[SAVED + [mms("KILLED", 0, 8)]], commands=commands, states=[[NOTICE]], requests=[1, 0, 1])

        self.bench(app).one_b7("kill while fetching")

        self.assertEqual(["1 of 1", "0"], self.passed("B7 kill while fetching"))

    def test_slow_is_looked_at_several_times_while_the_fetch_runs(self):
        done = {3: [mms("FETCH_RESULT", value=200), mms("RECOVERED", value=READY)]}
        app = FakeApp(push=[SAVED], states=[[NOTICE], [NOTICE], [NOTICE], [WHOLE]], later=done, requests=[1])

        self.bench(app).one_b7("slow")

        self.assertEqual(["1 of 1", "1"], self.passed("B7 slow"))
        self.assertEqual("2", self.cells("B7 slow")[-1].split(", ")[-1])

    def test_half_a_message_in_any_look_while_slow_is_a_failure(self):
        done = {3: [mms("RECOVERED", value=READY)]}
        app = FakeApp(push=[SAVED], states=[[NOTICE], [HALF], [NOTICE], [WHOLE]], later=done, requests=[1])

        self.bench(app).one_b7("slow")

        self.assertEqual(["1 of 1", "0"], self.passed("B7 slow"))

    def test_slow_that_was_not_seen_running_twice_tests_nothing(self):
        app = FakeApp(push=[DONE], states=[[WHOLE]], requests=[1])

        self.bench(app).one_b7("slow")

        self.did_not_finish("slow", "not looked at twice while the fetch ran")

    def b6(self, first=FAILED, repeat=(mms("NOTICE", value=2),), states=([NOTICE],), **screen):
        self.path.unlink(missing_ok=True)
        app = FakeApp(push=[list(first), list(repeat)], states=list(states))
        for name, value in screen.items():
            setattr(app, name, value)
        self.bench(app).one_b6()
        return self.cells("B6 notice saved and repeat found")[2:]

    def test_b6_wants_one_row_and_one_alert_for_a_notice_sent_twice(self):
        self.assertEqual(["1 of 1", "1", "1, 31, 2, 1, 1, 0, 1, 1"], self.b6())
        two_rows = self.b6(repeat=SAVED, states=[[NOTICE], [NOTICE, NOTICE]])
        self.assertEqual(["1 of 1", "0"], two_rows[:2])

    def test_b6_fails_when_the_first_notice_never_alerted(self):
        silent = [record for record in FAILED if record[1] != "ALERTED"]

        self.assertEqual(["1 of 1", "0"], self.b6(first=silent)[:2])

    def test_b6_fails_when_the_first_notice_alerted_twice(self):
        self.assertEqual(["1 of 1", "0"], self.b6(first=FAILED + [mms("ALERTED")])[:2])

    def test_b6_fails_when_the_repeat_alerted(self):
        repeat = [mms("NOTICE", value=2), mms("ALERTED")]

        self.assertEqual(["1 of 1", "0"], self.b6(repeat=repeat)[:2])

    def test_b6_fails_when_android_showed_nothing(self):
        self.assertEqual(["1 of 1", "0"], self.b6(blocked=True)[:2])

    def test_b6_does_not_count_an_alert_left_from_before(self):
        self.assertEqual(["1 of 1", "0"], self.b6(blocked=True, showing=["mms:5:1700000000"])[:2])

    def test_b6_is_did_not_finish_when_the_screen_cannot_be_read(self):
        self.assertEqual("0 of 1 (did not finish)", self.b6(no_dump=True)[0])

    def test_a_send_that_answers_is_judged_by_what_the_server_got(self):
        app = FakeApp(commands={"mms-send": [mms("HANDED_OVER", 9), mms("SENT_RESULT", 9, 200)]})
        self.server.sends.append(1)  # One from before does not count.
        bench = self.bench(app)
        command = bench.command

        def and_the_server_gets_it(name, **args):
            if name == "mms-send":
                self.server.sends.append(3)
            return command(name, **args)

        bench.command = and_the_server_gets_it
        bench.b8_send()

        self.assertEqual(["1 of 1", "1", "0, 200, 1, 3"], self.cells("B8 send to 3")[2:])

    def test_a_send_with_no_answer_is_not_sent_again(self):
        app = FakeApp(commands={"mms-send": [mms("HANDED_OVER", 9)]})

        self.bench(app).b8_send()

        self.assertEqual("0 of 1 (did not finish)", self.cells("B8 send to 3")[2])
        self.assertEqual(1, app.sent.count("mms-send"))

    def test_a_group_message_records_what_the_stored_message_names(self):
        app = FakeApp(push=[DONE], states=[[(132, 1, PARTS, SIZE, 3)]])

        self.bench(app).b8_group()

        self.assertEqual(["1 of 1", "1", "3, 0"], self.cells("B8 group message received")[2:])

    def test_nothing_is_done_on_a_phone(self):
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(2, picture.main(["--serial", "R5CT123456X", "--report", str(self.path), "B6"]))


if __name__ == "__main__":
    unittest.main()
