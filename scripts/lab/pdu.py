#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""Builds incoming SMS PDUs for the emulator console command `sms pdu <hex>`.

Every number is a made-up one and every default text is made up. See 3GPP TS 23.040 for the layout.
"""

import re
from datetime import datetime, timedelta, timezone

# Never a valid number: Indian mobiles do not start with 5.
MADE_UP_NUMBER = re.compile(r"\+915550\d{6}")

# When a message says it was sent, unless told otherwise.
SENT = datetime(2026, 12, 28, 10, 0, 0, tzinfo=timezone(timedelta(hours=5, minutes=30)))

# Data coding: UCS-2, 8-bit data, and UCS-2 shown at once and not stored (message class 0).
UCS2 = 0x08
DATA = 0x04
FLASH = 0x18

USER_DATA_LIMIT = 140
# What is left of a part after the six octets that say which part it is.
PART_LIMIT = USER_DATA_LIMIT - 6
# The notice header takes twelve octets.
NOTICE_PART_LIMIT = USER_DATA_LIMIT - 12

MORE_MESSAGES_NONE = 0x04
HAS_HEADER = 0x40

TEXT = "This is a made-up test message."
# Letters, digits and the space have the same codes in the 7-bit alphabet as in ASCII.
SEVEN_BIT_NAME = re.compile(r"[A-Za-z0-9 ]{1,11}")


def _swapped(digits):
    digits += "F" if len(digits) % 2 else ""
    return "".join(digits[i + 1] + digits[i] for i in range(0, len(digits), 2))


def timestamp(moment):
    """A service centre time stamp: YY MM DD hh mm ss and the zone, each pair of digits swapped.

    A wrong one is not harmless: from Android 11 the phone throws and drops the message.
    """
    offset = moment.utcoffset()
    if offset is None:
        raise ValueError("The time needs a zone")
    quarters, rest = divmod(abs(offset), timedelta(minutes=15))
    # The zone has three bits for its tens digit.
    if not 2000 <= moment.year <= 2099 or rest or quarters > 79:
        raise ValueError("This time cannot be written in a time stamp")
    pairs = (moment.year % 100, moment.month, moment.day, moment.hour, moment.minute, moment.second, quarters)
    digits = ["%02d" % value for value in pairs]
    if offset < timedelta(0):
        # The top bit of the tens digit is the sign.
        digits[6] = "%X%s" % (int(digits[6][0]) | 8, digits[6][1])
    return "".join(_swapped(pair) for pair in digits)


def _number_address(number):
    if not MADE_UP_NUMBER.fullmatch(number):
        # The number is not repeated: it may be a real one.
        raise ValueError("Only made-up numbers of the form +915550nnnnnn")
    digits = number[1:]
    return "%02X91%s" % (len(digits), _swapped(digits))


def _name_address(name):
    if not SEVEN_BIT_NAME.fullmatch(name):
        raise ValueError("A sender name is 1 to 11 letters, digits or spaces")
    packed = sum(ord(char) << (7 * i) for i, char in enumerate(name))
    bits = 7 * len(name)
    # The length counts half octets that hold bits of the name.
    return "%02XD0%s" % ((bits + 3) // 4, packed.to_bytes((bits + 7) // 8, "little").hex().upper())


def _incoming(address, user_data, dcs, header=False, pid=0, sent=SENT):
    if len(user_data) > USER_DATA_LIMIT:
        raise ValueError("More than %d octets need long_message()" % USER_DATA_LIMIT)
    first = MORE_MESSAGES_NONE | (HAS_HEADER if header else 0)
    # "00": no service centre address.
    return "00%02X%s%02X%02X%s%02X%s" % (first, address, pid, dcs, timestamp(sent), len(user_data), user_data.hex().upper())


def deliver(number, user_data, dcs, header=False, pid=0, sent=SENT):
    """One SMS-DELIVER. `header` says that the user data starts with a user data header."""
    return _incoming(_number_address(number), user_data, dcs, header, pid, sent)


def long_message(number, text=TEXT, reference=1, sent=SENT):
    """The parts of a UCS-2 message, in order. A short text is one plain part."""
    data = text.encode("utf-16-be")
    if len(data) <= USER_DATA_LIMIT:
        return [deliver(number, data, UCS2, sent=sent)]
    chunks = [data[i : i + PART_LIMIT] for i in range(0, len(data), PART_LIMIT)]
    return [
        deliver(number, bytes([5, 0, 3, reference, len(chunks), part]) + chunk, UCS2, True, sent=sent)
        for part, chunk in enumerate(chunks, 1)
    ]


def flash(number, text=TEXT):
    return deliver(number, text.encode("utf-16-be"), FLASH)


def replace_type(number, text=TEXT, kind=1):
    """A message that replaces an earlier one of the same kind (1 to 7) from the same sender."""
    if not 1 <= kind <= 7:
        raise ValueError("Replace kinds are 1 to 7")
    return deliver(number, text.encode("utf-16-be"), UCS2, pid=0x40 + kind)


def alphanumeric_sender(name, text=TEXT):
    return _incoming(_name_address(name), text.encode("utf-16-be"), UCS2)


def _notification(number, url, transaction_id):
    """An MMS m-notification-ind, as in the OMA MMS encapsulation."""
    sender = (number + "/TYPE=PLMN").encode("ascii") + b"\x00"
    return b"".join(
        (
            b"\x8c\x82",  # message type: notification
            b"\x98" + transaction_id.encode("ascii") + b"\x00",
            b"\x8d\x92",  # version 1.2
            bytes([0x89, len(sender) + 1, 0x80]) + sender,
            b"\x8a\x80",  # class: personal
            b"\x8e\x02\x10\x00",  # size in bytes
            b"\x88\x05\x81\x03\x03\xf4\x80",  # expires in 259200 seconds
            b"\x83" + url.encode("ascii") + b"\x00",
        )
    )


def picture_notice(number, url, transaction_id="T1", reference=1):
    """The parts of a WAP push that says a picture message waits at `url`."""
    _number_address(number)
    content_type = b"application/vnd.wap.mms-message\x00"
    push = bytes([0x01, 0x06, len(content_type)]) + content_type + _notification(number, url, transaction_id)
    chunks = [push[i : i + NOTICE_PART_LIMIT] for i in range(0, len(push), NOTICE_PART_LIMIT)]
    # Header length, then WAP push port 2948 from 9200, then which part this is.
    return [
        deliver(number, bytes([0x0B, 5, 4, 0x0B, 0x84, 0x23, 0xF0, 0, 3, reference, len(chunks), part]) + chunk, DATA, True)
        for part, chunk in enumerate(chunks, 1)
    ]


def status_report(number, message_reference, status=0x00, sent=SENT):
    """An SMS-STATUS-REPORT for a message sent to `number`. Status 0 means delivered."""
    stamp = timestamp(sent)
    return "0006%02X%s%s%s%02X" % (message_reference, _number_address(number), stamp, stamp, status)
