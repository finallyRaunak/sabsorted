#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for nav.py. A stand-in runner plays the device and the app."""

import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import labkit  # noqa: E402
import nav  # noqa: E402


class FakeApp:
    """Plays the three screens, the process and the few adb commands nav.py uses."""

    def __init__(self, api=37, survives_kill=False, loses_drafts=False, loses_stack=False, broken=None):
        self.api = api
        # One thing that goes wrong on the device rather than in the app.
        self.broken = broken
        self.alert = None
        self.shade = False
        self.recents = False
        self.killed = False
        self.adj_reads = 0
        self.survives_kill = survives_kill
        self.loses_drafts = loses_drafts
        self.loses_stack = loses_stack
        self.pid = None
        self.next_pid = 100
        self.stack = []
        self.drafts = {}
        self.own = {}
        self.switches = {"secure": False, "nopicture": False}
        self.focused = False
        self.foreground = False
        self.tags = []
        self.pulled = []
        self.calls = []

    def __call__(self, args, timeout=None):
        self.calls.append(args)
        if args[2:4] == ["emu", "avd"]:
            return "SabLab_37\nOK\n"
        if args[2] == "pull":
            self.pulled.append(Path(args[4]).name)
            Path(args[4]).write_bytes(b"png")
            return ""
        line = args[-1]
        if "ro.build.version.sdk" in line:
            if self.broken == "api times out":
                raise subprocess.TimeoutExpired(["adb", *args], 60)
            return "%d\n" % self.api
        if "--es cmd nav-alert" in line:
            ids = dict(re.findall(r"--ei (\w+) (\d+)", line))
            self.alert = (int(ids["chat"]), int(ids["message"]))
        elif line == "cmd statusbar expand-notifications":
            self.shade = True
        elif line == "cmd statusbar collapse":
            self.shade = False
        elif line == "dumpsys notification":
            record = "    NotificationRecord(0x1: pkg=com.itoolverse.sabsorted user=0 id=1 tag=null importance=3 key=x)\n"
            return "  Notification List:\n" + (record if self.alert else "")
        elif "mCurrentFocus" in line:
            where = "com.android.launcher3/.Launcher" if self.recents else "com.itoolverse.sabsorted/.lab.nav.X"
            return "  mCurrentFocus=Window{1 u0 %s}\n" % where
        if line.startswith("am force-stop"):
            self.alert = None
            self.pid, self.stack, self.drafts, self.own, self.focused = None, [], {}, {}, False
        elif line.startswith("am start"):
            self._start(line)
        elif "oom_score_adj" in line:
            if self.foreground or self.broken == "never leaves the front":
                return "0\n"
            # Behind the home screen only after a while, as on a slow image.
            self.adj_reads += 1
            return "700\n" if self.adj_reads > 3 else "200\n"
        elif line.startswith("run-as com.itoolverse.sabsorted kill -9"):
            assert line.split()[-1] == str(self.pid)
            if not self.survives_kill:
                self.pid, self.focused = None, False
        elif line.startswith("am kill"):
            if self.broken == "kill times out":
                raise subprocess.TimeoutExpired(["adb", *args], 60)
            self.killed = True
            cached = self.adj_reads > 3
            if not self.survives_kill and self.broken != "am kill does nothing" and not self.foreground and cached:
                self.pid, self.focused = None, False
        elif line.startswith("pidof"):
            return "%d\n" % self.pid if self.pid else ""
        elif line == "input keyevent KEYCODE_HOME":
            self.adj_reads = 0
            self.foreground, self.recents = False, False
        elif line == "input keyevent KEYCODE_APP_SWITCH":
            self.recents = self.broken != "recents do not open"
        elif line == "input keyevent KEYCODE_BACK":
            if self.focused:
                self.focused = False
            else:
                self._pop()
        elif line.startswith("input tap"):
            x, y = map(int, line.split()[2:])
            self._tap(self.tags[y // 10])
        elif line.startswith("input text"):
            assert self.focused
            if self.broken == "typing is ignored":
                return ""
            chat = self.stack[-1][1]
            self.drafts[chat] = self.drafts.get(chat, "") + line.split()[2]
            self.own[chat] = len(self.drafts[chat])
        elif "mInputShown" in line:
            return "mInputShown=%s\n" % ("true" if self.focused else "false")
        elif "uiautomator dump" in line:
            return self._dump()
        return ""

    def _start(self, line):
        self._open(dict(re.findall(r"--el (\w+) (-?\d+)", line)), "-f 0x10008000" in line)

    def _open(self, ids, clean):
        link = None
        if ids:
            link = [("list",), ("chat", int(ids["chat"]))]
            if "message" in ids:
                link.append(("message", int(ids["chat"]), int(ids["message"])))
        if clean or not self.stack:
            self.stack = link or [("list",)]
        elif self.pid is None and self.loses_stack:
            self.stack = [("list",)]
        if self.pid is None:
            self.pid, self.next_pid = self.next_pid, self.next_pid + 1
            if self.loses_drafts and not clean:
                self.drafts = {}
        if link and not clean:
            for key in self.stack:
                if key[0] == "chat" and key not in link:
                    self.own.pop(key[1], None)
            self.stack = link
        self.foreground = True

    def _pop(self):
        key = self.stack.pop()
        if key[0] == "chat":
            self.own.pop(key[1], None)

    def _tap(self, tag):
        if tag == "alert":
            self.shade = False
            self._open({"chat": self.alert[0], "message": self.alert[1]}, False)
            return
        if tag == "lab_nav_chat_input_field":
            self.focused = True
            return
        self.focused = False
        chat = re.fullmatch(r"lab_nav_list_chat_(\d+)_button", tag)
        message = re.fullmatch(r"lab_nav_chat_message_(\d+)_button", tag)
        if chat:
            self.stack.append(("chat", int(chat.group(1))))
        elif message:
            self.stack.append(("message", self.stack[-1][1], int(message.group(1))))
        else:
            name = tag.split("_")[3]
            if self.broken != "the switch does not move":
                self.switches[name] = not self.switches[name]

    def _dump(self):
        if self.broken == "no dump after the kill" and self.killed:
            return ""
        if self.shade:
            self.tags = ["alert"]
            text = "SabSorted Lab %d/%d" % self.alert if self.alert else ""
            return '<hierarchy><node resource-id="android:id/title" text="%s" bounds="[0,0][10,10]" /></hierarchy>' % text
        if self.recents:
            card = "" if self.broken == "no card" else '<node resource-id="x:id/snapshot" content-desc="SabSorted" />'
            return '<hierarchy><node resource-id="x:id/overview_panel" />%s</hierarchy>' % card
        if not self.foreground or not self.pid:
            return "<hierarchy />"
        top = self.stack[-1]
        nodes = []
        if top[0] == "list":
            nodes.append(("lab_nav_list_title_text", "Chats", False))
            nodes += [("lab_nav_list_chat_%d_button" % n, "", False) for n in range(1, 6)]
            if self.broken != "no switch":
                nodes += [("lab_nav_list_%s_switch" % name, "", on) for name, on in self.switches.items()]
        elif top[0] == "chat":
            nodes.append(("lab_nav_chat_title_text", "Chat %d" % top[1], False))
            nodes += [("lab_nav_chat_message_%d_button" % n, "", False) for n in range(1, 4)]
            nodes.append(("lab_nav_chat_input_field", self.drafts.get(top[1], ""), False))
            nodes.append(("lab_nav_chat_typed_text", "Length: %d" % self.own.get(top[1], 0), False))
        else:
            nodes.append(("lab_nav_message_title_text", "Message %d in chat %d" % (top[2], top[1]), False))
        self.tags = [tag for tag, _, _ in nodes]
        xml = "".join(
            '<node resource-id="%s" text="%s" checked="%s" bounds="[0,%d][10,%d]" />'
            % (tag, text, str(on).lower(), i * 10, i * 10 + 10)
            for i, (tag, text, on) in enumerate(nodes)
        )
        return "<?xml version='1.0' ?><hierarchy>%s</hierarchy>" % xml


class NavTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.out = Path(folder.name)

    def run_nav(self, app, *steps):
        device = labkit.Device("emulator-5554", runner=app)
        lines = []
        ok = nav.run(device, self.out, list(steps), runs=1, say=lines.append, seconds=0.05, pause=lambda _: None)
        return ok, "\n".join(lines), (self.out / "nav.md").read_text() if (self.out / "nav.md").exists() else ""

    def test_the_screens_and_the_draft_come_back_after_the_process_ended(self):
        app = FakeApp()

        ok, said, report = self.run_nav(app, "death")

        self.assertTrue(ok, said)
        self.assertIn("| E1 back to the same screens | 37 | 1 of 1 | 1 | 100, 101, 0 |", report)
        self.assertIn("| E1 link while the process is ended | 37 | 1 of 1 | 1 |", report)
        self.assertIn("| E1 alert tapped while the process is ended | 37 | 1 of 1 | 1 |", report)
        self.assertNotIn(nav.TYPED, said + report)

    def test_the_link_sent_to_the_ended_process_is_shaped_as_an_alert_is(self):
        app = FakeApp()

        self.run_nav(app, "death")

        (sent,) = [call[-1] for call in app.calls if "--el chat 5" in call[-1]]
        self.assertIn("-f 0x34000000", sent)
        self.assertIn("-d sabsorted-lab://nav/5/2", sent)
        self.assertIn("-n com.itoolverse.sabsorted/.lab.nav.LabNavActivity", sent)

    def assert_unfinished(self, app, step="death"):
        ok, said, report = self.run_nav(app, step)
        self.assertFalse(ok)
        self.assertIn("did not finish", said)
        self.assertNotIn("failed at", said)
        self.assertNotIn("adb -s", said)
        self.assertNotIn("uiautomator", said)
        self.assertNotIn("1 of 1", report)

    def test_a_failure_before_the_process_ended_is_not_a_finished_run(self):
        self.assert_unfinished(FakeApp(broken="typing is ignored"))

    def test_a_screen_that_cannot_be_read_is_not_a_failure(self):
        self.assert_unfinished(FakeApp(broken="no dump after the kill"))

    def test_an_adb_that_times_out_is_not_a_failure(self):
        for broken in ("kill times out", "api times out"):
            self.assert_unfinished(FakeApp(broken=broken))

    def test_recents_that_did_not_open_or_show_no_card_give_no_picture(self):
        for broken in ("recents do not open", "no card"):
            app = FakeApp(broken=broken)

            self.assert_unfinished(app, "recents")

            self.assertEqual([], app.pulled)

    def test_the_same_process_is_not_a_finished_run(self):
        ok, said, report = self.run_nav(FakeApp(survives_kill=True), "death")

        self.assertFalse(ok)
        self.assertIn("did not finish", said)
        self.assertIn("0 of 1 (did not finish) | 0 |", report)
        self.assertNotIn("1 of 1", report)

    def test_a_lost_draft_fails(self):
        ok, said, report = self.run_nav(FakeApp(loses_drafts=True), "death")

        self.assertFalse(ok)
        self.assertIn("failed", said)
        self.assertIn("| E1 back to the same screens | 37 | 1 of 1 | 0 |", report)

    def test_a_lost_stack_fails(self):
        ok, _, report = self.run_nav(FakeApp(loses_stack=True), "death")

        self.assertFalse(ok)
        self.assertIn("| E1 back to the same screens | 37 | 1 of 1 | 0 |", report)

    def commands(self, app):
        return [call[-1] for call in app.calls]

    def test_am_kill_waits_until_the_process_is_behind_the_home_screen(self):
        app = FakeApp()

        ok, said, _ = self.run_nav(app, "death")

        self.assertTrue(ok, said)
        self.assertIn("ended by am kill (oom_score_adj 700)", said)
        self.assertFalse([line for line in self.commands(app) if "kill -9" in line])

    def test_where_am_kill_does_nothing_the_app_kills_its_own_process(self):
        app = FakeApp(broken="am kill does nothing")

        ok, said, _ = self.run_nav(app, "death")

        self.assertTrue(ok, said)
        self.assertIn("ended by kill -9 as the app (oom_score_adj 700)", said)
        lines = self.commands(app)
        for at, line in enumerate(lines):
            if line == "input keyevent KEYCODE_HOME":
                until_killed = lines[at : next(i for i in range(at, len(lines)) if "kill -9" in lines[i])]
                self.assertFalse([sent for sent in until_killed if "force-stop" in sent])

    def test_a_process_that_stays_in_front_is_not_killed(self):
        app = FakeApp(broken="never leaves the front")

        self.assert_unfinished(app)

        self.assertFalse([line for line in self.commands(app) if "kill -9" in line])

    def test_recents_says_in_words_what_was_missing(self):
        for broken, words in (
            ("no switch", "the secure switch is not on the list screen"),
            ("the switch does not move", "the secure switch did not turn on after a tap"),
        ):
            ok, said, _ = self.run_nav(FakeApp(api=26, broken=broken), "recents")

            self.assertFalse(ok)
            self.assertIn(words, said)
            self.assertNotIn("check 1", said)

    def test_recents_takes_a_picture_for_each_way_and_leaves_the_switches_off(self):
        app = FakeApp()

        ok, said, _ = self.run_nav(app, "recents")

        self.assertTrue(ok, said)
        names = ["nav-recents-%s-api37.png" % mode for mode in ("open", "secure", "nopicture")]
        self.assertEqual(names, app.pulled)
        self.assertEqual({"secure": False, "nopicture": False}, app.switches)

    def test_before_android_13_there_is_one_way_only(self):
        app = FakeApp(api=30)

        ok, _, _ = self.run_nav(app, "recents")

        self.assertTrue(ok)
        self.assertEqual(["nav-recents-open-api30.png", "nav-recents-secure-api30.png"], app.pulled)


if __name__ == "__main__":
    unittest.main()
