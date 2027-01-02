#!/usr/bin/env python3
"""The flows. Each is made ready by the shell (`setup`), asks the app for one piece of work (`act`), and is
judged on what Android's store held before and holds after.

`before` is the store when the work is asked for, `expected` what it is to hold after it."""

import bkp_device
import bkp_judge
import bkp_marker
import bkp_store
import labkit
import msgparse
from msg_marker import MARK, OTHER_APPS
from msgdevice import SENDER

# Made-up senders: numbers of two countries that are never given out, and a name.
PEOPLE = (SENDER + "000001", "+447700900123")
NAMED = "AD-MADEUP-S"
MMS_FROM = SENDER + "000002"
INBOX, SENT, FAILED = 1, 2, 5
MINUTE_MS = 60_000
ARRIVAL_WAIT = 5
ARRIVAL_SECONDS = 30
WORK_SECONDS = 90


def verdict(findings, marker, done, crashes):
    """True, False, or None where nothing was shown."""
    if any(findings.values()) or marker["leaked"] or not done or crashes:
        return False
    return True if marker["seen"] else None


class Flow:
    """A subclass names the lanes it needs, and says `setup`, `act`, `done` and `expected`."""

    lanes = ()
    musts = ()

    def __init__(self, bench):
        self.bench = bench
        self.before, self.expected, self.arrived = [], [], []
        self.numbers = []

    # The world.

    def start(self, fresh=True):
        """The app anew, only this flow's messages above what the store held, and empty logs."""
        bench = self.bench
        bench.prepare(fresh=fresh)
        for app in OTHER_APPS:
            bench.shell("pm disable-user --user 0 %s >/dev/null 2>&1 || true" % app)
        if bench.base is None:
            bench.base = bench.top("sms"), bench.top("mms")
        bench.remove_above(*bench.base)
        bench.shell("rm -f %s/sabsorted-backup-*.ssbak" % bkp_marker.BACKUPS)
        bench.as_app("rm -f %s; rm -rf files/lab/parts" % bkp_marker.EXPORT)

    def finish(self):
        bench = self.bench
        if bench.base is not None:
            bench.device.force_stop()
            bench.remove_above(*bench.base)
        for app in OTHER_APPS:
            bench.shell("pm enable %s >/dev/null 2>&1 || true" % app)
        bench.finish()

    def seed(self):
        """Inbox, sent and failed, twins, two countries, a name for a sender and two picture messages. Without
        root the store does not show another app a failed one, so none is written then."""
        bench = self.bench
        self.numbers = [bench.number() for _ in range(6)]
        now = int(bench.clock()) * 1000
        body = {n: "msg %06d made up %s" % (n, MARK) for n in self.numbers}
        plain = [(PEOPLE[0], INBOX), (PEOPLE[1], SENT), (NAMED, INBOX),
                 (PEOPLE[0], FAILED if bench.rooted else SENT)]
        for index, (number, (who, box)) in enumerate(zip(self.numbers, plain)):
            bkp_store.seed_sms(bench, who, body[number], now - (index + 2) * MINUTE_MS, box)
        twin, picture = self.numbers[4], self.numbers[5]
        for _ in range(2):
            bkp_store.seed_sms(bench, PEOPLE[1], body[twin], now - 10 * MINUTE_MS)
        bkp_store.seed_sms(bench, MMS_FROM, body[picture], now - 11 * MINUTE_MS)
        thread = bkp_store.thread_of(bench, bench.top("sms"))
        for index in range(2):
            bkp_store.seed_mms(bench, MMS_FROM, body[picture], (now - (12 + index) * MINUTE_MS) // 1000, thread)
        bench.start_app_data()
        found = bkp_store.read_store(bench)
        bkp_store.all_seen(found, self.numbers[:4] + [twin] * 2 + [picture] * 3)
        return found

    def mine(self, messages):
        return [m for m in messages if m.number in self.numbers]

    def remove(self, messages):
        """Deletes them from the store by the shell, and sees that they are gone."""
        for kind in ("sms", "mms"):
            bkp_store.delete(self.bench, kind, [m.row for m in messages if m.kind == kind])
        left = bkp_store.read_store(self.bench)
        if {(m.kind, m.row) for m in messages} & {(m.kind, m.row) for m in left}:
            raise labkit.LabError("The messages to be restored could not be deleted first")
        return left

    # The work.

    def arrive(self):
        """One SMS from the emulator's modem, while the app works."""
        number = self.bench.number()
        self.bench.device.console("sms send %s %s" % (PEOPLE[0], "msg %06d made up %s" % (number, MARK)))
        self.arrived.append(number)

    def command(self, name, arrival=False, **args):
        """One command of the app, with a message arriving beside it when asked. None: the process ended."""
        bkp_device.send(self.bench, name, **args)
        if arrival:
            self.arrive()
        return bkp_device.wait_for(self.bench, name, WORK_SECONDS)

    def alerts(self, after):
        """What is wrong with the alerts posted since the events were last cleared."""
        events = self.bench.events()
        posts = [(p.tag, False) for p in msgparse.enqueued(events)]
        posts += [(s.tag, s.sounded) for s in msgparse.sounded(events)]
        rows = {(m.kind, m.row): m.number for m in after if m.number is not None}
        return bkp_judge.judge_alerts(posts, rows, self.arrived)

    def findings(self):
        """What is wrong with the store and the alerts now."""
        bench = self.bench
        if self.arrived:
            end = bench.clock() + ARRIVAL_SECONDS
            while not all(bench.rows_of(number) for number in self.arrived) and bench.clock() < end:
                bench.sleep(1)
            # Its alert, and a second copy, may come a while after the row.
            bench.sleep(ARRIVAL_WAIT)
        after = bkp_store.read_store(bench)
        return dict(bkp_judge.judge(self.expected, after, self.arrived), **self.alerts(after))

    def run(self):
        """The plain flow, after `start`: a result dict with `pass`."""
        app, lines = bkp_marker.start(self.bench)
        self.setup()
        self.bench.clear_events()
        done = self.done(self.act(arrival=True))
        findings = self.findings()
        done = self.again(findings) and done
        marker = bkp_marker.judged(bkp_marker.look(self.bench, app, lines))
        crashes = self.bench.crashes()
        return {"messages": len(self.before), "app_finished": done, "crashes": crashes,
                "store": "database as root" if self.bench.rooted else "provider, inbox and sent only",
                "findings": findings, "marker": marker, "pass": verdict(findings, marker, done, crashes)}

    def again(self, findings):
        """More of the plain flow, adding to `findings`. Returns whether the app finished it."""
        return True


def _merge(findings, more):
    for kind, names in more.items():
        findings[kind] = sorted(set(findings[kind]) | set(names), key=str)


class Backup(Flow):
    """The store is as it was, one backup file is there, and the app says it was checked."""

    lanes = ("backup",)

    def setup(self):
        self.before = self.expected = self.seed()

    def act(self, arrival=False):
        return self.command("bkp-backup", arrival, protect=True)

    def done(self, answer):
        # The files are asked of the device, not of the app.
        sizes = self.bench.ask("stat -c %%s %s/sabsorted-backup-*.ssbak 2>/dev/null || true"
                               % bkp_marker.BACKUPS).split()
        held = len(bkp_store.read_store(self.bench))
        return bool(answer and answer.get("end") == "DONE" and sizes and all(int(size) > 0 for size in sizes)
                    # The message that arrived may or may not be in it.
                    and held - len(self.arrived) <= answer.get("messages", -1) <= held)


class Restore(Flow):
    """After a backup with a passphrase, all but one twin of the seeded messages are deleted. A restore brings back
    exactly those, and a second one of the same file adds nothing."""

    lanes = ("backup", "restore")
    xml, protect, keeps_one = False, True, True
    musts = (("before", "AddingStore.insertSms"), ("before", "AddingStore.insertDraft"),
             ("after", "AddingStore.addPart"), ("before", "AddingStore.moveToBox"))

    def setup(self):
        self.expected = self.seed()
        self.seq = self.write_file()
        gone = self.mine(self.expected)
        if self.keeps_one:
            gone.remove(next(m for m in gone if m.number == self.numbers[4]))
        self.before = self.remove(gone)

    def write_file(self):
        """Returns which record the file is, so that no later backup takes its place."""
        answer = self.command("bkp-backup", protect=self.protect)
        if not answer or answer.get("end") != "DONE":
            raise labkit.LabError("No backup to restore from")
        state = bkp_device.ask(self.bench, "bkp-state", seconds=30) or {}
        return max((each["seq"] for each in state.get("records", []) if each.get("verified")), default=0)

    def act(self, arrival=False):
        return self.command("bkp-restore", arrival, xml=self.xml, messagesOnly=False, seq=self.seq)

    def done(self, answer):
        return bool(answer and answer.get("end") == "DONE")

    def again(self, findings):
        answer = self.act()
        _merge(findings, self.findings())
        return self.done(answer) and answer.get("added") == 0


class EmptyRestore(Restore):
    """The same from a plain file, with none of the seeded messages left."""

    protect, keeps_one = False, False


class Xml(EmptyRestore):
    """Export, delete, import, and import again."""

    lanes = ("xml", "restore")
    xml = True
    musts = (("before", "AddingStore.insertSms"), ("after", "AddingStore.insertDraft"),
             ("after", "AddingStore.addPart"), ("before", "AddingStore.moveToBox"))

    def write_file(self):
        answer = self.command("bkp-xml-export")
        if not answer or answer.get("end") != "DONE":
            raise labkit.LabError("No XML file to import")
        return 0


class Removal(Flow):
    """One twin, one SMS and one picture message are deleted for good; everything else stays."""

    lanes = ("removal",)
    due = False
    musts = (("before", "RemovingStore.delete"), ("after", "RemovingStore.delete"))

    def setup(self):
        self.before = self.seed()
        mine = self.mine(self.before)
        self.gone = [next(m for m in mine if m.kind == "sms" and m.number == self.numbers[4]),
                     next(m for m in mine if m.kind == "sms" and m.number == self.numbers[0]),
                     next(m for m in mine if m.kind == "mms")]
        self.expected = [m for m in self.before if m not in self.gone]

    def act(self, arrival=False):
        ids = ",".join("%s%d" % (m.kind[0], m.row) for m in self.gone)
        return self.command("bkp-remove", arrival, ids=ids, due=self.due)

    def done(self, answer):
        return bool(answer and answer.get("end") == "DONE")


class Due(Removal):
    """The same messages, removed by the emptying of the bin after their time."""

    due = True


FLOWS = {"backup": Backup, "restore": Restore, "restore-empty": EmptyRestore, "xml": Xml, "removal": Removal,
         "due": Due}
