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
import bkp_strict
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


def seed(bench, sms, mms=0, size=0):
    """Made-up messages written by the app, in parts. Returns the first number."""
    first = bench.number(sms + mms)
    done = 0
    while done < sms:
        count = min(CHUNK, sms - done)
        last = done + count == sms
        answer = ask(bench, "bkp-seed", LONG, sms=count, mms=mms if last else 0, start=first + done,
                     bytes=size if last else 0)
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

    def __init__(self, bench, every=0.5):
        self.every = every
        self.bench, self.peak, self.over = bench, 0, threading.Event()

    def _watch(self):
        while not self.over.is_set():
            try:
                self.peak = max(self.peak, bkp_files.pss(self.bench.ask("dumpsys meminfo %s" % PKG)))
            except Exception:  # noqa: BLE001 - a missed sample.
                pass
            self.over.wait(self.every)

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
    seed(bench, 500, 10, 3000)
    bench.start_app_data()
    messages = bkp_store.read_store(bench)
    strict = bkp_strict.read(bench)
    say("export:", ask(bench, "bkp-xml-export", LONG))
    empty_store(bench)
    answer = restore(bench, xml=True)
    say("import: %s added %s; %s" % (answer.get("end"), answer.get("added"), verdict(bench, messages)))
    say("strict: %s" % bkp_strict.compare(strict, bkp_strict.read(bench), restored=True))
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


# Rows 8 and 9.


# `bkp_final` adds the rest.
PARTS_OF = {"damage": damage, "clock": clock, "role": role, "reuse": reuse, "newest": newest, "xml": xml,
            "hostile": hostile}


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
        # What a script pushed in, or exported, is a backup or an export and may hold the marker.
        bench.as_app("rm -f %s/*.ssbak %s/export.xml" % (LAB, LAB))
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
