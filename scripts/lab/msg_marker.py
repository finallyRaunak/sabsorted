#!/usr/bin/env python3
"""A made-up marker through every path, with errors forced, and then searched for where it must not be."""

import shlex

import mmsc
import msg_send
import msgmarks
import msgparse
from msg_pictures import _until_fetched
from msgdevice import PKG, SENDER

MARK = "zq7marker"
# Where the app keeps content on purpose.
OWN = ("databases/", "files/incoming_hold/")


def _receive(bench, number):
    bench.device.console("sms send %s%06d msg %06d made up %s" % (SENDER, number, number, MARK))


def _send(bench, number):
    return bench.ask_lab("msg-send", to=msg_send.number_of(number), text="msg %06d %s" % (number, MARK))


def _picture(bench, number):
    return bench.ask_lab("msg-picture", seconds=60, to=msg_send.number_of(number),
                         text="msg %06d %s" % (number, MARK))


def _files(bench):
    """The app's files that hold the marker or a made-up number."""
    script = "grep -rlE '%s|%s[0-9]{6}' . 2>/dev/null || true" % (MARK, SENDER.replace("+", "[+]"))
    return sorted(name[2:] for name in bench.ask_app("sh -c %s" % shlex.quote(script), 600).split())


def _search(bench):
    log = bench.shell("logcat -b all -v uid -d", 600)
    uid = bench.shell("stat -c %%u /data/data/%s 2>/dev/null || cmd package list packages -U %s" % (PKG, PKG)).strip()
    uid = uid.rsplit(":", 1)[-1]
    name = "u0_a%d" % (int(uid) - 10000) if uid.isdigit() else uid
    ours = [line for line in log.splitlines() if {uid, name} & set(line.split()[2:3])]
    jobs = bench.shell("dumpsys jobscheduler", 300)
    dump = bench.dump()
    tags = [post.tag for post in msgparse.enqueued(bench.events())] + list(msgparse.listed(dump))
    files = _files(bench)
    return {
        "log_lines_of_the_app": len(ours),
        "marker_in_log": sum(MARK in line for line in ours),
        "marker_in_others_log": sum(MARK in line for line in log.splitlines() if line not in ours),
        "number_in_app_log": sum(SENDER in line for line in ours),
        "marker_in_jobscheduler": MARK in jobs or SENDER in jobs,
        "marker_in_tags": any(MARK in tag or SENDER in tag for tag in tags),
        "marker_in_alert_text": MARK in dump,
        "files_outside": [f for f in files if not f.startswith(OWN)],
        "files_inside": [f for f in files if f.startswith(OWN)],
    }


def marker(run, bench, args, server):
    flows = {"receive": _receive, "send": _send, "picture": _picture}

    def paths():
        bench.reset()
        bench.shell("logcat -b all -c")
        bench.shell("logcat -G 16M")
        calls = []
        for name, flow in flows.items():
            bench.record()
            flow(bench, bench.number())
            bench.sleep(8)
            calls += bench.calls()
            bench.record(False)
        server.add("mk", "normal", mmsc.sample_message("mk")[0])
        bench.notice(bench.number(), server.url("mk"))
        _until_fetched(bench, 45)
        # Every part that was called is now made to fail once, under each flow that calls it.
        for call in sorted(set(calls)):
            bench.device.force_stop()
            bench.next_start()
            bench.kill()
            bench.plan("fail %s 1" % call)
            for flow in flows.values():
                flow(bench, bench.number())
                bench.sleep(3)
                if not bench.pid():
                    break
        # A send the radio is never asked for, and a picture the server will not give.
        msg_send.tap(bench, bench.number(), sub=msg_send.GONE_SIM)
        bench.databases("unreadable")
        _receive(bench, bench.number())
        bench.sleep(8)
        bench.databases("readable")
        bench.next_start()
        bench.sleep(5)
        number = bench.number()
        _receive(bench, number)
        bench.settle_on([number], 30)
        found = _search(bench)
        passed = not (found["marker_in_log"] or found["number_in_app_log"] or found["marker_in_jobscheduler"]
                      or found["marker_in_tags"] or found["files_outside"]) and found["marker_in_alert_text"] \
            and bool(found["files_inside"]) and found["log_lines_of_the_app"] > 0
        return dict(found, parts_failed=len(set(calls)), crashes=bench.crashes(), **{"pass": passed})

    bench.shell("svc data enable")
    run.case("marker through every path", paths)
