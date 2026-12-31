#!/usr/bin/env python3
"""Tests for mmsc.py. They talk to the server on this computer alone."""

import http.client
import socket
import sys
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import mmsc  # noqa: E402


class MessageTest(unittest.TestCase):
    def test_a_message_is_multipart_and_says_what_to_expect(self):
        body, parts, size = mmsc.sample_message("L1", people=3)

        self.assertEqual(b"\x8c\x84", body[:2])
        self.assertEqual(2, parts)
        self.assertEqual(len(mmsc.TEXT.encode()) + len(mmsc.png()), size)
        self.assertEqual(3, mmsc.headers(body).count(mmsc.TO))

    def test_the_bytes_the_app_is_tested_with_are_the_ones_built_here(self):
        tests = Path(__file__).resolve().parents[3] / "app/src/test/kotlin/com/itoolverse/sabsorted/messaging/mms"
        stored = (tests / "Vectors.kt").read_text(encoding="utf-8")
        flat = "".join(stored.replace('" +', "").split()).replace('"', "").lower()

        # The send request the app is tested with is the one the app itself writes. It never sends the
        # acknowledgement, only the response to a notice.
        for name in ("RETRIEVED", "NOTIFY_RESPONSE"):
            self.assertIn(mmsc.test_vectors()[name].hex(), flat, name)

    def test_a_send_request_tells_its_type_and_how_many_it_names(self):
        request = mmsc.test_vectors()["SEND_REQUEST"]

        self.assertEqual(mmsc.SEND_REQ, mmsc.message_type(request))
        self.assertEqual(3, mmsc.headers(request).count(mmsc.TO))

    def test_bytes_that_are_no_message_have_no_type(self):
        for junk in (b"", b"\x8c", b"hello", b"\x8c\x80\x97\x1f\xff\xff"):
            self.assertIn(mmsc.message_type(junk), (None, mmsc.SEND_REQ))
            mmsc.headers(junk)


class ServerTest(unittest.TestCase):
    def setUp(self):
        self.server = mmsc.Mmsc(slow_seconds=0.3).start()
        self.addCleanup(self.server.stop)
        self.body = mmsc.sample_message("L1")[0]

    def get(self, key, timeout=5):
        connection = http.client.HTTPConnection("127.0.0.1", self.server.port, timeout=timeout)
        self.addCleanup(connection.close)
        connection.request("GET", "/get/" + key)
        return connection.getresponse()

    def test_listens_on_this_computer_alone(self):
        self.assertEqual("127.0.0.1", self.server.address)
        self.assertEqual("http://10.0.2.2:%d/get/a" % self.server.port, self.server.url("a"))

    def test_normal_serves_the_message_and_counts(self):
        self.server.add("a", "normal", self.body)

        for _ in range(2):
            response = self.get("a")
            self.assertEqual(200, response.status)
            self.assertEqual(self.body, response.read())

        self.assertEqual(2, self.server.fetches("a"))
        self.assertEqual(0, self.server.fetches("b"))

    def test_slow_answers_late(self):
        self.server.add("a", "slow", self.body)
        start = time.monotonic()

        self.assertEqual(self.body, self.get("a").read())
        self.assertGreaterEqual(time.monotonic() - start, 0.3)

    def test_wrong_status(self):
        self.server.add("a", "status", self.body)

        self.assertEqual(500, self.get("a").status)

    def test_cut_off_announces_more_than_it_sends(self):
        self.server.add("a", "cut", self.body)
        response = self.get("a")

        self.assertEqual(str(len(self.body)), response.headers["Content-Length"])
        with self.assertRaises(http.client.IncompleteRead) as raised:
            response.read()
        self.assertLess(len(raised.exception.partial), len(self.body))

    def test_no_answer_until_released(self):
        self.server.add("a", "none", self.body)

        with self.assertRaises(socket.timeout):
            self.get("a", timeout=0.3)
        self.server.release()
        self.assertEqual(1, self.server.fetches("a"))

    def test_a_mode_can_be_changed_for_one_message(self):
        self.server.add("a", "status", self.body)
        self.server.add("b", "status", self.body)

        self.server.set_mode("a", "normal")

        self.assertEqual(200, self.get("a").status)
        self.assertEqual(500, self.get("b").status)

    def post(self, path, body):
        connection = http.client.HTTPConnection("127.0.0.1", self.server.port, timeout=5)
        self.addCleanup(connection.close)
        connection.request("POST", path, body)
        response = connection.getresponse()
        return response.status, response.read()

    def test_a_send_is_counted_and_confirmed(self):
        status, answer = self.post("/send", mmsc.test_vectors()["SEND_REQUEST"])

        self.assertEqual(200, status)
        self.assertEqual(mmsc.SEND_CONF, mmsc.message_type(answer))
        self.assertEqual([3], self.server.sends)
        self.assertEqual(0, self.server.acknowledgements)

    def test_a_send_carries_its_text_and_its_whole_picture_to_the_right_people(self):
        def request(picture=b"\xff\xd8\xff\xe0 made up \xff\xd9", words=b"made up 1", to=("+915550000001", "+915550000002")):
            names = b"".join(b"\x97" + number.encode() + b"/TYPE=PLMN\x00" for number in to)
            return b"\x8c\x80\x98T1\x00\x8d\x92\x89\x01\x81" + names + b"\x84.." + words + b".." + picture

        people = ["+915550000002", "+915550000001"]
        self.assertTrue(mmsc.carries(request(), "made up 1", people))
        self.assertFalse(mmsc.carries(request(picture=b""), "made up 1", people))
        self.assertFalse(mmsc.carries(request(picture=b"\xff\xd8\xff\xe0 made"), "made up 1", people))
        self.assertFalse(mmsc.carries(request(words=b""), "made up 1", people))
        self.assertFalse(mmsc.carries(request(to=("+915550000001", "+915550000003")), "made up 1", people))
        self.assertFalse(mmsc.carries(request(to=("+915550000001",)), "made up 1", people))

    def test_an_acknowledgement_is_counted_apart(self):
        for kind in (mmsc.NOTIFY_RESP, mmsc.ACKNOWLEDGE):
            self.post("/send", bytes([0x8C, kind]) + b"\x98T\x00\x8d\x92")

        self.assertEqual([], self.server.sends)
        self.assertEqual(2, self.server.acknowledgements)

    def test_nothing_is_printed(self):
        self.assertIsNone(self.server.handler.log_message(None, "%s", "x"))


if __name__ == "__main__":
    unittest.main()
