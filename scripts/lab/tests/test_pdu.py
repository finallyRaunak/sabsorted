#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Tests for pdu.py: the exact bytes of what the emulator console is given."""

import sys
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import pdu  # noqa: E402

NUMBER = "+915550000001"
# No service centre, then the first octet, and the number as 12 digits with swapped halves.
ADDRESS = "0C91" + "195505000010"
# 2026-12-28 10:00:00 +05:30, each pair of digits swapped.
TIME = "62218201000022"


def header(first_octet, pid, dcs):
    return "00" + first_octet + ADDRESS + pid + dcs + TIME


class DeliverTest(unittest.TestCase):
    def test_one_part(self):
        self.assertEqual(header("04", "00", "08") + "04" + "00480069", pdu.deliver(NUMBER, "Hi".encode("utf-16-be"), 0x08))

    def test_long_message_that_fits_is_one_part(self):
        self.assertEqual([header("04", "00", "08") + "8C" + "0905" * 70], pdu.long_message(NUMBER, "अ" * 70))

    def test_three_hindi_parts(self):
        parts = pdu.long_message(NUMBER, "अ" * 150, reference=7)

        start = header("44", "00", "08")
        self.assertEqual(
            [
                start + "8C" + "050003070301" + "0905" * 67,
                start + "8C" + "050003070302" + "0905" * 67,
                start + "26" + "050003070303" + "0905" * 16,
            ],
            parts,
        )

    def test_flash_has_message_class_zero(self):
        self.assertEqual(header("04", "00", "18") + "04" + "00480069", pdu.flash(NUMBER, "Hi"))

    def test_replace_type_is_in_the_protocol_identifier(self):
        self.assertEqual(header("04", "41", "08") + "04" + "00480069", pdu.replace_type(NUMBER, "Hi"))
        self.assertEqual(header("04", "47", "08") + "04" + "00480069", pdu.replace_type(NUMBER, "Hi", kind=7))
        with self.assertRaises(ValueError):
            pdu.replace_type(NUMBER, "Hi", kind=8)

    def test_alphanumeric_sender_is_packed_seven_bit(self):
        # "DEMOCO" in the 7-bit alphabet is 6 septets in 6 octets, or 11 half octets.
        expected = "00" + "04" + "0BD0" + "C462F3397C02" + "00" + "08" + TIME + "04" + "00480069"

        self.assertEqual(expected, pdu.alphanumeric_sender("DEMOCO", "Hi"))

    def test_only_made_up_numbers(self):
        for number in ("+910000000000", "5550000001", "+9155500000011", ""):
            with self.assertRaises(ValueError) as raised:
                pdu.deliver(number, b"", 0x08)
            self.assertNotIn("910000000000", str(raised.exception))


def decode(encoded):
    """Reads a service centre time stamp the way a phone does."""
    octets = [encoded[i + 1] + encoded[i] for i in range(0, 14, 2)]
    year, month, day, hour, minute, second = (int(octet) for octet in octets[:6])
    zone = int(octets[6], 16)
    quarters = int("%02X" % (zone & 0x7F))
    offset = timedelta(minutes=15 * quarters) * (-1 if zone & 0x80 else 1)
    return datetime(2000 + year, month, day, hour, minute, second, tzinfo=timezone(offset))


class TimestampTest(unittest.TestCase):
    def test_decodes_back_to_the_same_moment(self):
        for offset in (timedelta(hours=5, minutes=30), timedelta(0), -timedelta(hours=8), -timedelta(hours=9, minutes=30)):
            for moment in (datetime(2026, 1, 9, 0, 5, 7), datetime(2026, 12, 31, 23, 59, 59)):
                sent = moment.replace(tzinfo=timezone(offset))

                decoded = decode(pdu.timestamp(sent))

                self.assertEqual((sent, offset), (decoded, decoded.utcoffset()))

    def test_the_default_is_a_real_date(self):
        stamp = pdu.deliver(NUMBER, b"", 0x08)[-16:-2]

        self.assertIn(int(stamp[3] + stamp[2]), range(1, 13))
        self.assertEqual(pdu.SENT, decode(stamp))

    def test_refuses_what_it_cannot_say(self):
        india = timezone(timedelta(hours=5, minutes=30))
        for moment in (
            datetime(2026, 1, 1),  # no zone
            datetime(1999, 1, 1, tzinfo=india),
            datetime(2100, 1, 1, tzinfo=india),
            datetime(2026, 1, 1, tzinfo=timezone(timedelta(minutes=10))),
            datetime(2026, 1, 1, tzinfo=timezone(timedelta(hours=20))),
        ):
            with self.assertRaises(ValueError):
                pdu.timestamp(moment)


class PictureNoticeTest(unittest.TestCase):
    def test_notice(self):
        url = "http://10.0.2.2:8099/m/1"

        parts = pdu.picture_notice(NUMBER, url, transaction_id="T1", reference=9)

        notification = (
            b"\x8c\x82"  # m-notification-ind
            b"\x98T1\x00"  # transaction id
            b"\x8d\x92"  # version 1.2
            b"\x89\x19\x80+915550000001/TYPE=PLMN\x00"  # from
            b"\x8a\x80"  # class: personal
            b"\x8e\x02\x10\x00"  # size
            b"\x88\x05\x81\x03\x03\xf4\x80"  # expires in 259200 s
            b"\x83" + url.encode() + b"\x00"
        )
        content_type = b"application/vnd.wap.mms-message\x00"
        push = bytes([0x01, 0x06, len(content_type)]) + content_type + notification
        self.assertEqual(1, len(parts))
        # 8-bit data, sent to the WAP push port, with a 16-bit port address and a concatenation header.
        ports_and_part = bytes.fromhex("0B05040B8423F00003090101")
        data = ports_and_part + push
        self.assertEqual(header("44", "00", "04") + "%02X" % len(data) + data.hex().upper(), parts[0])

    def test_long_notice_is_split(self):
        parts = pdu.picture_notice(NUMBER, "http://10.0.2.2:8099/" + "a" * 120, reference=9)

        self.assertEqual(2, len(parts))
        self.assertIn("0003090201", parts[0])
        self.assertIn("0003090202", parts[1])


class StatusReportTest(unittest.TestCase):
    def test_delivered(self):
        expected = "00" + "06" + "05" + ADDRESS + TIME + TIME + "00"

        self.assertEqual(expected, pdu.status_report(NUMBER, message_reference=5))

    def test_failed(self):
        self.assertTrue(pdu.status_report(NUMBER, message_reference=5, status=0x41).endswith("41"))


if __name__ == "__main__":
    unittest.main()
