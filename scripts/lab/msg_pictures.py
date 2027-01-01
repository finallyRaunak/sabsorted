#!/usr/bin/env python3
"""Picture messages against the lab's server: fetched, sent to one and to a group, ended at each step,
tried again, and fetched while the disk is full."""

import labkit
import mmsc
import msgjudge
import msgmarks
from msg_send import number_of, result_wait
from msgdevice import QUIET, SAMPLE_PARTS, text

FILL = "/data/local/tmp/msg-fill"
# Above this much free, in blocks of 1 KiB, the disk was not full.
FULL_BELOW = 10_240


def _rows(bench):
    return [row for row in bench.mms_rows() if int(row["_id"]) > bench.base[1]]


def _received(bench):
    rows = _rows(bench)
    fetched = [int(r["_id"]) for r in rows if r["m_type"] == "132" and r["msg_box"] == "1"]
    return {
        "waiting": [int(r["_id"]) for r in rows if r["m_type"] == "130"],
        "fetched": fetched,
        "whole": whole(bench, fetched),
    }


def whole(bench, ids):
    """Whether every row of `ids` has the sample's parts in full; None where that cannot be read."""
    found = [bench.parts_of(row) for row in ids]
    if None in found:
        return None
    return all(msgjudge.whole(parts, SAMPLE_PARTS) for parts in found)


def passed_if_whole(passed, found):
    if not passed or found["whole"] is False:
        return False
    return True if found["whole"] else None


def _until_fetched(bench, seconds):
    return msgmarks.settled(lambda: _received(bench), lambda f: bool(f["fetched"]) and not f["waiting"],
                            seconds, QUIET, bench.clock, bench.sleep)


def _push(bench, server, mode="normal"):
    number = bench.number()
    key = "p%d" % number
    server.add(key, mode, mmsc.sample_message(key)[0])
    bench.notice(number, server.url(key))
    return number, key


def _one_message(found):
    return len(found["fetched"]) <= 1 and len(found["waiting"]) <= 1 and bool(found["fetched"] or found["waiting"])


def _fetch_result(bench, server, key, found, **more):
    return dict(waiting=len(found["waiting"]), fetched=len(found["fetched"]), whole=found["whole"],
                fetches=server.fetches(key), **more)


def _ask_again(bench, found):
    """A person's tap on a picture that waits. A tap while Android is still fetching it does nothing, so that
    end is waited for. After a death while Android was asked, the app takes the fetch for lost in ten minutes."""
    bench.wait(lambda: all(d["state"] != "MMS_DOWNLOADING" for d in bench.listing()["downloads"]), 840,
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
        passed = len(found["fetched"]) == 1 and not found["waiting"] and "FetchedStore.moveToInbox" in calls
        passed = passed_if_whole(passed, found)
        return _fetch_result(bench, server, key, found, calls=calls, **{"pass": passed})

    learnt = run.case("fetch: learn", plain, always=True)

    def again():
        bench.reset()
        number, key = _push(bench, server, "status")
        bench.sleep(12)
        first = _received(bench)
        server.set_mode(key, "normal")
        found = _ask_again(bench, first)
        passed = len(first["waiting"]) == 1 and not first["fetched"] and len(found["fetched"]) == 1
        return _fetch_result(bench, server, key, found, waited=len(first["waiting"]),
                             **{"pass": passed_if_whole(passed, found)})

    run.case("fetch: the server refuses, then a tap", again)

    steps = msgmarks.occurrences(learnt["calls"])
    for call, nth in [s for s in steps if s[0] in ("FetchedStore.fill", "FetchedStore.moveToInbox")] if args.trial else steps:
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
                passed = passed_if_whole(passed, found)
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
        passed = passed_if_whole(not crashes and len(found["fetched"]) == 1, found)
        left = int(free[3]) if len(free) > 3 and free[3].isdigit() else None
        if passed and (left is None or left > FULL_BELOW):
            passed = None  # The disk was not full, so nothing was shown.
        return _fetch_result(bench, server, key, found, free_1k_blocks=left,
                             process_stayed=same, crashes=crashes, fetched_while_full=len(during["fetched"]),
                             needed_a_tap=found is not first, **{"pass": passed})

    run.case("fetch: the result comes while the disk is full", once)


def _judge_send(bench, server, number, before, people=1):
    listing = bench.listing()
    sends = [s for s in listing.get("sends", ()) if s["msg"] == number]
    drafts = [d for d in listing.get("drafts", ()) if d["msg"] == number]
    requests = server.sends[before:]
    state = sends[0]["state"] if sends else ("DRAFT" if drafts else None)
    content = [mmsc.carries(body, text(number), _people(number, people)) for body in server.bodies[before:]]
    return {"requests": requests, "content": content, "state": state, "sends": len(sends), "drafts": len(drafts),
            "result_wait": result_wait(listing),
            "rows_sent": sum(r["msg_box"] == "2" for r in _rows(bench))}


def _people(number, people):
    return [number_of(number + n) for n in range(people)]


def _picture(bench, number, people):
    to = ";".join(_people(number, people))
    return bench.ask_lab("msg-picture", seconds=60, to=to, text=text(number))


def _until_sent(bench, server, number, before, people, seconds=60):
    end = bench.clock() + seconds
    while True:
        found = _judge_send(bench, server, number, before, people)
        if found["state"] in msgjudge.SENT:
            bench.sleep(QUIET)
            return _judge_send(bench, server, number, before, people)
        if bench.clock() >= end:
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
            found = _until_sent(bench, server, number, before, people)
            calls = bench.calls()
            bench.record(False)
            passed = found["requests"] == [people] and found["state"] in msgjudge.SENT \
                and msgjudge.picture_send_right(found) is True and "PictureSendPort.send" in calls
            return dict(found, answer=answer, calls=calls, **{"pass": passed})

        learnt = run.case("send to %d: learn" % people, learn, always=True)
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
                    verdict = msgjudge.picture_send_right(found)
                    if not fired and verdict:
                        verdict = None
                    return dict(found, fired=fired, **{"pass": verdict})

                run.case("send: %s" % rule, death)


CARRIERS = "/data/user_de/0/com.android.providers.telephony/databases/telephony.db"


class AllowPictures:
    """Picture messages go to the server of these scripts and nowhere else, as long as this is entered: the
    emulator's own settings name the address of a real network."""

    def __init__(self, bench, server):
        self.bench, self.url, self.before = bench, server.send_url, {}

    def _ask(self, sql):
        # In the database itself: the shell's own way to change it takes no value with a colon in it.
        return self.bench.ask("su 0 sqlite3 %s \"%s\"" % (CARRIERS, sql))

    def _set(self, row, url):
        self._ask("update carriers set mmsc='%s' where _id=%s" % (url, row))

    def _now(self):
        found = self._ask("select _id, mmsc from carriers where current=1")
        return dict(line.split("|", 1) for line in found.split())

    def __enter__(self):
        if not self.bench.rooted:
            raise labkit.LabError("Where pictures are sent to can be set only as root")
        self.before = self._now()
        for row in self.before:
            self._set(row, self.url)
        now = self._now()
        if not now or set(now.values()) != {self.url}:
            raise labkit.LabError("Where pictures are sent to could not be set")
        self.bench.shell("svc data enable")
        # Some emulator SIMs say their network takes no picture messages, and the app then refuses to send one.
        self.bench.shell("su 0 cmd phone cc set-value -p enabledMMS true >/dev/null 2>&1 || true")
        return self

    def __exit__(self, *_):
        for row, url in self.before.items():
            self._set(row, url)


def pictures(run, bench, args, server):
    with AllowPictures(bench, server):
        fetching(run, bench, args, server)
        sending(run, bench, args, server)
        disk_full(run, bench, args, server)
