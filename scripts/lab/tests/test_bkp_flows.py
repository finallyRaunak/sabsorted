"""Every flow and every death from start to end on a pretend store and app: an honest app passes, and each fault
put into it is caught. Nothing here shows that the real store or app behaves so."""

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

# The parts a process calls when it starts, by a work command, and after it has answered. `S.s` is called by both
# of the first two, so that its count in the work does not begin at one.
START_CALLS = ("S.s",)
WORK_CALLS = ("S.s", "W.w", "W.w")
LATE_CALLS = ("L.l",)


class World:
    """The store, as {(kind, row): fields}, and an app that backs up, restores, removes and imports. It is the
    flows' bench too: what they do not judge by does nothing. `fault` names what the app does wrongly."""

    def __init__(self, *faults):
        self.faults, self.store, self.row, self.clock_ = faults, {}, 0, 1_000_000
        self.sent, self.records = [], []
        self.files, self.xml, self.base, self.rooted, self.last = [], None, (0, 0), True, 0
        self.posts, self.answers, self.works = [], {}, 0
        self.rule, self.done, self.made, self.recording, self.alive = None, [], [], False, False
        self.hidden, self.mms_dates, self.doubled = [], [], []
        self.device = mock.Mock()
        self.device.console.side_effect = self.arrive

    def __getattr__(self, name):
        return mock.Mock(return_value=0)

    # The process.

    def call(self, name):
        """One call of a part. False where the plan ended the process at it."""
        self.made.append(name)
        if self.rule:
            when, call, nth = self.rule
            if name == call and self.made.count(name) == nth:
                self.rule, self.done, self.alive = None, [when], False
                return False
        return True

    def process(self):
        if not self.alive:
            self.alive, self.made = True, []
            return all(self.call(name) for name in START_CALLS)
        return True

    def state(self):
        self.process()
        if "says nothing" in self.faults:
            return {}
        return {"unverified": 0, "records": list(self.records)}

    def kill(self):
        self.alive = False

    def plan(self, rule):
        when, call, nth = rule.split()
        self.rule, self.done = (when, call, int(nth)), []

    def record(self, on=True):
        self.recording = on

    def calls(self):
        return list(self.made)

    def done_rules(self):
        return list(self.done)

    def fired(self, seconds=20):
        return list(self.done)

    def send_again(self):
        """A fault of recovery that asking for the work again puts right, so that only the reading between sees it."""
        while self.doubled:
            self.store.pop(self.doubled.pop(), None)

    def next_start(self):
        """Recovery: what was hidden by a death comes back, and a half-written picture is taken away."""
        self.alive = True
        self.store.update(self.hidden)
        self.hidden = []
        if "recovery doubles" in self.faults:
            # Two more of the twin that stayed: one more than there are to be.
            fields = next(f for (kind, _), f in self.store.items() if kind == "sms")
            self.doubled = [("sms", self.add("sms", *fields)) for _ in range(2)]
        if "keeps draft" not in self.faults:
            self.store = {key: fields for key, fields in self.store.items() if fields[2] != "3"}

    def died(self):
        """What a fault leaves in the store at the moment of a death."""
        if "hides at death" in self.faults:
            key = next(iter(self.store))
            self.hidden.append((key, self.store.pop(key)))
        if "draft" in self.faults or "keeps draft" in self.faults:
            self.add("mms", "+15550000009", 1, "3", "msg 000001 half", ())

    # The store and the alerts.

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

    def rows_of(self, number):
        return [1]

    def crashes(self):
        return 0

    def remove_above(self, sms, mms):
        self.store.clear()
        self.files, self.answers, self.hidden, self.works = [], {}, [], 0

    def read(self, bench):
        return [bkp_judge.message(kind, row, *fields) for (kind, row), fields in self.store.items()]

    # The app's commands.

    def send(self, bench, name, /, **args):
        self.answers.pop(name, None)
        if not self.process():
            return
        self.works += 1
        self.send_again()
        if "silent" in self.faults and name != "bkp-backup":
            return
        if "fails" in self.faults and name in ("bkp-restore", "bkp-remove"):
            if name == "bkp-remove":
                self.store.pop(list(self.store)[1])
            self.answers[name] = {"failed": 1, "thrown": "IOException"}
            return
        if "late" in self.faults:
            calls, late = (), LATE_CALLS + WORK_CALLS
        else:
            calls, late = WORK_CALLS, LATE_CALLS
        for call in calls:
            if not self.call(call):
                if self.done == ["before"] or self.done == ["after"]:
                    self.died()
                return
        # The count of calls as it was when the answer was written.
        self.answers[name] = dict(self.work(name, args), calls=len(self.made))
        for call in late:
            if not self.call(call):
                return

    def work(self, name, args):
        answer = {"end": "DONE"}
        if name == "bkp-backup":
            self.files.append(dict(self.store))
            self.records.append({"seq": 10 + len(self.files), "verified": 1})
            answer["messages"] = len(self.store)
        elif name == "bkp-xml-export":
            self.xml = dict(self.store)
        elif name == "bkp-remove":
            self.sent.append((name, args))
            for each in args["ids"].split(","):
                key = ({"s": "sms", "m": "mms"}[each[0]], int(each[1:]))
                if "keeps" not in self.faults:
                    self.store.pop(key, None)
        elif name == "bkp-restore":
            self.sent.append((name, args))
            added = self.restore(self.xml if args["xml"] else self.files[-1])
            answer = {"end": "DONE", "added": added}
            if "stuck" in self.faults and self.done:
                answer["end"] = "PAUSED"
            if "adds again" in self.faults and not added:
                answer["added"] = 1
        return answer

    def restore(self, file):
        here = list(self.store.values())
        added = 0
        full = not added and any(fields not in here for fields in file.values())
        for (kind, _), fields in file.items():
            if fields in here and "doubles" not in self.faults:
                here.remove(fields)
                continue
            if "loses" in self.faults and not added:
                added += 1
                continue
            if "redates" in self.faults:
                fields = (fields[0], fields[1] + 1) + fields[2:]
            row = self.add(kind, *fields)
            if "rings" in self.faults:
                self.posts.append("%s:%d:1" % (kind.upper(), row))
            added += 1
        if not full and "doubles the second time" in self.faults:
            self.add("sms", *next(fields for (kind, _), fields in file.items() if kind == "sms"))
        return added

    @contextlib.contextmanager
    def patched(self):
        def seed_sms(bench, address, body, date, box=1):
            self.add("sms", address, date, str(box), body, ())

        def seed_mms(bench, address, body, date, thread):
            self.mms_dates.append(date)
            return self.add("mms", address, date, "1", body, (("image/png", "aa"),))

        def delete(bench, kind, rows):
            for row in rows:
                del self.store[kind, row]

        marked = {"leaked": False, "seen": True}
        patches = (mock.patch.multiple(bkp_store, read_store=self.read, seed_sms=seed_sms, seed_mms=seed_mms,
                                       delete=delete, thread_of=lambda *a: 1),
                   mock.patch.multiple(bkp_device, send=self.send,
                                       wait_for=lambda bench, name, seconds=0: self.answers.get(name),
                                       ask=lambda bench, name, **a: self.state()),
                   mock.patch.multiple(bkp_marker, start=lambda bench: (set(), {}), look=lambda *a: {},
                                       judged=lambda found: marked))
        with contextlib.ExitStack() as entered:
            for patch in patches:
                entered.enter_context(patch)
            yield


def result(name, *faults):
    world = World(*faults)
    with world.patched():
        return bkp_flows.FLOWS[name](world).run()


def death(name, *faults, when="after", call="W.w", nth=1):
    world = World(*faults)
    with world.patched():
        return bkp_deaths.death(bkp_flows.FLOWS[name](world), when, call, nth)


def learn(name, *faults):
    world = World(*faults)
    with world.patched():
        return bkp_deaths.learn(bkp_flows.FLOWS[name](world))


class FlowTest(unittest.TestCase):
    def test_an_honest_app_passes_every_flow(self):
        for name in bkp_flows.FLOWS:
            found = result(name)
            self.assertIs(True, found["pass"], (name, found["findings"], found["app_finished"]))

    def test_a_restore_or_import_that_is_wrong_fails(self):
        for name in ("restore", "xml"):
            for fault, kind in (("loses", "lost"), ("redates", "changed"), ("doubles", "doubled"),
                                ("rings", "alerted_old"), ("doubles the second time", "doubled")):
                found = result(name, fault)
                self.assertIs(False, found["pass"], (name, fault))
                self.assertTrue(found["findings"][kind], (name, fault))

    def test_a_second_restore_that_says_it_added_fails(self):
        self.assertIs(False, result("restore", "adds again")["pass"])

    def test_a_removal_that_removes_nothing_fails(self):
        self.assertIs(False, result("removal", "keeps")["pass"])

    def test_no_answer_is_never_done(self):
        for name, flow in bkp_flows.FLOWS.items():
            if name != "backup":  # Its own tests are below: it also asks for the file and the store.
                self.assertIs(False, flow(World()).done(None), name)

    def test_an_app_that_never_answers_fails(self):
        for name in ("restore", "removal", "xml"):
            world = World("silent")
            with world.patched():
                flow = bkp_flows.FLOWS[name](world)
                if name != "xml":  # Its export gets no answer either, and stops the preparation.
                    self.assertIs(False, flow.run()["pass"], name)

    def test_a_work_that_answers_failed_is_still_judged(self):
        found = result("removal", "fails")

        self.assertIs(False, found["pass"])
        self.assertTrue(found["findings"]["lost"])
        self.assertIs(False, result("restore", "fails")["pass"])

    def test_picture_dates_are_seeded_in_seconds(self):
        world = World()
        with world.patched():
            bkp_flows.Backup(world).run()

        self.assertTrue(world.mms_dates)
        self.assertTrue(all(date < world.clock_ for date in world.mms_dates))


class BackupDoneTest(unittest.TestCase):
    """The file and the count, neither taken from the app's word alone."""

    def done(self, answer, sizes, held=5):
        bench = mock.Mock()
        bench.ask.return_value = sizes
        flow = bkp_flows.Backup(bench)
        flow.arrived = [9]
        with mock.patch.object(bkp_store, "read_store", return_value=[None] * held):
            return flow.done(answer)

    def test_a_checked_file_with_as_many_as_the_store_holds(self):
        self.assertIs(True, self.done({"end": "DONE", "messages": 5}, "10\n"))
        self.assertIs(True, self.done({"end": "DONE", "messages": 4}, "10\n"))

    def test_no_file_an_empty_file_a_wrong_count_or_no_answer(self):
        for answer, sizes in (({"end": "DONE", "messages": 5}, ""), ({"end": "DONE", "messages": 5}, "0\n"),
                              ({"end": "DONE", "messages": 3}, "10\n"), ({"end": "DONE", "messages": 6}, "10\n"),
                              ({"end": "DONE"}, "10\n"), (None, "10\n")):
            self.assertIs(False, self.done(answer, sizes), (answer, sizes))


class SentTest(unittest.TestCase):
    def sent(self, name, command):
        world = World()
        with world.patched():
            found = bkp_flows.FLOWS[name](world).run()
        self.assertIs(True, found["pass"], name)
        return [args for sent, args in world.sent if sent == command]

    def test_each_restore_asks_for_its_own_file(self):
        for name, xml in (("restore", False), ("restore-empty", False), ("xml", True)):
            first, second = self.sent(name, "bkp-restore")[:2]
            self.assertEqual((xml, False), (first["xml"], first["messagesOnly"]), name)
            self.assertEqual(first, second, "the same file again")
        # The backup made before the messages were removed, and no later one.
        self.assertEqual(11, self.sent("restore", "bkp-restore")[0]["seq"])

    def test_by_hand_and_by_the_due_date(self):
        self.assertIs(False, self.sent("removal", "bkp-remove")[0]["due"])
        self.assertIs(True, self.sent("due", "bkp-remove")[0]["due"])

    def test_restore_onto_emptied_leaves_none_of_the_seeded(self):
        for name, left in (("restore-empty", 0), ("xml", 0), ("restore", 1)):
            world = World()
            with world.patched():
                flow = bkp_flows.FLOWS[name](world)
                flow.setup()
            self.assertEqual(left, len(flow.mine(flow.before)), name)


class ChosenTest(unittest.TestCase):
    CALLS = ["S.s", "A.a", "B.b", "A.a", "C.c", "A.a", "D.d", "E.e", "F.f", "G.g", "A.a", "L.l"]
    MUSTS = (("before", "C.c"), ("after", "E.e"), ("before", "Z.z"))

    def test_the_named_moments_and_others_spread_over_the_work(self):
        found = bkp_deaths.chosen(self.CALLS, 1, 11, self.MUSTS, count=6)

        self.assertEqual(6, len(found))
        self.assertIn(("before", "C.c", 1), found)
        self.assertIn(("after", "E.e", 1), found)
        # The first and the last of the work, and none from outside it.
        self.assertIn("A.a", [call for _, call, nth in found if nth == 1])
        self.assertTrue(any(call == "A.a" and nth == 4 for _, call, nth in found))
        self.assertFalse(any(call in ("S.s", "L.l", "Z.z") for _, call, _ in found))
        self.assertEqual({"before", "after"}, {when for when, _, _ in found})
        self.assertEqual(found, sorted(set(found), key=found.index))

    def test_a_short_work_and_none(self):
        self.assertEqual(2, len(bkp_deaths.chosen(self.CALLS, 1, 3, self.MUSTS)))
        self.assertEqual([], bkp_deaths.chosen(self.CALLS, 3, 3, self.MUSTS))


class WakeTest(unittest.TestCase):
    def wake(self, after):
        """A kill that never sees the process gone, and the process id it leaves behind."""
        bench = mock.Mock()
        bench.pid.side_effect = ["100", after]
        bench.kill.side_effect = labkit.LabError("Waited 5 s for the process to end")
        with mock.patch.object(bkp_device, "ask", return_value={}):
            bkp_deaths._wake(bench)

    def test_a_process_that_android_started_again_at_once_is_new_all_the_same(self):
        self.wake("200")

    def test_one_that_did_not_end_stops(self):
        with self.assertRaises(labkit.LabError):
            self.wake("100")


class SteadyTest(unittest.TestCase):
    def read(self, *reads):
        left = list(reads)
        with mock.patch.object(bkp_store, "read_store", lambda bench: left.pop(0) if len(left) > 1 else left[0]):
            return bkp_deaths._steady(mock.Mock())

    def test_a_store_that_is_still_changing_is_read_again(self):
        # A row half gone: Android started the app again at once, and its recovery is deleting.
        self.assertEqual(["two"], self.read(["one", "half"], ["two"], ["two"]))

    def test_a_row_that_goes_while_its_bytes_are_read_is_read_again(self):
        gone = labkit.LabError("A part of a picture message could not be read")
        reads = iter([gone, ["one"], ["one"]])

        def read(bench):
            found = next(reads)
            if found is gone:
                raise gone
            return found

        with mock.patch.object(bkp_store, "read_store", read):
            self.assertEqual(["one"], bkp_deaths._steady(mock.Mock()))

    def test_one_that_never_stands_still_is_not_judged(self):
        reads = iter(range(1000))
        with mock.patch.object(bkp_store, "read_store", lambda bench: [next(reads)]):
            with self.assertRaises(labkit.LabError):
                bkp_deaths._steady(mock.Mock())


class DeathTest(unittest.TestCase):
    def test_only_the_calls_of_the_work_are_kill_points(self):
        found = learn("restore")

        self.assertIs(True, found["pass"])
        self.assertEqual(1, found["from"])
        cases = bkp_deaths.chosen(found["calls"], found["from"], found["to"], ())
        # The one of the start is the first `S.s`, and none of `L.l`, which comes after the answer.
        self.assertEqual([("before", "S.s", 2), ("after", "W.w", 1), ("before", "W.w", 2)], cases)

    def test_a_work_that_fails_while_learning_is_a_fail_with_what_was_lost(self):
        found = learn("removal", "fails")

        self.assertIs(False, found["pass"])
        self.assertTrue(found["final"]["lost"])

    def test_an_honest_app_passes(self):
        for name in bkp_flows.FLOWS:
            found = death(name)
            self.assertIs(True, found["pass"], (name, found))

    def test_a_kill_that_was_not_in_the_work_shows_nothing(self):
        for arguments in ({"call": "Never.called"}, {"call": "S.s", "nth": 1}, {"call": "L.l"}):
            found = death("restore", **arguments)
            self.assertIsNone(found["pass"], (arguments, found))
            self.assertFalse(found["rule_met"])

    def test_a_message_missing_only_until_recovery_is_told_apart(self):
        found = death("restore", "hides at death")

        self.assertIs(False, found["pass"])
        self.assertTrue(found["at_death"]["lost"])
        self.assertFalse(found["recovered"]["lost"])
        self.assertFalse(found["final"]["lost"])

    def test_what_recovery_does_wrong_is_told_though_asking_again_repairs_it(self):
        found = death("restore", "recovery doubles")

        self.assertIs(False, found["pass"])
        self.assertTrue(found["recovered"]["doubled"])
        self.assertFalse(found["final"]["doubled"])

    def test_a_half_written_picture_must_be_gone_after_recovery(self):
        for name in ("restore", "xml"):
            allowed = death(name, "draft")
            self.assertIs(True, allowed["pass"], name)
            self.assertTrue(allowed["unfinished_at_death"], name)
        found = death("restore", "keeps draft")
        self.assertIs(False, found["pass"])
        self.assertTrue(found["recovered"]["unfinished"])
        self.assertTrue(found["final"]["unfinished"])
        self.assertTrue(any(found["recovered"].values()))

    def test_what_is_wrong_at_the_end_fails(self):
        for fault, kind in (("loses", "lost"), ("redates", "changed"), ("doubles", "doubled")):
            found = death("restore", fault)
            self.assertIs(False, found["pass"], fault)
            self.assertTrue(found["final"][kind], fault)

    def test_an_app_that_does_not_finish_when_asked_again_fails(self):
        found = death("restore", "stuck")

        self.assertIs(False, found["pass"])
        self.assertFalse(found["finished"])

    def test_a_state_that_does_not_say_how_many_are_unverified_is_not_finished(self):
        self.assertIs(False, death("backup", "says nothing")["finished"])

    def test_alerts_are_judged(self):
        found = death("restore", "rings")

        self.assertIs(False, found["pass"])
        self.assertTrue(found["alerts"]["alerted_old"])

    def test_a_failed_answer_with_no_kill_is_a_fail(self):
        found = death("removal", "fails", call="Never.called")

        self.assertIs(False, found["pass"])


if __name__ == "__main__":
    unittest.main()
