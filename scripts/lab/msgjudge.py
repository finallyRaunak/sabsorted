#!/usr/bin/env python3
"""The pass marks that rest on several findings: True, False, or None where nothing was shown."""

import re

SENT = ("SENT", "DELIVERED")
# What a send may be said to be once Android was asked, and when it was not.
AFTER_HANDOVER = ("SENT", "DELIVERED", "UNKNOWN")
NEVER_HANDED = ("FAILED", "UNKNOWN", "DRAFT", None)
# Ids of the shell and of root. The app cannot make either write a line, so theirs are the script's own.
NOT_THE_APPS = ("0", "2000", "root", "shell")
LOG_LINE = re.compile(r"^\S+\s+\S+\s+(\S+)\s+(\d+)\s+\d+\s+[VDIWEF]\s+(.*?)\s*:(?:\s|$)")


def counts_differ(*pairs):
    """Each pair: (requests to the radio, those of them that follow an app's call). Says both where they are
    not the same, and then nothing is shown about what was sent."""
    differ = [pair for pair in pairs if pair[1] is not None and pair[0] != pair[1]]
    for every, own in differ:
        print("radio requests %d, of which after an app's call %d: not shown" % (every, own))
    return bool(differ)


def send_right(found):
    """One tap: handed over at most once, one send, the text whole and in one place, and a state that fits.
    `places` is None where the store cannot be read in full. `SENDING` is not a state the mark takes: a send
    never handed over, whose wait has its job, ends ten minutes later, so it is recorded as not shown."""
    handed, state = found["radio"], found["state"]
    if counts_differ((handed, found.get("radio_own"))):
        return None
    waiting = state == "SENDING" and not handed and bool(found.get("result_wait"))
    if state in SENT:
        fits = handed == found["parts"]
    elif handed:
        fits = state in AFTER_HANDOVER
    else:
        fits = state in NEVER_HANDED or waiting
    fits = fits and handed <= found["parts"] and found["sends"] <= 1 and not found["cut"]
    if not fits or found["places"] not in (1, None):
        return False
    return None if waiting or found["places"] is None else True


def send_death(found, fired, typed):
    """A death on the way of one tap. Before the text is typed there is no message yet, so nothing is shown."""
    if not typed and not found["radio"] and not found["sends"] and found["places"] == 0:
        return None
    right = send_right(found)
    return None if right and not fired else right


def picture_send_right(found):
    handed, state = len(found["requests"]), found["state"]
    waiting = state == "SENDING" and bool(found.get("result_wait"))
    allowed = AFTER_HANDOVER if handed else NEVER_HANDED
    rows = found["rows_sent"] == 1 if state in SENT else found["rows_sent"] <= 1
    right = handed <= 1 and all(found["content"]) and len(found["content"]) == handed \
        and (state in allowed or waiting) and found["sends"] <= 1 and rows \
        and min(found["sends"], 1) + found["drafts"] == 1
    if not right:
        return False
    return None if waiting else True


def whole(parts, expected):
    """`parts`: [(content type, bytes)] of a row. The layout part a writer may add is not the message's."""
    return sorted(p for p in parts if p[0] != "application/smil") == sorted(expected)


def other_app_notice(found, rows_after):
    if any(found.values()) or rows_after > 1:
        return False
    # With no row the notice may never have arrived.
    return True if rows_after == 1 else None


def _stayed_up(result):
    return not result["crashes"] and result["goes_on"]


def withdrawn_message(result):
    """Once all is back the message is there once, another app's row or ours."""
    return _stayed_up(result) and result["rows_after"] == 1 and not result["cut"]


def withdrawn_send(result, what):
    if counts_differ(*((result["radio_%s" % when], result.get("own_%s" % when)) for when in ("away", "after"))):
        return None
    if not result["answered"] and result["places"] == 0:
        return None  # The script's own command did not run, so there may never have been a text.
    # Nothing goes by itself once it is all back.
    kept = result["radio_after"] <= result["radio_away"] and result["radio_after"] <= 1
    if what == "role":
        kept = kept and result["radio_away"] == 0 and result["rows_while_away"] == 0
    if not (_stayed_up(result) and kept and result["places"] in (1, None)) or result["cut"]:
        return False
    return None if result["places"] is None else True


def withdrawn_download(result, what):
    written_without_role = what == "role" and result["fetched"] != 0
    if not _stayed_up(result) or written_without_role or result["fetched_after"] != 1:
        return False
    return result["whole"]


def paths_missing(ran):
    """What of the marker's paths did not run, by name."""
    missing = ["calls of %s" % flow for flow, count in ran["calls"].items() if not count]
    missing += [name for name in ("picture_requests", "fetched") if not ran[name]]
    return missing + ([] if ran["send_state"] in SENT else ["send_state"])


def log_lines(log, marker, app, names):
    """Every line that holds `marker`, told by process and tag alone."""
    found = []
    for line in log.splitlines():
        if marker not in line:
            continue
        match = LOG_LINE.match(line)
        uid, pid, tag = match.groups() if match else ("?", "?", "?")
        # A tag is cut where it holds the marker.
        found.append({"uid": uid, "process": names.get(pid, pid), "tag": tag.split(marker)[0],
                      "ours": uid in app, "not_ours": uid in NOT_THE_APPS})
    return found


def log_verdict(lines):
    """`leaked`: a line that is not proven to be another's. `unproven`: any line at all."""
    return {"leaked": any(not line["not_ours"] for line in lines), "unproven": bool(lines)}


def marker(found, rule_met=True):
    if found["leaked"]:
        return False
    return None if found["unproven"] or not rule_met else True


def burst(found):
    plain = found.get("plain_median", False)
    slow = plain not in (False, None) and found["median"] is not None and found["median"] > plain + 1000
    if not found["clean"] or found["crashes"] or found["on_codes_channel"] != found["codes"] or slow:
        return False
    # Android rations sounds that come close together: a code that was not heard shows nothing either way.
    if found["sounded"] < found["codes"] or not found["covered"] or plain is None:
        return None
    return True
