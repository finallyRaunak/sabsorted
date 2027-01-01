#!/usr/bin/env python3
"""A flow's work with the process ended at each call of the app's parts, before and after it. The parts' plan and
the record of calls are those of the messaging proofs (`files/lab/parts`).

After a death the app is started again. The store must at once hold nothing worse than before or after the work,
and once the work is asked for again, exactly what it is to hold."""

import bkp_device
import bkp_judge
import bkp_store
import labkit
import msgmarks

SETTLE_SECONDS = 60
BUSY = ("RUNNING", "WAITING")


def cases(calls):
    """[(when, call, nth)] to end the process at, from the calls of a clean run. Of a call made many times: the
    first, the second and the last."""
    counts = {}
    for call, nth in msgmarks.occurrences(calls):
        counts[call] = nth
    return [(when, call, nth) for call, count in sorted(counts.items())
            for nth in sorted({1, min(2, count), count}) for when in ("before", "after")]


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


def learn(flow):
    """The calls of the parts while the work of `flow` runs, unharmed."""
    bench = flow.bench
    flow.start()
    flow.setup()
    bench.record()
    bench.kill()  # The record is read at a process's start.
    if not flow.done(flow.act()):
        raise labkit.LabError("The work did not finish unharmed")
    calls = bench.calls()
    bench.record(False)
    return {"calls": calls, "pass": True if calls else None}


def death(flow, when, call, nth):
    bench = flow.bench
    flow.start()
    flow.setup()
    bench.plan("%s %s %d" % (when, call, nth))
    bench.kill()
    flow.act()
    met = bool(bench.fired())
    bench.as_app("rm -f files/lab/parts/plan")
    bench.next_start()
    _idle(bench)
    between = bkp_judge.judge_between(flow.before, flow.expected, bkp_store.read_store(bench))
    answer = flow.act()
    state = _idle(bench)
    final = bkp_judge.judge(flow.expected, bkp_store.read_store(bench))
    # A restore that was already done may answer that it added nothing: the store is what counts.
    finished = flow.done(answer) and not state.get("unverified")
    crashes = bench.crashes()
    bad = any(between.values()) or any(final.values()) or not finished or crashes
    return {"rule_met": met, "between": between, "final": final, "finished": finished, "crashes": crashes,
            "pass": False if bad else True if met else None}
