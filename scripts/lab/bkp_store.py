#!/usr/bin/env python3
"""Android's message store of a test emulator, read and written by the shell and root. Nothing the app says is
used. Only `bkp_judge.Message` leaves: a number and a print, never a text or an address."""

import re
import shlex

import labkit
import bkp_judge

SMS = ("_id", "type", "date", "address", "body")
PDU = ("_id", "msg_box", "date", "sub")
PART = ("_id", "mid", "ct", "text")
ADDR = ("type", "address")
# Between two columns of the database's answer. Text columns are read as hex, so that no text can hold it.
BETWEEN = "|"


def provider_rows(output, columns):
    """[{column: text or None}] of `content query` with `--projection` in the order of `columns`. A row begins
    at its own number, so a text may hold lines and commas. The last column may hold anything."""
    if output.strip() == labkit.NO_ROWS:
        return []
    starts, at = [], 0
    while True:
        found = re.compile(r"^Row: %d " % len(starts), re.MULTILINE).search(output, at)
        if not found:
            break
        starts.append(found)
        at = found.end()
    if not starts or starts[0].start() != 0:
        # The output is left out: an error can quote content.
        raise labkit.LabError("A query of the store failed")
    pattern = re.compile(", ".join("%s=(.*?)" % column for column in columns) + r"\Z", re.DOTALL)
    rows = []
    for index, start in enumerate(starts):
        end = starts[index + 1].start() if index + 1 < len(starts) else len(output)
        match = pattern.match(output[start.end():end].removesuffix("\n"))
        if not match:
            raise labkit.LabError("A row of the store could not be read")
        rows.append({column: None if value == "NULL" else value
                     for column, value in zip(columns, match.groups())})
    return rows


def database_rows(output, columns, hexed=()):
    if "Error:" in output:
        raise labkit.LabError("A query of the store's database failed")
    rows = []
    for line in output.splitlines():
        values = line.split(BETWEEN)
        if len(values) != len(columns):
            raise labkit.LabError("A query of the store's database failed")
        row = {column: value or None for column, value in zip(columns, values)}
        for column in hexed:
            if row[column] is not None:
                row[column] = bytes.fromhex(row[column]).decode("utf-8", "replace")
        rows.append(row)
    return rows


def all_seen(messages, numbers):
    """A store that cannot be read in full would hide a lost message: each seeded one must be seen first."""
    seen = [message.number for message in messages]
    if any(seen.count(number) < numbers.count(number) for number in set(numbers)):
        raise labkit.LabError("The store does not show every message that was written")


# Reading.


def _database(bench, query, columns, hexed):
    wanted = " || '%s' || " % BETWEEN
    picked = ["hex(%s)" % column if column in hexed else "ifnull(%s, '')" % column for column in columns]
    sql = "select %s from %s" % (wanted.join(picked), query)
    out = bench.ask("su 0 sqlite3 -cmd '.timeout 8000' %s %s" % (bench.store_path, shlex.quote(sql)), 600)
    return database_rows(out, columns, hexed)


def _provider(bench, uri, columns):
    command = "content query --uri content://%s --projection %s" % (uri, ":".join(columns))
    return provider_rows(bench.ask(command, 600), columns)


def _part_hash(bench, part):
    """The hash of a part's file, or "" where it holds its content as text."""
    if bench.rooted:
        if not part["_data"]:
            return ""
        out = bench.ask("su 0 md5sum %s" % shlex.quote(part["_data"]), 600)
    elif part["ct"] in ("text/plain", "application/smil"):
        return ""
    else:
        out = bench.ask("content read --uri content://mms/part/%d | md5sum" % int(part["_id"]), 600)
    return out.split()[0]


def _tables(bench):
    """(SMS rows, picture rows, part rows, {picture id: [(type, address)]}). With root the database is read
    itself, since the provider shows another app only the inbox and what was sent."""
    if bench.rooted:
        sms = _database(bench, "sms", SMS, ("address", "body"))
        pdus = _database(bench, "pdu", PDU, ("sub",))
        parts = _database(bench, "part", PART + ("_data",), ("text",))
        people = {}
        for row in _database(bench, "addr", ("msg_id",) + ADDR, ("address",)):
            people.setdefault(row["msg_id"], []).append((row["type"], row["address"]))
    else:
        sms = _provider(bench, "sms", SMS)
        pdus = _provider(bench, "mms", PDU)
        parts = _provider(bench, "mms/part", PART) if pdus else []
        people = {row["_id"]: [(a["type"], a["address"]) for a in _provider(bench, "mms/%d/addr" % int(row["_id"]), ADDR)]
                  for row in pdus}
    return sms, pdus, parts, people


def read_store(bench):
    """Every SMS and picture message of the store, as `bkp_judge.Message`."""
    sms, pdus, parts, people = _tables(bench)
    found = [bkp_judge.message("sms", int(row["_id"]), row["address"], int(row["date"]), row["type"],
                               row["body"] or "") for row in sms]
    for row in pdus:
        mine = [part for part in parts if part["mid"] == row["_id"]]
        words = [row["sub"] or ""] + sorted(part["text"] or "" for part in mine if part["ct"] == "text/plain")
        hashes = [(part["ct"], _part_hash(bench, part)) for part in mine]
        found.append(bkp_judge.message("mms", int(row["_id"]), sorted(people.get(row["_id"], []), key=str),
                                       int(row["date"]), row["msg_box"], "\n".join(words), hashes))
    return found


# Writing, by the shell alone: the provider drops what root writes, without saying.


def _insert(bench, uri, **values):
    """`values`: {column: (type letter of `content`, value)}."""
    binds = " ".join("--bind %s" % shlex.quote("%s:%s:%s" % (column, kind, value))
                     for column, (kind, value) in values.items())
    bench.shell("content insert --uri content://%s %s" % (uri, binds))


def seed_sms(bench, address, body, date_ms, box=1):
    _insert(bench, "sms", address=("s", address), body=("s", body), date=("l", date_ms), type=("i", box),
            read=("i", 1), seen=("i", 1))


def seed_mms(bench, address, body, date_s, thread):
    """A made-up received picture message: sender, a text part and a small part of bytes."""
    above = bench.top("mms")
    _insert(bench, "mms", m_type=("i", 132), msg_box=("i", 1), v=("i", 18), date=("l", date_s), read=("i", 1),
            seen=("i", 1), ct_t=("s", "application/vnd.wap.multipart.related"), thread_id=("i", thread))
    row = bench.top("mms")
    if row <= above:
        raise labkit.LabError("The store did not take a picture message")
    _insert(bench, "mms/%d/addr" % row, address=("s", address), type=("i", 137), charset=("i", 106))
    _insert(bench, "mms/%d/part" % row, seq=("i", 0), ct=("s", "text/plain"), chset=("i", 106), text=("s", body))
    _insert(bench, "mms/%d/part" % row, seq=("i", 1), ct=("s", "image/png"), cl=("s", "made-up.png"))
    part = max(int(line.rsplit("_id=", 1)[1]) for line in bench.query("content://mms/%d/part" % row, "_id"))
    bench.shell("echo %s | content write --uri content://mms/part/%d" % (shlex.quote(body), part))
    return row


def thread_of(bench, row):
    """The chat Android put the SMS `row` in: a picture message of the same sender goes there too."""
    line, = bench.query("content://sms", "thread_id", "_id=%d" % row)
    return int(line.rsplit("thread_id=", 1)[1])


def delete(bench, kind, rows):
    """Through the collection's address, never a message's own, which ignores what is selected."""
    if rows:
        wanted = ",".join(str(int(row)) for row in sorted(rows))
        bench.shell("content delete --uri content://%s --where %s" % (kind, shlex.quote("_id in (%s)" % wanted)), 600)
