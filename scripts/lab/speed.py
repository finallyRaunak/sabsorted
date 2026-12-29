#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Measures how long an incoming SMS waits until it is saved and until its alert shows, on a test
emulator with the Lab set up as the SMS app.

Cold: the app's process is ended, and seen to be gone, before each send. Warm: it is running and
has handled a delivery before. Messages with a code and without are measured apart. One message is
sent at a time, and every send ends in exactly one result file, also when nothing arrives. A second
start with the same folder goes on where the first stopped.

The hand-over time is Android's own line in the radio log, else the time the delivery broadcast was
enqueued. "Saved" is when the Lab's insert returned, "alert" is when the Lab saw Android list its
notification. All three are on the emulator's wall clock. Times from the two hand-over sources are
never pooled. A folder holds one run: one emulator, one build and one set of settings. Output is
numbers only.
"""

import argparse
import json
import math
import os
import random
import re
import shlex
import statistics
import subprocess
import sys
import time
from collections import namedtuple
from datetime import datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import labkit  # noqa: E402
from labkit import PACKAGE, Event, LabError  # noqa: E402,F401 (the tests build events)

SENDER = "+915550000017"
# Words Android writes to the radio log as it hands a delivery to the SMS app. Seen on Android 11;
# add here what another version writes. The line must name the app.
RADIO_PATTERNS = (
    r"Delivering SMS to:?\s+" + re.escape(PACKAGE) + r"\b",
    r"Delivering .{0,40}?SMS.{0,80}?" + re.escape(PACKAGE) + r"\b",
)
DELIVER_ACTION = "android.provider.Telephony.SMS_DELIVER"

LOAD_LIMIT = 4.0
# The app groups alerts from 40 on, which is another path.
CLEAR_AT = 20
JUMP_MILLIS = 50
EARLY_MILLIS = 20
MEMORY_SAMPLES = 10
MEMORY_LIMIT_MIB = 60
MEDIAN_LIMIT_MILLIS = 500
P95_LIMIT_MILLIS = 2000
MOST_MISSING_IN_A_ROW = 5
# The least number of finished deliveries of a series that can pass. Fewer make a trial.
LEAST_FOR_PASS = 100
# The values of a PROCESS_START line.
STARTED_BY_DELIVERY = 1
STARTED_BY_COMMAND = 4

SERIES = (("cold", "code"), ("cold", "plain"), ("warm", "code"), ("warm", "plain"))
SOURCES = {"radio": "radio log", "queue": "broadcast queue"}

MISSING = ("not_saved", "no_alert")
# Saved and alerted, and it counts: the last two are real deliveries that took another way.
FINISHED = ("ok", "saved_late", "process_changed")
# Spoiled by the test itself, not by the app: counted, and another is sent in its place.
DISCARDED = ("clock_jump", "not_cold", "not_warm", "interrupted")
NAMES = {
    "not_saved": "not saved",
    "no_alert": "no alert",
    "double": "double",
    "no_handover": "no hand-over time",
    "unpaired": "more than one hand-over",
    "wrong_order": "wrong order",
    "clock_jump": "clock jump",
    "not_cold": "not cold",
    "not_warm": "not warm",
    "interrupted": "interrupted",
    "saved_late": "saved by the second broadcast",
    "process_changed": "process changed after the check",
}
MEASURES = (
    ("entry_ms", "hand-over to onReceive"),
    ("saved_ms", "hand-over to saved"),
    ("alert_ms", "hand-over to alert"),
)

# uptime and wall are in milliseconds, read in one go; pid is None when the app has no process.
Probe = namedtuple("Probe", "uptime wall zone pid")


class Stop(Exception):
    """The run cannot go on."""


# --- What the device says ---


def parse_probe(text):
    lines = text.split()
    # uptime idle, seconds.nanos zone, uptime idle, then the pid if there is one.
    seconds, fraction = lines[2].split(".")
    wall = int(seconds) * 1000 + int(fraction[:3])
    uptime = round((float(lines[0]) + float(lines[4])) * 500)
    return Probe(uptime, wall, lines[3], int(lines[6]) if len(lines) > 6 else None)


def parse_radio(text):
    times = []
    for line in text.splitlines():
        stamp = re.match(r"\s*(\d+)\.(\d{3})", line)
        if stamp and any(re.search(pattern, line) for pattern in RADIO_PATTERNS):
            times.append(int(stamp.group(1)) * 1000 + int(stamp.group(2)))
    return times


def parse_queue(text, zone):
    """The enqueue times of our delivery broadcasts in `dumpsys activity broadcasts`.

    A time without milliseconds (as older versions print it) is too coarse and is not used.
    """
    times = set()
    for block in text.split("BroadcastRecord{")[1:]:
        stamp = re.search(r"enqueueClockTime=(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})", block)
        if stamp and DELIVER_ACTION in block and PACKAGE in block:
            moment = datetime.strptime(stamp.group(1) + zone, "%Y-%m-%d %H:%M:%S.%f%z")
            times.add(round(moment.timestamp() * 1000))
    return sorted(times)


def parse_pss(text):
    """Total PSS in KB, or None."""
    match = re.search(r"TOTAL PSS:\s+(\d+)", text) or re.search(r"^\s*TOTAL\s+(\d+)", text, re.MULTILINE)
    return int(match.group(1)) if match else None


# --- Pairing ---


def since(events, probe):
    """The records written after the probe, by the clock that cannot jump."""
    return [event for event in events if event.elapsed_nanos / 1e6 >= probe.uptime - EARLY_MILLIS]


def classify(mode, before, after, rows, events, radio, queue):
    """The one result of one delivery. `rows` are the store's ids that hold its number."""
    events = since(events, before)
    result = {"rows": rows}
    offsets = [before.wall - before.uptime, after.wall - after.uptime]
    offsets += [event.wall_millis - event.elapsed_nanos / 1e6 for event in events]
    jumped = max(offsets) - min(offsets) > JUMP_MILLIS

    def lines(step, record_id):
        return [event for event in events if event.step == step and event.id == record_id]

    saved = [event for row in rows for event in lines("SAVED", row)]
    alerted = [event for row in rows for event in lines("ALERTED", row)]

    received = None
    if saved:
        # RECEIVED is written as soon as the insert returns, so it is the nearer time of the save.
        earlier = [
            event for event in events
            if event.step == "RECEIVED" and event.pid == saved[0].pid and event.elapsed_nanos <= saved[0].elapsed_nanos
        ]
        received = earlier[-1] if earlier else None
    stored = received or (saved[0] if saved else None)

    handover = source = None
    unpaired = False
    last = stored.wall_millis + 2 if stored else after.wall
    for name, times in (("radio", radio), ("queue", queue)):
        inside = [moment for moment in times if before.wall - EARLY_MILLIS <= moment <= last]
        if inside:
            unpaired = len(inside) > 1
            if not unpaired:
                handover, source = inside[0], name
            break

    # The delivery died before its save and SMS_RECEIVED saved it: the line names the arrival.
    late = bool(saved) and any(
        event.step == "SAVED_LATE" and event.pid == saved[0].pid and (received is None or event.id == received.id)
        for event in events
    )
    # "Not cold" and "not warm": wrong before the send, or spoiled by a command of the script.
    state = None
    changed = False
    if saved:
        starts = [e.value for e in events if e.step == "PROCESS_START" and e.pid == saved[0].pid]
        if mode == "cold":
            state = "not_cold" if before.pid is not None or STARTED_BY_COMMAND in starts else None
            changed = STARTED_BY_DELIVERY not in starts
        else:
            state = "not_warm" if before.pid is None else None
            changed = before.pid != saved[0].pid

    times = {}
    if saved and handover is not None:
        times["saved_ms"] = stored.wall_millis - handover
        if received:
            times["entry_ms"] = received.wall_millis - saved[0].value / 1000 - handover
        if alerted:
            times["alert_ms"] = alerted[0].wall_millis - handover
    # The alert comes after the save, by either clock. Two milliseconds are rounding.
    backwards = any(value < -2 for value in times.values()) or (
        saved and alerted and (
            alerted[0].elapsed_nanos < saved[0].elapsed_nanos or alerted[0].wall_millis < stored.wall_millis - 2
        )
    )

    # A loss is named first, so that nothing else can hide it.
    if not saved:
        status = "not_saved"
    elif not alerted:
        status = "no_alert"
    elif len(rows) > 1 or len(saved) > 1 or len(alerted) > 1:
        status = "double"
    elif late:
        status = "saved_late"  # Ahead of the spoiled ones: it is never replaced.
    elif jumped:
        status = "clock_jump"
    elif state:
        status = state
    elif unpaired:
        status = "unpaired"
    elif handover is None:
        status = "no_handover"
    elif backwards:
        status = "wrong_order"
    elif changed:
        status = "process_changed"
    else:
        status = "ok"

    result["status"] = status
    if status == "not_saved" and handover is not None:
        result["handed"] = True  # Android handed it over, so the loss is not the emulator's console.
    timed = not (jumped or state or backwards or len(rows) > 1)
    if status in FINISHED + ("no_alert",) and timed and times:
        result.update(times, source=source)
    return result


# --- Numbers ---


def percentile(values, percent):
    """Nearest rank: the smallest value that at least `percent` of all values do not exceed."""
    ordered = sorted(values)
    return ordered[max(1, math.ceil(percent * len(ordered) / 100)) - 1]


def summary(values):
    if not values:
        return {"n": 0}
    return {"n": len(values), "median": statistics.median(values), "p95": percentile(values, 95), "max": max(values)}


def verdict(asked, run, finished, missing, alert, blocked=None):
    """`blocked` says why the times or the count cannot be trusted. A loss is a failure all the same."""
    if missing:
        return "FAIL"
    if blocked:
        return "NO VERDICT (%s)" % blocked
    if alert["n"] and (alert["median"] >= MEDIAN_LIMIT_MILLIS or alert["p95"] >= P95_LIMIT_MILLIS):
        return "FAIL"
    if not finished:
        return "DID NOT FINISH"
    if finished < LEAST_FOR_PASS:
        return "trial"
    return "DID NOT FINISH" if run < asked or finished < asked else "PASS"


def shown(stats):
    if not stats["n"]:
        return "n 0"
    return "n %d, median %.0f ms, p95 %.0f ms, max %.0f ms" % (stats["n"], stats["median"], stats["p95"], stats["max"])


def series_report(mode, kind, asked, results, blocked):
    count = {name: sum(r["status"] == name for r in results) for name in NAMES}
    finished = [r for r in results if r["status"] in FINISHED and "alert_ms" in r]
    missing = sum(count[name] for name in MISSING)
    lines = ["%s %s: asked %d, run %d, finished %d, missing %d" % (
        mode, kind, asked, len(results), len(finished), missing)]
    others = ["%s %d" % (NAMES[name], count[name]) for name in NAMES if count[name]]
    handed = sum(bool(r.get("handed")) for r in results)
    others += ["not saved although Android handed it over %d" % handed] if handed else []
    others += ["arrived late %d" % sum(bool(r.get("late")) for r in results)] if missing else []
    if others:
        lines.append("  " + ", ".join(others))
    for key, label in MEASURES:
        timed = [r for r in results if key in r]
        for source, name in SOURCES.items():
            values = [r[key] for r in timed if r["source"] == source]
            if values:
                lines.append("  %s (%s): %s" % (label, name, shown(summary(values))))
        if not timed:
            lines.append("  %s: n 0" % label)
    if kind == "code":
        if len({r["source"] for r in finished}) > 1:
            blocked = "two hand-over sources"
        usable = sum(r["status"] not in DISCARDED for r in results)
        alert = summary([r["alert_ms"] for r in finished])
        judged = verdict(asked, usable, len(finished), missing, alert, blocked)
        lines.append("D1 %s code: %s" % (mode, judged))
    return lines


def memory_report(results):
    title = "D3 memory right after receiving"
    samples = [r["pss_kb"] / 1024 for r in results if "pss_kb" in r]
    if not samples:
        return title + ": n 0, DID NOT FINISH"
    if max(samples) >= MEMORY_LIMIT_MIB:
        judged = "FAIL"
    else:
        judged = "PASS" if len(samples) >= MEMORY_SAMPLES else "DID NOT FINISH"
    return "%s: n %d, total PSS median %.1f MiB, max %.1f MiB, %s (under %d MiB)" % (
        title, len(samples), statistics.median(samples), max(samples), judged, MEMORY_LIMIT_MIB)


# --- The run ---


def write_json(path, value):
    temporary = path.with_name(path.name + ".tmp")
    temporary.write_text(json.dumps(value), encoding="utf-8")
    os.replace(temporary, path)


def describe(error):
    # A time-out prints its whole command, and a command can hold a message.
    return "adb did not answer in time" if isinstance(error, subprocess.TimeoutExpired) else str(error)


def marker_of(run, series, number):
    """The number inside a measured message by which it is found again. It is never written out."""
    index = ["%s-%s" % pair for pair in SERIES].index(series) + 1
    return "K%dN%d%04dZ" % (run, index, number)


class Session:
    def __init__(self, device, folder, settings, out):
        self.device = device
        self.folder = folder
        self.timeout = settings["timeout"]
        self.poll = settings["poll"]
        self.out = out
        self.handled = set()  # Processes of this start that have handled a delivery.
        self.clearing = None
        self.state_path = folder / "run.json"
        # What must not differ between the starts of one run, or its numbers would be a mixture.
        identity = {
            "api": device.api,
            "avd": device.console("avd name").splitlines()[0].strip(),
            "build": self.read(self.build),
            "settings": settings,
        }
        if self.state_path.exists():
            self.state = json.loads(self.state_path.read_text(encoding="utf-8"))
            names = {"api": "another Android API", "avd": "another AVD", "build": "another build of the app",
                     "settings": "other settings"}
            other = [name for key, name in names.items() if self.state.get(key) != identity[key]]
            if other:
                raise Stop("This folder holds a run with %s: use another one" % ", ".join(other))
        else:
            self.state = dict(identity, run=random.randrange(100_000, 1_000_000), warmups=0, clearing=[])
            write_json(self.state_path, self.state)

    def build(self):
        """A hash of the installed app."""
        listed = self.device.shell("pm path " + PACKAGE).split()
        paths = [shlex.quote(line[len("package:"):]) for line in listed if line.startswith("package:")]
        joined = " ".join(paths)
        hashes = re.findall(r"^([0-9a-f]{32,64})\s", self.device.shell(
            "sha256sum %s || md5sum %s" % (joined, joined)), re.MULTILINE) if paths else []
        if not paths or len(hashes) != len(paths):
            raise LabError("The installed app cannot be read")
        return ",".join(sorted(hashes))

    # Reading. adb drops for a moment now and then.

    def read(self, work):
        deadline = time.monotonic() + max(self.timeout, 10)
        while True:
            try:
                return work()
            except (LabError, subprocess.TimeoutExpired, ValueError, IndexError):
                if time.monotonic() >= deadline:
                    raise Stop("The device cannot be read")
                time.sleep(self.poll)

    def until(self, predicate, seconds=None):
        """Whether `predicate` came true in time."""
        deadline = time.monotonic() + (self.timeout if seconds is None else seconds)
        while True:
            try:
                if predicate():
                    return True
            except (LabError, subprocess.TimeoutExpired):
                pass
            if time.monotonic() >= deadline:
                return False
            time.sleep(self.poll)

    def probe(self):
        command = "cat /proc/uptime; date '+%%s.%%N %%z'; cat /proc/uptime; pidof %s || true" % PACKAGE
        return self.read(lambda: parse_probe(self.device.shell(command)))

    def rows(self, pattern):
        """The ids of the messages whose text holds `pattern`. The text itself is not asked for."""
        command = "content query --uri content://sms --projection _id --where %s" % shlex.quote(
            "body LIKE '%%%s%%'" % pattern)

        def query():
            lines = [line for line in self.device.shell(command).splitlines() if line.strip()]
            if lines == [labkit.NO_ROWS]:
                return []
            if not lines or not all(re.match(r"Row: \d+ _id=\d+$", line.strip()) for line in lines):
                raise LabError("The query of the store failed")
            return [int(line.rsplit("=", 1)[1]) for line in lines]

        return self.read(query)

    # Sending.

    def send(self, kind, marker, on_before=None, on_alerted=None):
        """Sends one message and waits for all it leads to. Returns its ids and the log.

        `on_before` gets the reading taken just before the send, `on_alerted` the pid as soon as the
        alert is logged, which is before the wait for what follows it.
        """
        if kind == "code":
            text = "Your OTP is 246810. Made up. Ref " + marker
        else:
            text = "A made-up note for timing. Ref " + marker
        before = self.probe()
        if on_before:
            on_before(before)
        try:
            self.device.console("sms send %s %s" % (SENDER, text))
        except (LabError, subprocess.TimeoutExpired):
            pass  # It may still arrive. The row says.
        rows = []
        events = []
        told = []

        def settled():
            if not rows:
                rows[:] = self.rows(marker)
                if not rows:
                    return False
            events[:] = since(self.device.events(), before)
            mine = {e.step: e for e in events if e.id == rows[0]}
            saved, alerted = mine.get("SAVED"), mine.get("ALERTED")
            if alerted and on_alerted and not told:
                told.append(True)
                on_alerted(alerted.pid)
            if not (saved and alerted and "SEEN_SET" in mine):
                return False
            # The second broadcast of this delivery comes from the same process, after the save. An
            # earlier one is another delivery's.
            if not any(
                e.step == "SECOND_BROADCAST" and e.pid == saved.pid and e.elapsed_nanos >= saved.elapsed_nanos
                for e in events
            ):
                return False
            rows[:] = self.rows(marker)  # It may have saved the message a second time.
            return True

        if not self.until(settled):
            # Looked at once more, and this time the reads have to work.
            rows[:] = self.rows(marker)
            events[:] = since(self.read(self.device.events), before)
        return before, rows, events

    def hand_overs(self, zone):
        radio = self.read(lambda: parse_radio(
            self.device.shell("logcat -b radio -d -v epoch | grep -F %s || true" % PACKAGE)))
        queue = self.read(lambda: parse_queue(self.device.shell("dumpsys activity broadcasts"), zone))
        return radio, queue

    def warm_up(self):
        """An unmeasured delivery, which also shows that the setup works."""
        self.state["warmups"] += 1
        write_json(self.state_path, self.state)
        before, rows, events = self.send("plain", "W%dN%05dZ" % (self.state["run"], self.state["warmups"]))
        alerted = [e for e in events if rows and e.step == "ALERTED" and e.id == rows[0]]
        if not alerted:
            raise Stop("A trial message was not saved and alerted: check the role, the permissions and the Lab")
        self.handled.add(alerted[0].pid)

    # Preparing.

    def alerts_shown(self):
        return sum(self.read(self.device.active_alerts).values())

    def clear_alerts(self):
        """Removes the app's alerts, by the first way that is seen to work."""
        cancel = "service call notification 1 s16 %s i32 0" % PACKAGE
        ways = {
            "cancel all as the app": "run-as %s %s" % (PACKAGE, cancel),
            "cancel all as the shell": cancel,
            "force stop, then a trial message": "am force-stop " + PACKAGE,
        }
        for name in [self.clearing] if self.clearing else list(ways):
            try:
                self.device.shell(ways[name])
            except (LabError, subprocess.TimeoutExpired):
                continue
            if self.until(lambda: not self.device.active_alerts(), min(self.timeout, 3)):
                self.clearing = name
                if name not in self.state["clearing"]:
                    self.state["clearing"].append(name)
                    write_json(self.state_path, self.state)
                if ways[name].startswith("am force-stop"):
                    # A stopped app is not an ordinary one: wake it before anything is measured.
                    self.handled.clear()
                    self.read(lambda: self.device.command("enable"))
                    self.warm_up()
                return
        raise Stop("The alerts cannot be cleared")

    def end_process(self):
        """Ends the app's process without stopping the app. A failure shows in the result."""
        for command in ("am kill " + PACKAGE, None):
            pid = self.probe().pid
            if pid is None:
                return
            try:
                self.device.shell(command or "run-as %s kill -9 %d" % (PACKAGE, pid))
            except (LabError, subprocess.TimeoutExpired):
                pass
            if self.until(lambda: self.probe().pid is None, min(self.timeout, 3)):
                return

    # Measuring.

    def deliver(self, mode, kind, number):
        series = "%s-%s" % (mode, kind)
        path = self.folder / ("%s-%04d.json" % (series, number))
        name = {"run": self.state["run"], "series": series, "number": number}
        if self.alerts_shown() >= CLEAR_AT:
            self.clear_alerts()
        if mode == "cold":
            self.end_process()
        elif self.probe().pid not in self.handled:  # No process is never among them.
            self.warm_up()

        def on_disk(before):
            # Before the send, so that a delivery cut off here cannot be forgotten.
            write_json(path, dict(name, status="sent", before=list(before)))

        sample = []
        wanted = mode == "cold" and self.memory_samples() < MEMORY_SAMPLES
        before, rows, events = self.send(
            kind, marker_of(**name), on_disk,
            (lambda pid: sample.append(self.memory(pid))) if wanted else None)
        after = self.probe()
        result = classify(mode, before, after, rows, events, *self.hand_overs(before.zone))
        result.update(name)
        self.handled.update(e.pid for e in events if e.step == "SAVED" and e.id in rows)
        if sample and sample[0] and result["status"] in FINISHED:
            result["pss_kb"] = sample[0]
        write_json(path, result)
        return result

    def memory(self, pid):
        try:
            return parse_pss(self.device.shell("dumpsys meminfo %d" % pid)) if pid else None
        except (LabError, subprocess.TimeoutExpired):
            return None

    def resolve_cut_off(self):
        """A delivery that was sent and never judged is judged from the store and the log."""
        for path, result in self.results():
            if result["status"] != "sent":
                continue
            name = {key: result[key] for key in ("run", "series", "number")}
            before = Probe(*result["before"])
            rows = self.rows(marker_of(**name))
            everything = self.read(self.device.events)
            events = since(everything, before)
            steps = {e.step for e in events if e.id in rows}
            if {"SAVED", "ALERTED"} <= steps:
                mode = result["series"].split("-")[0]
                judged = classify(mode, before, before, rows, events, *self.hand_overs(before.zone))
                if judged["status"] == "no_handover":
                    # Android's lines are gone by now: the cut-off spoiled it.
                    judged = {"status": "interrupted", "rows": rows}
            else:
                # Without its lines (a restart, say) it cannot be timed, but a loss still shows.
                alerted = any(e.step == "ALERTED" and e.id in rows for e in everything)
                status = "not_saved" if not rows else "no_alert" if not alerted else "interrupted"
                if status == "interrupted" and len(rows) > 1:
                    status = "double"
                judged = {"status": status, "rows": rows}
            write_json(path, dict(judged, **name))

    def results(self, series="*"):
        paths = sorted(self.folder.glob(series + "-[0-9]*.json"))
        return [(path, json.loads(path.read_text(encoding="utf-8"))) for path in paths]

    def memory_samples(self):
        return sum("pss_kb" in result for _, result in self.results("cold-*"))

    def series(self, mode, kind, asked):
        results = [result for _, result in self.results("%s-%s" % (mode, kind))]
        in_a_row = 0
        # Spoiled ones are replaced, but not without end.
        most = asked + max(5, asked // 10)
        while sum(r["status"] not in DISCARDED for r in results) < asked and len(results) < most:
            sequence = len(results) + 1
            results.append(self.deliver(mode, kind, sequence))
            in_a_row = in_a_row + 1 if results[-1]["status"] in MISSING else 0
            if sequence % 10 == 0 or results[-1]["status"] != "ok":
                self.out("%s %s %d of %d: %s" % (mode, kind, sequence, asked, results[-1]["status"]))
            if in_a_row >= MOST_MISSING_IN_A_ROW:
                raise Stop("%d deliveries in a row were lost" % in_a_row)

    def sweep(self):
        """Looks for late arrivals and for rows that no result knows of."""
        known = set()
        for path, result in self.results():
            known.update(result.get("rows", []))
            if result["status"] == "not_saved":
                rows = self.rows(marker_of(result["run"], result["series"], result["number"]))
                if rows:
                    known.update(rows)
                    write_json(path, dict(result, late=True))
        return len(set(self.rows("K%dN" % self.state["run"])) - known)


def report(session, asked, extra_rows):
    lines = ["Android API %d" % session.state["api"]]
    everything = []
    blocked = None
    if extra_rows is None:
        blocked = "the store was not checked"
    elif extra_rows:
        blocked = "rows no result accounts for"
    for (mode, kind), count in asked.items():
        results = [result for _, result in session.results("%s-%s" % (mode, kind))]
        everything += results
        if count or results:
            lines += series_report(mode, kind, count, results, blocked)
    lines.append(memory_report(everything))
    sources = [r.get("source") for r in everything]
    radio, queue = sources.count("radio"), sources.count("queue")
    lines.append("hand-over time from: radio log %d, broadcast queue %d" % (radio, queue))
    lines.append("alerts cleared by: %s" % (", ".join(session.state["clearing"]) or "not needed"))
    if extra_rows is not None:
        lines.append("rows in the store that no result accounts for: %d" % extra_rows)
    lines.append(
        "resolution: radio log 1 ms; broadcast queue 1 ms, taken as Android queues the broadcast; Lab log 1 ms; "
        "the app looks for its alert every 20 ms; clock check 10 ms")
    lines.append("percentiles: median is the middle value (mean of the two middle ones), p95 is nearest rank")
    return lines


def main(argv=None, runner=labkit.run_adb, out=None, load=os.getloadavg):
    out = out or (lambda line: print(line, flush=True))
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--serial", required=True, help="such as emulator-5554")
    parser.add_argument("--out", required=True, type=Path, help="folder for the results, one per emulator")
    parser.add_argument("--cold", type=int, default=100, help="cold deliveries with a code")
    parser.add_argument("--warm", type=int, default=100, help="warm deliveries with a code")
    parser.add_argument("--plain", type=int, default=20, help="deliveries without a code, cold and warm each")
    parser.add_argument("--timeout", type=float, default=30, help="seconds until a delivery counts as lost")
    parser.add_argument("--poll", type=float, default=0.1, help="seconds between two looks")
    parser.add_argument("--any-load", action="store_true", help="measure on a busy computer all the same")
    args = parser.parse_args(argv)

    load_before = load()[0]
    out("load before: %.2f" % load_before)
    if load_before > LOAD_LIMIT and not args.any_load:
        out("The load is above %g, so timings would not be honest. Wait, or pass --any-load." % LOAD_LIMIT)
        return 2
    codes = {"cold": args.cold, "warm": args.warm}
    asked = {(mode, kind): codes[mode] if kind == "code" else args.plain if codes[mode] else 0 for mode, kind in SERIES}
    settings = {name: getattr(args, name) for name in ("cold", "warm", "plain", "timeout", "poll")}
    try:
        args.out.mkdir(parents=True, exist_ok=True)
        session = Session(labkit.Device(args.serial, runner), args.out, settings, out)
    except (Stop, LabError, subprocess.TimeoutExpired) as error:
        out("Not started: %s" % describe(error))
        return 2

    status = 0
    extra_rows = None
    try:
        session.resolve_cut_off()
        if session.alerts_shown() >= CLEAR_AT:
            session.clear_alerts()
        session.warm_up()
        for (mode, kind), count in asked.items():
            session.series(mode, kind, count)
        extra_rows = session.sweep()
    except (Stop, LabError, subprocess.TimeoutExpired) as error:
        out("Did not finish: %s" % describe(error))
        status = 1
    except KeyboardInterrupt:
        out("Did not finish: interrupted")
        status = 130
    for line in report(session, asked, extra_rows):
        out(line)
    out("load before: %.2f, after: %.2f" % (load_before, load()[0]))
    if extra_rows != 0:
        status = status or 1
    for (mode, kind), count in asked.items():
        done = sum(r["status"] not in DISCARDED + ("sent",) for _, r in session.results("%s-%s" % (mode, kind)))
        if done < count:
            status = status or 1
    return status


if __name__ == "__main__":
    sys.exit(main())
