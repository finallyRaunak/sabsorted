"""How the store and the app's answers are read, and which device is written to. The store here is a pretend one
that answers the queries the driver sends."""

import hashlib
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import backupflow  # noqa: E402
import bkp_deaths  # noqa: E402
import bkp_device  # noqa: E402
import bkp_judge  # noqa: E402
import bkp_store  # noqa: E402
import labkit  # noqa: E402

PICTURE = hashlib.md5(b"picture").hexdigest()
NOTHING = hashlib.md5(b"").hexdigest()


def hexed(text):
    return text.encode().hex()


class Rooted:
    rooted, store_path = True, "/store.db"

    def __init__(self, data="/parts/1", md5=PICTURE):
        self.data, self.md5 = data, md5

    def ask(self, command, timeout=0):
        if "md5sum" in command:
            return "%s  %s\n" % (self.md5, self.data) if self.md5 else ""
        if "from sms" in command:
            return ("1|1|1000|%s|%s\n" % (hexed("+15550000001"), hexed("msg 000001"))
                    + "2|2|2000|%s|%s\n" % (hexed("AD-MADEUP-S"), hexed("msg 000002")))
        if "from pdu" in command:
            return "7|1|1798|\n"
        if "from part" in command:
            return ("1|7|text/plain|%s|\n" % hexed("msg 000003")
                    + "2|7|image/png||%s\n" % self.data)
        if "from addr" in command:
            return "7|137|%s\n" % hexed("+15550000002")
        raise AssertionError(command)


class Unrooted:
    """`shell_content` is what the pretend `content read` does in a real shell."""

    rooted = False

    def __init__(self, shell_content="printf picture"):
        self.shell_content = shell_content

    def ask(self, command, timeout=0):
        if "content read" in command:
            script = "content() { %s; }\n%s" % (self.shell_content, command)
            return subprocess.run(["sh", "-c", script], capture_output=True, text=True).stdout
        if "content://sms " in command:
            return "Row: 0 _id=1, type=1, date=1000, address=+15550000001, body=msg 000001\n"
        if "content://mms/part " in command:
            return ("Row: 0 _id=1, mid=7, ct=text/plain, text=msg 000003\n"
                    "Row: 1 _id=2, mid=7, ct=image/png, text=NULL\n")
        if "content://mms/7/addr " in command:
            return "Row: 0 type=137, address=+15550000002\n"
        if "content://mms " in command:
            return "Row: 0 _id=7, msg_box=1, date=1798, sub=NULL\n"
        raise AssertionError(command)


PICTURE_MESSAGE = bkp_judge.message("mms", 7, [("137", "+15550000002")], 1798, "1", "\nmsg 000003",
                                    [("image/png", PICTURE), ("text/plain", "")])


class ReadStoreTest(unittest.TestCase):
    def test_every_row_with_its_whole_print(self):
        expected = [bkp_judge.message("sms", 1, "+15550000001", 1000, "1", "msg 000001"),
                    bkp_judge.message("sms", 2, "AD-MADEUP-S", 2000, "2", "msg 000002"), PICTURE_MESSAGE]

        self.assertEqual(expected, bkp_store.read_store(Rooted()))

    def test_without_root_the_same_from_the_provider(self):
        found = bkp_store.read_store(Unrooted())

        self.assertEqual([bkp_judge.message("sms", 1, "+15550000001", 1000, "1", "msg 000001"), PICTURE_MESSAGE],
                         found)

    def test_a_short_line_of_the_database_is_not_skipped(self):
        with self.assertRaises(labkit.LabError):
            bkp_store.database_rows("4|1\n5\n", ("_id", "type"))

    def test_a_picture_that_cannot_be_read_stops_and_has_no_hash(self):
        for bench in (Rooted(md5=""), Rooted(md5=NOTHING), Rooted(data=""), Unrooted("return 0"),
                      Unrooted("echo Error >&2; return 0"), Unrooted("printf half; return 1")):
            with self.assertRaises(labkit.LabError):
                bkp_store.read_store(bench)


class HalfWritten(Rooted):
    """A picture message whose picture has its part row and no bytes yet, in the box `box`."""

    def __init__(self, box):
        super().__init__(md5=NOTHING)
        self.box = box

    def ask(self, command, timeout=0):
        if "from pdu" in command:
            return "7|%s|1798|\n" % self.box
        return super().ask(command, timeout)


class HalfWrittenTest(unittest.TestCase):
    def test_a_draft_with_an_empty_part_is_read_as_unfinished(self):
        found = bkp_store.read_store(HalfWritten(3))[-1]

        self.assertEqual(("3", 3), (found.box, found.number))

    def test_in_any_other_box_an_empty_part_still_stops(self):
        for box in (1, 2, 5):
            with self.assertRaises(labkit.LabError):
                bkp_store.read_store(HalfWritten(box))


class Seeded(Rooted):
    def __init__(self, md5):
        super().__init__(md5=md5)
        self.rows = 0

    def ask(self, command, timeout=0):
        if "from part" in command:
            return "2|7|image/png||/parts/2\n"
        return super().ask(command, timeout)

    def top(self, kind):
        self.rows += 1
        return self.rows

    def query(self, uri, projection, where=None):
        return ["Row: 0 _id=2"]

    def shell(self, command, timeout=0):
        return ""


class SeedPictureTest(unittest.TestCase):
    def test_the_bytes_written_are_read_back(self):
        bkp_store.seed_mms(Seeded(hashlib.md5(b"msg 000001\n").hexdigest()), "+15550000001", "msg 000001", 1, 1)
        with self.assertRaises(labkit.LabError):
            bkp_store.seed_mms(Seeded(PICTURE), "+15550000001", "msg 000001", 1, 1)


class Answering:
    """The app's answer file, as it is after each look."""

    def __init__(self, text, pid="1"):
        self.text, self.pid_, self.done, self.now = text, pid, [], 0
        self.device = mock.Mock()
        self.device.command.side_effect = lambda *a, **k: self.done.append("command")

    def app_file(self, path):
        return self.text

    def as_app(self, script):
        self.done.append(script)

    def pid(self):
        return self.pid_

    def clock(self):
        self.now += 10
        return self.now

    def sleep(self, seconds):
        pass


class AnswerTest(unittest.TestCase):
    def test_none_when_no_answer_came_or_it_is_half_written(self):
        for bench in (Answering(""), Answering('{"end":'), Answering("", pid="")):
            self.assertIsNone(bkp_device.wait_for(bench, "bkp-backup", 30))

    def test_the_old_answer_is_removed_before_the_command_is_sent(self):
        bench = Answering("")

        bkp_device.send(bench, "bkp-backup")

        self.assertIn("rm -f files/lab/backupflow/bkp-backup.json", bench.done[0])
        self.assertEqual("command", bench.done[1])

    def test_a_failed_answer_is_given_back_for_the_work_and_raised_for_preparation(self):
        bench = Answering('{"failed":1,"thrown":"IOException"}')

        self.assertEqual(1, bkp_device.wait_for(bench, "bkp-remove")["failed"])
        with self.assertRaises(labkit.LabError):
            bkp_device.ask(bench, "bkp-state")


class GuardTest(unittest.TestCase):
    def test_the_name_is_asked_again_before_every_command(self):
        name, sent = ["SabLab_30"], []

        def run(args, timeout=60):
            sent.append(args[2:])
            return name[0] + "\nOK\n"

        device = bkp_device.safe_device("emulator-5554", run)
        changes = (("install", "-g", "a.apk"), ("shell", "pm uninstall x"), ("emu", "sms", "send", "1", "x"))
        for change in changes:
            sent.clear()
            device._adb(*change)
            self.assertEqual([["emu", "avd", "name"], list(change)], sent)
        name[0] = "Medium_Phone"
        for change in changes:
            sent.clear()
            with self.assertRaises(labkit.Refused):
                device._adb(*change)
            self.assertEqual([["emu", "avd", "name"]], sent)


class Record(unittest.TestCase):
    """The record of a `deaths` run, over several runs."""

    def run_deaths(self, out, death, stamp="one"):
        flow = mock.Mock()
        flow.lanes = flow.musts = ()
        with mock.patch.dict(backupflow.bkp_flows.FLOWS, {"restore": lambda bench: flow}), \
                mock.patch.object(backupflow, "stamp", return_value=stamp), \
                mock.patch.object(bkp_device, "need"), \
                mock.patch.object(bkp_deaths, "learn", return_value={"calls": ["A.a"], "from": 0, "to": 1,
                                                                     "pass": True}), \
                mock.patch.object(bkp_deaths, "death", side_effect=death), \
                mock.patch("builtins.print"):
            bench = mock.Mock()
            bench.device.api = 30
            try:
                return backupflow._deaths(bench, "restore", out, 60)
            except labkit.LabError:
                return backupflow.NOT_SHOWN, ""

    def test_a_case_that_raised_once_never_ends_passed(self):
        with tempfile.TemporaryDirectory() as out:
            self.run_deaths(out, [labkit.LabError("x")])

            code, note = self.run_deaths(out, lambda *a: {"pass": True})

            self.assertEqual(backupflow.NOT_SHOWN, code)
            self.assertIn("before A.a 1", note)
            self.assertEqual(backupflow.NOT_SHOWN, self.run_deaths(out, lambda *a: {"pass": True})[0])

    def test_a_failed_case_stays_failed_and_its_record_stays(self):
        with tempfile.TemporaryDirectory() as out:
            self.run_deaths(out, lambda *a: {"pass": False})

            self.assertEqual(backupflow.FAILED, self.run_deaths(out, lambda *a: {"pass": True})[0])
            # Another build gets a record of its own, and the failed one is not written over.
            self.run_deaths(out, lambda *a: {"pass": True}, stamp="two")
            self.assertEqual(2, len(list(Path(out).glob("*.json"))))
            self.assertEqual(backupflow.FAILED, self.run_deaths(out, lambda *a: {"pass": True})[0])


class VerdictKeptTest(unittest.TestCase):
    def test_a_failure_stays_when_tidying_up_raises(self):
        flow = mock.Mock()
        flow.lanes = ()
        flow.run.return_value = {"pass": False}
        flow.finish.side_effect = labkit.LabError("adb ended with status 1")
        with mock.patch.dict(backupflow.bkp_flows.FLOWS, {"restore": lambda bench: flow}), \
                mock.patch.object(bkp_device, "need"), mock.patch("builtins.print"):
            self.assertEqual(backupflow.FAILED, backupflow._plain(mock.Mock(), "restore")[0])


if __name__ == "__main__":
    unittest.main()
