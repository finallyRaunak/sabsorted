import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import labkit  # noqa: E402
import msgmarks  # noqa: E402
import msgparse  # noqa: E402
import msgrun  # noqa: E402

PKG = labkit.PACKAGE


class CensusTest(unittest.TestCase):
    def test_nothing_lost_doubled_or_silent(self):
        found = msgmarks.census([1, 2], {10: 1, 11: 2}, posted={10, 11})

        self.assertEqual({"lost": [], "doubled": [], "silent": []}, found)

    def test_a_message_with_no_row_is_lost_unless_it_is_held(self):
        self.assertEqual([2], msgmarks.census([1, 2], {10: 1}, posted={10})["lost"])
        self.assertEqual([], msgmarks.census([1, 2], {10: 1}, posted={10}, held=1)["lost"])

    def test_two_rows_of_one_message_are_doubled(self):
        self.assertEqual([1], msgmarks.census([1], {10: 1, 11: 1}, posted={10, 11})["doubled"])

    def test_a_message_neither_alerted_nor_counted_is_silent(self):
        rows = {10: 1, 11: 2, 12: 3}

        self.assertEqual([2, 3], msgmarks.census([1, 2, 3], rows, posted={10})["silent"])
        self.assertEqual([], msgmarks.census([1, 2, 3], rows, posted={10}, counted=2)["silent"])
        self.assertEqual([2, 3], msgmarks.census([1, 2, 3], rows, posted={10}, counted=1)["silent"])

    def test_the_rows_of_other_messages_are_not_counted(self):
        found = msgmarks.census([1], {10: 1, 11: None, 12: 9}, posted={10})

        self.assertEqual({"lost": [], "doubled": [], "silent": []}, found)


class StepsTest(unittest.TestCase):
    def test_each_call_is_told_apart_by_how_often_it_was_made_before(self):
        steps = msgmarks.occurrences(["A.x", "B.y", "A.x"])

        self.assertEqual([("A.x", 1), ("B.y", 1), ("A.x", 2)], steps)

    def test_median_95th_and_largest(self):
        found = msgmarks.spread(list(range(1, 101)))

        self.assertEqual({"n": 100, "median": 50, "p95": 95, "max": 100}, found)
        self.assertEqual({"n": 0}, msgmarks.spread([]))

    def test_each_part_handed_to_the_radio_is_one_line(self):
        log = "\n".join(
            (
                "D RILJ    : [4321]> SEND_SMS_EXPECT_MORE [PHONE0]",
                "D RILJ    : [4321]< SEND_SMS_EXPECT_MORE [PHONE0]",
                "D RILJ    : [4322]> RIL_REQUEST_SEND_SMS [SUB0]",
                "D RILJ    : [4323]> SEND_SMS_ACKNOWLEDGE [SUB0]",
            )
        )

        self.assertEqual(2, msgmarks.radio_sends(log))


class ParseTest(unittest.TestCase):
    def test_only_the_number_of_a_text_is_kept(self):
        found = msgparse.rows("Row: 0 _id=4, seen=1, body=Made up msg 000123 words\nRow: 1 _id=5, seen=0, body=other\n")

        self.assertEqual([123, None], [row["msg"] for row in found])
        self.assertNotIn("words", json.dumps(found))
        self.assertEqual("24", str(len("Made up msg 000123 words")))
        self.assertEqual(24, found[0]["length"])

    def test_the_posts_and_sounds_of_the_app_alone(self):
        events = "\n".join(
            (
                " 10.500  1  1 I notification_enqueue: [10,2,%s,1,SMS:7:99,0,Notification(channel=codes x),0]" % PKG,
                " 10.600  1  1 I notification_enqueue: [10,2,other.app,1,SMS:8:99,0,Notification(channel=a),0]",
                " 10.700  1  1 I notification_alert: [0|%s|1|SMS:7:99|10,0,1,0]" % PKG,
            )
        )

        self.assertEqual([(10500, "SMS:7:99", "codes")], [tuple(post) for post in msgparse.enqueued(events)])
        self.assertEqual([(10700, "SMS:7:99", True)], [tuple(sound) for sound in msgparse.sounded(events)])

    def test_how_many_the_summary_counts(self):
        dump = "\n".join(
            (
                "Current Notification Manager state:",
                "  Notification List:",
                "    NotificationRecord(0x1: pkg=%s user=0 id=1 tag=SUMMARY importance=3 key=k: x)" % PKG,
                "          android.title=String (12 more messages)",
                "    NotificationRecord(0x2: pkg=%s user=0 id=1 tag=SMS:3:5 importance=3 key=k: x)" % PKG,
                "          android.title=String (+15550000009)",
            )
        )

        self.assertEqual(12, msgparse.counted(dump))
        self.assertEqual(0, msgparse.counted("Notification List:\n"))


class DatabaseTest(unittest.TestCase):
    def test_the_store_is_asked_by_its_tables(self):
        query = msgparse.select("mms", "_id:m_type", "_id>4")

        self.assertEqual("select ifnull(_id, 'NULL') || '~|~' || ifnull(m_type, 'NULL') from pdu where _id>4", query)

    def test_a_row_of_the_database_keeps_only_the_number_of_its_text(self):
        found = msgparse.database_rows("7~|~4~|~Made up msg 000123, a | b\n", "_id:type:body")

        self.assertEqual([{"_id": "7", "type": "4", "msg": 123, "length": 25}], found)

    def test_an_error_is_not_read_as_no_rows(self):
        with self.assertRaises(labkit.LabError):
            msgparse.database_rows("Error: no such column", "_id")


class ScreenTest(unittest.TestCase):
    def test_each_thing_on_the_screen_with_the_middle_of_it(self):
        xml = '<node text="Reply" content-desc="" class="android.widget.Button" bounds="[10,20][30,60]" />'

        self.assertEqual([("Reply", "", "android.widget.Button", 20, 40)], [tuple(n) for n in msgparse.nodes(xml)])


class RunTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name) / "results.json"
        self.time = 0.0

    def run_of(self):
        return msgrun.Run(self.path, seconds=60, clock=lambda: self.time, out=lambda line: None)

    def work(self, passed, took=0):
        def done():
            self.time += took
            return {"pass": passed}

        return done

    def test_a_case_that_is_done_is_not_done_again(self):
        self.run_of().case("a", self.work(True))

        again = self.run_of().case("a", lambda: self.fail("done twice"))

        self.assertEqual({"pass": True}, again)

    def test_a_run_stops_after_its_time_with_what_it_did_saved(self):
        run = self.run_of()
        run.case("a", self.work(True, took=61))

        with self.assertRaises(msgrun.TimeUp):
            run.case("b", lambda: self.fail("too late"))

        self.assertEqual(["a"], list(json.loads(self.path.read_text())["cases"]))

    def test_the_line_and_the_exit_code(self):
        run = self.run_of()
        run.case("a", self.work(True))
        run.case("b", self.work(None))

        self.assertEqual(("1 passed, 0 failed, 1 not shown, 0 raised; complete", 1), run.summary(complete=True))
        run.case("c", self.work(False))
        self.assertEqual(("1 passed, 1 failed, 1 not shown, 0 raised; more to do", 3), run.summary(complete=False))

    def test_all_passed_and_complete_ends_with_zero(self):
        run = self.run_of()
        run.case("a", self.work(True))

        self.assertEqual(0, run.summary(complete=True)[1])


if __name__ == "__main__":
    unittest.main()
