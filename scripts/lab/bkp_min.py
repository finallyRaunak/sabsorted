#!/usr/bin/env python3
"""The minified build (proof 13): `bkp_min.py <serial> --apk FILE --out DIR`, after `bkp_last.py source` has
left its file in DIR. Only a rooted emulator whose AVD name starts with "SabLab_": the build is not debuggable,
so its files are reached as its own user through root. Installs the ordinary build again at the end."""

import argparse
import pickle
import shlex
import sys
from collections import Counter
from pathlib import Path

import bkp_device
import bkp_final as final
import bkp_judge
import bkp_strict
import bkp_last as last
import bkp_store
import labkit
from datamarks import Verdict
from msg_marker import MARK, OTHER_APPS
from msgdevice import PKG, SENDER, MsgDevice


class Minified(MsgDevice):
    """Reads and writes the app's files as its user, where `run-as` is refused."""

    def _as_user(self, command):
        uid = self.shell("su 0 stat -c %%u /data/data/%s" % PKG).strip()
        return "su %s sh -c %s" % (uid, shlex.quote("cd /data/data/%s && %s" % (PKG, command)))

    def run_as(self, command, timeout=120):
        return self.shell(self._as_user(command), timeout)

    def ask_app(self, command, timeout=120):
        return self.ask(self._as_user(command), timeout)


def install(serial, cls, apk=None):
    bench = cls(bkp_device.safe_device(serial), Verdict())
    if apk:
        bench.apk = apk
    bench.plain = False
    bench.prepare(fresh=True)
    for other in OTHER_APPS:
        bench.shell("pm disable-user --user 0 %s >/dev/null 2>&1 || true" % other)
    bench.base = 0, 0
    bench.shell("rm -rf %s" % last.BACKUPS)
    bench.device.clear_log("-b crash", bench.sleep)
    return bench


USER_DB = "/data/data/%s/databases/user.db" % PKG
FLAGS = (("star", "starred_at"), ("archived", "archived_at"), ("bin", "bin_at"),
         ("spam", "marked_spam_at"), ("notspam", "not_spam_at"))


def noted(bench, messages):
    """Counter of (print, flag) of what user.db says was decided: this build may lack the command for it."""
    prints = {(m.kind.upper(), m.row): m.print for m in messages}
    found = Counter()
    for flag, column in FLAGS:
        out = bench.ask("su 0 sqlite3 -cmd '.timeout 8000' %s %s" % (USER_DB, shlex.quote(
            "select kind, provider_id from message_decision where %s is not null" % column)))
        for line in out.split():
            kind, _, row = line.partition("|")
            if row:
                found[(prints.get((kind, int(row)), "?"), flag)] += 1
    return found


def restored(bench, step, wanted, decided, **args):
    """The emptied store after one restore against `wanted`, and the decisions against `decided`."""
    last.empty_store(bench)
    # Only what the build the APK was made of takes.
    bkp_device.send(bench, "bkp-restore", xml=False, messagesOnly=False, **args)
    answer = bkp_device.wait_for(bench, "bkp-restore", 300) or {}
    here = bkp_store.read_store(bench)
    now = noted(bench, here)
    last.say("%s: %s %s added %s; %s; decisions %d of %d, missing %d, more %d" % (
        step, answer.get("end"), answer.get("problem"), answer.get("added"), bkp_judge.judge(wanted, here),
        sum(now.values()), sum(decided.values()), sum((decided - now).values()), sum((now - decided).values())))


def crashed(bench, out, name):
    log = bench.shell("logcat -b crash -d")
    (out / name).write_text(log)
    last.say("crashes: %d%s" % (bench.crashes(), ", stack in %s" % name if bench.crashes() else ""))


def backup_path(bench):
    return bench.ask("su 0 sh -c 'ls -t %s/sabsorted-backup-*.ssbak'" % last.BACKUPS).split()[0]


def minified(bench, out):
    last.seed(bench, 100, 10)
    for turn in (1, 2):
        say_start = bench.run("data-start", 3600)
        last.say("data-start %d: failed steps %s" % (turn, say_start.get("failedSteps")))
    (out / "minified-start.log").write_text(bench.shell("logcat -d -t 3000 --pid=%s" % bench.pid()))
    messages = bkp_store.read_store(bench)
    last.say("decide:", {k: v for k, v in bench.run("data-decide", 900, seed=1).items()
                         if k in ("done", "failed")})
    decided = noted(bench, messages)
    made = pickle.loads((out / "source.pickle").read_bytes())
    theirs = Counter({(print_, flag): n for (print_, flags), n in made["noted"].items()
                      for flag in flags.split("+")})
    mine, seqs = {}, {}
    for protect in (True, False):
        if not protect:
            bench.sleep(65)  # A name is to the minute.
        done = last.ask(bench, "bkp-backup", last.LONG, protect=protect)
        mine[protect] = backup_path(bench)
        seqs[protect] = max(r["seq"] for r in last.ask(bench, "bkp-state")["records"] if r["verified"])
        last.say("record %d for protected %s" % (seqs[protect], protect))
        last.say("a. backup of the store, protected %s: %s %s" % (protect, done.get("end"), done.get("messages")))
        bench.device._adb("pull", mine[protect], str(out / ("min.ssbak" if protect else "min-plain.ssbak")),
                          timeout=last.LONG)
    for protect in (True, False):
        restored(bench, "a. restored in the minified build, protected %s" % protect, messages, decided,
                 protect=protect, seq=seqs[protect])
    for protect in (True, False):
        name = "made.ssbak" if protect else "plain.ssbak"
        # The build takes only a file it has a record of: the other build's is put in its own one's place.
        bench.device._adb("push", str(out / name), "/data/local/tmp/made.ssbak", timeout=last.LONG)
        bench.shell("su 0 sh -c %s" % shlex.quote("cat /data/local/tmp/made.ssbak > %s" % shlex.quote(mine[protect])))
        last.empty_store(bench)
        bkp_device.send(bench, "bkp-restore", xml=False, messagesOnly=False, protect=protect, seq=seqs[protect])
        answer = bkp_device.wait_for(bench, "bkp-restore", 300) or {}
        here = bkp_strict.read(bench)
        notes, lists = final.noted(bench, here)
        last.say("b. %s of the ordinary build: %s added %s; %s; decisions %d of %d, missing %d, more %d; lists equal %s" % (
            name, answer.get("end"), answer.get("added"), bkp_strict.compare(made["strict"], here, restored=True),
            sum(notes.values()), sum(made["notes"].values()), sum((made["notes"] - notes).values()),
            sum((notes - made["notes"]).values()), lists == made["lists"]))
    export = last.ask(bench, "bkp-xml-export", last.LONG)
    held = bkp_store.read_store(bench)
    last.empty_store(bench)
    bkp_device.send(bench, "bkp-restore", xml=True, messagesOnly=False)
    answer = bkp_device.wait_for(bench, "bkp-restore", 300) or {}
    last.say("c. XML export %s %s, import %s added %s; %s" % (
        export.get("end"), export.get("messages"), answer.get("end"), answer.get("added"),
        bkp_judge.judge(held, bkp_store.read_store(bench))))
    bench.clear_events()
    number = bench.number()
    bench.device.console("sms send %s000009 123456 is your OTP. msg %06d %s" % (SENDER, number, MARK))
    bench.sleep(15)
    rows = [row for row in bench.sms_rows("type=1") if row["msg"] == number]
    last.say("d. code: stored %d, alerts posted %d" % (len(rows), len(last.posted(bench))))
    crashed(bench, out, "minified-crash.log")
    return messages, decided


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("serial")
    parser.add_argument("--apk", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args(argv)
    out = Path(args.out)
    (out / "min.ssbak").unlink(missing_ok=True)
    (out / "min-plain.ssbak").unlink(missing_ok=True)
    bench = install(args.serial, Minified, Path(args.apk))
    try:
        messages, decided = minified(bench, out)
        bench = install(args.serial, MsgDevice)
        if not (out / "min.ssbak").exists():
            return 1
        bench.plain = False
        for name, protect in (("min.ssbak", True), ("min-plain.ssbak", False)):
            if (out / name).exists():
                last.push(bench, out / name, name)
                restored(bench, "b. %s of the minified build, in the ordinary one" % name, messages, decided,
                         file=name, protect=protect, wait=240)
        crashed(bench, out, "ordinary-crash.log")
    except Exception as error:  # noqa: BLE001 - only the type and our own words are printed.
        trace = error.__traceback__
        while trace.tb_next and trace.tb_next.tb_frame.f_code.co_filename.endswith("bkp_min.py"):
            trace = trace.tb_next
        last.say("STOPPED: %s at line %d" % (labkit.why(error), trace.tb_lineno))
        crashed(bench, out, "minified-crash.log")
        return 2
    finally:
        last.empty_store(bench)
        for other in OTHER_APPS:
            bench.shell("pm enable %s >/dev/null 2>&1 || true" % other)
        install(args.serial, MsgDevice).finish()
    return 0


if __name__ == "__main__":
    sys.exit(main())
