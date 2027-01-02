#!/usr/bin/env python3
"""The damaged and hostile files of the proofs, made on the Mac, and a reading of `dumpsys meminfo`."""

import re

CUTS = (0.002, 0.005, 0.1, 0.25, 0.4, 0.5, 0.65, 0.8, 0.95, 0.999)
HEAD = b'<?xml version="1.0" encoding="UTF-8"?>\n'
TOTAL = re.compile(r"TOTAL(?: PSS:)?\s+(\d+)")


def damaged(data):
    """[(name, bytes)]: one byte changed in the middle, and the file cut at ten places."""
    middle = len(data) // 2
    changed = data[:middle] + bytes([data[middle] ^ 0xFF]) + data[middle + 1:]
    return [("one byte", changed)] + [("cut at %g" % part, data[: max(int(len(data) * part), 1)]) for part in CUTS]


def hostile(depth=200_000, value=30_000_000):
    """[(name, bytes)] of XML made to be too much: a declared entity that multiplies, tags without end inside
    one another, and a value that never closes."""
    entity = (HEAD + b'<!DOCTYPE smses [<!ENTITY a "aaaaaaaaaa"><!ENTITY b "&a;&a;&a;&a;&a;&a;&a;&a;">]>\n'
              b'<smses count="1"><sms address="+15550000001" date="1" type="1" body="&b;" /></smses>\n')
    deep = HEAD + b'<smses count="1">' + b"<a>" * depth
    endless = HEAD + b'<smses count="1"><sms address="+15550000001" date="1" type="1" body="' + b"a" * value
    return [("entity", entity), ("deep", deep), ("endless", endless)]


def pss(text):
    """The app's total in kilobytes, or 0 where it is not running."""
    found = TOTAL.search(text)
    return int(found.group(1)) if found else 0
