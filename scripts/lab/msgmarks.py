#!/usr/bin/env python3
"""The pass marks of the messaging proofs: what was lost, doubled or silent, from numbers alone."""

import re
from collections import Counter

# The request the radio log shows for each SMS handed to the modem, one line a part.
RADIO_SEND = re.compile(r"\bRILJ\b.*\]\s*>\s*(?:RIL_REQUEST_)?(?:IMS_)?SEND_SMS(?:_EXPECT_MORE)?(?![A-Z_])")


def census(sent, rows, posted, listed=None, held=0, counted=0):
    """`sent`: the numbers of the messages sent. `rows`: {row id: number} of the store. `posted`: the row ids
    an alert was ever posted for; `listed`: those with an alert now, taken as `posted` when left out. `held`:
    how many held files there are, each of which may be one of those with no row. `counted`: how many the
    summary counts now: no more than that many may be without a listed alert."""
    times = Counter(number for number in rows.values() if number in sent)
    lost = sorted(set(sent) - set(times))
    told = set(posted if listed is None else listed)
    quiet = sorted(set(times) - {rows[row] for row in told if row in rows})
    return {
        "lost": lost if len(lost) > held else [],
        "doubled": sorted(number for number, count in times.items() if count > 1),
        "silent": quiet if len(quiet) > counted else [],
    }


def cut(rows, lengths):
    """`rows`: {row id: (number, length of its text)}. The numbers whose row is not as long as what was sent."""
    return sorted(number for number, length in rows.values() if lengths.get(number, length) != length)


def settled(take, clean, seconds, quiet, clock, sleep):
    """`take()` until `clean` or for `seconds`; once clean, one more look after `quiet` seconds, which counts:
    a second copy of a message may come a while after the first."""
    end = clock() + seconds
    while True:
        found = take()
        if clean(found):
            if not quiet:
                return found
            sleep(quiet)
            return take()
        if clock() >= end:
            return found
        sleep(2)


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


# What the framework logs as an app's own call to send, before the requests to the radio for it.
APP_SEND = re.compile(r"ImsSms\w*\s*:.*\bsend(?:Multipart)?Text")


def radio_sends(log):
    return len(RADIO_SEND.findall(log))


def app_sends(log):
    """The requests to the radio that follow an app's call to send; those of one message go on while they say
    that more is to come. A request with no such line before it is another's, such as the dialer's."""
    count, open_ = 0, False
    for line in log.splitlines():
        if APP_SEND.search(line):
            open_ = True
        elif open_:
            request = RADIO_SEND.search(line)
            if request:
                count += 1
                open_ = request.group().endswith("EXPECT_MORE")
    return count
