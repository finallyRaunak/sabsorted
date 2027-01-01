#!/usr/bin/env python3
"""Backup on a larger store: one backup without and one with a passphrase, then the process ended at five places
spread over the calls of a run. Each time, after the next start, every record is of a whole checked file, nothing
unverified stays, and the store is as it was.

The newest file is pulled to the Mac, and only its readable header is read there."""

import shlex
from pathlib import Path

import bkp_deaths
import bkp_device
import bkp_header
import bkp_judge
import bkp_marker
import bkp_store
import labkit
import msg_marker
import msgmarks
import msgparse
from msg_marker import OTHER_APPS

SMS, MMS = 300, 10
PLACES = 5
WORK_SECONDS = 180
SETTLE_SECONDS = 90
FOLDER = bkp_marker.BACKUPS


def places(calls, start, end, count=PLACES):
    """[(when, call, nth)]: `count` calls spread over `calls[start:end]`, the first and the last among them, ended
    before and after in turn. `nth` counts in the process, as the plan does."""
    numbered = msgmarks.occurrences(calls[:end])[start:]
    if not numbered:
        return []
    count = min(count, len(numbered))
    picked = sorted({round(i * (len(numbered) - 1) / max(count - 1, 1)) for i in range(count)})
    return [("before" if i % 2 == 0 else "after", *numbered[at]) for i, at in enumerate(picked)]


def faults(found, on_disk, pulled, head, messages):
    """What is wrong with the folder, by name. `found`: the answer of `bkp-state`; `on_disk`: how many files the
    folder holds; `pulled`: the size of the newest file on the Mac; `head`: its header; `messages`: how many the
    store holds."""
    wrong = []
    if "unverified" not in found:
        return ["unverified not told"]
    records = found.get("records", [])
    checked = [record for record in records if record.get("verified")]
    if found["unverified"] or len(checked) != len(records):
        wrong.append("unverified record")
    if not checked:
        return wrong + ["no verified backup"]
    sizes = {file.get("record"): file.get("bytes") for file in found.get("files", [])}
    if any(not record.get("bytes") or sizes.get(record["seq"]) != record["bytes"] for record in checked):
        wrong.append("file of a record missing or cut")
    if on_disk > len(records):
        wrong.append("file without a record")
    newest = checked[-1]
    if pulled != newest.get("bytes"):
        wrong.append("pulled file differs")
    if head.get("kdf") != (1 if newest.get("protected") else 0) or head.get("hint_bytes"):
        wrong.append("header does not fit")
    if newest.get("messages") != messages:
        wrong.append("message count")
    return wrong


def _root(bench):
    return "su 0 " if bench.rooted else ""


def _on_disk(bench):
    """The names in the folder, hidden ones too. They are never printed."""
    script = "ls -A %s 2>/dev/null || true" % FOLDER
    return bench.ask(_root(bench) + "sh -c %s" % shlex.quote(script)).split()


def _pull(bench, out):
    """(size, header) of the newest backup file, which is removed from the Mac again."""
    newest = bench.ask("sh -c %s" % shlex.quote("ls -t %s/sabsorted-backup-*.ssbak 2>/dev/null || true" % FOLDER))
    if not newest.split():
        return 0, {}
    local = Path(out) / "pulled.ssbak"
    local.parent.mkdir(parents=True, exist_ok=True)
    bench.device._adb("pull", newest.split()[0], str(local), timeout=300)
    try:
        with local.open("rb") as file:
            head = bkp_header.read(file.read(bkp_header.MAX_HEADER + 64))
        return local.stat().st_size, head
    finally:
        local.unlink()


def _settled(bench):
    """What the app says once no backup runs or waits and nothing is unverified, or what it said last."""
    end = bench.clock() + SETTLE_SECONDS
    while True:
        found = bkp_device.ask(bench, "bkp-state", seconds=30) or {}
        # WAITING too: its new file would appear between this answer and the look at the folder.
        if (found.get("unverified") == 0 and found.get("backup") == "NONE") or bench.clock() >= end:
            return found
        bench.sleep(2)


def _folder(bench, out, messages):
    """(what `faults` finds, numbers to report)."""
    found = _settled(bench)
    size, head = _pull(bench, out)
    on_disk = len(_on_disk(bench))
    wrong = faults(found, on_disk, size, head, messages)
    records = found.get("records", [])
    return wrong, {"records": len(records), "files": on_disk, "bytes": size, "kdf": head.get("kdf"),
                   "unverified": found.get("unverified"), "state": found.get("backup"),
                   "leftOutParts": found.get("leftOutParts"), "wrong": wrong}


def _back_up(bench, protect):
    return bkp_device.ask(bench, "bkp-backup", seconds=WORK_SECONDS, protect=protect)


def _plain(bench, out, protect, messages):
    began = bench.clock()
    answer = _back_up(bench, protect) or {}
    seconds = round(bench.clock() - began)
    wrong, numbers = _folder(bench, out, messages)
    done = answer.get("end") == "DONE" and answer.get("messages") == messages
    return dict(numbers, protect=protect, end=answer.get("end"), problem=answer.get("problem"),
                messages=answer.get("messages"), seconds=seconds, ok=done and not wrong)


def _learn(bench, out, messages):
    """The calls of a protected run, and where the work begins and ends in them."""
    bench.record()
    bkp_deaths._wake(bench)
    start = len(bench.calls())
    answer = _back_up(bench, True) or {}
    calls = bench.calls()
    bench.record(False)
    wrong, _ = _folder(bench, out, messages)
    if answer.get("end") != "DONE" or wrong:
        raise labkit.LabError("The run to learn the calls from did not end well")
    return calls, start, answer.get("calls", len(calls))


def _death(bench, out, before, when, call, nth):
    bench.device.clear_log("-b crash", bench.sleep)
    bench.plan("%s %s %d" % (when, call, nth))
    bkp_deaths._wake(bench)
    early = bool(bench.done_rules())
    answer = None if early else _back_up(bench, True)
    met = not early and answer is None and bool(bench.fired())
    bench.as_app("rm -f files/lab/parts/plan")
    at_death = bkp_judge.judge(before, bkp_store.read_store(bench))
    left = len(_on_disk(bench))
    bench.next_start()
    wrong, after_start = _folder(bench, out, len(before))
    again = _back_up(bench, True) or {}
    wrong_again, after_again = _folder(bench, out, len(before))
    crashes = bench.crashes()
    bad = (any(at_death.values()) or wrong or wrong_again or again.get("end") != "DONE" or crashes)
    return {"at": "%s %s %d" % (when, call, nth), "met": met, "files_at_death": left, "store": at_death,
            "after_start": after_start, "again": again.get("end"), "after_again": after_again, "crashes": crashes,
            "pass": False if bad else True if met else None}


def _seed(bench):
    first = bench.number(SMS + MMS)
    answer = bkp_device.ask(bench, "bkp-seed", seconds=WORK_SECONDS, sms=SMS, mms=MMS, start=first) or {}
    if (answer.get("sms"), answer.get("mms")) != (SMS, MMS):
        raise labkit.LabError("Not every message was written")
    bench.start_app_data()
    before = bkp_store.read_store(bench)
    bkp_store.all_seen(before, list(range(first, first + SMS + MMS)))
    return before


def run(bench, out, say=print):
    """The result, with `pass`: True, False, or None where something was not shown. The caller has made the app
    ready and found the backup lane joined."""
    app, lines = bkp_marker.start(bench)
    before = _seed(bench)
    say("seeded: %d in the store" % len(before))
    bench.clear_events()
    plain = []
    for protect in (False, True):
        plain.append(_plain(bench, out, protect, len(before)))
        say("backup %s" % plain[-1])
    msg_marker._log(bench, app, lines)
    calls, start, end = _learn(bench, out, len(before))
    say("calls in one run: %s" % {name: calls[start:end].count(name) for name in sorted(set(calls[start:end]))})
    deaths = []
    for when, call, nth in places(calls, start, end):
        deaths.append(_death(bench, out, before, when, call, nth))
        say("death %s" % deaths[-1])
        msg_marker._log(bench, app, lines)
    findings = bkp_judge.judge(before, bkp_store.read_store(bench))
    alerted = [post.tag for post in msgparse.enqueued(bench.events()) if msgparse.tag_row(post.tag)]
    marker = bkp_marker.judged(bkp_marker.look(bench, app, lines))
    states = [each["pass"] for each in deaths]
    bad = not all(each["ok"] for each in plain) or False in states or any(findings.values()) or alerted \
        or marker["leaked"]
    shown = len(states) == PLACES and None not in states and marker["seen"] and marker["work_files"]
    return {"messages": len(before), "store": findings, "message_alerts": len(alerted), "marker": marker,
            "deaths_met": states.count(True), "pass": False if bad else True if shown else None}


def prepare(bench):
    """The app anew, other messages apps off, and no backup of an earlier run. Returns what `finish` needs."""
    bench.prepare(fresh=True)
    for other in OTHER_APPS:
        bench.shell("pm disable-user --user 0 %s >/dev/null 2>&1 || true" % other)
    bench.base = bench.top("sms"), bench.top("mms")
    bench.shell("rm -f %s/sabsorted-backup-*.ssbak" % FOLDER)


def finish(bench):
    """The seeded messages removed, and the other apps on again."""
    if bench.base is not None:
        bench.device.force_stop()
        bench.remove_above(*bench.base)
    for other in OTHER_APPS:
        bench.shell("pm enable %s >/dev/null 2>&1 || true" % other)
    bench.finish()
