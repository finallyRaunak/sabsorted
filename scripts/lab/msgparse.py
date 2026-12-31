#!/usr/bin/env python3
"""What Android says in text, read into values: the event log, the listed notifications and the rows of the
store. Made-up messages only, each with a number, `msg 000042`, which is all that is taken from a text."""

import re
from collections import namedtuple

import labkit

# A message's own number, in any text that holds it.
NUMBERED = re.compile(r"\bmsg (\d{6})\b")
ENQUEUED = re.compile(r"(\d+\.\d+)\s.*notification_enqueue\b[^\[]*\[\d+,\d+,%s,-?\d+,([^,\]]+),\d+,"
                      r"(?:Notification\(channel=(\S+))?" % labkit.PACKAGE)
# Buzz, beep and blink of one post.
ALERTED = re.compile(r"(\d+\.\d+)\s.*notification_alert\b[^\[]*\[\d+\|%s\|-?\d+\|([^|]+)\|\d+,(\d),(\d),(\d)" % labkit.PACKAGE)
ROW = re.compile(r"Row: \d+ (.*)")
TITLE = re.compile(r"\s*android\.(title|text|bigText)=\w+ \((.*)\)\s*$")

# `at` is in ms since 1970, by the device's clock.
Posted = namedtuple("Posted", "at tag channel")
Sounded = namedtuple("Sounded", "at tag sounded")


def enqueued(events):
    """Every post of the app that the event log still holds, oldest first."""
    found = (ENQUEUED.search(line) for line in events.splitlines())
    return [Posted(round(float(m.group(1)) * 1000), m.group(2), m.group(3)) for m in found if m]


def sounded(events):
    """Whether each post that Android considered made a sound or buzzed."""
    found = (ALERTED.search(line) for line in events.splitlines())
    return [Sounded(round(float(m.group(1)) * 1000), m.group(2), "1" in m.group(3, 4)) for m in found if m]


def listed(dump):
    """{tag: the numbers of the messages its title and text name} of the app's listed notifications."""
    if "Notification" not in dump:
        # An empty answer must not read as "no alerts".
        raise labkit.LabError("The notifications could not be read")
    found, within, tag = {}, False, None
    for line in dump.splitlines():
        if line.strip() == "Notification List:":
            within = True
            continue
        if within and line.strip() and len(line) - len(line.lstrip()) <= 2:
            within = False
        if not within:
            continue
        record = labkit.ALERT_LINE.match(line)
        if record:
            ours = record.group(1) == labkit.PACKAGE
            tag = record.group(3) if ours and not labkit.is_group_header(int(record.group(2)), record.group(3)) else None
            if tag is not None:
                found.setdefault(tag, set())
            continue
        text = TITLE.match(line)
        if text and tag is not None:
            found[tag] |= {int(number) for number in NUMBERED.findall(text.group(2))}
    return found


def counted(dump):
    """How many messages the app's listed summary counts, 0 when there is none."""
    within = False
    for line in dump.splitlines():
        record = labkit.ALERT_LINE.match(line)
        if record:
            within = record.group(1) == labkit.PACKAGE and record.group(3) == "SUMMARY"
            continue
        text = TITLE.match(line) if within else None
        number = re.search(r"\d+", text.group(2)) if text else None
        if number:
            return int(number.group())
    return 0


def beeped(events, tag):
    """Whether the post of a shell notification with `tag` made a sound, or None when there is none yet."""
    for line in events.splitlines():
        match = re.search(r"notification_alert\b[^\[]*\[\d+\|com\.android\.shell\|-?\d+\|%s\|\d+,(\d),(\d),(\d)" % tag, line)
        if match:
            return "1" in match.groups()
    return None


def tag_row(tag):
    """(kind, row id) of the alert of a stored message, or None."""
    match = re.fullmatch(r"(SMS|MMS):(\d+):\d+", tag)
    return (match.group(1).lower(), int(match.group(2))) if match else None


# Between two columns of a row read from the database. No made-up text holds it.
BETWEEN = "~|~"


def select(kind, projection, where=None):
    """The query of the store's database for what `content query` calls `sms` or `mms`."""
    columns = projection.split(":")
    wanted = (" || '%s' || " % BETWEEN).join("ifnull(%s, 'NULL')" % column for column in columns)
    return "select %s from %s%s" % (wanted, {"sms": "sms", "mms": "pdu"}[kind], " where " + where if where else "")


def database_rows(output, projection):
    """The rows of `select`, as `rows` gives them."""
    columns = projection.split(":")
    if "Error:" in output:
        raise labkit.LabError("A query of the store's database failed")
    found = []
    for line in output.splitlines():
        values = line.split(BETWEEN)
        if len(values) == len(columns):
            found.append(_row(dict(zip(columns, values))))
    return found


def _row(row):
    body = row.pop("body", "")
    number = NUMBERED.search(body)
    row["msg"] = int(number.group(1)) if number else None
    row["length"] = len(body)
    return row


def rows(output):
    """[{column: text}] of `content query`. Only the number is kept of a `body`, as `msg`."""
    lines = [line for line in output.splitlines() if line.strip()]
    if lines == [labkit.NO_ROWS]:
        return []
    if not lines or not lines[0].startswith("Row: "):
        # The output is left out: an error can quote content.
        raise labkit.LabError("A query of the store failed")
    found = []
    for line in lines:
        match = ROW.match(line)
        if not match:
            continue  # A further line of a text.
        columns, _, body = match.group(1).partition(", body=")
        row = dict(part.split("=", 1) for part in columns.split(", ") if "=" in part)
        found.append(_row(dict(row, body=body)))
    return found


Node = namedtuple("Node", "text desc kind x y")
NODE = re.compile(r"<node [^>]*>")
ATTRIBUTE = re.compile(r'([\w-]+)="([^"]*)"')


def nodes(xml):
    """What a `uiautomator dump` shows, each with the middle of its bounds."""
    found = []
    for match in NODE.finditer(xml):
        of = dict(ATTRIBUTE.findall(match.group(0)))
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", of.get("bounds", "[0,0][0,0]")))
        found.append(Node(of.get("text", ""), of.get("content-desc", ""), of.get("class", ""),
                          (x1 + x2) // 2, (y1 + y2) // 2))
    return found
