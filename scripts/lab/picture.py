#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Picture message experiments B6 to B8, on a test emulator only.

    picture.py --serial emulator-5554 --report results.md [--runs 3] B6 B7 B8

The debug build must be installed. The script takes the SMS role and the permissions itself, runs
the made-up server of mmsc.py for as long as it runs, and deletes the emulator's picture messages
before each run. Numbers and text are made up. It prints counts and states only.

The raw numbers of a row:
  B6: verdict of the first notice (1 saved), columns read back (31 is all of transaction id,
      address, SIM, expiry and size), verdict of the second (2 a repeat), notice rows, alerts for it.
  B7: at the first look: half messages shown, whole, waiting, hidden. At the end: whole, waiting,
      hidden. Then fetches the server saw, whether it finished by itself, and, for slow, how many
      looks were taken while the fetch ran.
  B8 send: result code (0 is OK), HTTP status, send requests received, people in it.
  B8 group: people the stored message names, acknowledgements the server got.
"""

import argparse
import subprocess
import sys
import time
from collections import namedtuple

import labkit
import mmsc
import pdu
import receive
import send

PERMISSIONS = ("RECEIVE_SMS", "READ_SMS", "SEND_SMS", "RECEIVE_MMS", "RECEIVE_WAP_PUSH", "READ_PHONE_STATE")
NOTIFICATION, RETRIEVED = 130, 132
BOX_INBOX, BOX_DRAFTS = 1, 3
# The verdict of a NOTICE record, and the ids of the RESULT record that ends a command.
SAVED, REPEAT = 1, 2
STATE_END, RECOVER_END, RESET_END = 0, 1, 2
# A RECOVERED record's value.
READY = 1
ALL_COLUMNS = 31
FAILING = ("status", "cut", "none")
# How long the server holds a slow answer, and how many looks must fall inside that time.
SLOW_SECONDS = 30
SLOW_LOOKS = 2
KILLS = {
    "kill while fetching": ("AFTER_FETCH_ASKED", "slow"),
    "kill before writing": ("AFTER_FETCH", "normal"),
    "kill between parts": ("BETWEEN_PARTS", "normal"),
    "kill before the notice goes": ("BEFORE_NOTICE_REMOVED", "normal"),
}
WAYS = mmsc.MODES + tuple(KILLS)

Shot = namedtuple("Shot", "half whole waiting hidden people")


def judge(rows, parts, size):
    """What the store shows. `rows` maps an id to (type, box, parts, bytes, people)."""
    shown = [row for row in rows.values() if row[0] == RETRIEVED and row[1] == BOX_INBOX]
    whole = [row for row in shown if row[2:4] == (parts, size)]
    return Shot(
        len(shown) - len(whole),
        len(whole),
        sum(row[0] == NOTIFICATION for row in rows.values()),
        sum(row[0] == RETRIEVED and row[1] == BOX_DRAFTS for row in rows.values()),
        max((row[4] for row in whole), default=0),
    )


def kept(shot):
    """One whole message or one waiting notice, never half, never neither and never both."""
    return shot.half == 0 and shot.whole + shot.waiting == 1


def of(events, step, record_id=None):
    return [e for e in events if e.area == "MMS" and e.step == step and record_id in (None, e.id)]


class PictureBench(send.Bench):
    def __init__(self, device, report, runs, server, **timing):
        super().__init__(device, report, runs, **timing)
        self.server = server
        self.count = 0
        # Tells apart the parts of one notice from those of the one before, so none is dropped as a repeat.
        self.reference = int(time.time()) % 250

    def setup(self):
        self.command("enable")
        if self.device.api >= 29:
            self.device.shell("cmd role add-role-holder android.app.role.SMS " + labkit.PACKAGE)
        else:
            self.device.shell("settings put secure sms_default_application " + labkit.PACKAGE)
        permissions = PERMISSIONS + (("POST_NOTIFICATIONS",) if self.device.api >= 33 else ())
        for permission in permissions:
            self.device.shell("pm grant %s android.permission.%s" % (labkit.PACKAGE, permission))
        self.device.shell("svc data enable")

    # What is asked of the device.

    def until(self, mark, enough, seconds, why):
        events = self.wait_events(mark, enough, seconds)
        if events is None:
            raise send.Unfinished(why)
        return events

    def begin(self):
        """An empty store and no armed kill. Returns (key, the message, its parts, their bytes)."""
        self.command("mms-arm", point="NONE")
        mark = self.mark()
        self.command("mms-reset")
        def empty(new):
            return any(e.value == 0 for e in of(new, "RESULT", RESET_END))

        self.until(mark, empty, 30, "the store was not emptied")
        self.count += 1
        key = "k%d-%d" % (self.count, self.reference)
        return (key, *mmsc.sample_message(key))

    def end(self):
        self.command("mms-arm", point="NONE")
        self.server.release()

    def push(self, key):
        """Delivers the notice of the message `key`, and returns the log's mark from before it."""
        mark = self.mark()
        self.reference = self.reference % 250 + 1
        for part in pdu.picture_notice(mmsc.SENDER, self.server.url(key), key, self.reference):
            self.device.console("sms pdu " + part)
        self.until(mark, lambda new: of(new, "NOTICE"), 30, "the notice did not arrive")
        return mark

    def look(self, parts, size):
        """What the store holds now, read without changing it."""
        mark = self.mark()
        self.command("mms-state")
        events = self.until(mark, lambda new: of(new, "RESULT", STATE_END), 30, "the store was not read")
        value = {(e.step, e.id): e.value for e in events if e.area == "MMS"}
        rows = {}
        for e in of(events, "FOUND"):
            kind, box = divmod(e.value, 10)
            details = (value.get((step, e.id), 0) for step in ("VERIFIED", "OPENED", "COMMITTED"))
            rows[e.id] = (kind, box, *details)
        return judge(rows, parts, size)

    def recovered(self, mark, seconds, value=None):
        """The records once a RECOVERED one, of this value if given, is there. None if it never is."""

        def there(new):
            return any(value in (None, e.value) for e in of(new, "RECOVERED"))

        return self.wait_events(mark, there, seconds)

    def require_request(self, key, more_than=0, why="the server was not asked"):
        """A run in which the fetch never reached the server says nothing about fetching."""
        if not self.wait(lambda: self.server.fetches(key) > more_than, 30):
            raise send.Unfinished(why)

    def fetch_again(self, key):
        """Asks for what waits to be fetched again, and returns the log's mark from before."""
        before = self.server.fetches(key)
        mark = self.mark()
        self.command("mms-recover", fetch=True)
        self.require_request(key, before, "the retry did not reach the server")
        return mark

    # B6

    def picture_alerts(self):
        """The tags of the picture messages' alerts on the screen. A dump that cannot be read raises."""
        records = receive.notification_records(self.device.shell("dumpsys notification"))
        return {tag for _, tag, _ in records if tag.startswith("mms:")}

    def one_b6(self):
        def once(run):
            key, body, parts, size = self.begin()
            # A fetch that fails, so that the notice is still there for its repeat.
            self.server.add(key, "status", body)
            try:
                before = self.picture_alerts()
                mark = self.push(key)
                self.recovered(mark, 60)
                events = self.since(mark)
                notice = of(events, "NOTICE")[0]
                first = notice.value
                columns = next((e.value for e in of(events, "VERIFIED")), 0)
                own = "mms:%d:" % notice.id
                alerts = len(of(events, "ALERTED", notice.id))
                showing = sum(tag.startswith(own) for tag in self.picture_alerts() - before)
                again = self.push(key)
                self.sleep(3)  # A second alert or row would show by now.
                events = self.since(again)
                second = of(events, "NOTICE")[0].value
                repeated = len(of(events, "ALERTED"))
                after = self.picture_alerts() - before
                waiting = self.look(parts, size).waiting
            finally:
                self.end()
            raw = (first, columns, second, waiting, alerts, repeated, showing, len(after))
            passed = raw == (SAVED, ALL_COLUMNS, REPEAT, 1, 1, 0, 1, 1) and all(tag.startswith(own) for tag in after)
            return passed, raw

        self.attempts("B6 notice saved and repeat found", self.runs, once)

    # B7

    def one_b7(self, way):
        def once(run):
            key, body, parts, size = self.begin()
            point, mode = KILLS.get(way, (None, way))
            self.server.add(key, mode, body)
            try:
                if point:
                    first, last, automatic = self.killed(key, point, parts, size)
                    looks = []
                    as_expected = first.whole + first.waiting >= 1
                else:
                    first, last, automatic, looks = self.served(key, way, parts, size)
                    if way == "slow":
                        as_expected = all(s.half == 0 and s.whole + s.waiting >= 1 for s in looks)
                    else:
                        as_expected = (first.whole, first.waiting) == ((0, 1) if way in FAILING else (1, 0))
                passed = first.half == 0 and as_expected and kept(last) and last.whole == 1 and last.hidden == 0
                fetches = self.server.fetches(key)
            finally:
                self.end()
            raw = (*first[:4], last.whole, last.waiting, last.hidden, fetches, automatic, len(looks))
            return passed, tuple(int(value) for value in raw)

        self.attempts("B7 %s" % way, self.runs, once)

    def served(self, key, way, parts, size):
        """(the first or worst look, the last, whether it finished by itself, looks while slow)."""
        mark = self.push(key)
        self.require_request(key)
        if way == "slow":
            looks = self.looks_while_fetching(mark, parts, size)
            last = self.look(parts, size)
            return max(looks, key=lambda shot: shot.half), last, 1, looks
        if way == "none":
            self.sleep(20)
            first = self.look(parts, size)
            # Android may try again, and each try is left open until it is dropped.
            for _ in range(12):
                self.server.release()
                if self.recovered(mark, 10):
                    break
            else:
                raise send.Unfinished("Android did not give the fetch up")
        else:
            if self.recovered(mark, 90) is None:
                raise send.Unfinished("Android did not answer the fetch")
            first = self.look(parts, size)
        if way not in FAILING:
            return first, first, 1, []
        self.server.set_mode(key, "normal")
        mark = self.fetch_again(key)
        self.recovered(mark, 60, READY)
        return first, self.look(parts, size), 0, []

    def looks_while_fetching(self, mark, parts, size):
        """Looks until Android answers, keeping each look that ended before the answer."""
        looks = []

        def answered():
            shot = self.look(parts, size)
            if self.recovered(mark, 0) is not None:
                return True
            looks.append(shot)
            return False

        if not self.wait(answered, 90, 2):
            raise send.Unfinished("Android did not answer the fetch")
        if len(looks) < SLOW_LOOKS:
            raise send.Unfinished("not looked at twice while the fetch ran")
        return looks

    def killed(self, key, point, parts, size):
        self.command("mms-arm", point=point)
        mark = self.push(key)
        self.until(mark, lambda new: any(e.step == "KILLED" for e in new), 60, "the app was not killed")
        self.require_request(key)
        first = self.look(parts, size)
        fetching = point == "AFTER_FETCH_ASKED"
        automatic = fetching and self.recovered(mark, 60, READY) is not None
        if not automatic:
            mark = self.mark()
            self.command("mms-recover", fetch=False)
            done = self.until(mark, lambda new: of(new, "RESULT", RECOVER_END), 30, "recovery did not end")
            # No whole file came of the fetch that was running, so it is asked for again.
            if fetching and not any(e.value == READY for e in of(done, "RECOVERED")):
                mark = self.fetch_again(key)
                self.recovered(mark, 60, READY)
        return first, self.look(parts, size), int(automatic)

    # B8

    def b8_send(self):
        """One run: every send is a new message, and one with no answer is never sent again."""

        def once(run):
            self.begin()
            before = len(self.server.sends)
            mark = self.mark()
            self.command("mms-send", numbers=",".join(mmsc.NUMBERS), url=self.server.send_url)
            events = self.until(mark, lambda new: of(new, "SENT_RESULT"), 120, "no result; it is not sent again")
            code, status = divmod(of(events, "SENT_RESULT")[0].value, 1000)
            sends = self.server.sends[before:]
            passed = code == 0 and sends == [len(mmsc.NUMBERS)]
            return passed, (code, status, len(sends), sends[-1] if sends else 0)

        self.attempts("B8 send to 3", 1, once)

    def b8_group(self):
        def once(run):
            key = self.begin()[0]
            body, parts, size = mmsc.sample_message(key, people=len(mmsc.NUMBERS))
            self.server.add(key, "normal", body)
            before = self.server.acknowledgements
            try:
                mark = self.push(key)
                if self.recovered(mark, 90, READY) is None:
                    raise send.Unfinished("the message was not fetched")
                self.sleep(10)  # An acknowledgement would have arrived by now.
                shot = self.look(parts, size)
            finally:
                self.end()
            passed = shot.whole == 1 and shot.people == len(mmsc.NUMBERS)
            return passed, (shot.people, self.server.acknowledgements - before)

        self.attempts("B8 group message received", 1, once)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--serial", required=True)
    parser.add_argument("--report", required=True)
    parser.add_argument("--runs", type=int, default=3)
    parser.add_argument("--ways", default=",".join(WAYS), help="what B7 tries, separated by commas")
    parser.add_argument("experiments", nargs="+", choices=("B6", "B7", "B8"))
    args = parser.parse_args(argv)
    ways = args.ways.split(",")
    if not set(ways) <= set(WAYS):
        parser.error("--ways are among: " + ", ".join(WAYS))
    try:
        device = labkit.Device(args.serial)
    except labkit.LabError as error:
        print("Refused: %s" % error, file=sys.stderr)
        return 2
    server = mmsc.Mmsc(slow_seconds=SLOW_SECONDS).start()
    try:
        report = labkit.Report(args.report, device.api)
        bench = PictureBench(device, report, args.runs, server, say=lambda line: print(line, flush=True))
        bench.setup()
        for experiment in args.experiments:
            if experiment == "B6":
                bench.one_b6()
            elif experiment == "B7":
                for way in ways:
                    bench.one_b7(way)
            else:
                bench.b8_send()
                bench.b8_group()
    except (send.Stop, send.Unfinished, labkit.LabError, subprocess.TimeoutExpired) as error:
        print("Stopped: %s" % labkit.why(error), file=sys.stderr)
        return 3
    finally:
        server.stop()
    return 0


if __name__ == "__main__":
    sys.exit(main())
