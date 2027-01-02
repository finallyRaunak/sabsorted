#!/usr/bin/env python3
"""What became of the messages, from what Android's store held before and after.

A message is told by its print: kind, address, date, box, text and the hashes of its parts. Whether it was read
or seen is not judged here. Its row id is no part
of it, since a restore gives a new one. Findings name a message by the number in its made-up text, or by kind and
row id where it has none, never by what it says.
"""

import hashlib
import json
from collections import Counter, namedtuple

import msgparse

Message = namedtuple("Message", "kind row number print box")
DRAFT = "3"


def message(kind, row, address, date, box, text, parts=()):
    """`parts`: [(content type, hash)]. Only the number and the print are kept of what it says."""
    # The layout part a writer may add is not the message's.
    parts = sorted(part for part in parts if part[0] != "application/smil")
    # What Android writes where a message was stored with no recipient is no address.
    if isinstance(address, list):
        address = [each for each in address if "insert-address-token" not in each]
    said = json.dumps([kind, address, date, box, text, parts])
    number = msgparse.NUMBERED.search(text)
    return Message(kind, row, int(number.group(1)) if number else None, hashlib.sha256(said.encode()).hexdigest(),
                   box)


def _name(found):
    return found.number if found.number is not None else "%s%d" % (found.kind[0], found.row)


def _grouped(messages):
    """{number, or the print where there is none: [Message]}"""
    groups = {}
    for each in messages:
        groups.setdefault(each.number if each.number is not None else each.print, []).append(each)
    return groups


def judge(before, after, arrived=()):
    """`before`: what is to be there. `arrived`: numbers that came in meanwhile, each to be there once; what their
    rows hold was not known before. Twins count: as many of one print as there were."""
    findings = {"lost": [], "doubled": [], "changed": [], "extra": []}
    came = Counter(each.number for each in after if each.number in arrived)
    findings["lost"] += [number for number in arrived if not came[number]]
    findings["doubled"] += [number for number in arrived if came[number] > 1]
    wanted = _grouped(each for each in before if each.number not in arrived)
    held = _grouped(each for each in after if each.number not in arrived)
    for key in set(wanted) | set(held):
        old, new = wanted.get(key, []), held.get(key, [])
        gone = sum((Counter(m.print for m in old) - Counter(m.print for m in new)).values())
        more = sum((Counter(m.print for m in new) - Counter(m.print for m in old)).values())
        changed = min(gone, more)
        name = _name((old or new)[0])
        if changed:
            findings["changed"].append(name)
        if gone > changed:
            findings["lost"].append(name)
        if more > changed:
            findings["doubled" if old else "extra"].append(name)
    return {kind: sorted(names, key=str) for kind, names in findings.items()}


def unfinished(before, now):
    """The drafts of `now` that were not there in `before`: rows that were begun and left."""
    there = {(m.kind, m.row) for m in before}
    return sorted((_name(m) for m in now if m.box == DRAFT and (m.kind, m.row) not in there), key=str)


def judge_alerts(posts, rows, arrived=()):
    """`posts`: [(tag, whether it made a sound)] of every post since the flow began. `rows`: {(kind, row id):
    number} of the store now. Only what is in `arrived` may be alerted, once."""
    sounds, tags = Counter(), {}
    for tag, sounded in posts:
        row = msgparse.tag_row(tag)
        if row is None:
            continue  # The summary.
        name = rows.get(row)
        name = name if name is not None else "%s%d" % (row[0][0], row[1])
        sounds[name] += sounded
        tags.setdefault(name, set()).add(tag)
    return {
        "alerted_twice": sorted((n for n in tags if sounds[n] > 1 or len(tags[n]) > 1), key=str),
        "alerted_old": sorted((n for n in tags if n not in arrived), key=str),
        "silent": sorted(n for n in arrived if n not in tags),
    }


def judge_between(before, expected, now, drafts=True):
    """The store right after a death, with the work half done: nothing that was there before and is to stay may be
    gone, and nothing may be there beyond what was there or is to be. With `drafts`, as at the moment of a death,
    a picture being written is a draft that the app never shows, and is left out; after recovery none may be."""
    now = [each for each in now if not (drafts and each.box == DRAFT)]
    old, new = (Counter((m.number, m.print) for m in side) for side in (before, expected))
    known = {(m.number, m.print): m for m in [*before, *expected]}
    stays = [known[key] for key, count in (old & new).items() for _ in range(count)]
    may = [known[key] for key, count in (old | new).items() for _ in range(count)]
    gone, more = judge(stays, now), judge(may, now)
    return {"lost": sorted(set(gone["lost"] + gone["changed"]), key=str), "doubled": more["doubled"], "changed": more["changed"],
            "extra": more["extra"]}
