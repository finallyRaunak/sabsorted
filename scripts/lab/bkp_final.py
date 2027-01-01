#!/usr/bin/env python3
"""The parts of the final proofs, and the one command for all of them:

    bkp_final.py <part> <serial> --out DIR [--plain] [--count N]

source, target: a file moved to another emulator. steps: the app ended at each step of a backup. folder: the
backup folder gone. full: storage filling in the middle. partial: a cut file over 1 MB. during: messages arriving.
clockmore: a day exactly, and small steps. huge: 50,000 by XML. Also every part of `bkp_last`.

Only an emulator whose AVD name starts with "SabLab_". Its messages are removed."""

import json
import pickle
import re
import statistics
import sys
import time
from collections import Counter

import bkp_device
import bkp_files
import bkp_judge
import bkp_last as last
import bkp_store
import bkp_strict
import labkit
import msgmarks
import msgparse
from msg_marker import MARK
from msgdevice import PARTS, PKG

say, ask, restore, settle, kill, reopen, LONG = (
    last.say, last.ask, last.restore, last.settle, last.kill, last.reopen, last.LONG)
HINT = "zq7marker-made-up-hint"
PICTURE = 200_000
SMALL_PICTURE = 3000
BLOCKED, TWIN, OTHER = "AD-MADEUP-S", "+447700900123", "+15550000001"
PICKED = "/sdcard/Documents/SabPicked"
DATABASE = "/data/data/%s/no_backup/androidx.work.workdb" % PKG


def backup(bench, protect=True, seconds=LONG):
    args = {"protect": protect}
    if protect:
        args["hint"] = HINT
    return ask(bench, "bkp-backup", seconds, **args)


def keys(messages):
    return {"%s%d" % (m["kind"][0], m["row"]): bkp_strict.who(m) for m in messages}


def noted(bench, messages):
    """(Counter of (message, flags), [list:digest]) of what the person decided, by the app."""
    found = ask(bench, "bkp-decisions", LONG)
    by_id = keys(messages)
    notes = Counter((by_id.get(note.split(":")[0], "?"), note.split(":")[1]) for note in found["notes"])
    return notes, sorted(found["lists"])


def unread(bench, messages):
    """Marks `messages` unread and unseen, as the shell."""
    for kind in ("sms", "mms"):
        rows = [str(m["row"]) for m in messages if m["kind"] == kind]
        if rows:
            bench.shell("content update --uri content://%s --bind read:i:0 --bind seen:i:0 --where '_id in (%s)'"
                        % (kind, ",".join(rows)))


def insert(bench, message):
    bkp_store._insert(bench, "sms", address=("s", message["address"]), body=("s", message["text"]),
                      date=("l", message["date"]), type=("i", int(message["box"])),
                      read=("i", int(message["read"])), seen=("i", int(message["seen"])))


def ids(messages):
    return ",".join("%s%d" % (m["kind"][0], m["row"]) for m in messages)


# Rows 1, 2 and 3 of the brief: the move.

def source(bench, out):
    last.empty_store(bench)
    first = last.seed(bench, 300, 10, SMALL_PICTURE)
    now = int(bench.clock()) * 1000
    for index in range(3):
        for _ in range(2):
            bkp_store.seed_sms(bench, TWIN, "msg %06d made up %s" % (first + 400 + index, MARK),
                               now - (index + 2) * 60_000)
    sms = sorted((m for m in bkp_strict.read(bench) if m["kind"] == "sms"), key=lambda m: m["row"])
    unread(bench, sms[20:30] + [m for m in bkp_strict.read(bench) if m["kind"] == "mms"][:3])
    bench.start_app_data()
    strict = bkp_strict.read(bench)
    sms = sorted((m for m in strict if m["kind"] == "sms"), key=lambda m: m["row"])
    pictures = [m for m in strict if m["kind"] == "mms"]
    of = lambda sender: [m for m in sms if m["address"] == sender and m["box"] == "1"]  # noqa: E731
    done = ask(bench, "bkp-decide", LONG, star=ids(sms[:5] + pictures[:1]), bin=ids(sms[10:15]),
               block=ids(of(BLOCKED)[:1]), trust=ids(of(TWIN)[:1]), limit=30)
    ask(bench, "bkp-decide", LONG, archive=ids(of(TWIN)[:1]))
    ask(bench, "bkp-decide", LONG, spam=ids(of(OTHER)[:1]))
    strict = bkp_strict.read(bench)
    notes, lists = noted(bench, strict)
    messages = bkp_store.read_store(bench)
    old = bkp_decisions_by_print(bench, messages)
    say("decide %s; %d notes, flags %s, lists %s" % (
        done, sum(notes.values()), dict(Counter(flags for _, flags in notes.elements())),
        dict(Counter(entry.split(":")[0] for entry in lists))))
    answer = backup(bench)
    last.pull_backup(bench, out / "made.ssbak")
    bench.sleep(65)  # A name is to the minute.
    backup(bench, protect=False)
    last.pull_backup(bench, out / "plain.ssbak")
    say("backup %s %s; the source store after it: %s" % (
        answer.get("end"), answer.get("messages"), bkp_strict.compare(strict, bkp_strict.read(bench))))
    sms = sorted((m for m in strict if m["kind"] == "sms" and m["box"] in ("1", "2")), key=lambda m: m["row"])
    twenty = sms[15:35]
    (out / "source.pickle").write_bytes(pickle.dumps(
        {"strict": strict, "notes": notes, "lists": lists, "twenty": twenty, "messages": messages, "noted": old}))
    say("source: %d messages (%d pictures, %d unread)" % (
        len(strict), len(pictures), sum(m["read"] == "0" for m in strict)))


def bkp_decisions_by_print(bench, messages):
    """The same, by `bkp_store`'s prints: what `bkp_min` compares with."""
    return last.decisions(bench, messages)


def target(bench, out):
    made = pickle.loads((out / "source.pickle").read_bytes())
    wanted = made["strict"]
    last.empty_store(bench)
    for each in made["twenty"]:
        insert(bench, each)
    base = max(m["number"] or 0 for m in wanted) + 1000
    now = int(bench.clock()) * 1000
    for index in range(30):
        insert(bench, {"address": "+447700900%03d" % (200 + index % 5), "text": "msg %06d own %s" % (base + index, MARK),
                       "date": now - (index + 1) * 60_000, "box": 1, "read": index % 2, "seen": index % 2})
    bench.start_app_data()
    before = bkp_strict.read(bench)
    numbers = {m["number"] for m in wanted}
    own = [m for m in before if m["number"] not in numbers]
    matched = len(before) - len(own)
    say("target: %d before, %d own, %d the same as in the file" % (len(before), len(own), matched))
    locked = not bench.plain
    last.push(bench, out / ("made.ssbak" if locked else "plain.ssbak"), "made.ssbak")
    bench.clear_events()
    if locked:
        wrong = restore(bench, file="made.ssbak", protect=True, wrong=True) or {}
        say("wrong passphrase: %s %s, store %s" % (
            wrong.get("end"), wrong.get("problem"), bkp_strict.compare(before, bkp_strict.read(bench))))
    bench.plan("after AddingStore.insertSms 100")
    kill(bench)
    ask(bench, "bkp-about")
    answer = restore(bench, file="made.ssbak", protect=locked)
    say("ended in the middle: answer %s, rule met %s" % (answer and answer.get("end"), bool(bench.fired(5))))
    if answer is not None:
        return
    bench.as_app("rm -f %s/plan" % PARTS)
    half = len(bkp_strict.read(bench))
    reopen(bench)
    settle(bench)
    after = bkp_strict.read(bench)
    say("at death %d; after going on %d, expected %d: %s" % (
        half, len(after), len(wanted) + len(own), bkp_strict.compare(wanted + own, after, restored=True)))
    say("read flag of those that differ: %s" % [(m["kind"], m["number"], m["read"], m["number"] in {t["number"] for t in made["twenty"]})
        for m in after if m["number"] in bkp_strict.compare(wanted + own, after, restored=True)["which"]])
    rows = {(m["kind"], m["row"]) for m in before}
    say("the %d that were there, before against after: %s" % (
        len(before), bkp_strict.compare(before, [m for m in after if (m["kind"], m["row"]) in rows])))
    state = ask(bench, "bkp-state")
    say("result by the app: %s %s added %s, already here %s, refused %s, skipped %s" % tuple(
        state.get(k) for k in ("restoreEnd", "restoreProblem", "added", "alreadyHere", "refused", "skipped")))
    say("by the store: added %d, already here %d, refused %d" % (
        len(after) - len(before), matched, len(wanted) + len(own) - len(after)))
    notes, lists = noted(bench, after)
    say("decisions: in the file %d, here %d, missing %d, more %d; lists equal %s (%d, %d)" % (
        sum(made["notes"].values()), sum(notes.values()), sum((made["notes"] - notes).values()),
        sum((notes - made["notes"]).values()), lists == made["lists"], len(made["lists"]), len(lists)))
    again = restore(bench, file="made.ssbak", protect=locked) or {}
    say("again: %s added %s, already here %s of %d, refused %s, skipped %s; %s" % (
        again.get("end"), again.get("added"), again.get("alreadyHere"), len(wanted), again.get("refused"),
        again.get("skipped"), bkp_strict.compare(after, bkp_strict.read(bench))))
    say("waiting to be sent: %d; message alerts: %d; crashes %d" % (
        len(bench.ids("sms", "type=4 OR type=6")), len(last.posted(bench)), bench.crashes()))


# Row 3 of the results: the app ended at each step of a backup.

def steps(bench, out):
    last.empty_store(bench)
    last.seed(bench, 100, 3, SMALL_PICTURE)
    bench.start_app_data()
    backup(bench)
    backup(bench)
    bench.record()
    kill(bench)
    ask(bench, "bkp-about")
    bench.sleep(5)
    began = len(bench.calls())
    backup(bench)
    calls = bench.calls()
    bench.record(False)
    numbered = msgmarks.occurrences(calls)[began:]
    points, seen = [], set()
    for call, nth in numbered:
        # Every call of the folder, and the first of the content, while the file is written.
        part = call if call.startswith("BackupPlaces.") else call.split(".")[0]
        if part.startswith(("BackupPlaces.", "ContentStore")) and part not in seen:
            seen.add(part)
            points.append((call, nth))
    say("calls of a backup: %s" % [call for call, _ in numbered])
    passed = cases = 0
    for call, nth in points:
        for when in ("before", "after"):
            cases += 1
            held = {r["seq"] for r in ask(bench, "bkp-state")["records"] if r["verified"]}
            bench.plan("%s %s %d" % (when, call, nth))
            kill(bench)
            ask(bench, "bkp-about")
            bench.sleep(5)
            bkp_device.send(bench, "bkp-backup", protect=True, hint=HINT)
            answer = bkp_device.wait_for(bench, "bkp-backup", 120)
            met = bool(bench.fired(5))
            bench.as_app("rm -f %s/plan" % PARTS)
            reopen(bench)
            settle(bench)
            read = ask(bench, "bkp-read", LONG)["read"]
            whole = [r for r in read if r["end"] == "Complete" and r["messages"] == r["recorded"]]
            older = [r for r in whole if r["seq"] in held]
            following = backup(bench)
            state = ask(bench, "bkp-state")
            on_disk = len(last.files(bench))
            good = (met and older and len(whole) == len(read) and following.get("end") == "DONE"
                    and on_disk <= len(state["records"]))  # No file without a record.
            passed += bool(good)
            say("%s %s %d: met %s, answer %s, older read whole %d of %d, next %s, files %d records %d: %s" % (
                when, call, nth, met, answer and answer.get("end"), len(older), len(read), following.get("end"),
                on_disk, len(state["records"]), "PASS" if good else "FAIL" if met else "NOT MET"))
    say("steps: %d of %d passed" % (passed, cases))


# Row 6: the folder.

def _state(bench, step):
    # Looking at the status is what asks the folder, beside the answer: the second look shows what it found.
    ask(bench, "bkp-state")
    bench.sleep(5)
    state = ask(bench, "bkp-state")
    say("%s: state %s, last good shown %s, overdue %s, problem %s, files %d, good records %d" % (
        step, state.get("state"), state.get("lastGood"), state.get("overdue"), state.get("problem"),
        len(state.get("files", [])), sum(r["verified"] for r in state.get("records", []))))


def _tap(bench, words, seconds=30):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        bench.shell("uiautomator dump /sdcard/lab-ui.xml >/dev/null 2>&1 || true")
        dump = bench.ask("cat /sdcard/lab-ui.xml 2>/dev/null || true")
        for node in re.findall(r"<node [^>]*>", dump):
            text = re.search(r' text="([^"]*)"', node)
            if text and text.group(1).lower() in words:
                x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
                bench.shell("input tap %d %d" % ((x1 + x2) // 2, (y1 + y2) // 2))
                return True
        bench.sleep(1)
    return False


def _pick(bench):
    bench.shell("mkdir -p %s" % PICKED)
    bench.as_app("rm -f %s/bkp-pick.json" % last.LAB)
    bench.unlock()
    bench.shell("am start -n %s/.lab.backupflow.PickFolderActivity >/dev/null" % PKG)
    used = _tap(bench, ("use this folder",))
    allowed = _tap(bench, ("allow",))
    found = bkp_device.wait_for(bench, "bkp-pick", 20)
    say("picker: use tapped %s, allow tapped %s, folder taken %s" % (used, allowed, found and found.get("used")))


def _picked_files(bench):
    return len(bench.ask("sh -c 'ls %s 2>/dev/null || true'" % PICKED).split())


def folder(bench, out):
    last.empty_store(bench)
    last.seed(bench, 60)
    bench.start_app_data()
    backup(bench, protect=False)
    _state(bench, "default folder, backed up")
    # Through Android's media store, as a file manager does it: its row goes with the file.
    say("files before the delete: %s" % bench.ask("ls %s 2>/dev/null | wc -l" % last.BACKUPS).strip())
    bench.shell("content delete --uri content://media/external/file --where \"_data LIKE '%/Documents/SabSorted%'\"")
    say("files after it: %s" % bench.ask("ls %s 2>/dev/null | wc -l" % last.BACKUPS).strip())
    reopen(bench)
    bench.sleep(8)
    _state(bench, "deleted, after a start")
    say("next backup: %s" % backup(bench, protect=False).get("end"))
    _state(bench, "after it")
    bench.shell("rm -rf %s" % PICKED)
    _pick(bench)
    say("backup to the picked folder: %s, files there %d" % (
        backup(bench, protect=False).get("end"), _picked_files(bench)))
    bench.shell("rm -rf %s" % PICKED)
    reopen(bench)
    bench.sleep(8)
    _state(bench, "picked folder deleted, after a start")
    answer = backup(bench, protect=False)
    say("next run: %s %s" % (answer.get("end"), answer.get("problem")))
    _state(bench, "after it")
    _pick(bench)
    say("picked again: backup %s, files there %d" % (backup(bench, protect=False).get("end"), _picked_files(bench)))
    say("grant taken back:", ask(bench, "bkp-release"))
    reopen(bench)
    bench.sleep(8)
    _state(bench, "after a start")
    answer = backup(bench, protect=False)
    say("next run: %s %s, files there %d" % (answer.get("end"), answer.get("problem"), _picked_files(bench)))
    _state(bench, "after it")
    _pick(bench)
    say("picked again: backup %s" % backup(bench, protect=False).get("end"))
    say("crashes %d" % bench.crashes())
    bench.shell("rm -rf %s" % PICKED)


# Row 5: storage filling in the middle.

def _fill(bench, leave_kb=1024):
    free = int(bench.ask("df -k /data").split()[-3])
    bench.shell("su 0 fallocate -l %d /data/local/tmp/fill" % ((free - leave_kb) * 1024))


def _empty(bench):
    bench.shell("su 0 rm -f /data/local/tmp/fill")


def _calls_of(bench, name, **args):
    """The calls one command makes, as [(call, nth in its process)]."""
    bench.record()
    kill(bench)
    ask(bench, "bkp-about")
    bench.sleep(8)
    began = len(bench.calls())
    ask(bench, name, LONG, **args)
    calls = bench.calls()
    bench.record(False)
    return msgmarks.occurrences(calls)[began:]


def _middle(numbered, prefix):
    """(call, nth) in the middle of the most frequent call that begins with `prefix`."""
    mine = [each for each in numbered if each[0].startswith(prefix)]
    if not mine:
        return None
    name = Counter(call for call, _ in mine).most_common(1)[0][0]
    of_it = [each for each in mine if each[0] == name]
    return of_it[len(of_it) // 2]


def _held_at(bench, point, name, seconds=600, **args):
    """The command, held at `point` while the disk is filled: (met, answer, pid before)."""
    bench.plan("wait %s %d 20000" % point)
    kill(bench)
    ask(bench, "bkp-about")
    bench.sleep(5)
    pid = bench.pid()
    bkp_device.send(bench, name, **args)
    met = bool(bench.fired(120))
    _fill(bench)
    try:
        answer = bkp_device.wait_for(bench, name, seconds)
    except Exception:
        _empty(bench)
        raise
    return met, answer, pid


def full(bench, out):
    last.empty_store(bench)
    _empty(bench)
    last.seed(bench, 600, 30, PICTURE)
    bench.start_app_data()
    say("first backup: %s" % backup(bench).get("end"))
    messages = bkp_strict.read(bench)

    point = _middle(_calls_of(bench, "bkp-backup", protect=True, hint=HINT), "ContentStore.")
    say("backup held at %s" % (point,))
    met, answer, pid = _held_at(bench, point, "bkp-backup", protect=True, hint=HINT)
    say("backup, filled in the middle: met %s, %s %s, same process %s" % (
        met, answer and answer.get("end"), answer and answer.get("problem"), bench.pid() == pid))
    _empty(bench)
    bench.as_app("rm -f %s/plan" % PARTS)
    read = ask(bench, "bkp-read", LONG)["read"]
    say("old files whole after it: %d of %d" % (sum(r["end"] == "Complete" for r in read), len(read)))
    say("after room: backup %s" % backup(bench).get("end"))

    point = _middle(_calls_of(bench, "bkp-xml-export"), "ContentStore.")
    say("export held at %s" % (point,))
    met, answer, pid = _held_at(bench, point, "bkp-xml-export")
    say("XML export, filled in the middle: met %s, %s %s, same process %s" % (
        met, answer and answer.get("end"), answer and (answer.get("problem") or answer.get("thrown")),
        bench.pid() == pid))
    _empty(bench)
    bench.as_app("rm -f %s/plan %s/export.xml" % (PARTS, last.LAB))
    say("after room: export %s" % ask(bench, "bkp-xml-export", LONG).get("end"))
    bench.as_app("rm -f %s/export.xml" % last.LAB)

    backup(bench)
    last.empty_store(bench)
    met, answer, pid = _held_at(bench, ("AddingStore.insertSms", 300), "bkp-restore", xml=False,
                                messagesOnly=False, wait=600)
    held = len(bench.ids("sms"))
    say("restore, filled in the middle: met %s, %s %s, %d SMS in the store, same process %s" % (
        met, answer and answer.get("end"), answer and answer.get("problem"), held, bench.pid() == pid))
    bench.as_app("rm -f %s/plan" % PARTS)
    _empty(bench)
    began = time.monotonic()
    while time.monotonic() - began < 900 and len(bench.ids("sms")) < 600:
        time.sleep(15)
    say("with room again and nothing asked: %d SMS after %.0f s, same process %s" % (
        len(bench.ids("sms")), time.monotonic() - began, bench.pid() == pid))
    settle(bench)
    say("at rest: %s; crashes %d" % (bkp_strict.compare(messages, bkp_strict.read(bench), restored=True),
                                   bench.crashes()))


# Row 7: a file of more than one piece.

def partial(bench, out):
    last.empty_store(bench)
    last.seed(bench, 400, 30, PICTURE)
    bench.start_app_data()
    messages = bkp_strict.read(bench)
    backup(bench, protect=False)
    last.pull_backup(bench, out / "big.ssbak")
    data = (out / "big.ssbak").read_bytes()
    for part in (0.5, 0.95):
        last.empty_store(bench)
        (out / "bad.ssbak").write_bytes(data[: int(len(data) * part)])
        last.push(bench, out / "bad.ssbak", "bad.ssbak")
        whole = restore(bench, file="bad.ssbak") or {}
        untouched = not bench.ids("sms")
        done = restore(bench, file="bad.ssbak", messagesOnly=True) or {}
        found = bkp_strict.compare(messages, bkp_strict.read(bench), restored=True)
        say("%d bytes cut at %g: %s, nothing written %s; messages only: %s added %s, %d of %d back, "
            "not whole messages of the file: %d extra, differs %s" % (
                len(data), part, whole.get("end"), untouched, done.get("end"), done.get("added"),
                len(messages) - len(found["lost"]), len(messages), len(found["extra"]), found["differs"]))
    say("crashes %d" % bench.crashes())


# Row 8: messages arriving.

def _code(bench, number):
    bench.device.console("sms send %s %d is your OTP. msg %06d %s" % (
        last.OWN, 100_000 + number % 899_999, number, MARK))


def _arrive(bench, count, busy):
    sent = {}
    while len(sent) < count and busy():
        number = bench.number()
        sent[number] = time.time()
        _code(bench, number)
        time.sleep(1)
    return sent


def _arrived(bench, sent, above, seconds=600):
    began = time.monotonic()
    while time.monotonic() - began < seconds:
        if set(sent) <= {row["msg"] for row in bench.sms_rows("_id>%d" % above)}:
            return round(time.monotonic() - began)
        bench.sleep(5)
    return None


def _report(bench, step, sent, above):
    waited = _arrived(bench, sent, above)
    rows = {int(row["_id"]): row["msg"] for row in bench.sms_rows("_id>%d" % above)}
    first = {}
    for post in msgparse.enqueued(bench.events()):
        row = msgparse.tag_row(post.tag)
        if row and rows.get(row[1]) in sent:
            first.setdefault(rows[row[1]], post.at / 1000)
    gaps = [at - sent[number] for number, at in first.items()]
    counts = Counter(rows.values())
    say("%s: %d codes, %d lost, %d doubled, %d alerted, median %s s (all in after %s s)" % (
        step, len(sent), sum(not counts[n] for n in sent), sum(counts[n] > 1 for n in sent), len(gaps),
        round(statistics.median(gaps), 2) if gaps else None, waited))


def during(bench, out):
    count = bench.count or 3000
    last.empty_store(bench)
    last.seed(bench, count, 20, PICTURE)
    bench.start_app_data()
    bench.can_sound(60)
    messages = bkp_store.read_store(bench)

    top = bench.top("sms")
    bench.clear_events()
    idle = _arrive(bench, 30, lambda: True)
    _report(bench, "idle", idle, top)

    top = bench.top("sms")
    bench.clear_events()
    sent, runs, ends = {}, 0, Counter()
    began = time.monotonic()
    while len(sent) < 100 and runs < 60:
        bkp_device.send(bench, "bkp-backup", protect=False)
        runs += 1
        running = lambda: not bench.app_file("%s/bkp-backup.json" % last.LAB).strip()  # noqa: E731
        sent.update(_arrive(bench, 100 - len(sent), running))
        ends[(bkp_device.wait_for(bench, "bkp-backup", LONG) or {}).get("end")] += 1
    say("%d backups one after the other in %.0f s: %s" % (runs, time.monotonic() - began, dict(ends)))
    _report(bench, "during backups", sent, top)
    arrived = set(idle) | set(sent)
    say("store after them: %s" % bkp_judge.judge(messages, bkp_store.read_store(bench), arrived))

    backup(bench, protect=False)
    everything = bkp_store.read_store(bench)
    seeded = max(m.row for m in messages if m.kind == "sms")
    bench.shell("content delete --uri content://sms --where '_id<=%d'" % seeded, LONG)
    bench.shell("content delete --uri content://mms", LONG)
    top = bench.top("sms")
    bench.clear_events()
    began = time.monotonic()
    bkp_device.send(bench, "bkp-restore", xml=False, messagesOnly=False, protect=False, wait=LONG)
    running = lambda: not bench.app_file("%s/bkp-restore.json" % last.LAB).strip()  # noqa: E731
    bench.sleep(2)
    sent = _arrive(bench, 100, running)
    answer = bkp_device.wait_for(bench, "bkp-restore", LONG + 100) or {}
    settle(bench, 2400)
    say("restore: %s added %s, at rest after %.0f s" % (
        answer.get("end"), answer.get("added"), time.monotonic() - began))
    _report(bench, "during the restore", sent, top)
    say("store after it: %s" % bkp_judge.judge(everything, bkp_store.read_store(bench), set(sent)))
    say("crashes %d" % bench.crashes())


# Row 10, what the clock part does not have.

def clockmore(bench, out):
    day, hour = 86_400, 3600
    bench.shell("settings put global auto_time 0")
    try:
        for name, jumps in (("exactly 24 hours", [24 * hour]), ("3 x 23 hours", [23 * hour] * 3)):
            last._date(bench, int(bench.clock()))
            last.empty_store(bench)
            last.seed(bench, 20)
            bench.start_app_data()
            chosen = sorted(bkp_store.read_store(bench), key=lambda m: m.row)[:5]
            say(name, "binned:", ask(bench, "bkp-decide", LONG, bin=",".join("s%d" % m.row for m in chosen),
                                     limit=7, age=6).get("done"))
            ask(bench, "bkp-empty", LONG)
            for index, jump in enumerate(jumps, 1):
                last._date(bench, last._now(bench) + jump)
                reopen(bench)
                bench.sleep(8)
                waits = ask(bench, "bkp-empty", LONG)["waits"]
                say("%s, jump %d (%+.2f days): %d of 20 left, waits %s, %s s since boot" % (
                    name, index, (last._now(bench) - bench.clock()) / day, len(bench.ids("sms")), waits,
                    bench.ask("cat /proc/uptime").split(".")[0]))
    finally:
        last._date(bench, int(bench.clock()))
        bench.shell("settings put global auto_time 1")


# Row 11: 50,000.

def _worker(bench):
    found = bench.ask("su 0 sqlite3 -cmd '.timeout 8000' %s \"select state,run_attempt_count from WorkSpec where "
                      "worker_class_name like '%%RestoreWorker'\" 2>/dev/null || true" % DATABASE).strip()
    return found.replace("\n", " ") or "none"


def _count(bench):
    return bench.ask("su 0 sqlite3 -cmd '.timeout 8000' %s 'select count(*) from sms'" % bench.store_path).strip()


# With no message added for this long, the threads are written down every 10 s.
STILL_SECONDS = 120


def _dump(bench, out, at):
    pid = bench.pid()
    if pid:
        (out / ("threads-%05d.txt" % at)).write_text(bench.ask("su 0 debuggerd -j %s 2>&1 || true" % pid, 120))


def _import(bench, out, count, label, seconds=2700):
    """One import of the file in the Lab's folder, told minute by minute."""
    bench.as_app("rm -f %s/bkp-restore.json" % last.LAB)
    began = time.monotonic()
    seen, next_line, answer = None, 60, {}
    restarted = None  # (when, count) of a new start that has added nothing yet.
    rows, moved = int(_count(bench) or 0), began
    with last.Memory(bench, every=2) as memory:
        bkp_device.send(bench, "bkp-restore", xml=True, messagesOnly=False, wait=3600)
        while time.monotonic() - began < seconds:
            time.sleep(5)
            at = time.monotonic() - began
            worker, now = _worker(bench), int(_count(bench) or 0)
            if now != rows:
                if restarted:
                    say("%s %5.0f s: adding again %.0f s after that start" % (label, at, at - restarted[0]))
                    restarted = None
                rows, moved = now, time.monotonic()
            if worker != seen:
                say("%s %5.0f s: worker (state, attempts) %s, %d in the store" % (label, at, worker, now))
                if seen is not None and worker.startswith("1|"):
                    restarted = (at, now)
                seen = worker
            if at >= next_line:
                say("%s %5.0f s: %d in the store" % (label, at, now))
                next_line += 60
            if time.monotonic() - moved > STILL_SECONDS and worker.startswith("1|") and label == "first":
                _dump(bench, out, int(at))
                time.sleep(5)
            text = bench.app_file("%s/bkp-restore.json" % last.LAB).strip()
            if text:
                answer = json.loads(text)
                break
    say("%s: %s %s, added %s, already here %s, refused %s, skipped %s, %d in the store, %.0f s, peak %d MB" % (
        label, answer.get("end"), answer.get("problem"), answer.get("added"), answer.get("alreadyHere"),
        answer.get("refused"), answer.get("skipped"), int(_count(bench) or 0), time.monotonic() - began, memory.mb))


def huge(bench, out):
    count = bench.count or 50_000
    last.empty_store(bench)
    now = int(bench.clock()) * 1000
    with (out / "export.xml").open("w", encoding="utf-8") as file:
        file.write('<?xml version="1.0" encoding="UTF-8" standalone="yes" ?>\n<smses count="%d">\n' % count)
        for index in range(count):
            file.write('<sms protocol="0" address="+1555000%04d" date="%d" type="1" subject="null" body="msg %06d '
                       'made up %s" toa="null" sc_toa="null" service_center="null" read="1" status="-1" '
                       'locked="0" date_sent="0" />\n' % (index % 40, now - index * 60_000, index, MARK))
        file.write("</smses>\n")
    last.push(bench, out / "export.xml", "export.xml")
    say("%d SMS in a %d-byte file" % (count, (out / "export.xml").stat().st_size))
    _import(bench, out, count, "first")
    settle(bench)
    say("rows with one text twice: %s" % bench.ask(
        "su 0 sqlite3 %s 'select count(*) - count(distinct body) from sms'" % bench.store_path).strip())
    _import(bench, out, count, "again")
    say("crashes %d" % bench.crashes())


last.PARTS_OF.update({"source": source, "target": target, "steps": steps, "folder": folder, "full": full,
                      "partial": partial, "during": during, "clockmore": clockmore, "huge": huge})


if __name__ == "__main__":
    sys.exit(last.main())
