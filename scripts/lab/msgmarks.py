#!/usr/bin/env python3
"""The pass marks of the messaging proofs: what was lost, doubled or silent, from numbers alone."""

import re
from collections import Counter

# The request the radio log shows for each SMS handed to the modem, one line a part.
RADIO_SEND = re.compile(r"\bRILJ\b.*\]\s*>\s*(?:RIL_REQUEST_)?(?:IMS_)?SEND_SMS(?:_EXPECT_MORE)?(?![A-Z_])")


def census(sent, rows, alerted, held=0, counted=0):
    """`sent`: the numbers of the messages sent. `rows`: {row id: number} of the store. `alerted`: the row
    ids an alert was posted for. `held`: how many held files there are, each of which may be one of those
    with no row. `counted`: how many the summary counts, each of which may be one with no alert of its own."""
    times = Counter(number for number in rows.values() if number in sent)
    lost = sorted(set(sent) - set(times))
    quiet = sorted(set(times) - {rows[row] for row in alerted if row in rows})
    return {
        "lost": lost if len(lost) > held else [],
        "doubled": sorted(number for number, count in times.items() if count > 1),
        "silent": quiet if len(quiet) > counted else [],
    }


def occurrences(calls):
    """[(call, nth)] in the order made."""
    seen = Counter()
    found = []
    for call in calls:
        seen[call] += 1
        found.append((call, seen[call]))
    return found


def spread(values):
    """The median, the 95th percentile and the largest, each a value that was measured."""
    if not values:
        return {"n": 0}
    ordered = sorted(values)

    def at(percent):
        return ordered[max(0, -(-percent * len(ordered) // 100) - 1)]

    return {"n": len(ordered), "median": at(50), "p95": at(95), "max": ordered[-1]}


def radio_sends(log):
    return len(RADIO_SEND.findall(log))
