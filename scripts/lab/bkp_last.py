#!/usr/bin/env python3
"""The last proofs of backup, restore, removal and XML on emulators, one part a run:

    bkp_last.py source <serial>      the file and the store it is of, into --out
    bkp_last.py target <serial>      that file restored beside other messages
    bkp_last.py damage <serial>      the file of `source`, changed and cut
    bkp_last.py clock|role|reuse|full|folder <serial>
    bkp_last.py xml|hostile|huge <serial>
    bkp_last.py large <serial>       10,000 messages: times, memory, and messages arriving meanwhile

Only an emulator whose AVD name starts with "SabLab_". Its messages are removed."""

import argparse
import json
import pickle
import statistics
import sys
import threading
import time
from collections import Counter
from pathlib import Path

import bkp_device
import bkp_files
import bkp_judge
import bkp_marker
import bkp_store
import labkit
import msg_marker
import msgparse
from datamarks import Verdict
from msg_marker import MARK, OTHER_APPS
from msgdevice import PARTS, PKG, SENDER, MsgDevice

LAB = bkp_device.FOLDER
BACKUPS = bkp_marker.BACKUPS
OWN = SENDER + "000007"
TWIN = "+447700900123"
CHUNK = 2500
LONG = 900
# Between two codes: closer, and the emulator itself queues them.
GAP_SECONDS = 2


def say(*words):
    print(*words, flush=True)


# The device.

def ask(bench, name, seconds=180, **args):
    found = bkp_device.ask(bench, name, seconds=seconds, **args)
    if found is None:
        raise labkit.LabError("%s gave no answer" % name)
    return found


def restore(bench, seconds=LONG, **args):
    """One restore or look. None where the process ended."""
    args = dict({"xml": False, "messagesOnly": False, "protect": False}, wait=seconds, **args)
    bkp_device.send(bench, "bkp-restore", **args)
    return bkp_device.wait_for(bench, "bkp-restore", seconds + 30)


def empty_store(bench):
    for kind in ("sms", "mms"):
        bench.shell("content delete --uri content://%s" % kind, LONG)


def seed(bench, sms, mms=0):
    """Made-up messages written by the app, in parts. Returns the first number."""
    first = bench.number(sms + mms)
    done = 0
    while done < sms:
        count = min(CHUNK, sms - done)
        last = done + count == sms
        answer = ask(bench, "bkp-seed", LONG, sms=count, mms=mms if last else 0, start=first + done)
        if answer.get("sms") != count or answer.get("mms") != (mms if last else 0):
            raise labkit.LabError("Not every message was written")
        done += count
    return first


def push(bench, local, name):
    staged = "/data/local/tmp/" + name
    bench.device._adb("push", str(local), staged, timeout=LONG)
    bench.shell("chmod 644 %s" % staged)
    bench.as_app("mkdir -p %s; cp %s %s/%s" % (LAB, staged, LAB, name))
    bench.shell("rm -f %s" % staged)


def pull_backup(bench, local):
    newest = bench.ask("sh -c 'ls -t %s/sabsorted-backup-*.ssbak'" % BACKUPS).split()[0]
    bench.device._adb("pull", newest, str(local), timeout=LONG)


def files(bench):
    """[size] of what the backup folder holds."""
    root = "su 0 " if bench.rooted else ""
    out = bench.ask(root + "sh -c 'stat -c %%s %s/* %s/.[!.]* 2>/dev/null || true'" % (BACKUPS, BACKUPS))
    return sorted(int(size) for size in out.split())


def settle(bench, seconds=LONG):
    """Waits until nothing of the app is under way."""
    end = bench.clock() + seconds
    while True:
        state = bkp_device.ask(bench, "bkp-state", seconds=60) or {}
        if state and not any(state.get(work) in ("RUNNING", "WAITING") for work in ("restore", "removal", "backup")):
            return state
        if bench.clock() >= end:
            raise labkit.LabError("The app did not come to rest")
        bench.sleep(3)


def kill(bench):
    """Ends the process. The holder of the role may be started anew at once, which is as good."""
    was = bench.pid()
    try:
        bench.kill()
    except labkit.LabError:
        if bench.pid() == was:
            raise


def reopen(bench):
    if bench.pid():
        kill(bench)
    bench.next_start()


def posted(bench):
    """The message alerts in the event log: [tag]."""
    return [post.tag for post in msgparse.enqueued(bench.events()) if msgparse.tag_row(post.tag)]


class Memory:
    """The app's largest total memory seen while the block runs, in megabytes, and the seconds it took."""

    def __init__(self, bench):
        self.bench, self.peak, self.over = bench, 0, threading.Event()

    def _watch(self):
        while not self.over.is_set():
            try:
                self.peak = max(self.peak, bkp_files.pss(self.bench.ask("dumpsys meminfo %s" % PKG)))
            except Exception:  # noqa: BLE001 - a missed sample.
                pass
            self.over.wait(0.5)

    def __enter__(self):
        self.began = time.monotonic()
        self.thread = threading.Thread(target=self._watch, daemon=True)
        self.thread.start()
        return self

    def __exit__(self, *ignored):
        self.over.set()
        self.thread.join()
        self.seconds = round(time.monotonic() - self.began, 1)
        self.mb = round(self.peak / 1024)


def verdict(bench, wanted, arrived=()):
    return bkp_judge.judge(wanted, bkp_store.read_store(bench), arrived)


def clean(findings):
    return not any(findings.values())


def decisions(bench, messages):
    """Counter of (print, flags) of what the app says the person decided, by the messages' prints."""
    by_id = {"%s%d" % (m.kind[0], m.row): m.print for m in messages}
    notes = ask(bench, "bkp-decisions", LONG)["notes"]
    return Counter((by_id.get(note.split(":")[0], "?"), note.split(":")[1]) for note in notes)


# Rows 1 and 2.

# {print: what it was made of}. The messages are made up; kept only to name the field that differs.
SAID = {}
_message = bkp_judge.message


def _noting(kind, row, address, date, box, text, parts=()):
    if isinstance(address, list):
        # What Android writes where a message was stored with no recipient. It is no address.
        address = [person for person in address if person[1] != "insert-address-token"]
    found = _message(kind, row, address, date, box, text, parts)
    SAID[found.print] = {"address": address, "date": date, "box": box, "text": text, "parts": sorted(parts)}
    return found


bkp_judge.message = _noting


def differing(file, here, names):
    """{field: how many of the changed messages differ in it}"""
    found = Counter()
    for old in file["messages"]:
        if old.number not in names:
            continue
        for new in (m for m in here if m.number == old.number):
            a, b = file["said"].get(old.print, {}), SAID.get(new.print, {})
            found.update(field for field in a if a[field] != b.get(field))
    return dict(found)

def source(bench, out):
    empty_store(bench)
    first = seed(bench, 300, 10)
    now = int(bench.clock()) * 1000
    for index in range(3):
        for _ in range(2):
            bkp_store.seed_sms(bench, TWIN,
                               "msg %06d made up %s" % (first + 400 + index, MARK), now - (index + 2) * 60_000)
    bench.start_app_data()
    messages = bkp_store.read_store(bench)
    sms = sorted((m for m in messages if m.kind == "sms"), key=lambda m: m.row)
    ids = lambda chosen: ",".join("%s%d" % (m.kind[0], m.row) for m in chosen)  # noqa: E731
    pictures = [m for m in messages if m.kind == "mms"]
    done = ask(bench, "bkp-decide", LONG, star=ids(sms[:5] + pictures[:1]), archive=ids(sms[5:6]),
               bin=ids(sms[10:15]), limit=30)
    noted = decisions(bench, messages)
    answer = ask(bench, "bkp-backup", LONG, protect=True)
    pull_backup(bench, out / "made.ssbak")
    bench.sleep(65)  # A name is to the minute.
    ask(bench, "bkp-backup", LONG, protect=False)
    pull_backup(bench, out / "plain.ssbak")
    rows = bkp_store._provider(bench, "sms", bkp_store.SMS)
    twenty = [{k: row[k] for k in ("address", "body", "date", "type")} for row in rows
              if row["type"] in ("1", "2")][20:40]
    (out / "source.pickle").write_bytes(pickle.dumps(
        {"messages": messages, "noted": noted, "twenty": twenty, "said": dict(SAID)}))
    say("source: %d messages (%d pictures), decide %s, %d noted, backup %s %s, file %d bytes" % (
        len(messages), len(pictures), done, sum(noted.values()), answer.get("end"), answer.get("messages"),
        (out / "made.ssbak").stat().st_size))


def target(bench, out):
    made = pickle.loads((out / "source.pickle").read_bytes())
    empty_store(bench)
    for row in made["twenty"]:
        bkp_store.seed_sms(bench, row["address"], row["body"], int(row["date"]), int(row["type"]))
    now = int(bench.clock()) * 1000
    base = max(m.number or 0 for m in made["messages"]) + 1000
    for index in range(30):
        bkp_store.seed_sms(bench, OWN, "msg %06d own %s" % (base + index, MARK), now - (index + 1) * 60_000)
    bench.start_app_data()
    before = bkp_store.read_store(bench)
    numbers = {m.number for m in made["messages"]}
    own = [m for m in before if m.number not in numbers]
    say("target: %d before, %d own, %d the same as in the file" % (len(before), len(own), len(before) - len(own)))
    locked = not bench.plain
    push(bench, out / ("made.ssbak" if locked else "plain.ssbak"), "made.ssbak")
    bench.clear_events()
    wrong = restore(bench, file="made.ssbak", protect=True, wrong=True) if locked else {}
    say("wrong passphrase: %s %s, store changed: %s" % (
        wrong.get("end"), wrong.get("problem"), bkp_store.read_store(bench) != before))
    bench.plan("after AddingStore.insertSms 100")
    bkp_device.send(bench, "bkp-about")
    kill(bench)
    ask(bench, "bkp-about")
    answer = restore(bench, file="made.ssbak", protect=locked)
    say("ended in the middle: answer %s, rule met %s" % (answer, bool(bench.fired())))
    bench.as_app("rm -f %s/plan" % PARTS)
    half = len(bkp_store.read_store(bench))
    reopen(bench)
    settle(bench)
    expected = made["messages"] + own
    after = bkp_store.read_store(bench)
    findings = bkp_judge.judge(expected, after)
    say("at death %d in the store; after going on %d, expected %d: %s" % (half, len(after), len(expected), findings))
    if findings["changed"] and made.get("said"):
        changed = set(findings["changed"])
        say("changed in:", differing(made, after, changed))
        old = next(m for m in made["messages"] if m.number in changed)
        new = next(m for m in after if m.number == old.number)
        say("one, in the file:", made["said"][old.print])
        say("one, here:", SAID[new.print])
    noted = decisions(bench, after)
    say("decisions: file %d, here %d, missing %d, more %d" % (
        sum(made["noted"].values()), sum(noted.values()), sum((made["noted"] - noted).values()),
        sum((noted - made["noted"]).values())))
    again = restore(bench, file="made.ssbak", protect=locked)
    say("second restore: %s added %s, %s" % (again.get("end"), again.get("added"), verdict(bench, expected)))
    outbox = bench.ids("sms", "type=4 OR type=6")
    say("waiting to be sent: %d; message alerts: %d" % (len(outbox), len(posted(bench))))


# Row 7.

def damage(bench, out):
    made = pickle.loads((out / "source.pickle").read_bytes())
    wanted = Counter(m.print for m in made["messages"])
    data = (out / "made.ssbak").read_bytes()
    empty_store(bench)
    for name, bad in bkp_files.damaged(data):
        (out / "bad.ssbak").write_bytes(bad)
        push(bench, out / "bad.ssbak", "bad.ssbak")
        look = restore(bench, file="bad.ssbak", protect=True, lookOnly=True)
        untouched = not bkp_store.read_store(bench)
        line = "%s (%d bytes): %s %s damaged=%s inFile=%s, written before agreeing: %s" % (
            name, len(bad), look.get("end"), look.get("problem"), look.get("damaged"), look.get("inFile"),
            not untouched)
        if look.get("end") == "NOT_BEGUN":
            whole = restore(bench, file="bad.ssbak", protect=True)
            got = bkp_store.read_store(bench)
            if look.get("damaged"):
                line += "; without messagesOnly: %s %d rows" % (whole.get("end"), len(got))
                done = restore(bench, file="bad.ssbak", protect=True, messagesOnly=True)
                got = bkp_store.read_store(bench)
                line += "; messagesOnly: %s added %s" % (done.get("end"), done.get("added"))
            else:
                line += "; restored: %s added %s" % (whole.get("end"), whole.get("added"))
            odd = sum((Counter(m.print for m in got) - wanted).values())
            line += "; %d rows, %d not whole messages of the file" % (len(got), odd)
            empty_store(bench)
        say(line)
    say("crashes: %d" % bench.crashes())


# Row 10.

def _date(bench, epoch):
    bench.shell("su 0 toybox date -u @%d >/dev/null; su 0 am broadcast -a android.intent.action.TIME_SET "
                ">/dev/null" % epoch)


def _now(bench):
    return int(bench.ask("date +%s"))


def _booted(bench):
    try:
        return bench.device.shell("getprop sys.boot_completed").strip() == "1"
    except labkit.LabError:
        return False


def clock(bench, out):
    empty_store(bench)
    seed(bench, 20)
    bench.start_app_data()
    chosen = sorted(bkp_store.read_store(bench), key=lambda m: m.row)[:5]
    ids = ",".join("s%d" % m.row for m in chosen)
    say("binned:", ask(bench, "bkp-decide", LONG, bin=ids, limit=7, age=6))

    def look(step):
        reopen(bench)
        bench.sleep(8)
        waits = ask(bench, "bkp-empty", LONG)["waits"]
        left = len(bkp_store.read_store(bench))
        say("%s: %d of 20 left, waits %s, boot time %s s" % (
            step, left, waits, bench.ask("cat /proc/uptime").split(".")[0]))

    bench.shell("settings put global auto_time 0")
    try:
        start = _now(bench)
        day = 86_400
        look("now")
        _date(bench, start + 60 * day)
        look("+60 days")
        _date(bench, int(bench.clock()))
        look("back")
        _date(bench, int(bench.clock()) + 3 * day)
        look("+3 days")
        try:
            bench.shell("reboot")
        except labkit.LabError:
            pass  # The connection ends with the device.
        bench.sleep(30)
        end = time.monotonic() + 200
        while not _booted(bench):
            if time.monotonic() >= end:
                raise labkit.LabError("The emulator did not start again")
            time.sleep(3)
        bench.sleep(15)
        say("restarted; date is %+.1f days from the real one" % ((_now(bench) - bench.clock()) / day))
        _date(bench, _now(bench) + 2 * day)
        look("+2 days more")
    finally:
        _date(bench, int(bench.clock()))
        bench.shell("settings put global auto_time 1")


# Row 9.

def _chosen(bench, count):
    messages = sorted(bkp_store.read_store(bench), key=lambda m: m.row)
    return messages, messages[-count:]


def role(bench, out):
    empty_store(bench)
    seed(bench, 40)
    bench.start_app_data()
    messages, gone = _chosen(bench, 10)
    bench.plan("before RemovingStore.delete 4")
    kill(bench)
    ask(bench, "bkp-about")
    bkp_device.send(bench, "bkp-remove", ids=",".join("s%d" % m.row for m in gone), due=False)
    say("ended at delete 4:", bkp_device.wait_for(bench, "bkp-remove", 90), "met", bool(bench.fired()))
    bench.as_app("rm -f %s/plan" % PARTS)
    # Another messaging app takes the role, as a person would choose it.
    other = "com.google.android.apps.messaging"
    bench.shell("pm enable %s >/dev/null" % other)
    bench.give_role(other)
    held = len(bkp_store.read_store(bench))
    reopen(bench)
    bench.sleep(20)
    without = len(bkp_store.read_store(bench))
    bench.give_role(PKG)
    bench.shell("pm disable-user --user 0 %s >/dev/null" % other)
    reopen(bench)
    settle(bench)
    expected = [m for m in messages if m not in gone]
    say("without the role %d -> %d in the store; with it back: %d, %s" % (
        held, without, len(bkp_store.read_store(bench)), verdict(bench, expected)))


def reuse(bench, out):
    empty_store(bench)
    seed(bench, 20)
    bench.start_app_data()
    messages, (newest,) = _chosen(bench, 1)
    bench.plan("before RemovingStore.delete 1")
    kill(bench)
    ask(bench, "bkp-about")
    bkp_device.send(bench, "bkp-remove", ids="s%d" % newest.row, due=False)
    say("ended before the delete:", bkp_device.wait_for(bench, "bkp-remove", 90), "met", bool(bench.fired()))
    bench.as_app("rm -f %s/plan" % PARTS)
    bkp_store.delete(bench, "sms", [newest.row])
    number = bench.number()
    bkp_store.seed_sms(bench, OWN, "msg %06d new %s" % (number, MARK), int(bench.clock()) * 1000)
    row = bench.top("sms")
    say("deleted id %d, inserted id %d" % (newest.row, row))
    reopen(bench)
    settle(bench)
    now = bkp_store.read_store(bench)
    expected = [m for m in messages if m != newest] + [m for m in now if m.number == number]
    say("the new one is there: %s; %s" % (any(m.number == number for m in now), verdict(bench, expected)))


# Rows 5 and 6.

def _fill(bench, leave_mb):
    free = int(bench.ask("df -k /data").split()[-3])
    bench.shell("su 0 fallocate -l %d /data/local/tmp/fill" % ((free - leave_mb * 1024) * 1024))
    say("filled: %s kB free" % bench.ask("df -k /data").split()[-3])


def full(bench, out):
    empty_store(bench)
    seed(bench, 3000, 10)
    bench.start_app_data()
    first = ask(bench, "bkp-backup", LONG, protect=False)
    old = files(bench)
    say("first backup %s, files %s" % (first.get("end"), old))
    for leave in (20, 0):
        _fill(bench, leave)
        try:
            answer = bkp_device.ask(bench, "bkp-backup", seconds=240, protect=False) or {}
            now = files(bench)
            say("backup with %d MB left: %s %s; files %s; the old one still there: %s" % (
                leave, answer.get("end"), answer.get("problem") or answer.get("thrown"), now, old[0] in now))
        finally:
            bench.shell("su 0 rm -f /data/local/tmp/fill")
    reopen(bench)
    settle(bench)
    say("after space was made: backup", ask(bench, "bkp-backup", LONG, protect=False).get("end"))
    messages = bkp_store.read_store(bench)
    empty_store(bench)
    for leave in (20,):
        _fill(bench, leave)
        try:
            answer = restore(bench, seconds=300) or {}
            say("restore with %d MB left: %s %s added %s, %d in the store" % (
                leave, answer.get("end"), answer.get("problem") or answer.get("thrown"), answer.get("added"),
                len(bkp_store.read_store(bench))))
        finally:
            bench.shell("su 0 rm -f /data/local/tmp/fill")
    reopen(bench)
    settle(bench)
    if len(bkp_store.read_store(bench)) < len(messages):
        say("did not go on by itself; asked again:", restore(bench))
    say("after space was made: %s, %s; crashes %d" % (
        len(bkp_store.read_store(bench)), verdict(bench, messages), bench.crashes()))
    # Stacks only: the app's exceptions carry no message text, and what does is marked and counted below.
    (out / "crash.log").write_text(bench.shell("logcat -b crash -d"))


def folder(bench, out):
    empty_store(bench)
    seed(bench, 100)
    bench.start_app_data()
    ask(bench, "bkp-backup", LONG, protect=False)
    say("before: files", files(bench), ask(bench, "bkp-state").get("records"))
    bench.shell("su 0 rm -rf %s /data/media/0/Documents/SabSorted" % BACKUPS)
    reopen(bench)
    bench.sleep(5)
    state = ask(bench, "bkp-state")
    say("folder deleted: files", files(bench), "records", state.get("records"), "problem", state.get("problem"))
    answer = ask(bench, "bkp-backup", LONG, protect=False)
    state = ask(bench, "bkp-state")
    say("next backup: %s %s; files %s; records %s" % (
        answer.get("end"), answer.get("problem"), files(bench), state.get("records")))


# The backup the app finds by itself.

def newest(bench, out):
    empty_store(bench)
    seed(bench, 20)
    bench.start_app_data()
    ask(bench, "bkp-backup", LONG, protect=False)
    seed(bench, 10)
    bench.sleep(65)  # A name is to the minute.
    ask(bench, "bkp-backup", LONG, protect=False)
    for step, found in (("newest", 0), ("before it", 1)):
        say("%s: %s messages" % (step, restore(bench, found=found, lookOnly=True).get("inFile")))
    name = bench.ask("sh -c 'ls -t %s/sabsorted-backup-*.ssbak'" % BACKUPS).split()[0]
    bench.shell("su 0 sh -c 'echo damaged > %s'" % name)
    say("newest damaged: %s" % restore(bench, found=0, lookOnly=True).get("problem"))
    say("older than it: %s messages" % restore(bench, found=1, lookOnly=True).get("inFile"))


# Row 11.

def xml(bench, out):
    empty_store(bench)
    seed(bench, 500, 10)
    bench.start_app_data()
    messages = bkp_store.read_store(bench)
    say("export:", ask(bench, "bkp-xml-export", LONG))
    empty_store(bench)
    answer = restore(bench, xml=True)
    after = bkp_store.read_store(bench)
    findings = bkp_judge.judge(messages, after)
    say("import: %s added %s; %s" % (answer.get("end"), answer.get("added"), findings))
    if findings["changed"]:
        old = next(m for m in messages if m.number == findings["changed"][0])
        new = next(m for m in after if m.number == old.number)
        say("changed in:", differing({"messages": messages, "said": SAID}, after, set(findings["changed"])))
        say("one, before:", SAID[old.print])
        say("one, after:", SAID[new.print])
    again = restore(bench, xml=True)
    say("again: added %s; %s" % (again.get("added"), verdict(bench, messages)))


def hostile(bench, out):
    empty_store(bench)
    seed(bench, 20)
    before = bkp_store.read_store(bench)
    bench.device.clear_log("-b crash", bench.sleep)
    for name, data in bkp_files.hostile():
        (out / "export.xml").write_bytes(data)
        push(bench, out / "export.xml", "export.xml")
        with Memory(bench) as memory:
            answer = restore(bench, seconds=400, xml=True)
        say("%s (%d bytes): %s %s, %.1f s, peak %d MB, store unchanged %s" % (
            name, len(data), (answer or {}).get("end"), (answer or {}).get("problem"), memory.seconds, memory.mb,
            bkp_store.read_store(bench) == before))
    say("crashes: %d" % bench.crashes())


def huge(bench, out):
    count = bench.count or 50_000
    empty_store(bench)
    now = int(bench.clock()) * 1000
    with (out / "export.xml").open("w", encoding="utf-8") as file:
        file.write('<?xml version="1.0" encoding="UTF-8" standalone="yes" ?>\n<smses count="%d">\n' % count)
        for index in range(count):
            file.write('<sms protocol="0" address="+1555000%04d" date="%d" type="1" subject="null" body="msg %06d '
                       'made up %s" toa="null" sc_toa="null" service_center="null" read="1" status="-1" '
                       'locked="0" date_sent="0" />\n' % (index % 40, now - index * 60_000, index, MARK))
        file.write("</smses>\n")
    push(bench, out / "export.xml", "export.xml")
    with Memory(bench) as memory:
        answer = restore(bench, seconds=1200, xml=True)
    rows = len(bench.ids("sms"))
    say("%d SMS from XML: %s %s added %s, %d in the store, %.0f s, peak %d MB, crashes %d" % (
        count, (answer or {}).get("end"), (answer or {}).get("problem"), (answer or {}).get("added"), rows,
        memory.seconds, memory.mb, bench.crashes()))


# Rows 8 and 9.

def _code(bench, number):
    bench.device.console("sms send %s %d is your OTP. msg %06d %s" % (OWN, 100_000 + number % 899_999, number, MARK))


def _arrive(bench, count, busy):
    """Codes sent while `busy()` holds, at most `count`. {number: when it was sent, by this machine's clock}."""
    sent = {}
    while len(sent) < count and busy():
        number = bench.number()
        sent[number] = time.time()
        _code(bench, number)
        time.sleep(GAP_SECONDS)
    return sent


def _arrived(bench, sent, above, seconds=600):
    """Waits until every code of `sent` is in the store. Returns the seconds it took, or None."""
    began = time.monotonic()
    while time.monotonic() - began < seconds:
        if set(sent) <= {row["msg"] for row in bench.sms_rows("_id>%d" % above)}:
            return round(time.monotonic() - began)
        bench.sleep(5)
    return None


def _latency(bench, sent, above):
    """(median seconds from sending to the alert's post, how many were posted)."""
    rows = {int(row["_id"]): row["msg"] for row in bench.sms_rows("_id>%d" % above)}
    first = {}
    for post in msgparse.enqueued(bench.events()):
        row = msgparse.tag_row(post.tag)
        if row and rows.get(row[1]) in sent:
            first.setdefault(rows[row[1]], post.at / 1000)
    gaps = [at - sent[number] for number, at in first.items()]
    return (round(statistics.median(gaps), 2) if gaps else None), len(gaps)


def _working(bench, name, out, count, above, **args):
    """A command with codes arriving while it runs: (answer, numbers sent, memory)."""
    bench.clear_events()
    with Memory(bench) as memory:
        bkp_device.send(bench, name, **args)
        busy = lambda: not bench.app_file("%s/%s.json" % (LAB, name)).strip()  # noqa: E731
        sent = _arrive(bench, count, busy)
        answer = bkp_device.wait_for(bench, name, LONG + 100)
    return answer, sent, memory


def large(bench, out):
    count = bench.count or 10_000
    empty_store(bench)
    began = time.monotonic()
    seed(bench, count, 10)
    say("seeded %d in %.0f s" % (count + 10, time.monotonic() - began))
    bench.start_app_data()
    bench.can_sound(60)
    with Memory(bench) as memory:
        first = ask(bench, "bkp-backup", LONG, protect=False)
    say("backup: %s %s, %.0f s, peak %d MB" % (first.get("end"), first.get("messages"), memory.seconds, memory.mb))
    messages = bkp_store.read_store(bench)
    pull_backup(bench, out / "large.ssbak")
    top = bench.top("sms")
    bench.clear_events()
    left = [20]
    idle = _arrive(bench, 20, lambda: left[0] > 0)
    say("all in the store after %s s" % _arrived(bench, idle, top))
    median, alerted = _latency(bench, idle, top)
    say("idle: %d codes, %d alerted, median %s s" % (len(idle), alerted, median))

    top = bench.top("sms")
    answer, during, memory = _working(bench, "bkp-backup", out, 100, top, protect=False)
    say("all in the store after %s s" % _arrived(bench, during, top))
    median, alerted = _latency(bench, during, top)
    say("during a backup (%.0f s, %s): %d codes, %d alerted, median %s s, peak %d MB" % (
        memory.seconds, (answer or {}).get("end"), len(during), alerted, median, memory.mb))
    arrived = set(idle) | set(during)
    say("store after it:", verdict(bench, messages, arrived))

    ask(bench, "bkp-backup", LONG, protect=False)
    everything = bkp_store.read_store(bench)
    seeded = max(m.row for m in messages if m.kind == "sms")
    bench.shell("content delete --uri content://sms --where '_id<=%d'" % seeded, LONG)
    bench.shell("content delete --uri content://mms", LONG)
    top = bench.top("sms")
    bench.clear_events()
    with Memory(bench) as memory:
        bkp_device.send(bench, "bkp-restore", xml=False, messagesOnly=False, protect=False, wait=LONG)
        busy = lambda: not bench.app_file("%s/bkp-restore.json" % LAB).strip()  # noqa: E731
        bench.sleep(2)
        during = _arrive(bench, 100, busy)
        answer = bkp_device.wait_for(bench, "bkp-restore", LONG + 100)
    began = time.monotonic()
    settle(bench, 1800)
    say("restore at rest %.0f s after its answer; all codes in after %s s" % (
        time.monotonic() - began, _arrived(bench, during, top)))
    median, alerted = _latency(bench, during, top)
    say("restore: %s added %s, %.0f s, peak %d MB" % (
        (answer or {}).get("end"), (answer or {}).get("added"), memory.seconds, memory.mb))
    say("during it: %d codes, %d alerted, median %s s" % (len(during), alerted, median))
    say("store after it:", verdict(bench, everything, set(during)))
    other = [t for t in posted(bench) if msgparse.tag_row(t)[1] not in
             {int(row["_id"]) for row in bench.sms_rows("_id>%d" % top) if row["msg"] in during}]
    say("alerts for anything but what arrived: %d; crashes %d" % (len(set(other)), bench.crashes()))
    cut_large(bench, out, messages)


def cut_large(bench, out, messages):
    """A file of many pieces, cut: "messages only" is to give whole messages of the file, and only those."""
    wanted = Counter(m.print for m in messages)
    data = (out / "large.ssbak").read_bytes()
    for part in (0.5, 0.95):
        empty_store(bench)
        (out / "bad.ssbak").write_bytes(data[: int(len(data) * part)])
        push(bench, out / "bad.ssbak", "bad.ssbak")
        look = restore(bench, file="bad.ssbak", lookOnly=True) or {}
        done = restore(bench, file="bad.ssbak", messagesOnly=True) or {}
        got = bkp_store.read_store(bench)
        say("%d-byte file of %d cut at %g: %s damaged=%s inFile=%s; messagesOnly %s added %s; %d rows, "
            "%d not whole messages of the file" % (
                len(data), len(messages), part, look.get("end"), look.get("damaged"), look.get("inFile"),
                done.get("end"), done.get("added"), len(got), sum((Counter(m.print for m in got) - wanted).values())))


PARTS_OF = {"source": source, "target": target, "damage": damage, "clock": clock, "role": role, "reuse": reuse,
            "full": full, "folder": folder, "newest": newest, "xml": xml, "hostile": hostile, "huge": huge, "large": large}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("part", choices=list(PARTS_OF))
    parser.add_argument("serial")
    parser.add_argument("--out", required=True)
    parser.add_argument("--count", type=int, help="large and huge: fewer messages")
    parser.add_argument("--plain", action="store_true", help="target: the file without a passphrase")
    args = parser.parse_args(argv)
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    bench = MsgDevice(bkp_device.safe_device(args.serial), Verdict())
    bench.plain, bench.count = args.plain, args.count
    bench.prepare(fresh=True)
    for other in OTHER_APPS:
        bench.shell("pm disable-user --user 0 %s >/dev/null 2>&1 || true" % other)
    bench.base = 0, 0
    bench.shell("rm -rf %s; rm -f /data/local/tmp/fill" % BACKUPS)
    app, lines = bkp_marker.start(bench)
    try:
        PARTS_OF[args.part](bench, out)
        msg_marker._log(bench, app, lines)
        say("marker:", bkp_marker.judged(bkp_marker.look(bench, app, lines)))
    except Exception as error:  # noqa: BLE001 - only the type and our own words are printed.
        say("STOPPED: %s" % labkit.why(error), "at line", error.__traceback__.tb_next.tb_lineno
            if error.__traceback__.tb_next else error.__traceback__.tb_lineno)
        return 2
    finally:
        empty_store(bench)
        for other in OTHER_APPS:
            bench.shell("pm enable %s >/dev/null 2>&1 || true" % other)
        bench.finish()
    return 0


if __name__ == "__main__":
    sys.exit(main())
