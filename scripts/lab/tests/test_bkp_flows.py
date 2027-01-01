"""Every flow from start to end on a pretend store and app: an honest app passes, and each fault put into it is
caught. Nothing here shows that the real store or app behaves so."""

import contextlib
import sys
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import bkp_deaths  # noqa: E402
import bkp_device  # noqa: E402
import bkp_flows  # noqa: E402
import bkp_judge  # noqa: E402
import bkp_marker  # noqa: E402
import bkp_store  # noqa: E402
import labkit  # noqa: E402


class World:
    """The store, as {(kind, row): fields}, and an app that backs up, restores, removes and imports. It is the
    flows' bench too: what they do not judge by does nothing."""

    def __init__(self, fault=None):
        self.fault, self.store, self.row, self.clock_ = fault, {}, 0, 1_000_000
        self.files, self.xml, self.sent, self.base, self.rooted, self.last = [], None, [], (0, 0), True, 0
        self.posts, self.answers = [], {}
        self.device = mock.Mock()
        self.device.console.side_effect = self.arrive

    def __getattr__(self, name):
        return mock.Mock(return_value=0)

    def add(self, kind, *fields):
        self.row += 1
        self.store[kind, self.row] = fields
        return self.row

    def arrive(self, command):
        words = command.split(" ", 3)
        row = self.add("sms", words[2], self.clock_, "1", words[3], ())
        self.posts.append("SMS:%d:1" % row)

    def clock(self):
        self.clock_ += 1
        return self.clock_

    def number(self):
        self.last += 1
        return self.last

    def ask(self, command, timeout=0):
        return "10\n" * len(self.files) if command.startswith("stat") else ""

    def events(self):
        return "".join("1.000 I notification_enqueue: [1,1,com.itoolverse.sabsorted,1,%s,0,Notification(channel=x\n"
                       % tag for tag in self.posts)

    def clear_events(self):
        self.posts = []

    def remove_above(self, sms, mms):
        self.store.clear()
        self.files, self.answers = [], {}

    def rows_of(self, number):
        return [1]

    def crashes(self):
        return 0

    def calls(self):
        return ["AddingStore.insert", "AddingStore.insert"]

    def fired(self):
        return ["met"]

    def read(self, bench):
        return [bkp_judge.message(kind, row, *fields) for (kind, row), fields in self.store.items()]

    def send(self, bench, name, /, **args):
        answer = {"end": "DONE"}
        if name == "bkp-backup":
            self.files.append(dict(self.store))
            answer["messages"] = len(self.store)
        elif name == "bkp-xml-export":
            self.xml = dict(self.store)
        elif name == "bkp-remove":
            for each in args["ids"].split(","):
                key = ({"s": "sms", "m": "mms"}[each[0]], int(each[1:]))
                if self.fault != "keeps":
                    self.store.pop(key, None)
        elif name == "bkp-restore":
            answer = {"state": "DONE", "added": self.restore(self.xml if args["source"] == "xml" else self.files[-1])}
        self.answers[name] = answer

    def restore(self, file):
        here = [fields for fields in self.store.values()]
        added = 0
        for (kind, _), fields in file.items():
            if fields in here and self.fault != "doubles":
                here.remove(fields)
                continue
            if self.fault == "loses" and not added:
                added += 1
                continue
            if self.fault == "redates":
                fields = (fields[0], fields[1] + 1) + fields[2:]
            row = self.add(kind, *fields)
            if self.fault == "rings":
                self.posts.append("%s:%d:1" % (kind.upper(), row))
            added += 1
        return added

    @contextlib.contextmanager
    def patched(self):
        def seed_sms(bench, address, body, date, box=1):
            self.add("sms", address, date, str(box), body, ())

        def seed_mms(bench, address, body, date, thread):
            return self.add("mms", address, date, "1", body, (("image/png", "aa"),))

        def delete(bench, kind, rows):
            for row in rows:
                del self.store[kind, row]

        marked = {"leaked": False, "seen": True}
        patches = (mock.patch.multiple(bkp_store, read_store=self.read, seed_sms=seed_sms, seed_mms=seed_mms,
                                    delete=delete, thread_of=lambda *a: 1),
                mock.patch.multiple(bkp_device, send=self.send,
                                    wait_for=lambda bench, name, seconds=0: self.answers.get(name),
                                    ask=lambda bench, name, **a: {}),
                mock.patch.object(labkit, "guard"),
                mock.patch.multiple(bkp_marker, start=lambda bench: (set(), {}), look=lambda *a: {},
                                    judged=lambda found: marked))
        with contextlib.ExitStack() as entered:
            for patch in patches:
                entered.enter_context(patch)
            yield


def result(name, fault=None):
    world = World(fault)
    with world.patched():
        return bkp_flows.FLOWS[name](world).run()


class FlowTest(unittest.TestCase):
    def test_an_honest_app_passes_every_flow(self):
        for name in bkp_flows.FLOWS:
            found = result(name)
            self.assertIs(True, found["pass"], (name, found["findings"], found["app_finished"]))

    def test_a_restore_or_import_that_is_wrong_fails(self):
        for name in ("restore", "xml"):
            for fault, kind in (("loses", "lost"), ("redates", "changed"), ("doubles", "doubled"),
                                ("rings", "alerted_old")):
                found = result(name, fault)
                self.assertIs(False, found["pass"], (name, fault))
                self.assertTrue(found["findings"][kind], (name, fault))

    def test_a_removal_that_removes_nothing_fails(self):
        self.assertIs(False, result("removal", "keeps")["pass"])

    def test_deaths_are_judged_at_every_call_before_and_after(self):
        calls = ["A.a", "B.b", "B.b", "B.b"]
        self.assertEqual([("before", "A.a", 1), ("after", "A.a", 1)] + [
            (when, "B.b", nth) for nth in (1, 2, 3) for when in ("before", "after")], bkp_deaths.cases(calls))
        for name in bkp_flows.FLOWS:
            world = World()
            with world.patched():
                flow = bkp_flows.FLOWS[name](world)
                self.assertIs(True, bkp_deaths.learn(flow)["pass"], name)
                self.assertIs(True, bkp_deaths.death(flow, "after", "A.a", 1)["pass"], name)


if __name__ == "__main__":
    unittest.main()
