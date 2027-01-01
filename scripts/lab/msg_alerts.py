#!/usr/bin/env python3
"""The buttons of an alert from the shade, a swipe, the lock screen, and two alerts tapped."""

import re

import msg_send
import msgjudge
import msgparse
from msgdevice import PKG, SENDER, code_of

PIN = "1234"
LOOKS = 6


def _arrived(bench, code=False):
    number = bench.number()
    bench.sms(number, code=code)
    bench.settle_on([number], 30, quiet=0)
    bench.sleep(4)
    return number


def _title(number):
    return "%s%06d" % (SENDER, number)


def _title_on(nodes, number):
    return next((n for n in nodes if _title(number) in n.text), None)


def _expanded(bench, number, *labels):
    """The shade open with the alert of `number` wide enough to show its buttons. A busy emulator draws late, and
    a drag made too soon does nothing, so it looks again; a button that is not there stays not there."""
    wanted = {label.lower() for label in labels}
    bench.shade()
    for _ in range(LOOKS):
        nodes = bench.screen()
        if any(n.text.lower() in wanted for n in nodes):
            return True
        title = _title_on(nodes, number)
        if title is None:
            bench.shade()
            continue
        bench.shell("input swipe %d %d %d %d 300" % (title.x, title.y, title.x, title.y + 500))
        bench.sleep(1.5)
    return False


def _copy(bench):
    bench.reset()
    number = _arrived(bench, code=True)
    code = "%06d" % code_of(number)
    labels = ("Copy " + code, "Copy code")
    _expanded(bench, number, *labels)
    tapped = bench.tap_on(*labels)
    bench.sleep(2)
    bench.shade(False)
    # Pasted into a search box of the system, the only place the shell can read a clipboard back from.
    bench.shell("am start -a android.settings.APP_SEARCH_SETTINGS >/dev/null 2>&1 || "
                "am start -a android.intent.action.WEB_SEARCH >/dev/null 2>&1 || true")
    bench.sleep(3)
    bench.shell("input keyevent 279")
    bench.sleep(2)
    pasted = any(code in node.text for node in bench.screen())
    bench.shell("input keyevent 4; input keyevent 4; input keyevent 3")
    return {"button_tapped": tapped, "code_pasted": pasted, "crashes": bench.crashes(),
            "pass": False if not tapped or bench.crashes() else (True if pasted else None)}


def _reply(bench):
    bench.reset()
    number = _arrived(bench)
    msg_send.clear_radio(bench)
    labels = ("Reply", "Reply, SIM 1", "Reply, SIM 2")
    _expanded(bench, number, *labels)
    tapped = bench.tap_on(*labels)
    bench.sleep(1.5)
    answer = bench.number()
    bench.shell("input text 'msg%%s%06d%%sreply'" % answer)
    bench.sleep(1)
    sent = tapped and bench.tap_on("Send")
    bench.sleep(8)
    bench.shade(False)
    rows = bench.rows_of(answer)
    radio, own = msg_send.radio(bench)
    return {"button_tapped": tapped, "send_tapped": sent, "radio": radio, "radio_own": own, "rows": len(rows),
            "boxes": [int(r["type"]) for r in rows], "crashes": bench.crashes(),
            "pass": None if msgjudge.counts_differ((radio, own))
            else bool(sent) and radio == 1 and len(rows) == 1 and not bench.crashes()}


def _mark_read(bench):
    bench.reset()
    number = _arrived(bench)
    _expanded(bench, number, "Mark read")
    tapped = bench.tap_on("Mark read")
    bench.sleep(3)
    bench.shade(False)
    rows = bench.rows_of(number)
    read = [r["read"] for r in rows]
    left = bench.alert_of(number)
    return {"button_tapped": tapped, "read": read, "alerts_left": len(left),
            "pass": tapped and read == ["1"] and not left}


def _swipe(bench):
    bench.reset()
    number = _arrived(bench)
    title, was_away = None, False
    for _ in range(LOOKS):
        bench.shade()
        title = _title_on(bench.screen(), number) or title
        if title:
            bench.shell("input swipe %d %d %d %d 120" % (100, title.y, 1070, title.y))
            # Once it was away it is not swiped again: one that comes back is a fault.
            was_away = any(not bench.alert_of(number) for _ in range(3))
            if was_away:
                break
    bench.sleep(3)
    bench.shade(False)
    gone = not bench.alert_of(number)
    bench.kill()
    bench.next_start()
    bench.sleep(5)
    back = bool(bench.alert_of(number))
    rows = bench.rows_of(number)
    return {"found": bool(title), "gone": gone, "came_back": back, "read": [r["read"] for r in rows],
            "pass": bool(title) and gone and not back and [r["read"] for r in rows] == ["0"]}


def _locked(bench):
    """A locked phone with a screen lock: what the lock screen shows, and what the alert says after."""
    bench.reset()
    bench.shell("locksettings set-pin %s" % PIN)
    try:
        bench.next_start()
        bench.shell("input keyevent 223")
        bench.sleep(3)
        number = bench.number()
        bench.sms(number)
        bench.settle_on([number], 30, quiet=0)
        bench.sleep(3)
        hidden_text = bool(bench.alert_of(number))
        bench.wake()
        bench.sleep(2)
        screen = bench.screen()
        shown = any("msg %06d" % number in n.text for n in screen)
        # A screen that could not be read, or that shows no alert, shows no text either.
        sender = any(_title(number) in n.text for n in screen)
        process = bool(bench.pid())
        bench.shell("input keyevent 82; input swipe 500 1500 500 300 200")
        bench.sleep(1.5)
        bench.shell("input text %s; input keyevent 66" % PIN)
        bench.sleep(6)
        named = bool(bench.alert_of(number))
    finally:
        bench.shell("locksettings clear --old %s" % PIN)
        bench.shell("input keyevent 3")
    return {"text_on_lock_screen": shown, "text_in_alert_while_locked": hidden_text,
            "sender_on_lock_screen": sender, "process_alive": process, "text_after_unlock": named,
            "pass": False if shown or not named else (True if sender else None)}


def _two_taps(bench):
    bench.reset()
    numbers = [_arrived(bench), _arrived(bench)]
    tapped = []
    for number in numbers:
        bench.shade()
        tapped.append(bench.tap_on(_title(number)))
        bench.sleep(3)
        bench.shell("input keyevent 3")
        bench.sleep(1)
    activities = bench.shell("dumpsys activity activities")
    screens = len(set(re.findall(r"Hist +#\d+: ActivityRecord\{(\w+) u0 %s/\.MainActivity\b" % PKG, activities)))
    return {"tapped": tapped, "main_screens": screens, "pass": all(tapped) and screens == 1}


def alerts(run, bench, args, server):
    cases = {"copy the code": _copy, "reply from the shade": _reply, "mark read": _mark_read, "swipe": _swipe,
             "locked phone, then unlocked": _locked, "two alerts tapped": _two_taps}
    for name, case in cases.items():
        run.case(name, lambda case=case: case(bench))
