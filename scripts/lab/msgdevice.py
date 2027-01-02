#!/usr/bin/env python3
"""The app itself on a test emulator: installed, made the SMS app, ended and started, fed with made-up
messages, and looked at through Android's store, the held files, the event log and the listed
notifications. Nothing returned holds a text, a sender or a number."""

import json
import shlex

import labkit
import msgmarks
import msgparse
import mmsc
import pdu
from databench import Bench
from datadevice import APK

PKG = labkit.PACKAGE
PARTS = "files/lab/parts"
# Their visual voicemail sends SMS of its own, which the radio log counts with the app's.
DIALERS = ("com.android.dialer", "com.google.android.dialer")
# Where the store's database is: the first of these that is there. Android 8 keeps it in the second.
STORES = tuple("%s/com.android.providers.telephony/databases/mmssms.db" % root
               for root in ("/data/data", "/data/user_de/0"))
HELD = "files/incoming_hold"
# After the first clean look, this long and one more: a second copy may come a while later.
QUIET = 10
# The parts of the server's sample picture message, as (content type, bytes).
SAMPLE_PARTS = (("text/plain", len(mmsc.TEXT.encode())), ("image/png", len(mmsc.png())))
# The first characters of every made-up sender. The last six digits are the message's number.
SENDER = "+15550"


def code_of(number):
    """The made-up code a message carries: six digits that are not its number."""
    return 100_000 + number % 800_000


def text(number, code=False, long=False):
    """A made-up message with its number. A `long` one takes three parts."""
    body = "msg %06d made up" % number
    if code:
        body = "Your OTP is %06d. %s" % (code_of(number), body)
    return body + " and made longer" * 22 if long else body


def _sms_of(tags):
    """The row ids of the SMS that alerts with `tags` are for."""
    return {row for kind, row in filter(None, map(msgparse.tag_row, tags)) if kind == "sms"}


class MsgDevice(Bench):
    # Backup is on by default, and a run of its own would add files and calls to what a proof counts: the Lab
    # switches it off before the app holds the role. None leaves it as a fresh install has it.
    first_command = "bkp-off"
    install_flags = ("-g",)

    def __init__(self, device, verdict, apk=APK, **timing):
        super().__init__(device, verdict, 0, **timing)
        self.apk = apk
        self.base = None
        self.last = 0
        self.lengths = {}  # {number: the length of the SMS sent with it}

    # Making ready.

    def prepare(self, fresh=True):
        """The app installed, with its data cleared when `fresh`, holding the role and every permission."""
        self.api = int(self.ask("getprop ro.build.version.sdk").strip())
        self.rooted = self.can_root()
        self.set_clock()
        self.find_reader()
        if self.rooted:
            found = self.ask("su 0 ls %s 2>/dev/null || true" % " ".join(STORES)).split()
            self.store_path = next(path for path in STORES if path in found)
        # A device that was started anew may no longer have it.
        if fresh or not self.ask("pm path %s || true" % PKG).strip():
            # Uninstalled first: a part of the app switched on or off by an earlier build stays so otherwise.
            self.shell("pm uninstall %s >/dev/null 2>&1 || true" % PKG)
            self.device._adb("install", *self.install_flags, str(self.apk), timeout=600)
        self.stop_dialers()
        self.shell("logcat -G 8M")
        self.shell("svc power stayon true")
        self.shell("appops set com.android.shell WRITE_SMS allow")
        self.grant()
        if fresh and self.first_command:
            answer = "files/lab/backupflow/%s.json" % self.first_command
            self.device.command(self.first_command)
            self.wait(lambda: self.ask_app("sh -c 'ls %s 2>/dev/null || true'" % answer).strip(), 60,
                      self.first_command)
        self.give_role(PKG)
        self.unlock()
        self.open_app()
        # The alerts' own copy of the settings is written at a start. Until it is there every text is hidden.
        self.wait(lambda: self.ask_app("sh -c 'ls files/alert_state 2>/dev/null || true'").strip(), 60,
                  "the app's first start")
        self.leave_app()

    def stop_dialers(self):
        """Switches off every dialer that is installed, and stops the proof where one stays on."""
        for dialer in DIALERS:
            if not self.ask("pm path %s || true" % dialer).strip():
                continue
            self.shell("pm disable-user --user 0 %s >/dev/null 2>&1 || true" % dialer)
            if "package:" + dialer not in self.ask("pm list packages -d").split():
                raise labkit.LabError("A dialer could not be switched off")

    def finish(self):
        """Leaves the device's own dialers on."""
        for dialer in DIALERS:
            self.shell("pm enable %s >/dev/null 2>&1 || true" % dialer)

    def unlock(self):
        self.wake()
        self.shell("input swipe 500 1500 500 300 200")

    def can_sound(self, seconds=240):
        """Waits until the emulator sounds for a notification of the shell: for a while after its start it
        sounds for none, whoever posts it. Returns whether it came to that."""
        if self.api < 29:
            return False  # The shell cannot post a notification here.
        end = self.clock() + seconds
        number = 0
        while self.clock() < end:
            number += 1
            tag = "probe%d" % number
            self.shell("cmd notification post %s probe >/dev/null" % tag)
            self.sleep(3)
            if msgparse.beeped(self.shell("logcat -b events -d -s notification_alert"), tag):
                # Android rations sounds that come close together.
                self.sleep(5)
                return True
            self.sleep(12)
        return False

    # The process.

    def kill(self):
        """Ends the process at once. Not a force stop: the app stays one that Android starts for a message.
        Root does it where there is root. Without it the app's own user does, and where Android refuses that
        too, `am kill`, which ends a process that is not on the screen."""
        ways = ("su 0 kill -9 $x",) if self.rooted else ("run-as %s kill -9 $x" % PKG, "am kill " + PKG)
        for way in ways:
            self.shell("x=$(pidof %s); [ -n \"$x\" ] && %s 2>/dev/null || true" % (PKG, way))
            try:
                self.wait(lambda: not self.pid(), 5, "the process to end")
                return way.split()[0]
            except labkit.LabError:
                if way == ways[-1]:
                    raise

    def next_start(self):
        """A start of the app as a person's opening of it gives, and back to the home screen."""
        self.open_app()
        self.sleep(3)
        self.leave_app()

    def wait(self, found, seconds, what, interval=0.5):
        end = self.clock() + seconds
        while True:
            value = found()
            if value:
                return value
            if self.clock() >= end:
                raise labkit.LabError("Waited %d s for %s" % (seconds, what))
            self.sleep(interval)

    # The hook in the app.

    def as_app(self, script):
        return self.run_as("sh -c %s" % shlex.quote(script))

    def plan(self, *rules):
        """What the next process is to do, one rule each, such as `before ReceiveStore.insert 1`."""
        lines = " ".join(shlex.quote(rule) for rule in rules)
        self.as_app("mkdir -p %s; rm -f %s/done; printf '%%s\\n' %s > %s/plan" % (PARTS, PARTS, lines, PARTS))

    def record(self, on=True):
        """From the next start on, every call of a part is written down by its name."""
        step = "mkdir -p %s; touch %s/record; rm -f %s/calls" % (PARTS, PARTS, PARTS)
        self.as_app(step if on else "rm -f %s/record" % PARTS)

    def app_file(self, path):
        return self.ask_app("sh -c %s" % shlex.quote("cat %s 2>/dev/null || true" % path))

    def calls(self):
        return self.app_file(PARTS + "/calls").split()

    def done_rules(self):
        return [line for line in self.app_file(PARTS + "/done").splitlines() if line]

    def held_files(self):
        """The names of the held files. The reserve's places are not told by a name: see `msg-list`."""
        out = self.ask_app("sh -c %s" % shlex.quote("ls %s 2>/dev/null || true" % HELD))
        return [name for name in out.split() if name.endswith(".held")]

    # Messages in.

    def sms(self, number, code=False, long=False):
        body = text(number, code, long)
        self.lengths[number] = len(body)
        self.device.console("sms send %s%06d %s" % (SENDER, number, body))

    def notice(self, number, url):
        # The notice builder takes only numbers of this other made-up form.
        for part in pdu.picture_notice("+915550%06d" % number, url, "t%06d" % number, number % 250 + 1):
            self.device.console("sms pdu " + part)

    # Android's store.

    def store(self, kind, projection, where=None):
        """With root the database is read itself: Android shows a caller that is not the SMS app only the inbox
        and what was sent, and no picture notice. Without root the provider is all there is."""
        if not self.rooted:
            command = "%s query --uri content://%s --projection %s" % (self.reader, kind, projection)
            return msgparse.rows(self.ask(command + (" --where %s" % shlex.quote(where) if where else ""), 600))
        query = msgparse.select(kind, projection, where)
        return msgparse.database_rows(self.ask("su 0 sqlite3 -cmd '.timeout 8000' %s %s" % (self.store_path, shlex.quote(query)), 600),
                                      projection)

    def sms_rows(self, where=None):
        return self.store("sms", "_id:type:seen:read:date:body", where)

    def mms_rows(self):
        return self.store("mms", "_id:m_type:msg_box:seen:tr_id")

    def parts_of(self, mms_id):
        """[(content type, bytes)] of a picture message's row, or None where the store cannot be read."""
        if not self.rooted:
            return None
        query = ("select ct || '|' || ifnull(length(cast(text as blob)), -1) || '|' || ifnull(_data, '') "
                 "from part where mid=%d" % int(mms_id))
        out = self.ask("su 0 sqlite3 -cmd '.timeout 8000' %s %s" % (self.store_path, shlex.quote(query)), 600)
        found = []
        for line in out.splitlines():
            kind, size, path = line.split("|", 2)
            if path:
                size = self.ask("su 0 stat -c %%s %s 2>/dev/null || echo 0" % shlex.quote(path)).strip()
            found.append((kind, int(size)))
        return found

    def top(self, kind):
        return max((int(row["_id"]) for row in self.store(kind, "_id")), default=0)

    def remove_above(self, sms, mms):
        for kind, above in (("sms", sms), ("mms", mms)):
            self.shell("content delete --uri content://%s --where '_id>%d'" % (kind, above), 600)

    # What the person is shown.

    def events(self):
        return self.shell("logcat -b events -d -v epoch -s notification_enqueue notification_alert")

    def clear_events(self):
        self.device.clear_log("-b events", self.sleep)

    def alerts(self):
        return msgparse.listed(self.shell("dumpsys notification --noredact"))

    # The app's own commands, for what has no screen yet.

    def ask_lab(self, command, /, seconds=30, answer=None, **args):
        """Sends a command and returns its answer, or None when none came, as when the process ended."""
        answer = answer or command
        self.as_app("rm -f %s/%s.json" % (PARTS, answer))
        try:
            self.device.command(command, **args)
        except labkit.LabError:
            pass
        end = self.clock() + seconds
        while True:
            found = self.app_file("%s/%s.json" % (PARTS, answer))
            if found.strip():
                try:
                    return json.loads(found)
                except ValueError:
                    pass  # Half written.
            if self.clock() >= end or not self.pid():
                return None
            self.sleep(0.5)

    def listing(self):
        """`msg-list`: the held files, sends, their parts, drafts and downloads, by ids, states and numbers."""
        found = self.ask_lab("msg-list", answer="list")
        if found is None:
            raise labkit.LabError("msg-list gave no answer")
        return found

    # One case's world.

    def reset(self):
        """No alert, no held file, no plan and none of the messages of the case before. The process is ended."""
        self.device.force_stop()
        if self.base is None:
            self.base = self.top("sms"), self.top("mms")
        self.remove_above(*self.base)
        self.as_app("rm -rf %s %s/plan %s/done %s/record" % (HELD, PARTS, PARTS, PARTS))
        self.next_start()
        self.sleep(1)
        self.kill()
        # What the system still has to tell of the role or the stop would start the app again.
        self.sleep(2)
        if self.pid():
            self.kill()
        self.clear_events()
        self.device.clear_log("-b crash", self.sleep)

    def number(self, count=1):
        """Numbers no message of this device has had."""
        self.last = max(self.last + 1, int(self.clock()) % 800_000)
        first = self.last
        self.last += count - 1
        return first

    def rows_of(self, number):
        return [row for row in self.sms_rows() if row["msg"] == number]

    def stored(self, sent):
        """{row id: number} of the received SMS among `sent`."""
        return {int(row["_id"]): row["msg"] for row in self.sms_rows("type=1") if row["msg"] in sent}

    def dump(self):
        return self.shell("dumpsys notification --noredact")

    def census(self, sent):
        """What became of the SMS numbered `sent`, from the store, the held files, the event log and the
        listed summary."""
        wanted = set(sent)
        kept = [row for row in self.sms_rows("type=1") if row["msg"] in wanted]
        rows = {int(row["_id"]): row["msg"] for row in kept}
        lengths = {int(row["_id"]): (row["msg"], row["length"]) for row in kept}
        dump = self.dump()
        listed = _sms_of(msgparse.listed(dump))
        posted = listed | _sms_of(post.tag for post in msgparse.enqueued(self.events()))
        held = len(self.held_files())
        found = msgmarks.census(sent, rows, posted, listed=listed, held=held, counted=msgparse.counted(dump))
        return dict(found, cut=msgmarks.cut(lengths, self.lengths), rows=len(rows), held=held)

    def settle_on(self, sent, seconds=30, quiet=QUIET):
        """The census once nothing is missing, taken again `quiet` seconds later, or the last one after
        `seconds`."""
        return msgmarks.settled(lambda: self.census(sent),
                                lambda f: not (f["lost"] or f["silent"] or f["held"]),
                                seconds, quiet, self.clock, self.sleep)

    def alert_of(self, number):
        """The tags of the listed alerts that name the message `number`."""
        return [tag for tag, numbers in self.alerts().items() if number in numbers]

    def crashes(self):
        """How many times the crash log says the app crashed since the last reset."""
        return self.shell("logcat -b crash -d").count("Process: %s," % PKG)

    def fired(self, seconds=20):
        """Waits for the rule of the plan to be met, and returns what was met."""
        end = self.clock() + seconds
        while True:
            done = self.done_rules()
            if done or self.clock() >= end:
                return done
            self.sleep(0.5)

    # The screen.

    def screen(self):
        """[(text, content-desc, class, x, y)] of what is on the screen, or [] when it could not be read."""
        self.shell("uiautomator dump /sdcard/msg-ui.xml >/dev/null 2>&1 || true")
        xml = self.shell("cat /sdcard/msg-ui.xml 2>/dev/null || true; rm -f /sdcard/msg-ui.xml")
        return msgparse.nodes(xml)

    def tap_on(self, *labels, seconds=10):
        """Taps the first thing whose text or description is one of `labels`, in any letter case."""
        wanted = {label.lower() for label in labels}
        end = self.clock() + seconds
        while True:
            for node in self.screen():
                if node.text.lower() in wanted or node.desc.lower() in wanted:
                    self.shell("input tap %d %d" % (node.x, node.y))
                    return True
            if self.clock() >= end:
                return False
            self.sleep(1)

    def shade(self, open_=True):
        self.shell("cmd statusbar %s" % ("expand-notifications" if open_ else "collapse"))
        self.sleep(1.5)

    def databases(self, do, **args):
        """`msg-db`: hold, unreadable or readable, both databases. A hold goes on after this returns."""
        self.as_app("rm -f %s/hold.json" % PARTS)
        self.device.command("msg-db", db="both", do=do, **args)
        if do == "hold":
            self.wait(lambda: "held" in self.app_file(PARTS + "/hold.json"), 20, "the databases to be held")

    def hold_over(self):
        return "released" in self.app_file(PARTS + "/hold.json")

    def app_file_sum(self, path):
        return self.ask_app("sh -c %s" % shlex.quote("md5sum %s 2>/dev/null || true" % path)).strip()
