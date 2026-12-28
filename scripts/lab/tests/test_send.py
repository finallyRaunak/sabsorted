#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for send.py. A stand-in runner plays adb and the app's log, so no device is needed."""

import contextlib
import io
import shlex
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import labkit  # noqa: E402
import send  # noqa: E402

# Made in the shape of the radio log of an emulator. Only the RILJ request lines are sends.
RADIO_LINE = "12-28 10:00:00.000  600  700 D RILJ    : [0207]> SEND_SMS [PHONE0]\n"
NOT_SENDS = (
    "12-28 10:00:00.001  600  700 D AT      : AT> AT+CMGS=66\n"
    "12-28 10:00:00.002  600  700 D RILJ    : [0208]> RIL_REQUEST_SEND_DEVICE_STATE [PHONE0]\n"
    "12-28 10:00:00.003  600  700 D RILJ    : [0207]< SEND_SMS {messageRef = 1} [PHONE0]\n"
    "12-28 10:00:00.004  600  700 D RILJ    : [0209]> SEND_SMS_EXPECTED [PHONE0]\n"
)
OUT = "  mServiceState={mVoiceRegState=1(OUT_OF_SERVICE), mDataRegState=1(OUT_OF_SERVICE)}\n"
OUT_OLD = "  mServiceState=1 1 voice home data home\n"
HOME = "  mServiceState={mVoiceRegState=0(IN_SERVICE), mDataRegState=0(IN_SERVICE)}\n"

UI = (
    "<?xml version='1.0' encoding='UTF-8'?><hierarchy rotation=\"0\">"
    '<node resource-id="" bounds="[0,0][1080,2400]">'
    '<node resource-id="lab_compose_title_text" enabled="true" bounds="[100,100][900,200]" />'
    '<node resource-id="lab_compose_send_button" enabled="%s" bounds="[100,600][900,700]" />'
    "</node></hierarchy>"
)


class Clock:
    def __init__(self):
        self.seconds = 0.0

    def now(self):
        return self.seconds

    def sleep(self, seconds):
        self.seconds += seconds


class FakeLab:
    """Answers adb, and writes the records the app would write for a command."""

    def __init__(self, answers=None, radio=0, failures=0, device=None):
        self.records = []
        self.answers = answers or {}
        self.radio = radio
        self.failures = failures
        self.breaks_after = None
        self.device = device or {}
        self.shells = []
        self.pid = 1

    def __call__(self, args, timeout=None):
        line = " ".join(args)
        if "avd name" in line:
            return "SabLab_37\nOK\n"
        self.shells.append(args[-1])
        if "run-as" in line:
            if self.failures:
                self.failures -= 1
                raise labkit.LabError("adb went away")
            return "".join(self.records) + "read-ok\n"
        if "am broadcast" in line:
            words = shlex.split(args[-1].split(";")[0])
            name = words[words.index("cmd") + 1]
            for record in self.answers.get(name, []):
                self.log(*record)
            if name == self.breaks_after:
                self.failures = 10_000
        if "logcat -b radio -d" in line:
            return NOT_SENDS + RADIO_LINE * self.radio
        for key, answer in self.device.items():
            if key in line:
                return answer
        if "ro.build.version.sdk" in line:
            return "37\n"
        return ""

    def log(self, area, step, record_id=0, value=0):
        at = len(self.records)
        self.records.append("%d,%d,%d,%s,%s,%d,%d;\n" % (at, at, self.pid, area, step, record_id, value))


def sent(part, code=0):
    return ("SEND", "SENT_RESULT", 7, 1_000_000 + part * 1_000 + code)


HANDED = [
    ("SEND", "COMMITTED", 7, send.STATES.index("UNDO_WAIT")),
    ("SEND", "HANDED_OVER", 7, 0),
    ("SEND", "HANDED_OVER", 7, 1),
]
KILLED = ("RECEIVE", "KILLED", 0, 6)


def shown(state, draft=0):
    return [("SEND", "FOUND", 7, send.STATES.index(state)), ("SEND", "OPENED", 7, 5), ("SEND", "VERIFIED", 0, draft)]


class SendScriptTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "report.md"
        self.said = []

    def bench(self, lab, runs=1):
        clock = Clock()
        device = labkit.Device("emulator-5554", runner=lab)
        report = labkit.Report(self.path, device_api=37)
        return send.Bench(device, report, runs, sleep=clock.sleep, now=clock.now, say=self.said.append)

    def rows(self):
        return [line.split("|")[1:-1] for line in self.path.read_text().splitlines()[2:]]

    def row(self, name):
        return next([cell.strip() for cell in row] for row in self.rows() if row[0].strip() == name)

    def test_only_the_radio_requests_are_counted(self):
        old = "D RILJ    : [0001]> RIL_REQUEST_SEND_SMS [SUB0]\n"
        more = "D RILJ    : [0002]> SEND_SMS_EXPECT_MORE [PHONE0]\n"

        self.assertEqual(0, send.count_radio_sends(NOT_SENDS))
        self.assertEqual(3, send.count_radio_sends(NOT_SENDS + RADIO_LINE + old + more))

    def test_one_result_for_each_part_passes(self):
        lab = FakeLab({"send": HANDED + [sent(1), sent(2), sent(3)]}, radio=3)

        self.bench(lab).one_b1(hindi=False, parts=3)

        self.assertEqual(["B1 English, 3 part(s)", "37", "1 of 1", "1", "3, 3, 3"], self.row("B1 English, 3 part(s)"))

    def test_a_part_answered_twice_or_refused_fails(self):
        for results in ([sent(1), sent(1), sent(2)], [sent(1), sent(2), sent(3, code=998)]):
            lab = FakeLab({"send": HANDED + results}, radio=3)
            self.bench(lab).one_b1(hindi=False, parts=3)

        self.assertEqual(["0", "0"], [row[3].strip() for row in self.rows()])

    def test_results_of_another_send_are_not_counted(self):
        other = ("SEND", "SENT_RESULT", 6, 1_001_000)
        lab = FakeLab({"send": HANDED + [other, sent(1)]}, radio=1)

        self.bench(lab).one_b1(hindi=False, parts=1)

        self.assertEqual(["1", "1, 1, 1"], self.row("B1 English, 1 part(s)")[3:])

    def test_missing_results_did_not_finish(self):
        lab = FakeLab({"send": HANDED + [sent(1)]})

        self.bench(lab).one_b1(hindi=True, parts=3)

        self.assertEqual("0 of 1 (did not finish)", self.row("B1 Hindi, 3 part(s)")[2])

    def test_a_dropped_adb_is_waited_out(self):
        lab = FakeLab({"send": HANDED + [sent(1)]}, radio=1)
        bench = self.bench(lab)
        lab.failures = 3

        bench.one_b1(hindi=False, parts=1)

        self.assertEqual("1 of 1", self.row("B1 English, 1 part(s)")[2])

    def test_a_log_that_stays_unreadable_is_never_a_pass(self):
        flight = {"airplane_mode_on": "1\n", "telephony.registry": OUT}
        cases = (
            (lambda bench: bench.one_b5("flight mode"), "B5 flight mode", "send-state", flight),
            (lambda bench: bench.b5_missing_sim(), "B5 chosen SIM not present", "send-state", {}),
            (lambda bench: bench.one_b4(1), "B4 reports asked for, 1 part(s)", "send", {}),
        )
        for experiment, name, last_command, device in cases:
            answers = {"send": HANDED + [sent(1)], "send-state": shown("FAILED")}
            lab = FakeLab(answers, radio=1, device=device)
            bench = self.bench(lab)
            bench.radio_proven = True
            lab.breaks_after = last_command

            experiment(bench)

            self.assertEqual("0 of 1 (did not finish)", self.row(name)[2], name)

    def test_a_radio_count_of_nothing_with_results_stops_the_script(self):
        lab = FakeLab({"send": HANDED + [sent(1)]}, radio=0)

        with self.assertRaisesRegex(send.Stop, "radio count not working on this device"):
            self.bench(lab).one_b1(hindi=False, parts=1)

        self.assertEqual("0 of 1 (did not finish)", self.row("B1 English, 1 part(s)")[2])

    def test_state_is_read_from_the_records(self):
        answer = [("SEND", "FOUND", 7, 5 + 100 * 12), ("SEND", "OPENED", 7, 5), ("SEND", "VERIFIED", 0, 9)]
        bench = self.bench(FakeLab({"send-state": answer}))

        state = bench.state()

        self.assertEqual({7: ("FAILED", 12)}, state.sends)
        self.assertEqual({7: 5}, state.boxes)
        self.assertEqual(9, state.draft)

    def test_after_a_stop_unknown_passes_and_failed_or_twice_does_not(self):
        self.assertTrue(send.judge_after_stop("UNKNOWN", "SENDING", handed=1, radio=3, parts=3))
        self.assertTrue(send.judge_after_stop("SENT", "SENT", handed=1, radio=3, parts=3))
        self.assertFalse(send.judge_after_stop("FAILED", "FAILED", handed=1, radio=3, parts=3))
        self.assertFalse(send.judge_after_stop("SENDING", "SENDING", handed=1, radio=3, parts=3))
        self.assertFalse(send.judge_after_stop("SENT", "FAILED", handed=1, radio=1, parts=3))
        self.assertFalse(send.judge_after_stop("SENT", "SENT", handed=2, radio=3, parts=3))
        self.assertFalse(send.judge_after_stop("SENT", "SENT", handed=1, radio=6, parts=3))

    def b2(self, records, radio=3):
        lab = FakeLab({"send": records, "send-state": shown("UNKNOWN")}, radio=radio)
        bench = self.bench(lab)
        bench.radio_proven = True
        bench.one_b2("kill")
        return self.row("B2 kill after hand-over")

    def test_b2_needs_proof_that_the_process_stopped(self):
        self.assertEqual("0 of 1 (did not finish)", self.b2(HANDED)[2])

    def test_b2_needs_a_send_on_the_radio(self):
        self.assertEqual("0 of 1 (did not finish)", self.b2(HANDED + [KILLED], radio=0)[2])

    def test_b2_passes_with_the_kill_recorded(self):
        self.assertEqual(["1 of 1", "1"], self.b2(HANDED + [KILLED])[2:4])

    def test_the_radio_buffer_is_enlarged_again_after_a_restart(self):
        lab = FakeLab({"send": HANDED + [KILLED], "send-state": shown("UNKNOWN")}, radio=3)
        bench = self.bench(lab)
        bench.radio_proven = True
        boots = iter(["a\n", "a\n", "b\n", "b\n"])

        def runner(args, timeout=None):
            if send.BOOT_ID in args[-1]:
                return next(boots, "b\n")
            if "sys.boot_completed" in args[-1]:
                return "1\n"
            return lab(args, timeout)

        bench.device = labkit.Device("emulator-5554", runner=runner)
        bench.one_b2("reboot")

        after = lab.shells[lab.shells.index("logcat -b radio -c") :]
        self.assertIn("logcat -b radio -G " + send.RADIO_LOG_SIZE, after)

    def test_b2_waits_after_the_last_recovery_before_the_last_radio_count(self):
        lab = FakeLab({"send": HANDED + [KILLED], "send-state": shown("UNKNOWN")}, radio=3)
        clock = Clock()
        seen = []

        def runner(args, timeout=None):
            if "cmd send-state" in args[-1]:
                seen.append(("state", clock.seconds))
            if args[-1] == "logcat -b radio -d":
                seen.append(("radio", clock.seconds))
            return lab(args, timeout)

        device = labkit.Device("emulator-5554", runner=runner)
        report = labkit.Report(self.path, device_api=37)
        bench = send.Bench(device, report, 1, sleep=clock.sleep, now=clock.now, say=lambda line: None)
        bench.radio_proven = True

        bench.one_b2("kill")

        self.assertEqual(["state", "state", "radio"], [what for what, _ in seen])
        self.assertGreaterEqual(seen[2][1] - seen[1][1], 5)

    def test_leaving_must_keep_a_draft_and_rotating_must_send(self):
        self.assertTrue(send.judge_undo("home", handed=0, radio=0, draft=60, saved=1))
        self.assertFalse(send.judge_undo("home", handed=1, radio=1, draft=0, saved=0))
        self.assertFalse(send.judge_undo("screen", handed=0, radio=0, draft=0, saved=1))
        self.assertFalse(send.judge_undo("other", handed=0, radio=1, draft=60, saved=1))
        self.assertTrue(send.judge_undo("rotate", handed=1, radio=1, draft=0, saved=0))
        self.assertFalse(send.judge_undo("rotate", handed=0, radio=0, draft=60, saved=1))
        self.assertFalse(send.judge_undo("rotate", handed=1, radio=0, draft=0, saved=0))
        self.assertFalse(send.judge_undo("rotate", handed=1, radio=2, draft=0, saved=0))

    def test_finds_a_button_by_its_tag(self):
        self.assertEqual((500, 650), send.centre(UI % "true", "lab_compose_send_button"))
        self.assertIsNone(send.centre(UI % "false", "lab_compose_send_button"))
        self.assertIsNone(send.centre(UI % "true", "lab_compose_undo_button"))
        self.assertIsNone(send.centre("ERROR: could not get idle state.", "lab_compose_send_button"))

    def b3(self, way, turns=True):
        lab = FakeLab({"send-state": shown("FAILED", draft=0 if way == "rotate" else 60)})
        lab.radio = 1 if way == "rotate" else 0
        turned = []

        def runner(args, timeout=None):
            if "uiautomator" in args[-1]:
                return (UI % "true").replace('rotation="0"', 'rotation="%d"' % bool(turned))
            if args[-1].startswith("input tap"):
                lab.log("SEND", "COMMITTED", 7, send.STATES.index("UNDO_WAIT"))
            if "user_rotation 1" in args[-1] and turns:
                turned.append(True)
                for record in HANDED[1:] + [sent(1)]:
                    lab.log(*record)
            # The script also presses Home when it is done, by which time the draft is saved.
            if way == "home" and "keyevent 3" in args[-1] and not any("DRAFT_SAVED" in line for line in lab.records):
                lab.log("SEND", "DRAFT_SAVED", 7, 60)
            return lab(args, timeout)

        bench = self.bench(runner)
        bench.radio_proven = True
        bench.one_b3(way)
        return self.row("B3 leaving: " + way)

    def test_leaving_home_hands_nothing_over(self):
        self.assertEqual(["1", "0, 0, 60, 1"], self.b3("home")[3:])

    def test_a_rotation_that_happened_and_sent_passes(self):
        self.assertEqual(["1 of 1", "1", "1, 1, 0, 0"], self.b3("rotate")[2:])

    def test_a_screen_that_never_turned_tests_nothing(self):
        self.assertEqual("0 of 1 (did not finish)", self.b3("rotate", turns=False)[2])

    def test_b3_first_proves_that_the_radio_is_counted(self):
        lab = FakeLab({"send": HANDED + [sent(1)]}, radio=0)

        with self.assertRaises(send.Stop):
            self.bench(lab).b3(["home"])

    def test_b4_passes_when_every_result_arrived_and_only_counts_reports(self):
        lab = FakeLab({"send": HANDED + [sent(1)]}, radio=1)
        self.bench(lab).one_b4(1)
        self.assertEqual(["1", "1, 0"], self.row("B4 reports asked for, 1 part(s)")[3:])

        lab = FakeLab({"send": HANDED + [sent(1), sent(2)]}, radio=3)
        self.bench(lab).one_b4(3)
        self.assertEqual(["1 of 1", "0", "2, 0"], self.row("B4 reports asked for, 3 part(s)")[2:])

    def test_status_reports_are_read(self):
        lab = FakeLab()
        meant = iter([2, 2, 1, 1, 3, 3])
        statuses = iter([0, 31, 32, 63, 64, 127])

        def runner(args, timeout=None):
            if "send-status" in args[-1]:
                lab.log("SEND", "DELIVERY_RESULT", next(meant), next(statuses))
            return lab(args, timeout)

        self.bench(runner).b4_statuses()

        self.assertEqual(["6 of 6", "6"], self.row("B4 reading built reports")[2:4])

    def test_lost_service_is_read_from_the_registry(self):
        self.assertTrue(send.lost_service(OUT))
        self.assertTrue(send.lost_service(OUT_OLD))
        self.assertFalse(send.lost_service(HOME))
        self.assertFalse(send.lost_service(""))

    def test_no_signal_that_did_not_take_tests_nothing(self):
        lab = FakeLab({"send": HANDED}, device={"telephony.registry": HOME})
        bench = self.bench(lab)
        bench.radio_proven = True

        bench.one_b5("no signal")

        self.assertEqual("0 of 1 (did not finish)", self.row("B5 no signal")[2])
        self.assertFalse(any("--es cmd send " in line for line in lab.shells))

    def test_flight_mode_that_did_not_switch_on_tests_nothing(self):
        lab = FakeLab({"send": HANDED}, device={"telephony.registry": OUT})
        bench = self.bench(lab)
        bench.radio_proven = True

        bench.one_b5("flight mode")

        self.assertEqual("0 of 1 (did not finish)", self.row("B5 flight mode")[2])
        self.assertFalse(any("--es cmd send " in line for line in lab.shells))

    def test_nothing_is_done_on_a_phone(self):
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(2, send.main(["--serial", "R5CT123456X", "--report", str(self.path), "B1"]))

    def dialer(self, installed=True, stays_on=False):
        """A fake with the dialer on it, and the device's record of whether it is off."""
        lab = FakeLab({"send": HANDED + [sent(1)]}, radio=1)
        off = []

        def runner(args, timeout=None):
            command = args[-1]
            answer = lab(args, timeout)
            if command.startswith("pm disable-user") and not stays_on:
                off.append(True)
            if command.startswith("pm enable"):
                off.clear()
            if command.startswith("pm list packages"):
                listed = installed and ("-d" not in command or off)
                return "package:com.android.dialer\n" if listed else ""
            return answer

        return lab, runner

    def main(self, runner, *words):
        device = labkit.Device("emulator-5554", runner=runner)
        arguments = ["--serial", "emulator-5554", "--report", str(self.path), "--runs", "1", *words]
        with mock.patch.object(send.labkit, "Device", return_value=device):
            with contextlib.redirect_stderr(io.StringIO()), contextlib.redirect_stdout(io.StringIO()):
                return send.main(arguments)

    def switches(self, lab):
        return [line.split()[1] for line in lab.shells if line.startswith(("pm disable-user", "pm enable"))]

    def test_the_dialer_is_off_while_the_radio_is_counted_and_on_again_after(self):
        lab, runner = self.dialer()
        with mock.patch.object(send.Bench, "b1", lambda bench: self.assertEqual(["disable-user"], self.switches(lab))):
            self.assertEqual(0, self.main(runner, "B1"))

        self.assertEqual(["disable-user", "enable"], self.switches(lab))
        self.assertIn("pm disable-user --user 0 com.android.dialer", lab.shells)

    def test_the_dialer_is_switched_on_again_when_an_experiment_fails(self):
        lab, runner = self.dialer()
        with mock.patch.object(send.Bench, "b1", side_effect=send.Stop("x")):
            self.assertEqual(3, self.main(runner, "B1"))

        self.assertEqual(["disable-user", "enable"], self.switches(lab))

    def test_a_dialer_that_stays_on_stops_the_script(self):
        lab, runner = self.dialer(stays_on=True)
        with mock.patch.object(send.Bench, "b1") as b1:
            self.assertEqual(3, self.main(runner, "B1"))

        b1.assert_not_called()
        self.assertEqual(["disable-user", "enable"], self.switches(lab))

    def test_no_dialer_is_no_reason_to_stop(self):
        lab, runner = self.dialer(installed=False)
        with mock.patch.object(send.Bench, "b1") as b1:
            self.assertEqual(0, self.main(runner, "B1"))

        b1.assert_called_once()
        self.assertEqual([], self.switches(lab))

    def test_the_call_screen_is_there_for_a_quick_reply(self):
        lab, runner = self.dialer()
        seen = []
        with mock.patch.object(send.Bench, "b9", lambda bench, quick: seen.append(self.switches(lab))):
            self.assertEqual(0, self.main(runner, "--quick-reply", "B9"))
            self.assertEqual([[]], seen)
            with mock.patch.object(send.Bench, "b1"):
                self.assertEqual(0, self.main(runner, "--quick-reply", "B9", "B1"))

        self.assertEqual(["disable-user", "enable"], seen[1])

    def test_the_dialer_is_checked_again_after_a_restart(self):
        lab = FakeLab({"send": HANDED + [KILLED], "send-state": shown("UNKNOWN")}, radio=3)
        bench = self.bench(lab)
        bench.radio_proven = True
        bench.dialer_disabled = True
        boots = iter(["a\n", "a\n", "b\n", "b\n"])

        def runner(args, timeout=None):
            if send.BOOT_ID in args[-1]:
                return next(boots, "b\n")
            if "sys.boot_completed" in args[-1]:
                return "1\n"
            return lab(args, timeout)  # The list of disabled packages comes back empty.

        bench.device = labkit.Device("emulator-5554", runner=runner)

        with self.assertRaisesRegex(send.Stop, "dialer"):
            bench.one_b2("reboot")

        self.assertIn("pm list packages -d com.android.dialer", lab.shells[lab.shells.index("reboot") :])

    def test_a_voicemail_activation_in_the_log_means_the_run_did_not_finish(self):
        activating = "D OmtpVvmCarrierCfgHlpr: OmtpEvent:CONFIG_ACTIVATING\n"
        lab = FakeLab({"send": HANDED + [sent(1)]}, radio=1, device={"logcat -b main -d": activating})
        bench = self.bench(lab)
        bench.radio_proven = True

        bench.one_b1(hindi=False, parts=1)

        self.assertEqual("0 of 1 (did not finish)", self.row("B1 English, 1 part(s)")[2])
        self.assertIn("logcat -b main -c", lab.shells)
        self.assertIn("voicemail guard", "\n".join(self.said))

    def test_more_on_the_radio_than_was_handed_over_stays_a_surplus(self):
        for experiment, name in (
            (lambda bench: bench.one_b1(hindi=False, parts=1), "B1 English, 1 part(s)"),
            (lambda bench: bench.one_b4(1), "B4 reports asked for, 1 part(s)"),
        ):
            self.said.clear()
            bench = self.bench(FakeLab({"send": HANDED + [sent(1)]}, radio=2))
            bench.radio_proven = True

            experiment(bench)

            self.assertEqual(["1 of 1", "0"], self.row(name)[2:4])
            self.assertIn("count guard: 2 radio sends for 1 handed-over parts", "\n".join(self.said))
            self.assertNotIn("voicemail guard", "\n".join(self.said))


if __name__ == "__main__":
    unittest.main()
