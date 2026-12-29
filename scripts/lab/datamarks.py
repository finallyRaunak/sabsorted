#!/usr/bin/env python3
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
"""The pass marks of the proofs of the data layer. Each takes what was read and judges it, and touches no
device, so that a test can hand each the fault it is about.

A mark that could not be looked at is NOT SHOWN, which fails a run as FAIL does.
"""

import json

# What "equal to the store" means: no message without a row or with two, and the same date and print.
EQUAL_FAULTS = (
    "unread",
    "messagesWithoutRow",
    "rowsWithoutMessage",
    "rowsDoubled",
    "dateDiffers",
    "printDiffers",
)
SHOWING = ("INBOX", "ARCHIVE")


class Verdict:
    """Pass marks. Only a mark that was shown to hold counts."""

    PASS, FAIL, NOT_SHOWN = "PASS", "FAIL", "NOT SHOWN"

    def __init__(self, out=print, prefix=""):
        """`prefix` opens each mark line, so that the lines of a trial cannot pass for results."""
        self.out = out
        self.prefix = prefix
        self.marks = []

    def _add(self, state, name, detail):
        self.marks.append((state, name))
        self.out("%s%s  %s%s" % (self.prefix, state, name, "  [%s]" % (detail,) if detail != "" else ""))

    def mark(self, name, holds, detail=""):
        self._add(self.PASS if holds else self.FAIL, name, detail)
        return holds

    def not_shown(self, name, why):
        self._add(self.NOT_SHOWN, name, why)

    def numbers(self, label, values):
        self.out("  %s: %s" % (label, json.dumps(values, separators=(",", ":"))))

    def exit_code(self):
        return 0 if self.marks and all(state == self.PASS for state, _ in self.marks) else 1


# The check against the store.


def equal_to_store(check):
    """Whether the numbers of `data-check` say so. A number that is not there counts against it."""
    return (
        all(check.get(name) == 0 for name in EQUAL_FAULTS)
        and check.get("rows") is not None
        and check.get("rows") == check.get("messagesInStore")
    )


def fits(check):
    return check.get("fits") == 1 and check.get("faults") == 0


def judge_check(v, where, check, filled):
    v.mark(where + ": equal to the store", equal_to_store(check))
    v.mark(where + ": the whole check fits", fits(check))
    # An empty store with no rows fits too.
    stored = check.get("messagesInStore", -1)
    v.mark(where + ": the store holds what was filled", filled > 0 and stored >= filled, "%d of %d" % (stored, filled))


def brought_up_to_date(v, where, took):
    """`took` is the seconds the app itself needed, or None when it did not get there in time."""
    name = where + ": the app itself brought its rows up to date"
    return v.mark(name, took is not None, "%.1f s" % took if took is not None else "not within the time")


# What a list shows.


def parse_listed(text):
    """"PLACE s12 star=0 cat=X held=-" lines, as what each message shows. A message in two lists keeps both."""
    shown = {}
    for line in text.splitlines():
        words = line.split()
        if len(words) == 5:
            place, ref, star, category, held = words
            entry = shown.setdefault(ref, {"places": set(), "star": star[5:], "cat": category[4:], "held": held[5:]})
            entry["places"].add(place)
    return shown


def _shows(entry):
    return set(entry["places"]) & set(SHOWING)


def hidden(before, after):
    """The messages that showed and no longer do."""
    return sorted(ref for ref, was in before.items() if _shows(was) and not (ref in after and _shows(after[ref])))


def allowed_after_lost_index(was, now):
    """The one move a lost index may make (DATA-12): a message that a spam rule alone held shows again."""
    return (
        was["held"] in ("SENDER", "WORDS")
        and was["places"] == {"SPAM"}
        and now["places"] in ({"INBOX"}, {"ARCHIVE"})
        and (was["star"], was["cat"]) == (now["star"], now["cat"])
    )


def same_shown(was, now):
    return now is not None and (was["places"], was["star"], was["cat"]) == (now["places"], now["star"], now["cat"])


def _move(was, now):
    def name(entry):
        if entry is None:
            return "none"
        return "%s star=%s cat=%s" % ("+".join(sorted(entry["places"])), entry["star"], entry["cat"])

    return "%s > %s" % (name(was), name(now))


def judge_decisions(v, where, before, after, chosen, index_lost):
    """`before` and `after` are (check, shown, digest). `chosen` names the decided messages, as "BIN s12"."""
    (first, shown, digest), (check, now, later) = before, after
    waiting = (first.get("notesWaiting"), check.get("notesWaiting"))
    v.mark(where + ": no decision came loose from its message", None not in waiting and waiting[0] == waiting[1], waiting)
    v.mark(
        where + ": every decision is there, each with the message it was of",
        digest.get("decisions") is not None and digest.get("decisions") == later.get("decisions"),
    )
    v.mark(where + ": every decision is applied", check.get("decisionsNotApplied") == 0)

    def moved(ref):
        was, is_now = shown[ref], now.get(ref)
        if same_shown(was, is_now):
            return False
        return not (index_lost and is_now is not None and allowed_after_lost_index(was, is_now))

    refs = {item.split()[1]: item.split()[0] for item in chosen}
    lost = sorted("%s %s: %s" % (refs[r], r, _move(shown.get(r), now.get(r))) for r in refs if r not in shown or moved(r))
    if refs:
        v.mark(where + ": each decided message shows as before", not lost, "; ".join(lost[:5]))
    else:
        v.not_shown(where + ": each decided message shows as before", "no decided message is named")
    others = [ref for ref in shown if moved(ref)]
    allowed = {}
    for ref, was in shown.items():
        if index_lost and ref in now and not same_shown(was, now[ref]) and not moved(ref):
            allowed[was["held"]] = allowed.get(was["held"], 0) + 1
    if index_lost:
        v.numbers(where + ": moves the rule for a lost index allows, by the rule that held", allowed)
    kinds = {}
    for ref in others:
        move = _move(shown[ref], now.get(ref))
        kinds[move] = kinds.get(move, 0) + 1
    v.mark(where + ": no message moved but by the rule for a lost index", bool(shown) and not others, len(others))
    if others:
        v.numbers(where + ": moves not allowed", kinds)
    v.mark(where + ": nothing that showed is hidden", bool(shown) and not hidden(shown, now), len(hidden(shown, now)))


def judge_user_untouched(v, where, before, after):
    first, later = before[2].get("everything"), after[2].get("everything")
    v.mark(where + ": nothing of user.db changed but the time of loss", first is not None and first == later)


# Damage.


def judge_noticed(v, where, lost_before, lost_after):
    name = where + ": the loss is noticed"
    if lost_after and lost_after != lost_before:
        v.mark(name, True)
        return True
    v.not_shown(name, "no new time of loss: the damage may not have been met")
    return False


def judge_set_aside(v, where, broken, kept, time_before, time_after, folder):
    """`broken` and `kept` are the sha256 of user.db as damaged and as set aside; `folder` the new one."""
    if not folder:
        v.not_shown(where + ": the damaged file is set aside", "no new folder: the damage may not have been met")
        return False
    v.mark(where + ": set aside byte for byte", broken is not None and kept == broken)
    v.mark(where + ": the person is told anew", time_after > 0 and time_after != time_before)
    return True


def judge_all_show(v, where, check):
    none = (check.get("messagesInNoList"), check.get("inBIN"), check.get("inBLOCKED"))
    v.mark(where + ": all messages show", none == (0, 0, 0), none)


def judge_new_decision(v, where, answer, check):
    made = answer.get("done", 0) > 0 and answer.get("failed") == 0 and answer.get("missing") == 0
    v.mark(where + ": a new decision is made and applied", made and fits(check) and check.get("decisionsNotApplied") == 0)


# Memory.


def quarters(samples):
    """The highest sample of the second and of the last quarter, or None when there are too few."""
    size = len(samples)
    if size < 8:
        return None
    return max(samples[size // 4 : size // 2]), max(samples[3 * size // 4 :])


def judge_memory(v, size, kb):
    parts = quarters(kb)
    name = "%d: last quarter at most 1.2 times the second" % size
    if not parts:
        v.not_shown(name, "%d samples" % len(kb))
        return None
    v.mark(name, parts[1] <= 1.2 * parts[0], "%d %d" % parts)
    return max(kb)


def judge_peaks(v, peaks, sizes):
    name = "peak of %d at most 1.3 times that of %d" % (sizes[1], sizes[0])
    if peaks.get(sizes[0]) and peaks.get(sizes[1]):
        ratio = peaks[sizes[1]] / peaks[sizes[0]]
        v.mark(name, ratio <= 1.3, "%.2f" % ratio)
    else:
        v.not_shown(name, "a run has too few samples")


def judge_big_text(v, size, count):
    name = "%d: an SMS with a 3 MB text is among them" % size
    if count is None:
        v.not_shown(name, "no root or the store refused it")
    else:
        v.mark(name, count == 1, count)
