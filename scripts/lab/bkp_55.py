#!/usr/bin/env python3
"""Backup on by default, and removal beside a running backup: `bkp_55.py <part> <serial>`.

default: on, by itself, once the app is the SMS app and the first import is done. reinstall: what stays and what
is offered. off: switched off before the first backup. passphrase: one set first is kept. permission: Android 8
without the storage permission. removal: 30 deletes while a backup runs.

Only an emulator whose AVD name starts with "SabLab_". Its messages are removed."""

import argparse
import sys
import time
from collections import Counter

import bkp_device
import bkp_final
import bkp_last as last
import bkp_marker
import bkp_strict
import labkit
import msgparse
from datadevice import PERMISSIONS
from datamarks import Verdict
from msg_marker import MARK, OTHER_APPS
from msgdevice import PARTS, PKG, SENDER, MsgDevice

say, ask, restore, LONG = last.say, last.ask, last.restore, last.LONG
STORAGE = ("READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE")


class Withheld(MsgDevice):
    """Installed without what an install would grant, the storage permission above all."""

    install_flags = ()

    def grant(self):
        for permission in PERMISSIONS:
            if permission not in STORAGE:
                self.shell("pm grant %s android.permission.%s 2>/dev/null || true" % (PKG, permission))


def files(bench):
    return bench.ask("ls %s 2>/dev/null || true" % bkp_marker.BACKUPS).split()


def install(bench, first_command):
    bench.shell("pm uninstall %s >/dev/null 2>&1 || true" % PKG)
    bench.first_command = first_command
    bench.prepare(fresh=True)


def wipe_folder(bench):
    bench.shell("content delete --uri content://media/external/file --where \"_data LIKE '%/Documents/SabSorted%'\"")
    bench.shell("rm -rf %s" % bkp_marker.BACKUPS)


def state(bench, step):
    found = ask(bench, "bkp-state")
    say("%s: on %s, state %s, problem %s, key %s, files in the folder %d, records %s" % (
        step, found["on"], found["state"], found["problem"], found["key"], len(files(bench)),
        [(r["messages"], r["protected"], r["verified"]) for r in found["records"]]))
    return found


def others_posted(bench):
    """Every alert posted that is not a message's."""
    return sorted(Counter(p.tag for p in msgparse.enqueued(bench.events()) if not msgparse.tag_row(p.tag)).items())


def send_codes(bench, seconds):
    sent, began = [], time.monotonic()
    while time.monotonic() - began < seconds:
        number = bench.number()
        sent.append(number)
        bench.device.console("sms send %s000007 123456 is your OTP. msg %06d %s" % (SENDER, number, MARK))
        time.sleep(2)
    return sent


def prepared_store(bench, sms, mms, size=0):
    """Messages in the store, and the app gone again."""
    install(bench, "bkp-off")
    last.empty_store(bench)
    # On screen: Android 17 ends a background process that writes this many rows.
    bench.open_lab()
    last.seed(bench, sms, mms, size)
    bench.shell("pm uninstall %s >/dev/null 2>&1 || true" % PKG)
    wipe_folder(bench)


def default(bench):
    prepared_store(bench, 3000, 10, 3000)
    bench.clear_events()
    install(bench, None)
    began = time.monotonic()
    sent = send_codes(bench, 30)
    say("when the codes ended: files %d" % len(files(bench)))
    first = None
    while time.monotonic() - began < 240:
        if files(bench) and first is None:
            first = time.monotonic() - began
        if first is not None:
            break
        time.sleep(2)
    say("first file %s s after the app was opened" % (None if first is None else round(first)))
    bench.sleep(20)
    found = state(bench, "by itself")
    read = ask(bench, "bkp-read", LONG)["read"]
    say("read whole: %s; codes arrived while it turned on %d" % ([(r["end"], r["messages"]) for r in read], len(sent)))
    sent += send_codes(bench, 2)
    bench.sleep(20)
    rows = Counter(row["msg"] for row in bench.sms_rows("type=1"))
    alerted = {msgparse.tag_row(p.tag) for p in msgparse.enqueued(bench.events()) if msgparse.tag_row(p.tag)}
    ids = {row["msg"]: int(row["_id"]) for row in bench.sms_rows("type=1")}
    say("codes %d: lost %d, doubled %d, alerted %d; other alerts posted %s; crashes %d; files %d; on %s" % (
        len(sent), sum(not rows[n] for n in sent), sum(rows[n] > 1 for n in sent),
        sum(any(row == ids.get(n) for _, row in alerted) for n in sent), others_posted(bench), bench.crashes(),
        len(files(bench)), found["on"]))


def reinstall(bench):
    before = files(bench)
    bench.shell("pm uninstall %s >/dev/null 2>&1 || true" % PKG)
    say("uninstalled: files %d of %d still there" % (len(files(bench)), len(before)))
    install(bench, "bkp-off")
    say("installed again, nothing picked: offered %s; files on the phone %d" % (ask(bench, "bkp-find", LONG),
                                                                                  len(files(bench))))


def off(bench):
    prepared_store(bench, 100, 3)
    bench.clear_events()
    install(bench, "bkp-off")
    bench.sleep(25)
    state(bench, "switched off before the role, then opened")
    last.reopen(bench)
    bench.sleep(20)
    state(bench, "after a restart of the app")
    try:
        bench.device._adb("reboot", timeout=60)
    except labkit.LabError:
        pass
    bench.sleep(20)
    bench.wait(lambda: last._booted(bench), 300, "the phone to start")
    bench.sleep(40)
    bench.unlock()
    last.reopen(bench)
    bench.sleep(20)
    state(bench, "after a restart of the phone")
    ask(bench, "bkp-now", LONG)
    bench.wait(lambda: files(bench), 120, "the file of back up now")
    bench.sleep(10)
    state(bench, "after back up now")
    read = ask(bench, "bkp-read", LONG)["read"]
    say("read whole: %s; other alerts %s; crashes %d" % (
        [(r["end"], r["messages"]) for r in read], others_posted(bench), bench.crashes()))


def passphrase(bench):
    prepared_store(bench, 100, 3)
    install(bench, "bkp-pass")
    bench.sleep(30)
    state(bench, "passphrase set before the role, then opened")
    last.reopen(bench)
    bench.sleep(20)
    ask(bench, "bkp-now", LONG)
    bench.sleep(20)
    found = state(bench, "after a restart and back up now")
    read = ask(bench, "bkp-read", LONG)["read"]
    say("read with the passphrase: %s; protected %s" % (
        [r["end"] for r in read], [r["protected"] for r in found["records"]]))


def permission(bench):
    prepared_store(bench, 100, 3)
    bench.clear_events()
    install(bench, None)
    bench.sleep(30)
    state(bench, "no storage permission")
    say("alerts that are not a message's: %s" % others_posted(bench))
    for name in STORAGE:
        bench.shell("pm grant %s android.permission.%s" % (PKG, name))
    ask(bench, "bkp-now", LONG)
    bench.sleep(20)
    state(bench, "permission given, next run")
    say("read whole: %s; other alerts %s; crashes %d" % (
        [r["end"] for r in ask(bench, "bkp-read", LONG)["read"]], others_posted(bench), bench.crashes()))


# How long the backup is held at a call, for the deletes to be made meanwhile.
HELD = 6000
POINTS = (("ContentStore.parts", 2), ("ContentStore.open", 4), ("ContentStore.parts", 7), ("ContentStore.open", 9),
          ("ContentStore.parts", 12), ("ContentStore.open", 16))


def removal(bench):
    install(bench, "bkp-off")
    last.empty_store(bench)
    wipe_folder(bench)
    bench.open_lab()
    last.seed(bench, 3000, 20, 100_000)
    bench.start_app_data()
    before = bkp_strict.read(bench)
    pictures = sorted((m for m in before if m["kind"] == "mms"), key=lambda m: m["row"])
    sms = sorted((m for m in before if m["kind"] == "sms"), key=lambda m: m["row"])
    bench.plan(*["wait %s %d %d" % (call, nth, HELD) for call, nth in POINTS])
    bench.record()
    last.kill(bench)
    ask(bench, "bkp-about")
    bench.sleep(5)
    began = time.monotonic()
    ask(bench, "bkp-now", LONG)
    gone, seen, spread = [], 0, iter(sms[10::119])
    while time.monotonic() - began < 240 and seen < len(POINTS):
        done = bench.done_rules()
        if len(done) <= seen:
            time.sleep(0.3)
            continue
        call, nth = done[seen].split()[1], int(done[seen].split()[2])
        seen += 1
        # Held at this picture's parts, or at its bytes: it goes, with the next one and some SMS.
        chosen = [m for m in pictures[nth - 1:nth + 1] if m not in gone][:2]
        chosen += [next(spread) for _ in range(5 - len(chosen))]
        gone += chosen
        answer = ask(bench, "bkp-remove", LONG, ids=bkp_final.ids(chosen), due=False)
        say("held at %s %d: %s of %d removed" % (call, nth, answer.get("removed", answer.get("end")), len(chosen)))
    bench.wait(lambda: ask(bench, "bkp-state")["state"] != "RUNNING" and files(bench), LONG, "the backup to end")
    bench.sleep(5)
    found = state(bench, "after the run")
    calls = Counter(bench.calls())
    bench.record(False)
    say("%d removed at %d holds in %.0f s; files begun %d, published %d" % (
        len(gone), seen, time.monotonic() - began, calls["BackupPlaces.create"], calls["BackupPlaces.publish"]))
    read = ask(bench, "bkp-read", LONG)["read"]
    say("read whole: %s" % [(r["end"], r["messages"], r["recorded"]) for r in read])
    left = bkp_strict.read(bench)
    say("store after the run against before, but for the removed: %s" % bkp_strict.compare(
        [m for m in before if m not in gone], left, restored=True))
    last.empty_store(bench)
    answer = restore(bench, xml=False, messagesOnly=False) or {}
    here = bkp_strict.read(bench)
    numbers = {m["number"] for m in here}
    held = [m for m in gone if m["number"] in numbers]
    kept = [m for m in before if m not in gone]
    say("restore: %s added %s; of the removed, %d in the file (%d pictures), %d not; against kept + those: %s" % (
        answer.get("end"), answer.get("added"), len(held), sum(m["kind"] == "mms" for m in held),
        len(gone) - len(held), bkp_strict.compare(kept + held, here, restored=True)))
    again = restore(bench, xml=False, messagesOnly=False) or {}
    say("again: added %s; %s; crashes %d" % (
        again.get("added"), bkp_strict.compare(here, bkp_strict.read(bench)), bench.crashes()))


PARTS_OF = {"default": default, "reinstall": reinstall, "off": off, "passphrase": passphrase,
            "permission": permission, "removal": removal}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("serial")
    parser.add_argument("parts", nargs="+", choices=list(PARTS_OF))
    args = parser.parse_args(argv)
    kind = Withheld if "permission" in args.parts else MsgDevice
    bench = kind(bkp_device.safe_device(args.serial), Verdict())
    bench.plain = False
    for other in OTHER_APPS:
        bench.shell("pm disable-user --user 0 %s >/dev/null 2>&1 || true" % other)
    bench.base = 0, 0
    code = 0
    try:
        for name in args.parts:
            say("== %s" % name)
            try:
                PARTS_OF[name](bench)
            except Exception as error:  # noqa: BLE001 - only the type and our own words are printed.
                trace = error.__traceback__.tb_next or error.__traceback__
                say("STOPPED: %s at line %d" % (labkit.why(error), trace.tb_lineno))
                code = 2
    finally:
        bench.as_app("rm -f %s/plan %s/record" % (PARTS, PARTS))
        last.empty_store(bench)
        wipe_folder(bench)
        for other in OTHER_APPS:
            bench.shell("pm enable %s >/dev/null 2>&1 || true" % other)
        bench.finish()
    return code


if __name__ == "__main__":
    sys.exit(main())
