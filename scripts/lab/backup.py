#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""The backup experiments on test emulators that run a debug build.

    backup.py c1 --serial emulator-5554                  write with nobody using the app
    backup.py c2 --serial emulator-5554 --apk app.apk    find the file again after a reinstall
    backup.py c3 --from emulator-5554 --to emulator-5556 [--both]
    backup.py c4 --serial emulator-5554 [--heap-mb 96 128]

c2 uninstalls the app. c4 with --heap-mb needs a rooted emulator and restarts Android on it.
Rows of numbers go to the report file. The passphrase is made up.
"""

import argparse
import re
import shlex
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ElementTree
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import labkit  # noqa: E402

REPOSITORY = Path(__file__).resolve().parents[2]
PACKAGE = labkit.PACKAGE
PASSPHRASE = "made up passphrase"
FOLDER = "/sdcard/Documents/SabSorted"
UI_DUMP = "/sdcard/lab_ui.xml"
NAME = re.compile(r"sabsorted-backup-[^/]*\.ssbak")
ACTIVITY = PACKAGE + "/.lab.backup.LabRestoreActivity"
# The namespace is written "@name@" before the user up to Android 16, and "name:" on Android 17.
JOB = re.compile(
    r"JOB #?(?:@?([^@\s:]+)[@:])?u\d+a\d+/(\d+):.*?[\s@]" + re.escape(PACKAGE) + "/"
)
PICKER_PACKAGES = ("com.android.documentsui", "com.google.android.documentsui")
PICKER_BUTTONS = ("use this folder", "allow", "select")
# oom_score_adj: from here up the app is the previous one or cached, which `am kill` may end.
BEHIND_HOME = 700
# Below this the app is in front or doing something the user sees, and must not be killed.
STILL_IN_USE = 500

# The ids of the records, as in BackupCommands.kt.
MEDIA_STORE, PATH, TREE = 1, 2, 3
MILLIS, JAVA_PEAK, PSS_PEAK, HEAP_LIMIT, KEY_PRINT = 1, 2, 3, 4, 5
PICKED_FOLDER = 8
WRONG_PASSPHRASE = 5
WAYS = {MEDIA_STORE: "media store", PATH: "plain path", TREE: "picked folder"}

MANUAL_PICK = """Do this by hand on the emulator now:
  1. In the app "SabSorted Lab", on "Restore a backup", tap "Pick the backup folder" if no system screen is open.
  2. In the system screen open Documents, then SabSorted. If Documents is not listed, choose "Show internal storage"
     in the menu at the top right, then open the list at the top left and tap the device.
  3. Tap "Select" (Android 8) or "Use this folder", then "Allow" if asked."""


class DidNotFinish(Exception):
    """The run proves nothing either way."""


def say(text):
    print(text, flush=True)


def describe(problem):
    """Never the text of a TimeoutExpired: it holds the whole command line."""
    return "adb did not answer in time" if isinstance(problem, subprocess.TimeoutExpired) else str(problem)


def events(device):
    """The log, or nothing while adb cannot be reached."""
    try:
        return device.events()
    except (labkit.LabError, subprocess.TimeoutExpired):
        return []


def backup_events(device, after):
    return [event for event in events(device)[after:] if event.area == "BACKUP"]


def first(found, step):
    return next((event for event in found if event.step == step), None)


def command(device, name, **args):
    """Runs a Lab command and returns the backup records it added."""
    before = len(device.events())
    device.command(name, **args)
    return backup_events(device, before)


def prepare(device, grant=True):
    device.command("enable")
    if grant and device.api <= 28:
        for permission in ("READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE"):
            device.shell("pm grant %s android.permission.%s" % (PACKAGE, permission))


def backup_files(device):
    listing = device.shell("ls -1 %s 2>/dev/null || true" % FOLDER)
    return [line.strip() for line in listing.splitlines() if NAME.fullmatch(line.strip())]


def write(device):
    """A checked backup written now: (its name, message count, digest)."""
    old = set(backup_files(device))
    found = command(device, "backup_write", passphrase=PASSPHRASE)
    verified = first(found, "VERIFIED")
    new = sorted(set(backup_files(device)) - old)
    if not verified or len(new) != 1:
        error = first(found, "ERROR")
        raise labkit.LabError("No checked backup; error %s, new files %d" % (error and error.value, len(new)))
    return new[0], verified.id, verified.value


# --- C1: written with nobody there -------------------------------------------


def job_ids(dump):
    """(namespace, id) of the app's jobs in `dumpsys jobscheduler`."""
    return sorted({(match[0] or None, int(match[1])) for match in JOB.findall(dump)}, key=str)


def pid_of(device):
    return device.shell("pidof %s || true" % PACKAGE).strip()


def adj_of(device, pid):
    """The oom_score_adj of a process, or None when it cannot be read."""
    value = device.shell("cat /proc/%s/oom_score_adj 2>/dev/null || true" % pid).strip()
    return int(value) if re.fullmatch(r"-?\d+", value) else None


def end_process(device, pause):
    """Home, then ends the process the way Android does when it wants the memory. Returns its id.

    `am kill` first. Where that does nothing, as for a process that is not yet cached on Android 8,
    the app's own user sends SIGKILL. From Android 12 on only SIGKILL: Android 17 records `am kill` as
    a stop by the user, and WorkManager then queues the work again and drops the forced run.
    Never a force stop, which would cancel the queued job.
    """
    before = pid_of(device)
    if not before.isdigit():
        raise DidNotFinish("no single process to end")
    device.shell("input keyevent KEYCODE_HOME")
    adj = None
    for _ in range(60):  # 30 seconds: a slow image takes a while to move the app back.
        pause(0.5)
        adj = adj_of(device, before)
        if adj is not None and adj >= BEHIND_HOME:
            break
    for _ in range(5 if device.api < 31 else 0):
        device.shell("am kill " + PACKAGE)
        pause(1)
        if pid_of(device) != before:
            say("  process ended by am kill (oom_score_adj %s)" % adj)
            return int(before)
    adj = adj_of(device, before)
    if adj is not None and adj < STILL_IN_USE:
        raise DidNotFinish("the process is still in use (oom_score_adj %d)" % adj)
    device.shell("run-as %s kill -9 %s" % (PACKAGE, before))
    for _ in range(10):
        pause(0.5)
        if pid_of(device) != before:
            say("  process ended by kill -9 as the app (oom_score_adj %s)" % adj)
            return int(before)
    raise DidNotFinish("the process did not end")


def unattended_run(device, seconds, pause):
    old = set(backup_files(device))
    refused = first(command(device, "backup_schedule", passphrase=PASSPHRASE), "ERROR")
    if refused:
        raise labkit.LabError("Not scheduled, error %d" % refused.value)
    log = device.events()
    # The process that scheduled: the run has to be in another one.
    scheduler = log[-1].pid if log else 0
    before = len(log)
    ended_pid = end_process(device, pause)
    device.shell("input keyevent KEYCODE_SLEEP")
    try:
        jobs = device.wait_for(lambda: job_ids(device.shell("dumpsys jobscheduler")), seconds, 0.5)
        started = time.monotonic()
        for namespace, job in jobs:
            in_namespace = " -n " + namespace if namespace else ""
            device.shell("cmd jobscheduler run -f%s %s %d" % (in_namespace, PACKAGE, job))
        ended = device.wait_for(
            lambda: [e for e in backup_events(device, before) if e.step in ("VERIFIED", "ERROR")], seconds, 0.5
        )[0]
        millis = int((time.monotonic() - started) * 1000)
        new = set(backup_files(device)) - old
        if ended.pid in (scheduler, ended_pid):
            raise DidNotFinish("the work ran in the old process")
        passed = ended.step == "VERIFIED" and len(new) == 1
        messages = ended.id if ended.step == "VERIFIED" else 0
        error = ended.value if ended.step == "ERROR" else 0
        return passed, millis, messages, 1, error
    finally:
        device.shell("input keyevent KEYCODE_WAKEUP")


def c1(device, report, runs=3, seconds=60, pause=time.sleep):
    prepare(device)
    with labkit.Report(report, device.api).experiment("C1 unattended write (ms, messages, new process, error)", runs) as row:
        for run in range(1, runs + 1):
            try:
                passed, *numbers = unattended_run(device, seconds, pause)
            except (DidNotFinish, TimeoutError, labkit.LabError, subprocess.TimeoutExpired) as problem:
                say("C1 run %d did not finish: %s" % (run, describe(problem)))
                continue
            row.record(passed, *numbers)
            say("C1 run %d of %d: passed %d, %s" % (run, runs, passed, numbers))


# --- C2: found again after a reinstall ----------------------------------------


def by_way(found):
    """For each way: (files seen, (messages, digest) of the newest, error code)."""
    ways, way = {}, None
    for event in found:
        if event.step == "FOUND":
            way = event.id
            ways[way] = (event.value, None, None)
        elif event.step == "OPENED" and way in ways:
            ways[way] = (ways[way][0], (event.id, event.value), None)
        elif event.step == "ERROR":
            seen = ways[event.id][0] if event.id in ways else None
            ways[event.id] = (seen, None, event.value)
    return ways


def record_way(report, device, way, result, written, note=""):
    """A row for one way. With no result at all the row says that it did not finish."""
    name = "C2 %s%s (files or -1 could not look, messages, error)" % (WAYS[way], note)
    with labkit.Report(report, device.api).experiment(name, 1) as row:
        if result is None:
            say("%s: did not finish" % name)
            return
        seen, opened, error = result
        seen = -1 if seen is None else seen
        row.record(opened == written, seen, opened[0] if opened else 0, error or 0)
    files = "could not look" if seen < 0 else "files %d" % seen
    say("%s: %s, opened %s, error %s" % (name, files, opened is not None, error))


def find_without_picking(device, report, written, note=""):
    ways = by_way(command(device, "backup_find", passphrase=PASSPHRASE))
    for way in (MEDIA_STORE, PATH):
        record_way(report, device, way, ways.get(way), written, note)


def screen_nodes(xml):
    """The nodes of a UI dump, each with the resource ids of what holds it. Nothing for no dump."""
    try:
        root = ElementTree.fromstring(xml)
    except ElementTree.ParseError:
        return []
    found = []

    def walk(element, inside):
        if element.tag == "node":
            found.append((element.attrib, inside))
            inside = inside + (element.get("resource-id", "").rsplit("/", 1)[-1],)
        for child in element:
            walk(child, inside)

    walk(root, ())
    return found


class Picker:
    """What is known of the system picker while it is driven."""

    def __init__(self, storage_names=("Internal storage",)):
        self.storage_names = storage_names
        self.storage_shown = False


def middle(node):
    left, top, right, bottom = map(int, re.findall(r"\d+", node["bounds"]))
    return "tap", (left + right) // 2, (top + bottom) // 2


def next_step(xml, picker):
    """("tap", x, y), ("back",) or None: the next move towards Documents/SabSorted and its choice.

    Android 9 and later open where they are told to and only need the button. Android 8 may open at
    Recent, where nothing can be chosen, with the internal storage hidden behind the menu. The ids
    and words are those of AOSP's DocumentsUI, 8.0 and 8.1.
    """
    nodes = screen_nodes(xml)
    rows = {node.get("text"): node for node, inside in nodes if "dir_list" in inside and node.get("text")}
    for folder in ("SabSorted", "Documents"):
        # Before the button: it would also choose the folder above.
        if folder in rows:
            return middle(rows[folder])

    def with_(key, *values):
        wanted = [value.lower() for value in values]
        return next(
            (node for node, _ in nodes if node.get(key, "").lower() in wanted and node.get("enabled") != "false"), None
        )

    button = with_("text", *PICKER_BUTTONS)
    if button:
        return middle(button)
    show = with_("text", "Show internal storage")
    if show:
        picker.storage_shown = True
        return middle(show)
    if with_("text", "Hide internal storage"):
        picker.storage_shown = True
        return ("back",)
    if any("roots_list" in inside for _, inside in nodes):
        for node, inside in nodes:
            if "roots_list" in inside and node.get("text") in picker.storage_names:
                return middle(node)
        return None if picker.storage_shown else ("back",)
    opener = with_("content-desc", "Show roots" if picker.storage_shown else "More options")
    return middle(opener) if opener else None


def describe_screen(xml):
    """The controls of a screen without their text. Descriptions only of the system picker's own."""
    lines = []
    for node, _ in screen_nodes(xml):
        line = "  %s class=%s clickable=%s enabled=%s package=%s" % (
            node.get("resource-id") or "-",
            node.get("class"),
            node.get("clickable"),
            node.get("enabled"),
            node.get("package"),
        )
        if node.get("package") in PICKER_PACKAGES and node.get("content-desc"):
            line += " desc=" + node["content-desc"]
        lines.append(line)
    return lines


def picked_folder(found):
    """1 Documents, 2 Documents/SabSorted, 0 another folder, None when nothing was picked."""
    return next((e.value for e in found if e.step == "RESULT" and e.id == PICKED_FOLDER), None)


def pick_folder(device, seconds, by_hand):
    """Picks the folder in the system screen and returns the records, or None if nobody did."""
    before = len(device.events())
    device.shell("input keyevent KEYCODE_WAKEUP")
    device.shell("wm dismiss-keyguard")
    start = ["am", "start", "-n", ACTIVITY, "--es", "passphrase", PASSPHRASE, "--es", "pick", "folder"]
    try:
        started = "Error" not in device.shell(shlex.join(start))
    except labkit.LabError:
        started = False
    if not started:
        say("The restore screen did not start. Is LabRestoreActivity declared in the debug manifest?")
        return None

    def ended():
        found = backup_events(device, before)
        done = any(e.step == "OPENED" or (e.step == "ERROR" and e.id == TREE) for e in found)
        done = done or picked_folder(found) == 0
        return found if done or any(e.step == "FOUND" and e.value == 0 for e in found) else None

    # The internal storage is listed under the device's name.
    picker = Picker((device.shell("settings get global device_name").strip(), "Internal storage"))
    last_screen = [""]

    def step_or_ended():
        found = ended()
        if found:
            return found
        try:
            dump = "rm -f %s; uiautomator dump %s >/dev/null 2>&1; cat %s 2>/dev/null || true" % ((UI_DUMP,) * 3)
            xml = device.shell(dump)
            if screen_nodes(xml):
                last_screen[0] = xml
            step = next_step(xml, picker)
            if step == ("back",):
                device.shell("input keyevent KEYCODE_BACK")
            elif step:
                device.shell("input tap %d %d" % step[1:])
        except (labkit.LabError, subprocess.TimeoutExpired):
            pass  # The screen is changing.
        return ended()

    try:
        return device.wait_for(step_or_ended, seconds, 1)
    except TimeoutError:
        lines = describe_screen(last_screen[0])
        if lines:
            say("The folder was not chosen. The last screen read, without its text:")
            say("\n".join(lines))
        else:
            say("No screen could be read.")
        say(MANUAL_PICK)
    try:
        return device.wait_for(ended, by_hand, 2)
    except TimeoutError:
        say("Nobody picked the folder: did not finish.")
        return None


def c2(device, report, apk, seconds=40, by_hand=180):
    prepare(device)
    _, messages, digest = write(device)
    written = (messages, digest)
    say("C2: written and checked, %d messages. Uninstalling." % messages)
    device._adb("uninstall", PACKAGE, timeout=120)
    device._adb("install", str(apk), timeout=300)
    old = device.api <= 28
    prepare(device, grant=False)
    if old:
        find_without_picking(device, report, written, ", no permission yet")
        prepare(device)
    find_without_picking(device, report, written)

    found = pick_folder(device, seconds, by_hand)
    result = None
    if found is not None and picked_folder(found) in (1, 2):
        result = by_way(found).get(TREE)
    elif found is not None:
        say("The picker opened another folder, so this says nothing about finding the file.")
    record_way(report, device, TREE, result, written)


# --- C3: opened on another emulator -------------------------------------------


def c3(source, target, report, out):
    out = Path(out).resolve()
    if out.is_relative_to(REPOSITORY):
        raise ValueError("The backup file is kept outside the repository")
    out.mkdir(parents=True, exist_ok=True)
    prepare(source)
    prepare(target)
    name = "C3 from API %d (written messages, digest, opened messages, digest, wrong passphrase error)" % source.api
    with labkit.Report(report, target.api).experiment(name, 1) as row:
        try:
            file, messages, digest = write(source)
            source._adb("pull", "%s/%s" % (FOLDER, file), str(out / file), timeout=300)
            staged = "/data/local/tmp/lab_restore.ssbak"
            target._adb("push", str(out / file), staged, timeout=300)
            # The app cannot read the staging folder; the shell pipes the file into its own.
            into = shlex.quote("mkdir -p files/lab && cat > files/lab/restore.ssbak")
            target.shell("cat %s | run-as %s sh -c %s" % (staged, PACKAGE, into), timeout=300)
            target.shell("rm " + staged)
            found = command(target, "backup_open", passphrase=PASSPHRASE)
            opened = first(found, "OPENED")
            refused = first(command(target, "backup_open", passphrase="a wrong passphrase"), "ERROR")
        except (TimeoutError, labkit.LabError, subprocess.TimeoutExpired) as problem:
            say("C3 did not finish: %s" % describe(problem))
            return
        got = (opened.id, opened.value) if opened else (0, 0)
        wrong = refused.value if refused else 0
        passed = got == (messages, digest) and wrong == WRONG_PASSPHRASE
        row.record(passed, messages, digest, *got, wrong)
        say("C3: equal %s, wrong passphrase error %d" % (got == (messages, digest), wrong))


# --- C4: the cost of the key --------------------------------------------------


def restart_android(device):
    device.shell("setprop sys.boot_completed 0")
    device.shell("stop")
    device.shell("start")

    def booted():
        try:
            return device.shell("getprop sys.boot_completed", timeout=10).strip() == "1"
        except (labkit.LabError, subprocess.TimeoutExpired):
            return False

    device.wait_for(booted, 180, 1)


def set_heap(device, value):
    device.shell("setprop dalvik.vm.heapgrowthlimit " + shlex.quote(value))
    restart_android(device)


def time_keys(device, report, label, runs, limit_kib=None):
    """With a set limit a run passes only if the app logged exactly that limit."""
    name = "C4 key, %s (ms, java peak KiB, PSS peak KiB, heap limit KiB, key print, error)" % label
    with labkit.Report(report, device.api).experiment(name, runs) as row:
        for run in range(1, runs + 1):
            try:
                device.force_stop()
                found = command(device, "backup_timing")
            except (labkit.LabError, subprocess.TimeoutExpired) as problem:
                say("C4 run %d did not finish: %s" % (run, describe(problem)))
                continue
            values = {e.id: e.value for e in found if e.step == "RESULT"}
            error = first(found, "ERROR")
            if KEY_PRINT not in values and not error:
                say("C4 run %d did not finish: no result, the process may have died" % run)
                continue
            numbers = [values.get(i, 0) for i in (MILLIS, JAVA_PEAK, PSS_PEAK, HEAP_LIMIT, KEY_PRINT)]
            real = limit_kib is None or values.get(HEAP_LIMIT) == limit_kib
            if not real:
                say("C4: the app logged another heap limit than the one set")
            row.record(KEY_PRINT in values and real, *numbers, error.value if error else 0)
            say("C4 %s run %d of %d: %s, error %s" % (label, run, runs, numbers, error and error.value))


def c4(device, report, runs=3, heaps=()):
    prepare(device)
    time_keys(device, report, "heap default", runs)
    if not heaps:
        return
    device._adb("root")
    device._adb("wait-for-device")
    original = device.shell("getprop dalvik.vm.heapgrowthlimit").strip()
    try:
        for heap in heaps:
            say("C4: restarting Android with a heap limit of %d MB" % heap)
            set_heap(device, "%dm" % heap)
            time_keys(device, report, "heap limit set to %d MB" % heap, runs, heap * 1024)
    finally:
        set_heap(device, original)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("experiment", choices=("c1", "c2", "c3", "c4"))
    parser.add_argument("--serial")
    parser.add_argument("--from", dest="source")
    parser.add_argument("--to", dest="target")
    parser.add_argument("--both", action="store_true", help="c3 in both directions")
    parser.add_argument("--apk", type=Path)
    parser.add_argument("--out", type=Path, help="c3: where the file is pulled to, outside the repository")
    parser.add_argument("--runs", type=int, default=3)
    parser.add_argument("--heap-mb", type=int, nargs="+", default=[])
    parser.add_argument("--report", type=Path, default=REPOSITORY / "local-output" / "backup-results.md")
    args = parser.parse_args(argv)
    try:
        run(parser, args)
    except (TimeoutError, labkit.LabError, subprocess.TimeoutExpired) as problem:
        # No traceback: one of a TimeoutExpired would show the command line.
        raise SystemExit("%s: did not finish" % describe(problem)) from None


def run(parser, args):
    args.report.parent.mkdir(parents=True, exist_ok=True)

    if args.experiment == "c3":
        if not (args.source and args.target):
            parser.error("c3 needs --from and --to")
        source, target = labkit.Device(args.source), labkit.Device(args.target)
        out = args.out or Path(tempfile.mkdtemp(prefix="sablab-backup-"))
        c3(source, target, args.report, out)
        if args.both:
            c3(target, source, args.report, out)
    else:
        if not args.serial:
            parser.error("--serial is needed")
        device = labkit.Device(args.serial)
        if args.experiment == "c1":
            c1(device, args.report, args.runs)
        elif args.experiment == "c2":
            if not (args.apk and args.apk.is_file()):
                parser.error("c2 needs --apk with the debug APK")
            c2(device, args.report, args.apk.resolve())
        else:
            c4(device, args.report, args.runs, args.heap_mb)
    say("Report: %s" % args.report)


if __name__ == "__main__":
    main()
