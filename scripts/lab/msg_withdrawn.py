#!/usr/bin/env python3
"""The role and the permissions taken away during a message, a send and a download, and given back."""

import mmsc
import msg_send
import msgparse
from msg_pictures import _received, _until_fetched
from msgdevice import PKG

# What the shade says when another app is the SMS app: the tag of that alert.
WARNING = "ROLE_LOST"


def _take(bench, what):
    if what == "role":
        bench.give_role("")
    elif what == "sms permission":
        for name in ("SEND_SMS", "RECEIVE_SMS", "READ_SMS"):
            bench.shell("pm revoke %s android.permission.%s" % (PKG, name))
    elif bench.api >= 33:
        bench.shell("pm revoke %s android.permission.POST_NOTIFICATIONS" % PKG)
    else:
        bench.shell("appops set %s POST_NOTIFICATION ignore" % PKG)


def _give_back(bench):
    bench.shell("appops set %s POST_NOTIFICATION allow" % PKG)
    bench.grant()
    bench.give_role(PKG)


def _goes_on(bench):
    """A new message after all is given back: stored once and alerted."""
    number = bench.number()
    bench.sms(number)
    found = bench.settle_on([number], 45)
    return not (found["lost"] or found["doubled"] or found["silent"])


def _warned(bench):
    return any(tag.startswith(WARNING) for tag in bench.alerts())


def _case(bench, what, flow, server):
    bench.reset()
    bench.open_lab()
    bench.leave_app()
    number = bench.number()
    msg_send.clear_radio(bench)
    result = {}
    try:
        if flow == "message":
            _take(bench, what)
            bench.sms(number)
            bench.sleep(8)
            result["rows_while_away"] = len(bench.rows_of(number))
        elif flow == "send":
            _take(bench, what)
            answer = msg_send.tap(bench, number) or {}
            bench.sleep(5)
            result.update(end=answer.get("end") or answer.get("thrown"), radio=msg_send.radio(bench),
                          rows_while_away=len(bench.rows_of(number)))
        else:
            key = "w%d" % number
            server.add(key, "slow", mmsc.sample_message(key)[0])
            bench.notice(number, server.url(key))
            bench.wait(lambda: server.fetches(key), 60, "the fetch to be asked for")
            _take(bench, what)
            server.release()
            bench.sleep(10)
            found = _received(bench)
            result.update(waiting=len(found["waiting"]), fetched=len(found["fetched"]))
        result["crashes"] = bench.crashes()
    finally:
        _give_back(bench)
    bench.next_start()
    if flow == "download":
        found = _until_fetched(bench, 20)
        if found["waiting"] and not found["fetched"]:
            bench.ask_lab("msg-fetch", id=found["waiting"][0])
            found = _until_fetched(bench, 45)
        result["fetched_after"] = len(found["fetched"])
    else:
        result["rows_after"] = len(bench.rows_of(number))
    result["goes_on"] = _goes_on(bench)
    result["crashes"] = max(result["crashes"], bench.crashes())
    passed = not result["crashes"] and result["goes_on"]
    if flow == "message":
        # Without the role or the permission the row is another's or nobody's, but never two.
        passed = passed and result["rows_after"] <= 1
    elif flow == "send":
        passed = passed and result["radio"] <= 1
        if what == "role":
            passed = passed and result["rows_while_away"] == 0
    else:
        passed = passed and result["fetched_after"] == 1
    return dict(result, **{"pass": passed})


def _another_app_has_the_message(bench):
    """While another app is the SMS app the message is that app's alone: no insert, no held file and no alert
    of ours. After the role is back it is still one row."""
    bench.reset()
    bench.record()
    bench.open_lab()
    bench.leave_app()
    number = bench.number()
    try:
        bench.give_role("")
        bench.sleep(5)
        bench.clear_events()
        bench.sms(number)
        bench.sleep(10)
        calls = bench.calls()
        away = {
            "rows_while_away": len(bench.rows_of(number)),
            "inserts": calls.count("ReceiveStore.insert"),
            "held": len(bench.held_files()),
            "holds": calls.count("HeldFiles.hold"),
            "alerts_of_the_message": len(bench.alert_of(number))
            + sum(p.tag.startswith(("SMS:", "HELD:", "LAST:")) for p in msgparse.enqueued(bench.events())),
        }
    finally:
        _give_back(bench)
    bench.sleep(8)
    bench.next_start()
    bench.sleep(5)
    bench.record(False)
    after = len(bench.rows_of(number))
    passed = away["rows_while_away"] == 1 and not (away["inserts"] or away["held"] or away["holds"]
                                                  or away["alerts_of_the_message"]) and after == 1
    return dict(away, rows_after=after, crashes=bench.crashes(), **{"pass": passed})


def withdrawn(run, bench, args, server):
    bench.shell("svc data enable")
    for attempt in (1, 2):
        run.case("another app is the SMS app: its message stays its own %d" % attempt,
                 lambda: _another_app_has_the_message(bench))
    for what in ("role", "sms permission", "notification permission"):
        for flow in ("message", "send", "download"):
            run.case("%s taken during a %s" % (what, flow),
                     lambda what=what, flow=flow: _case(bench, what, flow, server))

    def away_and_back():
        bench.reset()
        bench.open_lab()
        bench.leave_app()
        bench.shell("logcat -b all -c")
        bench.give_role("")
        try:
            bench.sleep(8)
            warned = _warned(bench)
        finally:
            bench.give_role(PKG)
        bench.sleep(8)
        still = _warned(bench)
        log = bench.shell("logcat -b all -d", 300)
        denials = sum("not exported" in line and PKG in line for line in log.splitlines())
        return {"warning_came": warned, "warning_left": still, "not_exported_denials": denials,
                "pass": warned and not still and not denials}

    run.case("the SMS app changed away and back", away_and_back)

    def stray():
        """An explicit intent with no action to the receiver of system events, twice within a minute. adb
        cannot put an extra of a class of its own on an intent, so that half is not tried."""
        bench.reset()
        bench.open_app()
        bench.sleep(3)
        bench.leave_app()
        pid = bench.pid()
        ends = bench.app_file_sum("files/ends")
        root = "su 0 " if bench.rooted else ""
        for _ in range(2):
            bench.shell("%sam broadcast -n %s/.messaging.receive.SystemReceiver" % (root, PKG))
            bench.sleep(5)
        stayed = bool(pid) and bench.pid() == pid
        unchanged = bench.app_file_sum("files/ends") == ends
        crashes = bench.crashes()
        return {"process_stayed": stayed, "end_record_unchanged": unchanged, "crashes": crashes,
                "pass": stayed and unchanged and not crashes and _goes_on(bench)}

    run.case("a stray intent to the receiver of system events, twice", stray)
