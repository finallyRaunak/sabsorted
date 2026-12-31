#!/usr/bin/env python3
"""Received messages: ended at every step of receiving, many at once, and a code at a cold start."""

import re

import mmsc
import msgmarks
import msgparse
from databench import APP_DATA
from msgdevice import PKG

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


def _notices(bench, number):
    """The census of one picture notice: one message of it in the store, waiting or fetched, and alerted."""
    rows = [row for row in bench.mms_rows() if int(row["_id"]) > bench.base[1]]
    waiting = [row for row in rows if row["m_type"] == "130" and row.get("tr_id") == "t%06d" % number]
    fetched = [row for row in rows if row["m_type"] == "132" and row["msg_box"] == "1"]
    tags = [post.tag for post in msgparse.enqueued(bench.events())]
    held = len(bench.held_files())
    return {
        "lost": [] if waiting or fetched or held else [number],
        "doubled": [number] if len(waiting) > 1 or len(fetched) > 1 else [],
        "silent": [] if any(tag.startswith(("MMS:", "HELD:")) for tag in tags) else [number],
        "rows": len(rows),
        "held": held,
    }


def _census(bench, flow, number, seconds):
    if flow != "notice":
        return bench.settle_on([number], seconds)
    end = bench.clock() + seconds
    while True:
        found = _notices(bench, number)
        if not (found["lost"] or found["silent"]) or bench.clock() >= end:
            return found
        bench.sleep(2)


def _clean(found):
    return not (found["lost"] or found["doubled"] or found["silent"])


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
            return dict(found, calls=calls, **{"pass": _clean(found) and bool(calls)})

        steps = msgmarks.occurrences(run.case("learn " + flow, learn)["calls"])
        if args.trial:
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
                    early = _census(bench, flow, number, 0)
                    bench.next_start()
                    found = _census(bench, flow, number, 30)
                    # A call that was not made this time shows nothing, unless something went wrong anyway.
                    verdict = _clean(found) and not found["held"] if fired else None
                    if not fired and not _clean(found):
                        verdict = False
                    return dict(found, fired=fired, silent_before_start=len(early["silent"]),
                                held_before_start=early["held"], **{"pass": verdict})

                run.case("%s %s" % (flow, rule), death)


def cold(run, bench, args, server):
    """A code with no process running: how long to its alert, on which channel, and whether it rang there."""
    for attempt in range(2 if args.trial else 5):

        def once():
            bench.reset()
            bench.can_sound()
            bench.kill()
            bench.clear_events()
            number = bench.number()
            began = int(float(bench.shell("date +%s.%N").strip()[:14]) * 1000)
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
            return dict(
                found,
                channels=[p.channel for p in mine],
                ms_from_send_to_alert=first.at - began if first else None,
                ms_from_process_start_to_alert=first.at - round(float(start.group(1)) * 1000) if first and start else None,
                ms_from_first_alert_to_codes=on_codes.at - first.at if on_codes else None,
                sounded_ms_after_first=[s.at - first.at for s in sounds] if first else [],
                **{"pass": _clean(found) and bool(on_codes)},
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


def _burst(bench, count, during=lambda: None, seconds=180):
    first = bench.number(count)
    sent = list(range(first, first + count))
    codes = set(sent[::CODE_EVERY])
    began = bench.clock()
    for number in sent:
        bench.sms(number, code=number in codes)
    took = round(bench.clock() - began, 1)
    during()
    bench.settle_on(sent, seconds)
    bench.sleep(3)
    found = bench.census(sent)
    marks = _codes(bench, sent, codes)
    # Android rations sounds that come close together, so not every code of a burst is heard.
    passed = _clean(found) and not found["held"] and marks["on_codes_channel"] == len(codes) and marks["sounded"] > 0
    return dict({k: len(v) if isinstance(v, list) else v for k, v in found.items()}, send_seconds=took,
                arrival_to_alert_ms=msgmarks.spread(_latencies(bench, set(sent))), **marks, **{"pass": passed})


def _ready(bench):
    bench.reset()
    bench.can_sound()
    bench.clear_events()
    bench.shell("logcat -G 8M")


def burst(run, bench, args, server):
    for count in (10,) if args.trial else BURSTS:

        def plain(count=count):
            _ready(bench)
            return _burst(bench, count)

        run.case("plain %d" % count, plain)

        def held(count=count):
            _ready(bench)
            # The lock is held by a thread of the app's own process, which the first message finds running.
            bench.open_lab()
            bench.leave_app()
            bench.databases("hold", seconds=HOLD_SECONDS)
            released = []

            def after_release():
                bench.wait(lambda: bench.hold_over() or not bench.pid(), HOLD_SECONDS + 30, "the hold to end")
                released.append(bench.hold_over())

            result = _burst(bench, count, during=after_release)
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
                result = _burst(bench, count)
                result["import_over_before_the_end"] = bench.read("data-start.json") is not None
                bench.answer("data-start", 3600)
            finally:
                bench.run("data-empty", 3600)
                bench.base = bench.top("sms"), bench.top("mms")
            return dict(result, store=size)

        run.case("during import %d" % count, importing)
