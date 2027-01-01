#!/usr/bin/env python3
"""A flow's work with the process ended at each call of the app's parts, before and after it. The parts' plan and
the record of calls are those of the messaging proofs (`files/lab/parts`).

Only a death between the sending of the work and its answer counts. The store is read right after it, before the
app is started again, and must hold nothing worse than before or after the work; once the app has recovered it is
read again, and once the work is asked for again it must hold exactly what it is to hold."""

import bkp_device
import bkp_judge
import bkp_store
import labkit
import msgmarks

SETTLE_SECONDS = 60
# For what the app does by itself after a start, so that it is not counted to the work.
START_SECONDS = 3
BUSY = ("RUNNING", "WAITING")


def cases(calls, start=0):
    """[(when, call, nth)] to end the process at. `calls`: those of a clean run's process, up to the work's
    answer; the first `start` of them were before the work was asked for. `nth` counts in the process, as the plan
    does. Of a call made often in the work: the first, the second and the last."""
    counts = {}
    for index, (call, nth) in enumerate(msgmarks.occurrences(calls)):
        if index >= start:
            counts.setdefault(call, []).append(nth)
    return [(when, call, nth) for call, found in sorted(counts.items())
            for nth in sorted({found[0], found[min(1, len(found) - 1)], found[-1]}) for when in ("before", "after")]


def _idle(bench):
    """Waits for the app to have nothing under way, and returns what it then says."""
    end = bench.clock() + SETTLE_SECONDS
    while True:
        state = bkp_device.ask(bench, "bkp-state", seconds=20)
        if state is not None and not any(state.get(work) in BUSY for work in ("restore", "removal", "backup")):
            return state
        if bench.clock() >= end:
            raise labkit.LabError("The app did not come to rest")
        bench.sleep(2)


def _rest(bench):
    """`_idle`, or None: what the store holds is judged all the same."""
    try:
        return _idle(bench)
    except labkit.LabError:
        return None


def _wake(bench):
    """A new process for the work, as a command starts one, with its start over."""
    bench.kill()  # The record and the plan are read at a process's start.
    bkp_device.ask(bench, "bkp-about", seconds=bkp_device.ABOUT_SECONDS)
    bench.sleep(START_SECONDS)


def learn(flow):
    """The calls of the parts in the process that does the work of `flow`, unharmed: `from` is where the work was
    asked for, `to` where it had answered."""
    bench = flow.bench
    flow.start()
    flow.setup()
    bench.clear_events()
    bench.record()
    _wake(bench)
    start = len(bench.calls())
    answer = flow.act()
    done = flow.done(answer)
    calls = bench.calls()
    bench.record(False)
    final = flow.findings()
    passed = done and not any(final.values())
    # The answer says how many calls there were when it was written; some may have come since.
    end = (answer or {}).get("calls", len(calls))
    return {"calls": calls, "from": start, "to": end, "finished": done, "final": final,
            "pass": False if not passed else True if calls[start:end] else None}


def death(flow, when, call, nth):
    bench = flow.bench
    flow.start()
    flow.setup()
    bench.device.clear_log("-b crash", bench.sleep)
    bench.clear_events()
    bench.plan("%s %s %d" % (when, call, nth))
    _wake(bench)
    early = bool(bench.done_rules())
    answer = None if early else flow.act()
    met = not early and answer is None and bool(bench.fired())
    bench.as_app("rm -f files/lab/parts/plan")
    # Before the app is started again: what recovery repairs was wrong all the same.
    dead = bkp_store.read_store(bench)
    at_death = bkp_judge.judge_between(flow.before, flow.expected, dead)
    bench.next_start()
    rested = _rest(bench) is not None
    now = bkp_store.read_store(bench)
    recovered = dict(bkp_judge.judge_between(flow.before, flow.expected, now, drafts=False),
                     unfinished=bkp_judge.unfinished(flow.before, now))
    again = flow.act()
    state = _rest(bench)
    after = bkp_store.read_store(bench)
    final = dict(bkp_judge.judge(flow.expected, after), unfinished=bkp_judge.unfinished(flow.before, after))
    alerts = flow.alerts(after)
    # A restore that was already done may answer that it added nothing: the store is what counts.
    finished = rested and state is not None and flow.done(again) and state.get("unverified") == 0
    failed = bool(answer and answer.get("failed"))
    crashes = bench.crashes()
    bad = failed or not finished or crashes or any(
        any(found.values()) for found in (at_death, recovered, final, alerts))
    # Allowed at the death, and told.
    return {"rule_met": met, "unfinished_at_death": bkp_judge.unfinished(flow.before, dead), "at_death": at_death, "recovered": recovered, "final": final, "alerts": alerts,
            "finished": finished, "crashes": crashes, "pass": False if bad else True if met else None}
