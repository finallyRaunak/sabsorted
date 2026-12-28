#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""The navigation experiment's steps that a device test cannot take.

  nav.py emulator-5554 --out DIR death     screens and typed text after the process was ended
  nav.py emulator-5554 --out DIR recents   pictures of the recent apps view, to look at

Results go to DIR/nav.md and pictures to DIR. A run counts only if the process was ended and its
id changed. A screen that cannot be read, or an adb that does not answer, is "did not finish" and
not a failure of the app. The checks read the screens by their test tags. Everything on them is
made up.
"""

import argparse
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ElementTree
from pathlib import Path

import labkit

ACTIVITY = labkit.PACKAGE + "/.lab.nav.LabNavActivity"
NEW_TASK = 0x10000000
CLEAR_TASK = 0x00008000
SINGLE_TOP = 0x20000000
CLEAR_TOP = 0x04000000
# The flags and the data of labNavIntent, which is what an alert holds.
AS_AN_ALERT = NEW_TASK | SINGLE_TOP | CLEAR_TOP
LINK = "sabsorted-lab://nav/%d/%d"
ALERT_TITLE = "SabSorted Lab %d/%d"
TYPED = "labdraft123"
DUMP = "/sdcard/lab_nav.xml"
PICTURE = "/sdcard/lab_nav.png"
TITLES = {name: "lab_nav_%s_title_text" % name for name in ("list", "chat", "message")}
INPUT = "lab_nav_chat_input_field"
OWN = "lab_nav_chat_typed_text"
# Ids that the recent apps views of the launcher and of older system interfaces use.
RECENTS_ID = re.compile(r":id/(overview_panel|recents_view|task_view\w*|snapshot|task_thumbnail)$")
RECENTS_WINDOW = re.compile(r"(?i)recents|launcher")
# oom_score_adj: from here up the app is the previous one or cached, which `am kill` may end.
BEHIND_HOME = 700
# Below this the app is in front or doing something the user sees, and must not be killed.
STILL_IN_USE = 500


class Failed(Exception):
    """The app did not show what it should."""


class DidNotFinish(Exception):
    """The run proves nothing either way."""


def numbers(text):
    return [int(number) for number in re.findall(r"\d+", text)]


class Screens:
    def __init__(self, device, seconds, pause, say):
        self.device = device
        # Set once the device has answered.
        self.api = 0
        self.seconds = seconds
        self.pause = pause
        self.say = say

    def adb(self, call, *args, **kwargs):
        """Runs a call on the device. One that does not answer says nothing about the app."""
        # The errors are not passed on: a time-out quotes the whole command line.
        try:
            return call(*args, **kwargs)
        except subprocess.TimeoutExpired:
            raise DidNotFinish("adb timed out") from None
        except labkit.LabError:
            raise DidNotFinish("adb failed") from None

    def shell(self, command):
        return self.adb(self.device.shell, command)

    def tree(self):
        """The attributes of every node on screen, or None when the screen could not be read."""
        script = "rm -f %s; uiautomator dump %s >/dev/null 2>&1; cat %s 2>/dev/null || true" % (DUMP, DUMP, DUMP)
        try:
            root = ElementTree.fromstring(self.shell(script))
        except (DidNotFinish, ElementTree.ParseError):
            return None
        return [node.attrib for node in root.iter("node")]

    def nodes(self):
        """The tagged nodes on screen, by tag, or None."""
        tree = self.tree()
        if tree is None:
            return None
        return {node["resource-id"]: node for node in tree if node.get("resource-id")}

    def wait(self, check, predicate, read=None):
        """Returns what was read once `predicate` holds for it.

        Raises Failed with the check's number, or DidNotFinish if the last reading gave nothing.
        """
        deadline = time.monotonic() + self.seconds
        while True:
            seen = (read or self.nodes)()
            if seen is not None and predicate(seen):
                return seen
            if time.monotonic() >= deadline:
                if seen is None:
                    raise DidNotFinish("the screen could not be read")
                raise Failed(check)
            self.pause(0.5)

    def on(self, check, screen, ids=None):
        """Waits for one screen alone, with these numbers in its title."""

        def there(nodes):
            shown = [name for name, tag in TITLES.items() if tag in nodes]
            return shown == [screen] and (ids is None or numbers(nodes[TITLES[screen]]["text"]) == ids)

        return self.wait(check, there)

    def tap(self, check, tag):
        self.tap_node(self.wait(check, lambda nodes: tag in nodes)[tag])

    def tap_node(self, node):
        left, top, right, bottom = numbers(node["bounds"])
        self.shell("input tap %d %d" % ((left + right) // 2, (top + bottom) // 2))

    def key(self, name):
        self.shell("input keyevent KEYCODE_" + name)

    def hide_keyboard(self):
        # Otherwise the next Back would only close it.
        if "mInputShown=true" in self.shell("dumpsys input_method | grep mInputShown || true"):
            self.key("BACK")
            self.pause(1)

    def back(self):
        self.hide_keyboard()
        self.key("BACK")

    def type(self, check):
        self.tap(check, INPUT)
        self.pause(1)
        self.shell("input text " + TYPED)
        self.wait(check, lambda nodes: nodes.get(INPUT, {}).get("text") == TYPED)
        self.hide_keyboard()

    def draft(self, check, own_length):
        """The chat shows the typed text, and its screen's own saved state holds `own_length`."""
        self.wait(
            check,
            lambda nodes: nodes.get(INPUT, {}).get("text") == TYPED
            and numbers(nodes.get(OWN, {}).get("text", "")) == [own_length],
        )

    def start(self, flags, data=None, **ids):
        extras = "".join(" --el %s %d" % item for item in ids.items())
        link = " -d " + data if data else ""
        self.shell("am start -f 0x%08x -n %s%s%s" % (flags, ACTIVITY, link, extras))

    def start_clean(self, **ids):
        self.adb(self.device.force_stop)
        self.start(NEW_TASK | CLEAR_TASK, **ids)

    def pid(self):
        return self.shell("pidof %s || true" % labkit.PACKAGE).strip()

    def adj(self, pid):
        """The oom_score_adj of a process, or None when it cannot be read."""
        value = self.shell("cat /proc/%s/oom_score_adj 2>/dev/null || true" % pid).strip()
        return int(value) if re.fullmatch(r"-?\d+", value) else None

    def end_process(self):
        """Home, then ends the process the way Android does when it wants the memory. Returns its id.

        `am kill` first. Where that does nothing, the app's own user sends SIGKILL. Never a force
        stop, which would take the task and the alerts with it.
        """
        before = self.pid()
        if not before.isdigit():
            raise DidNotFinish("no single process to end")
        self.key("HOME")
        adj = None
        for _ in range(60):  # 30 seconds: a slow image takes a while to move the app back.
            self.pause(0.5)
            adj = self.adj(before)
            if adj is not None and adj >= BEHIND_HOME:
                break
        for _ in range(5):
            self.shell("am kill " + labkit.PACKAGE)
            self.pause(1)
            if self.pid() != before:
                self.say("  process ended by am kill (oom_score_adj %s)" % adj)
                return int(before)
        adj = self.adj(before)
        if adj is not None and adj < STILL_IN_USE:
            raise DidNotFinish("the process is still in use (oom_score_adj %d)" % adj)
        self.shell("run-as %s kill -9 %s" % (labkit.PACKAGE, before))
        for _ in range(10):
            self.pause(0.5)
            if self.pid() != before:
                self.say("  process ended by kill -9 as the app (oom_score_adj %s)" % adj)
                return int(before)
        raise DidNotFinish("the process did not end")

    def new_pid(self, before):
        after = self.pid()
        if not after.isdigit() or int(after) == before:
            raise DidNotFinish("no new process")
        return int(after)


def same_screens(screens, pids):
    screens.start_clean(chat=3)
    screens.on(1, "chat", [3])
    screens.type(2)
    screens.tap(3, "lab_nav_chat_message_2_button")
    screens.on(3, "message", [2, 3])
    pids.append(screens.end_process())
    # Brings the same task to the front, as picking it in recents does.
    screens.start(NEW_TASK)
    screens.on(4, "message", [2, 3])
    pids.append(screens.new_pid(pids[0]))
    screens.back()
    screens.on(5, "chat", [3])
    screens.draft(6, len(TYPED))
    screens.back()
    screens.on(7, "list")


def typed_in_chat_3(screens):
    screens.start_clean(chat=3)
    screens.on(1, "chat", [3])
    screens.type(2)


def arrives_after_end(screens, pids):
    """What must follow a link to message 2 of chat 5 that found the process gone."""
    screens.on(3, "message", [2, 5])
    pids.append(screens.new_pid(pids[0]))
    screens.back()
    screens.on(4, "chat", [5])
    screens.back()
    screens.on(5, "list")
    screens.tap(6, "lab_nav_list_chat_3_button")
    screens.on(6, "chat", [3])
    # The draft box kept the text. What the replaced screen kept itself went with the screen.
    screens.draft(7, 0)


def link_after_end(screens, pids):
    typed_in_chat_3(screens)
    pids.append(screens.end_process())
    screens.start(AS_AN_ALERT, data=LINK % (5, 2), chat=5, message=2)
    arrives_after_end(screens, pids)


def alert_after_end(screens, pids):
    """The same with the app's own PendingIntent, held by the system while the process is gone."""
    typed_in_chat_3(screens)
    if screens.api >= 33:
        screens.shell("pm grant %s android.permission.POST_NOTIFICATIONS" % labkit.PACKAGE)
    screens.adb(screens.device.command, "nav-alert", chat=5, message=2)
    for _ in range(20):
        if screens.adb(screens.device.active_alerts):
            break
        screens.pause(0.5)
    else:
        raise DidNotFinish("no alert was posted")
    pids.append(screens.end_process())
    screens.shell("cmd statusbar expand-notifications")
    try:
        title = ALERT_TITLE % (5, 2)
        try:
            found = screens.wait(3, lambda tree: any(node.get("text") == title for node in tree), screens.tree)
        except Failed:
            raise DidNotFinish("the alert was not found in the shade") from None
        screens.tap_node(next(node for node in found if node.get("text") == title))
        arrives_after_end(screens, pids)
    finally:
        # Left open, the shade would cover the next run.
        screens.shell("cmd statusbar collapse")


def death(screens, out, runs, say):
    report = labkit.Report(out / "nav.md", screens.api)
    cases = (
        ("E1 back to the same screens", same_screens),
        ("E1 link while the process is ended", link_after_end),
        ("E1 alert tapped while the process is ended", alert_after_end),
    )
    ok = True
    for name, case in cases:
        with report.experiment(name, runs) as row:
            for number in range(1, runs + 1):
                say("%s: run %d of %d" % (name, number, runs))
                pids = []
                failed = 0
                try:
                    case(screens, pids)
                except Failed as error:
                    failed = error.args[0]
                    if not pids:
                        # The process was not ended, so this run has tried nothing of the question.
                        say("  did not finish: check %d, before the process was ended" % failed)
                        ok = False
                        continue
                    say("  failed at check %d" % failed)
                except DidNotFinish as error:
                    say("  did not finish: %s" % error)
                    ok = False
                    continue
                row.record(not failed, *(pids + [0])[:2], failed)
                ok = ok and not failed
    return ok


def step(words, call, *args):
    """A step on the way to a picture. If it does not happen, `words` say what was missing."""
    try:
        return call(*args)
    except Failed:
        raise DidNotFinish(words) from None


def set_switch(screens, name, wanted):
    tag = "lab_nav_list_%s_switch" % name
    missing = "the %s switch is not on the list screen" % name
    node = step(missing, screens.wait, 1, lambda nodes: tag in nodes)[tag]
    if (node.get("checked") == "true") == wanted:
        return
    screens.tap_node(node)
    last = dict(node)

    def turned(nodes):
        last.update(nodes.get(tag, {}))
        return (nodes.get(tag, {}).get("checked") == "true") == wanted

    try:
        screens.wait(1, turned)
    except Failed:
        seen = (name, "on" if wanted else "off", last.get("checkable"), last.get("checked"), last.get("bounds"))
        words = "the %s switch did not turn %s after a tap (checkable=%s, checked=%s, bounds %s)"
        raise DidNotFinish(words % seen) from None


def recents_opened(screens):
    """Waits for the recent apps view with a card of the Lab on it, or raises DidNotFinish."""
    deadline = time.monotonic() + screens.seconds
    while True:
        focus = screens.shell("dumpsys window | grep mCurrentFocus || true").strip()
        tree = screens.tree() or []
        ids = sorted({node["resource-id"] for node in tree if node.get("resource-id")})
        card = any(node.get(key, "").startswith("SabSorted") for node in tree for key in ("text", "content-desc"))
        window = RECENTS_WINDOW.search(focus) and labkit.PACKAGE not in focus
        if window and card and any(RECENTS_ID.search(name) for name in ids):
            return
        if time.monotonic() >= deadline:
            # Window names and view ids are the system's own, to tell how this image differs.
            seen = (focus, "a card" if card else "no card", " ".join(ids))
            raise DidNotFinish("recents not recognised: %s; %s; ids: %s" % seen)
        screens.pause(0.5)


def recents(screens, out, say):
    api = screens.api
    modes = ["open", "secure"] + (["nopicture"] if api >= 33 else [])
    ok = True
    for mode in modes:
        say("recents: " + mode)
        try:
            screens.start_clean()
            step("the list screen did not appear", screens.on, 1, "list")
            for switch in modes[1:]:
                set_switch(screens, switch, switch == mode)
            step("there was no button for chat 1", screens.tap, 2, "lab_nav_list_chat_1_button")
            step("chat 1 did not open", screens.on, 2, "chat", [1])
            screens.key("HOME")
            screens.pause(2)
            screens.key("APP_SWITCH")
            screens.pause(2)
            recents_opened(screens)
            screens.shell("screencap -p " + PICTURE)
            picture = out / ("nav-recents-%s-api%d.png" % (mode, api))
            screens.adb(screens.device._adb, "pull", PICTURE, str(picture))
            screens.key("HOME")
        except DidNotFinish as error:
            say("  did not finish: %s" % error)
            ok = False
    # Left on, a switch would follow the app into the next experiment.
    try:
        screens.start_clean()
        step("the list screen did not appear", screens.on, 1, "list")
        for switch in modes[1:]:
            set_switch(screens, switch, False)
    except DidNotFinish as error:
        say("  did not finish: the switches could not be turned off again: %s" % error)
        ok = False
    return ok


def run(device, out, steps, runs=1, say=print, seconds=15, pause=time.sleep):
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    screens = Screens(device, seconds, pause, say)
    try:
        screens.api = screens.adb(lambda: device.api)
    except DidNotFinish as error:
        say("did not finish: %s" % error)
        return False
    ok = True
    if "death" in steps:
        ok = death(screens, out, runs, say)
    if "recents" in steps:
        ok = recents(screens, out, say) and ok
    return ok


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("serial")
    parser.add_argument("steps", nargs="*", help="death, recents; both when none is named")
    parser.add_argument("--out", required=True, help="folder for nav.md and the pictures")
    parser.add_argument("--runs", type=int, default=1)
    args = parser.parse_args()
    unknown = set(args.steps) - {"death", "recents"}
    if unknown:
        parser.error("unknown step: " + ", ".join(sorted(unknown)))
    try:
        device = labkit.Device(args.serial)
    except labkit.Refused as error:
        sys.exit(str(error))
    except (labkit.LabError, subprocess.TimeoutExpired):
        sys.exit("did not finish: adb did not answer")
    ok = run(device, args.out, args.steps or ["death", "recents"], runs=args.runs)
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
