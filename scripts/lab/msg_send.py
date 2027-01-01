#!/usr/bin/env python3
"""Sent messages: ended at every step of a send, and a SIM that is not there."""

import msgjudge
import msgmarks
from msgdevice import PARTS, QUIET, SENDER, text

FLOWS = ("sms1", "sms3")
# A subscription no emulator has, as a SIM that was taken out looks to the app.
GONE_SIM = 99
def number_of(number):
    return "%s%06d" % (SENDER, number)


def clear_radio(bench):
    bench.device.clear_log("-b radio", bench.sleep)


def radio(bench):
    """(the requests to the radio, those of them that follow an app's call to send). Android 8 alone logs the call;
    later, with the dialer off, every request is taken for the app's."""
    log = bench.shell("logcat -b radio -d")
    return msgmarks.radio_sends(log), msgmarks.app_sends(log) if bench.api < 28 else None


def result_wait(listing):
    """Whether the job that ends a wait for send results is there to run."""
    return any(state in ("ENQUEUED", "RUNNING", "BLOCKED") for state in listing.get("resultWait", ()))


def judge_send(bench, number, parts, listing):
    """Where the text is, what the app says of it, and how often the radio was asked."""
    rows = bench.rows_of(number)
    sends = [send for send in listing.get("sends", ()) if send["msg"] == number]
    drafts = [draft for draft in listing.get("drafts", ()) if draft["msg"] == number]
    # A message in the chat is a row, or our send while its row is not written yet.
    in_chat = len(rows) if rows else min(len(sends), 1)
    state = sends[0]["state"] if sends else ("DRAFT" if drafts else None)
    length = len(text(number, long=parts > 1))
    every, own = radio(bench)
    if parts > 1:
        own = None  # The call for several parts is not logged.
    return {
        "radio": every,
        "radio_own": own,
        "parts": parts,
        "state": state,
        "rows": len(rows),
        "boxes": [int(row["type"]) for row in rows],
        "sends": len(sends),
        # Without root only what was sent is shown, so of any other the place cannot be told.
        "places": in_chat + len(drafts) if bench.rooted or state in msgjudge.SENT else None,
        "cut": [number] if any(row["length"] != length for row in rows) else [],
        "result_wait": result_wait(listing),
    }


def tap(bench, number, long=False, **more):
    return bench.ask_lab("msg-send", to=number_of(number), text=text(number, long=long), **more)


def _settled(bench, number, parts, seconds=30):
    return msgmarks.settled(lambda: judge_send(bench, number, parts, bench.listing()),
                            lambda f: f["state"] in msgjudge.SENT, seconds, QUIET, bench.clock, bench.sleep)


def send_deaths(run, bench, args, server):
    for flow in args.flows or FLOWS:
        long = flow == "sms3"
        parts = 3 if long else 1

        def learn(long=long, parts=parts):
            bench.reset()
            clear_radio(bench)
            bench.record()
            number = bench.number()
            answer = tap(bench, number, long)
            bench.sleep(8)  # The results come after the tap has been answered.
            calls = bench.calls()
            bench.record(False)
            found = _settled(bench, number, parts)
            passed = msgjudge.send_right(found)
            if found["state"] not in msgjudge.SENT:
                passed = False  # Nothing got in the way here, so a send that still waits is a failure.
            elif passed is not None:
                passed = passed and "SmsPort.send" in calls
            return dict(found, end=(answer or {}).get("end"), calls=calls, **{"pass": passed})

        steps = msgmarks.occurrences(run.case("learn " + flow, learn, always=True)["calls"])
        for call, nth in [s for s in steps if s[0].startswith("SmsPort.send")][:1] if args.trial else steps:
            for side in ("before", "after"):
                rule = "%s %s %d" % (side, call, nth)

                def death(long=long, parts=parts, rule=rule):
                    bench.reset()
                    clear_radio(bench)
                    number = bench.number()
                    bench.plan(rule)
                    bench.as_app("rm -f %s/msg-typed.json" % PARTS)
                    tap(bench, number, long)
                    fired = bench.fired()
                    bench.sleep(3)
                    bench.next_start()
                    bench.sleep(5)
                    found = judge_send(bench, number, parts, bench.listing())
                    typed = bool(bench.app_file("%s/msg-typed.json" % PARTS).strip())
                    verdict = msgjudge.send_death(found, bool(fired), typed)
                    return dict(found, fired=fired, typed=typed, **{"pass": verdict})

                run.case("%s %s" % (flow, rule), death)

    def waited_out(rule, parts, handed):
        """The end of the wait that cases above are left in, about eleven minutes, and nothing sent again by the
        restart or by the wait. [handed] is what the radio must have been given when the process ended."""
        bench.reset()
        clear_radio(bench)
        number = bench.number()
        bench.plan(rule)
        tap(bench, number, parts > 1)
        fired = bench.fired()
        bench.sleep(3)
        at_death = radio(bench)[0]
        bench.next_start()
        bench.sleep(5)
        first = judge_send(bench, number, parts, bench.listing())
        for _ in range(11):
            bench.sleep(60)
            found = judge_send(bench, number, parts, bench.listing())
            if found["state"] != "SENDING":
                break
        ends = ("SENT", "DELIVERED", "UNKNOWN") if handed else ("FAILED", "UNKNOWN")
        shown = bool(fired) and at_death == handed and first["state"] == "SENDING"
        right = first["radio"] == found["radio"] == at_death and found["state"] in ends
        verdict = msgjudge.send_right(found) if right else False
        if not shown and first["radio"] == at_death and verdict is not False:
            verdict = None  # It never came to the wait that this is about.
        return dict(found, fired=fired, at_death=at_death, first=first["state"], **{"pass": verdict})

    if not args.trial and not args.part:
        run.case("the wait of a send that was never handed over ends", lambda: waited_out("before SmsPort.send 1", 1, 0))
        # The process ends while Android tells of the parts one by one.
        run.case("the wait of a send whose results were cut off ends",
                 lambda: waited_out("before SmsPort.bootCount 4", 3, 3))


def sims(run, bench, args, server):
    def present():
        bench.reset()
        answer = bench.ask_lab("msg-sims") or {}
        found = answer.get("sims")
        return {"sims": found, "default": answer.get("default"), "pass": bool(found)}

    run.case("sims of the emulator", present)

    def gone():
        bench.reset()
        clear_radio(bench)
        number = bench.number()
        answer = tap(bench, number, sub=GONE_SIM)
        bench.sleep(5)
        found = judge_send(bench, number, 1, bench.listing())
        verdict = msgjudge.send_right(found)
        if verdict is not None and found["radio"]:
            verdict = False
        return dict(found, end=(answer or {}).get("end"), **{"pass": verdict})

    run.case("the chosen SIM is not there at the tap", gone)
