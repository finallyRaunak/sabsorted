#!/usr/bin/env python3
"""A second reading of the store, beside `bkp_store`, that keeps every field: read and seen, the box, the parts
in their order with the layout part. The messages are made up, and no field is ever printed: a finding names a
message by its number and a field by its name."""

import json
from collections import Counter

import bkp_store
import msgparse

SMS = ("_id", "type", "date", "address", "body", "read", "seen")
PDU = ("_id", "msg_box", "date", "sub", "read", "seen")
PART = ("_id", "mid", "seq", "ct", "text")
# What Android writes where a message was stored with no recipient. It is no address.
TOKEN = "insert-address-token"


def _number(*texts):
    for text in texts:
        found = msgparse.NUMBERED.search(text or "")
        if found:
            return int(found.group(1))
    return None


def _tables(bench):
    if bench.rooted:
        sms = bkp_store._database(bench, "sms", SMS, ("address", "body"))
        pdus = bkp_store._database(bench, "pdu", PDU, ("sub",))
        parts = bkp_store._database(bench, "part", PART + ("_data",), ("text",))
        people = {}
        for row in bkp_store._database(bench, "addr", ("msg_id",) + bkp_store.ADDR, ("address",)):
            people.setdefault(row["msg_id"], []).append((row["type"], row["address"]))
    else:
        sms = bkp_store._provider(bench, "sms", SMS)
        pdus = bkp_store._provider(bench, "mms", PDU)
        parts = bkp_store._provider(bench, "mms/part", PART) if pdus else []
        people = {row["_id"]: [(a["type"], a["address"]) for a in bkp_store._provider(
            bench, "mms/%d/addr" % int(row["_id"]), bkp_store.ADDR)] for row in pdus}
    return sms, pdus, parts, people


def read(bench):
    """Every message of the store as a dict of all its fields, with its row id under "row"."""
    sms, pdus, parts, people = _tables(bench)
    found = [{"row": int(r["_id"]), "kind": "sms", "number": _number(r["body"]), "address": r["address"],
              "date": int(r["date"]), "box": r["type"], "text": r["body"], "read": r["read"], "seen": r["seen"],
              "parts": []} for r in sms]
    for r in pdus:
        mine = sorted((p for p in parts if p["mid"] == r["_id"]), key=lambda p: (int(p["seq"] or 0), int(p["_id"])))
        hashes = [[p["ct"], p["text"] or "" if p["ct"] in bkp_store.WORDS else bkp_store._part_hash(bench, p)]
                  for p in mine]
        found.append({"row": int(r["_id"]), "kind": "mms", "number": _number(r["sub"], *(p["text"] for p in mine)),
                      "address": sorted([list(a) for a in people.get(r["_id"], []) if a[1] != TOKEN]),
                      "date": int(r["date"]), "box": r["msg_box"], "text": r["sub"] or "", "read": r["read"],
                      "seen": r["seen"], "parts": hashes})
    return found


def whole(message):
    return json.dumps({k: v for k, v in message.items() if k != "row"}, sort_keys=True)


def who(message):
    """The message's identity: what opening it changes is left out."""
    return json.dumps({k: v for k, v in message.items() if k not in ("row", "read", "seen")}, sort_keys=True)


def compare(before, after, restored=False):
    """{"lost": [number], "extra": [number], "differs": {field: messages}}. Twins count. With `restored`, a
    message that came back `seen` is told apart ("marked seen"): a restore writes that, so that none rings.
    "which" names the messages that differ otherwise."""
    old, new = Counter(map(whole, before)), Counter(map(whole, after))
    gone = [json.loads(k) for k in (old - new).elements()]
    more = [json.loads(k) for k in (new - old).elements()]
    differs, lost, which, marked = Counter(), [], [], 0
    for each in gone:
        pairs = [m for m in more if m["number"] == each["number"] and m["kind"] == each["kind"]]
        if not pairs:
            lost.append(each["number"])
            continue
        pair = min(pairs, key=lambda m: sum(each[field] != m.get(field) for field in each))
        more.remove(pair)
        fields = [field for field in each if each[field] != pair.get(field)]
        if restored and "seen" in fields and pair["seen"] == "1":
            fields.remove("seen")
            marked += 1
        differs.update(fields)
        if fields:
            which.append(each["number"])
    found = {"lost": sorted(lost, key=str), "extra": sorted((m["number"] for m in more), key=str),
             "differs": dict(differs)}
    if restored:
        found.update({"marked seen": marked, "which": sorted(which, key=str)})
    return found
