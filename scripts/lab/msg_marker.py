#!/usr/bin/env python3
"""A made-up marker through every path, with errors forced, and then searched for where it must not be."""

import shlex

import labkit
import mmsc
import msg_send
import msgjudge
import msgparse
from msg_pictures import _until_fetched, AllowPictures
from msgdevice import PKG, SENDER

MARK = "zq7marker"
OTHER_APPS = ("com.google.android.apps.messaging", "com.android.messaging")
# Where the app keeps content on purpose.
# The private files that docs/data-model.md says hold a message.
OWN = ("databases/", "files/incoming_hold/", "files/reserve", "files/open_replies", "files/mms/", "files/mms_send/")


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


def _app_ids(bench):
    """The app's user as the log may name it."""
    uid = bench.shell("stat -c %%u /data/data/%s 2>/dev/null || cmd package list packages -U %s" % (PKG, PKG)).strip()
    uid = uid.rsplit(":", 1)[-1]
    if not uid.isdigit():
        raise labkit.LabError("The app's user id could not be read")
    return {uid, "u0_a%d" % (int(uid) - 10000)}


def _log(bench, app, lines):
    """Adds what the logs hold of the marker and of a made-up number to `lines`, and the alerts' tags, and
    empties them, so that a round is searched before the next can push it out. The crash log is kept."""
    log = bench.shell("logcat -b all -v uid -d", 600)
    names = dict(line.split(None, 1) for line in bench.shell("ps -A -o PID,NAME").splitlines()[1:])
    lines["ours"] += sum(bool(app & set(line.split()[2:3])) for line in log.splitlines())
    for kind, marker_ in (("marker", MARK), ("number", SENDER)):
        lines[kind] += msgjudge.log_lines(log, marker_, app, names)
    lines["tags"] += [post.tag for post in msgparse.enqueued(bench.events())]
    bench.device.clear_log("-b main,system,events,radio", bench.sleep)


def _search(bench, lines):
    jobs = bench.shell("dumpsys jobscheduler", 300)
    dump = bench.dump()
    tags = lines["tags"] + list(msgparse.listed(dump))
    files = _files(bench)
    every = lines["marker"] + lines["number"]
    jobs_hold = MARK in jobs or SENDER in jobs
    tags_hold = any(MARK in tag or SENDER in tag for tag in tags)
    outside = [f for f in files if not f.startswith(OWN)]
    # A number is made up too, but it is not the marker: a line of another's that names one is only listed.
    leaked = msgjudge.log_verdict(lines["marker"])["leaked"] or any(line["ours"] for line in lines["number"])
    return {
        "log_lines_of_the_app": lines["ours"],
        # By process and tag alone, each once.
        "log_lines": sorted({(line["process"], line["tag"], line["ours"], line["not_ours"]) for line in every}),
        "marker_in_jobscheduler": jobs_hold,
        "marker_in_tags": tags_hold,
        "marker_in_alert_text": MARK in dump,
        "files_outside": outside,
        "files_inside": [f for f in files if f.startswith(OWN)],
        "unproven": bool(every),
        "leaked": leaked or jobs_hold or tags_hold or bool(outside),
    }


def _fresh(bench):
    """An empty world and empty logs: (the app's ids, what is to be found)."""
    bench.reset()
    app = _app_ids(bench)
    bench.shell("logcat -G 16M")
    bench.device.clear_log("-b main,system,events,radio", bench.sleep)
    return app, {"ours": 0, "marker": [], "number": [], "tags": []}


def marker(run, bench, args, server):
    flows = {"receive": _receive, "send": _send, "picture": _picture}

    def paths():
        """Every path with nothing forced to fail but what needs no hook."""
        app, lines = _fresh(bench)
        ran = {"calls": {}, "picture_requests": 0, "send_state": None, "fetched": 0}
        calls = []
        for name, flow in flows.items():
            bench.record()
            if bench.pid():
                bench.kill()  # The record is read at a process's start.
            before = len(server.sends)
            number = bench.number()
            flow(bench, number)
            bench.sleep(8)
            made = bench.calls()
            bench.record(False)
            ran["calls"][name] = len(made)
            calls += made
            if name == "send":
                states = [s["state"] for s in bench.listing().get("sends", ()) if s["msg"] == number]
                ran["send_state"] = states[0] if states else None
            if name == "picture":
                ran["picture_requests"] = len(server.sends) - before
            _log(bench, app, lines)
        server.add("mk", "normal", mmsc.sample_message("mk")[0])
        bench.notice(bench.number(), server.url("mk"))
        ran["fetched"] = len(_until_fetched(bench, 45)["fetched"])
        _log(bench, app, lines)
        # A send the radio is never asked for, and databases that cannot be read.
        msg_send.tap(bench, bench.number(), sub=msg_send.GONE_SIM)
        bench.databases("unreadable")
        _receive(bench, bench.number())
        bench.sleep(8)
        bench.databases("readable")
        bench.next_start()
        bench.sleep(5)
        number = bench.number()
        _receive(bench, number)
        bench.settle_on([number], 30, quiet=0)
        _log(bench, app, lines)
        found = _search(bench, lines)
        missing = msgjudge.paths_missing(ran)
        passed = msgjudge.marker(found, rule_met=not missing)
        # A search that cannot see what is there proves nothing.
        if passed and not (found["marker_in_alert_text"] and found["files_inside"] and found["log_lines_of_the_app"]):
            passed = False
        return dict(found, ran=ran, missing=missing, calls=calls, crashes=bench.crashes(), **{"pass": passed})

    # Another messages app reads every SMS too and logs it by itself. Off, no line but ours is left.
    for app in OTHER_APPS:
        bench.shell("pm disable-user --user 0 %s >/dev/null 2>&1 || true" % app)
    try:
        _marker(run, bench, server, flows, paths)
    finally:
        for app in OTHER_APPS:
            bench.shell("pm enable %s >/dev/null 2>&1 || true" % app)


def _marker(run, bench, server, flows, paths):
    with AllowPictures(bench, server):
        learnt = run.case("marker through every path", paths, always=True)
        # Every part that was called is made to fail once, under each flow that calls it.
        for call in sorted(set(learnt["calls"])):

            def failing(call=call):
                app, lines = _fresh(bench)
                bench.plan("fail %s 1" % call)
                for flow in flows.values():
                    flow(bench, bench.number())
                    bench.sleep(3)
                    if not bench.pid():
                        break
                met = bool(bench.done_rules())
                _log(bench, app, lines)
                found = _search(bench, lines)
                passed = msgjudge.marker(found, rule_met=met)
                if passed and not found["log_lines_of_the_app"]:
                    passed = False
                return dict(found, failure_met=met, crashes=bench.crashes(), **{"pass": passed})

            run.case("marker with %s failing" % call, failing)
