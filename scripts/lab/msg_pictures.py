#!/usr/bin/env python3
"""Picture messages against the lab's server: fetched, sent to one and to a group, ended at each step,
tried again, and fetched while the disk is full."""

import mmsc
import msgmarks
from msg_send import number_of
from msgdevice import text

FILL = "/data/local/tmp/msg-fill"
DONE_SEND = ("SENT", "DELIVERED")


def _rows(bench):
    return [row for row in bench.mms_rows() if int(row["_id"]) > bench.base[1]]


def _received(bench):
    rows = _rows(bench)
    return {
        "waiting": [int(r["_id"]) for r in rows if r["m_type"] == "130"],
        "fetched": [int(r["_id"]) for r in rows if r["m_type"] == "132" and r["msg_box"] == "1"],
    }


def _until_fetched(bench, seconds):
    end = bench.clock() + seconds
    while True:
        found = _received(bench)
        if (found["fetched"] and not found["waiting"]) or bench.clock() >= end:
            return found
        bench.sleep(2)


def _push(bench, server, mode="normal"):
    number = bench.number()
    key = "p%d" % number
    server.add(key, mode, mmsc.sample_message(key)[0])
    bench.notice(number, server.url(key))
    return number, key


def _one_message(found):
    return len(found["fetched"]) <= 1 and len(found["waiting"]) <= 1 and bool(found["fetched"] or found["waiting"])


def _fetch_result(bench, server, key, found, **more):
    return dict(waiting=len(found["waiting"]), fetched=len(found["fetched"]), fetches=server.fetches(key), **more)


def _ask_again(bench, found):
    """A person's tap on a picture that waits. A tap while Android is still fetching it does nothing, so that
    end is waited for."""
    bench.wait(lambda: all(d["state"] != "MMS_DOWNLOADING" for d in bench.listing()["downloads"]), 90,
               "the fetch that runs to end", interval=3)
    waiting = found["waiting"]
    if not waiting and not bench.rooted:
        # Without root the store does not show a notice that waits: the app's own note of it does.
        waiting = [d["provider"] for d in bench.listing()["downloads"]]
    if waiting and not found["fetched"]:
        bench.ask_lab("msg-fetch", id=waiting[-1])
        return _until_fetched(bench, 45)
    return found


def fetching(run, bench, args, server):
    def plain():
        bench.reset()
        bench.record()
        number, key = _push(bench, server)
        found = _until_fetched(bench, 60)
        bench.sleep(5)
        calls = bench.calls()
        bench.record(False)
        passed = len(found["fetched"]) == 1 and not found["waiting"]
        return _fetch_result(bench, server, key, found, calls=calls, **{"pass": passed})

    learnt = run.case("fetch: learn", plain)

    def again():
        bench.reset()
        number, key = _push(bench, server, "status")
        bench.sleep(12)
        first = _received(bench)
        server.set_mode(key, "normal")
        found = _ask_again(bench, first)
        passed = len(first["waiting"]) == 1 and not first["fetched"] and len(found["fetched"]) == 1
        return _fetch_result(bench, server, key, found, waited=len(first["waiting"]), **{"pass": passed})

    run.case("fetch: the server refuses, then a tap", again)

    steps = msgmarks.occurrences(learnt["calls"])
    for call, nth in [s for s in steps if s[0] == "PictureStore.insert"][:1] or steps[:1] if args.trial else steps:
        for side in ("before", "after"):
            rule = "%s %s %d" % (side, call, nth)

            def death(rule=rule):
                bench.reset()
                bench.plan(rule)
                number, key = _push(bench, server)
                fired = bench.fired(30)
                bench.sleep(3)
                bench.next_start()
                first = _until_fetched(bench, 20)
                found = _ask_again(bench, first)
                passed = len(found["fetched"]) == 1 and _one_message(found) and not bench.held_files()
                if not fired and passed:
                    passed = None
                return _fetch_result(bench, server, key, found, fired=fired,
                                     needed_a_tap=found is not first, **{"pass": passed})

            run.case("fetch: %s" % rule, death)


def disk_full(run, bench, args, server):
    def once():
        bench.reset()
        number, key = _push(bench, server, "slow")
        bench.wait(lambda: server.fetches(key), 60, "the fetch to be asked for")
        pid = bench.pid()
        try:
            bench.shell("dd if=/dev/zero of=%s bs=4194304 2>/dev/null || true" % FILL, 600)
            free = bench.shell("df /data | tail -1").split()
            server.release()
            bench.sleep(20)
            same = bench.pid() == pid and bool(pid)
            crashes = bench.crashes()
            during = _received(bench)
        finally:
            bench.shell("rm -f %s" % FILL, 600)
        server.set_mode(key, "normal")
        first = _until_fetched(bench, 30)
        if not first["fetched"]:
            bench.next_start()
            first = _until_fetched(bench, 20)
        found = _ask_again(bench, first)
        passed = not crashes and len(found["fetched"]) == 1
        return _fetch_result(bench, server, key, found, free_1k_blocks=free[3] if len(free) > 3 else None,
                             process_stayed=same, crashes=crashes, fetched_while_full=len(during["fetched"]),
                             needed_a_tap=found is not first, **{"pass": passed})

    run.case("fetch: the result comes while the disk is full", once)


def _judge_send(bench, server, number, before):
    listing = bench.listing()
    sends = [s for s in listing.get("sends", ()) if s["msg"] == number]
    drafts = [d for d in listing.get("drafts", ()) if d["msg"] == number]
    requests = server.sends[before:]
    state = sends[0]["state"] if sends else ("DRAFT" if drafts else None)
    return {"requests": requests, "state": state, "sends": len(sends), "drafts": len(drafts),
            "rows_sent": sum(r["msg_box"] == "2" for r in _rows(bench))}


def _right_send(found):
    handed = len(found["requests"])
    allowed = ("SENT", "DELIVERED", "UNKNOWN", "SENDING") if handed else ("FAILED", "UNKNOWN", "DRAFT", None)
    return handed <= 1 and found["state"] in allowed and min(found["sends"], 1) + found["drafts"] == 1


def _picture(bench, number, people):
    to = ";".join(number_of(number + n) for n in range(people))
    return bench.ask_lab("msg-picture", seconds=60, to=to, text=text(number))


def _until_sent(bench, server, number, before, seconds=60):
    end = bench.clock() + seconds
    while True:
        found = _judge_send(bench, server, number, before)
        if found["state"] in DONE_SEND or bench.clock() >= end:
            return found
        bench.sleep(3)


def sending(run, bench, args, server):
    for people in (1, 3):

        def learn(people=people):
            bench.reset()
            bench.record()
            before = len(server.sends)
            number = bench.number(people)
            answer = _picture(bench, number, people) or {}
            found = _until_sent(bench, server, number, before)
            calls = bench.calls()
            bench.record(False)
            passed = found["requests"] == [people] and found["state"] in DONE_SEND and _right_send(found)
            return dict(found, answer=answer, calls=calls, **{"pass": passed})

        learnt = run.case("send to %d: learn" % people, learn)
        if people > 1:
            continue  # The steps are those of the send to one.
        steps = msgmarks.occurrences(learnt["calls"])
        for call, nth in [s for s in steps if s[0] == "PictureSendPort.send"] if args.trial else steps:
            for side in ("before", "after"):
                rule = "%s %s %d" % (side, call, nth)

                def death(rule=rule):
                    bench.reset()
                    before = len(server.sends)
                    number = bench.number()
                    bench.plan(rule)
                    _picture(bench, number, 1)
                    fired = bench.fired(30)
                    bench.sleep(8)
                    bench.next_start()
                    bench.sleep(5)
                    found = _judge_send(bench, server, number, before)
                    verdict = _right_send(found) if fired else (None if _right_send(found) else False)
                    return dict(found, fired=fired, **{"pass": verdict})

                run.case("send: %s" % rule, death)


def pictures(run, bench, args, server):
    bench.shell("svc data enable")
    # Some emulator SIMs say their network takes no picture messages, and the app then refuses to send one.
    root = "su 0 " if bench.rooted else ""
    bench.shell("%scmd phone cc set-value -p enabledMMS true >/dev/null 2>&1 || true" % root)
    fetching(run, bench, args, server)
    sending(run, bench, args, server)
    disk_full(run, bench, args, server)
