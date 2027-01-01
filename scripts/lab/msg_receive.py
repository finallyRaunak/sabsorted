#!/usr/bin/env python3
"""Received messages: ended at every step of receiving, many at once, and a code at a cold start."""

import re

import mmsc
import msgjudge
import msgmarks
import msgparse
from databench import APP_DATA
from msg_pictures import whole
from msgdevice import PKG, QUIET

FLOWS = ("sms1", "sms3", "notice")
BURSTS = (30, 100)
# Every fifth message of a burst is a code.
CODE_EVERY = 5
IMPORT_SIZE = 20_000
HOLD_SECONDS = 45
STARTED = re.compile(r"(\d+\.\d+)\s.*am_proc_start\b.*,%s," % PKG)


def _send(bench, flow, number, server):
    if flow == "notice":
        server.add("m%d" % number, "normal", mmsc.sample_message("m%d" % number)[0])
        bench.notice(number, server.url("m%d" % number))
    else:
        bench.sms(number, long=flow == "sms3")


def _notices(bench, number, ask=True):
    """The census of one picture notice: one message of it in the store, waiting or fetched, and alerted."""
    rows = [row for row in bench.mms_rows() if int(row["_id"]) > bench.base[1]]
    waiting = [row for row in rows if row["m_type"] == "130" and row.get("tr_id") == "t%06d" % number]
    fetched = [row for row in rows if row["m_type"] == "132" and row["msg_box"] == "1"]
    if ask and not bench.rooted and not fetched:
        # Without root the store does not show a notice that waits: the app's own note of it does.
        waiting = [d for d in bench.listing()["downloads"] if d["provider"] > bench.base[1]]
        rows = waiting
    tags = [post.tag for post in msgparse.enqueued(bench.events())]
    held = len(bench.held_files())
    return {
        "lost": [] if waiting or fetched or held else [number],
        "doubled": [number] if len(waiting) + len(fetched) > 1 else [],
        "silent": [] if any(tag.startswith(("MMS:", "HELD:")) for tag in tags) else [number],
        # A fetched row that lacks a part, or a byte of one.
        "cut": [number] if whole(bench, [row["_id"] for row in fetched if "_id" in row]) is False else [],
        "rows": len(rows),
        "held": held,
    }


SECOND = "NoticeReceivedReceiver"
# The column of a fetched picture's row that keeps the id its notice gave.
NOTICE_ID_COLUMN = "retr_txt"


def _announced_again(bench):
    """Whether Android started the app for the second announcement of a push message."""
    return SECOND in bench.shell("logcat -b events -d -s am_proc_start")


def _heard(bench):
    """How many posts of a picture's alert made a sound."""
    return sum(s.sounded and s.tag.startswith(("MMS:", "HELD:")) for s in msgparse.sounded(bench.events()))


def _notice_cases(run, bench, server):
    def ordinary():
        bench.reset()
        bench.can_sound()
        bench.clear_events()
        bench.record()
        if bench.pid():
            bench.kill()  # The record is read at a process's start.
        number = bench.number()
        server.add("o%d" % number, "status", mmsc.sample_message("o%d" % number)[0])
        bench.notice(number, server.url("o%d" % number))
        found = _census(bench, "notice", number, 30)
        bench.sleep(20)
        calls = bench.calls()
        bench.record(False)
        found = _notices(bench, number)
        tags = {p.tag for p in msgparse.enqueued(bench.events()) if p.tag.startswith(("MMS:", "HELD:"))}
        passed = _clean(found) and found["rows"] == 1 and len(tags) == 1 and _heard(bench) <= 1
        return dict(found, alerts=len(tags), sounded=_heard(bench),
                    look_ups=calls.count("PictureStore.findNotice"),
                    inserts=calls.count("PictureStore.insertNotice"), **{"pass": passed})

    run.case("notice: one notice, one alert", ordinary)

    def quick():
        bench.reset()
        number = bench.number()
        url = server.url("q%d" % number)
        server.add("q%d" % number, "normal", mmsc.sample_message("q%d" % number)[0])
        bench.notice(number, url)
        _census(bench, "notice", number, 30)
        bench.sleep(20)
        bench.next_start()
        bench.sleep(5)
        rows = [row for row in bench.mms_rows() if int(row["_id"]) > bench.base[1]]
        fetched = [row["_id"] for row in rows if row["m_type"] == "132"]
        waiting = [row for row in rows if row["m_type"] == "130"]
        if not bench.rooted:
            waiting = [d for d in bench.listing()["downloads"]
                       if d["provider"] > bench.base[1] and str(d["provider"]) not in fetched
                       and d["state"] != "MMS_READY"]
        kept = [row for row in bench.store("mms", "_id:ct_l:%s" % NOTICE_ID_COLUMN) if row["_id"] in fetched]
        as_written = [(row["ct_l"] == url, row[NOTICE_ID_COLUMN] == "t%06d" % number) for row in kept]
        passed = len(fetched) == 1 and not waiting and as_written == [(True, True)] \
            and whole(bench, fetched) is not False
        return {"fetched": len(fetched), "waiting": len(waiting), "url_and_id_as_written": as_written,
                "pass": passed}

    run.case("notice: a quick fetch", quick)

    def away():
        bench.reset()
        bench.record()
        bench.open_lab()
        bench.leave_app()
        number = bench.number()
        try:
            bench.give_role("")
            bench.sleep(5)
            bench.clear_events()
            server.add("a%d" % number, "status", mmsc.sample_message("a%d" % number)[0])
            bench.notice(number, server.url("a%d" % number))
            bench.sleep(12)
            calls = bench.calls()
            found = {
                "look_ups_or_inserts": sum(c in ("PictureStore.findNotice", "PictureStore.insertNotice",
                                                 "HeldFiles.hold") for c in calls),
                "held": len(bench.held_files()),
                "alerts": sum(p.tag.startswith(("MMS:", "HELD:")) for p in msgparse.enqueued(bench.events())),
            }
        finally:
            bench.give_role("com.itoolverse.sabsorted")
        bench.sleep(8)
        bench.record(False)
        rows = [r for r in bench.mms_rows() if int(r["_id"]) > bench.base[1]]
        return dict(found, rows_after=len(rows), **{"pass": msgjudge.other_app_notice(found, len(rows))})

    run.case("notice: another app is the SMS app", away)


def _census(bench, flow, number, seconds):
    """`seconds` 0 looks once; else the look that counts is one a quiet time after the first clean one."""
    quiet = QUIET if seconds else 0
    if flow != "notice":
        return bench.settle_on([number], seconds, quiet)
    # A notice's second announcement and its fetch come later than a second SMS would.
    return msgmarks.settled(lambda: _notices(bench, number), lambda f: not (f["lost"] or f["silent"]),
                            seconds, 2 * quiet, bench.clock, bench.sleep)


def _clean(found):
    return not (found["lost"] or found["doubled"] or found["silent"] or found["cut"])


def receive_deaths(run, bench, args, server):
    for flow in args.flows or FLOWS:

        def learn(flow=flow):
            bench.reset()
            bench.record()
            number = bench.number()
            _send(bench, flow, number, server)
            _census(bench, flow, number, 30)
            bench.sleep(6)  # The start's work goes on after the alert.
            calls = bench.calls()
            bench.record(False)
            found = _census(bench, flow, number, 0)
            saved = "PictureStore.insertNotice" if flow == "notice" else "ReceiveStore.insert"
            return dict(found, calls=calls, **{"pass": _clean(found) and {saved, "ShownAlerts.post"} <= set(calls)})

        if flow == "notice":
            _notice_cases(run, bench, server)
        steps = msgmarks.occurrences(run.case("learn " + flow, learn, always=True)["calls"])
        if args.trial and flow == "notice":
            # Every step up to the alert.
            steps = steps[: [s[0] for s in steps].index("ShownAlerts.post") + 1]
        elif args.trial:
            # The first step, the one before the message is in the store, and the save itself.
            saves = [i for i, step in enumerate(steps) if step[0].startswith(("ReceiveStore.insert",
                                                                             "PictureStore.insertNotice"))]
            at = saves[0] if saves else 0
            steps = [steps[i] for i in sorted({0, max(at - 1, 0), at})]
        for call, nth in steps:
            for side in ("before", "after"):
                rule = "%s %s %d" % (side, call, nth)

                def death(flow=flow, rule=rule):
                    bench.reset()
                    number = bench.number()
                    bench.plan(rule)
                    _send(bench, flow, number, server)
                    fired = bench.fired()
                    bench.sleep(2)
                    again = _announced_again(bench) if flow == "notice" else None
                    early = _notices(bench, number, ask=False) if flow == "notice" else _census(bench, flow, number, 0)
                    bench.next_start()
                    found = _census(bench, flow, number, 30)
                    # A call that was not made this time shows nothing, unless something went wrong anyway.
                    verdict = _clean(found) and not found["held"] if fired else None
                    if not fired and not _clean(found):
                        verdict = False
                    if flow == "notice":
                        found["second_announcement"] = again
                    return dict(found, fired=fired, silent_before_start=len(early["silent"]),
                                held_before_start=early["held"], **{"pass": verdict})

                run.case("%s %s" % (flow, rule), death)


def cold(run, bench, args, server):
    """A code with no process running: how long to its alert, on which channel, and whether it rang there."""
    for attempt in range(2 if args.trial else 5):

        def once():
            bench.reset()
            able = bench.can_sound()
            bench.kill()
            bench.clear_events()
            number = bench.number()
            # Android 8's `date` knows no parts of a second.
            clock = bench.shell("date +%s.%N").strip()[:14]
            began = int(float(clock) * 1000) if clock.replace(".", "", 1).isdigit() else None
            bench.sms(number, code=True)
            found = bench.settle_on([number], 40)
            bench.sleep(8)
            events = bench.events()
            row = next(iter(bench.stored({number})), None)
            mine = [p for p in msgparse.enqueued(events) if msgparse.tag_row(p.tag) == ("sms", row)]
            sounds = [s for s in msgparse.sounded(events) if s.sounded and msgparse.tag_row(s.tag) == ("sms", row)]
            start = STARTED.search(bench.shell("logcat -b events -d -v epoch -s am_proc_start"))
            first = mine[0] if mine else None
            on_codes = next((p for p in mine if p.channel == "codes"), None)
            rang = bool(on_codes) and any(s.at >= on_codes.at - 100 for s in sounds)
            passed = _clean(found) and bool(on_codes)
            if passed and not rang:
                passed = False if able else None  # An emulator that sounds for nothing shows nothing.
            return dict(
                found,
                channels=[p.channel for p in mine],
                ms_from_send_to_alert=first.at - began if first and began else None,
                ms_from_process_start_to_alert=first.at - round(float(start.group(1)) * 1000) if first and start else None,
                ms_from_first_alert_to_codes=on_codes.at - first.at if on_codes else None,
                sounded_ms_after_first=[s.at - first.at for s in sounds] if first else [],
                **{"pass": passed},
            )

        run.case("cold code %d" % (attempt + 1), once)


# Many at once.


def _latencies(bench, sent):
    """ms from the time the app gave each row to the first post of its alert."""
    dates = {int(row["_id"]): int(row["date"]) for row in bench.sms_rows("type=1") if row["msg"] in sent}
    first = {}
    for post in msgparse.enqueued(bench.events()):
        row = msgparse.tag_row(post.tag)
        if row and row[0] == "sms" and row[1] in dates:
            first.setdefault(row[1], post.at - dates[row[1]])
    return list(first.values())


def _codes(bench, sent, codes):
    rows = {row for row, number in bench.stored(set(sent)).items() if number in codes}
    events = bench.events()
    channel = {}
    for post in msgparse.enqueued(events):
        row = msgparse.tag_row(post.tag)
        if row and row[1] in rows:
            channel[row[1]] = post.channel
    heard = {msgparse.tag_row(s.tag) for s in msgparse.sounded(events) if s.sounded}
    return {"codes": len(codes), "on_codes_channel": sum(c == "codes" for c in channel.values()),
            "sounded": len({("sms", row) for row in rows} & heard)}


def _burst(bench, count, during=lambda: True, seconds=180, plain=False):
    """`during` is called when the last is sent, and says whether what the case is about covered the sends."""
    first = bench.number(count)
    sent = list(range(first, first + count))
    codes = set(sent[::CODE_EVERY])
    began = bench.clock()
    for number in sent:
        bench.sms(number, code=number in codes)
    took = round(bench.clock() - began, 1)
    covered = during()
    found = bench.settle_on(sent, seconds)
    marks = _codes(bench, sent, codes)
    spread = msgmarks.spread(_latencies(bench, set(sent)))
    judged = dict(marks, clean=_clean(found) and not found["held"], covered=covered, crashes=bench.crashes(),
                  median=spread.get("median"))
    if plain is not False:
        judged["plain_median"] = plain
    return dict({k: len(v) if isinstance(v, list) else v for k, v in found.items()}, send_seconds=took,
                arrival_to_alert_ms=spread, covered=covered, crashes=judged["crashes"], **marks,
                **{"pass": msgjudge.burst(judged)})


def _ready(bench):
    bench.reset()
    bench.can_sound()
    bench.clear_events()
    bench.shell("logcat -G 8M")


def _plain_median(run, count):
    return (run.cases.get("plain %d" % count) or {}).get("arrival_to_alert_ms", {}).get("median")


def burst(run, bench, args, server):
    for count in (10,) if args.trial else BURSTS:

        def plain(count=count):
            _ready(bench)
            return _burst(bench, count)

        run.case("plain %d" % count, plain, always=True)

        def held(count=count):
            _ready(bench)
            # The lock is held by a thread of the app's own process, which the first message finds running.
            bench.open_lab()
            bench.leave_app()
            bench.databases("hold", seconds=HOLD_SECONDS)
            released = []

            def after_release():
                early = bench.hold_over()
                bench.wait(lambda: bench.hold_over() or not bench.pid(), HOLD_SECONDS + 30, "the hold to end")
                released.append(bench.hold_over())
                return not early and released[0]

            result = _burst(bench, count, during=after_release, plain=_plain_median(run, count))
            return dict(result, held_to_the_end=released == [True])

        run.case("databases held %d" % count, held)

        def importing(count=count):
            size = 2_000 if args.trial else IMPORT_SIZE
            bench.seed = 1
            _ready(bench)
            bench.open_lab()
            bench.fill(size)
            bench.device.force_stop()
            bench.run_as("rm -rf " + APP_DATA)
            bench.base = bench.top("sms"), bench.top("mms")
            bench.clear_events()
            # This start writes the alerts' copy of the settings again, and the import is begun by hand.
            bench.open_lab()
            bench.send("data-start")
            try:
                result = _burst(bench, count, during=lambda: bench.read("data-start.json") is None,
                                plain=_plain_median(run, count))
                result["import_over_before_the_end"] = not result["covered"]
                bench.answer("data-start", 3600)
            finally:
                bench.run("data-empty", 3600)
                bench.base = bench.top("sms"), bench.top("mms")
            return dict(result, store=size)

        run.case("during import %d" % count, importing)
