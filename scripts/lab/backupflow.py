#!/usr/bin/env python3
"""Proves backup, restore, removal and XML on a test emulator:

    backupflow.py <backup|restore|restore-empty|xml|removal|due> <serial>
    backupflow.py deaths <the same> <serial>
    backupflow.py proof <serial>        backup on 300 messages and 10 pictures, ended at five places

Needs the debug build of the foss variant (`:app:assembleFossDebug`), which is installed afresh. Takes an emulator
whose AVD name starts with "SabLab_" alone. Messages are counted from Android's store, never from the app's word.
Every message is made up.

Ends with 0 passed; 1 failed; 2 refused, stopped or nothing shown; 3 not built yet; 4 more to do (`deaths` only:
give the same command again). Only 0 is a pass.
"""

import argparse
import hashlib
import json
import sys
import tempfile
import types
from pathlib import Path

import bkp_deaths
import bkp_device
import bkp_flows
import bkp_proof
import labkit
from datamarks import Verdict
from messaging import stamp, where
from msgdevice import MsgDevice
from msgrun import Run, TimeUp

PASSED, FAILED, NOT_SHOWN, NOT_BUILT, MORE = range(5)
WORDS = {PASSED: "PASSED", FAILED: "FAILED", NOT_SHOWN: "NOT SHOWN", NOT_BUILT: "NOT BUILT", MORE: "MORE TO DO"}


def exit_code(states, complete):
    """`states`: True, False or None of each result."""
    if False in states:
        return FAILED
    if not complete:
        return MORE
    return PASSED if states and all(state is True for state in states) else NOT_SHOWN


def _finish(flow):
    """Tidies up. A failure of that is told, and takes no verdict's place."""
    try:
        flow.finish()
    except Exception as error:  # noqa: BLE001
        print("not tidied up: %s" % labkit.why(error))


def _plain(bench, name):
    flow = bkp_flows.FLOWS[name](bench)
    try:
        flow.start()
        bkp_device.need(bench, flow.lanes)
        result = flow.run()
        # Printed before tidying up, which may fail.
        print(json.dumps(result, separators=(",", ":")))
    finally:
        _finish(flow)
    return exit_code([result["pass"]], complete=True), ""


def _proof(bench, out):
    try:
        bkp_proof.prepare(bench)
        bkp_device.need(bench, ("backup",))
        result = bkp_proof.run(bench, out)
        # Printed before tidying up, which may fail.
        print(json.dumps(result, separators=(",", ":")))
    finally:
        _finish(types.SimpleNamespace(finish=lambda: bkp_proof.finish(bench)))
    return exit_code([result["pass"]], complete=True), ""


def _deaths(bench, name, out, seconds):
    flow = bkp_flows.FLOWS[name](bench)
    build = stamp()
    # A record for each build: that of a failed one is never written over.
    path = Path(out) / ("%s-api%s-%s.json" % (name, bench.device.api, hashlib.sha256(build.encode()).hexdigest()[:8]))
    run = Run(path, seconds, stamp=build)
    complete = False
    try:
        flow.start()
        bkp_device.need(bench, flow.lanes)
        learnt = run.case("calls of " + name, lambda: bkp_deaths.learn(flow), always=True)
        for when, call, nth in bkp_deaths.chosen(learnt["calls"], learnt["from"], learnt["to"], flow.musts):
            run.case("%s %s %d" % (when, call, nth), lambda: bkp_deaths.death(flow, when, call, nth))
        complete = True
    except TimeUp:
        pass
    finally:
        _finish(flow)
    code, note = exit_code([case["pass"] for case in run.cases.values()], complete), ""
    if run.raised:
        # A case that raised may have met a real fault, whatever it did when it was run again.
        code = NOT_SHOWN if code == PASSED else code
        note = " raised: " + ", ".join(sorted(run.raised))
    return code, "%s (%s)" % (note, path)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("words", nargs="+", metavar="[deaths] flow serial")
    parser.add_argument("--out", default=str(Path(tempfile.gettempdir()) / "sabsorted-backupflow"),
                        help="where the results of `deaths` are kept; a case found there is not done again")
    parser.add_argument("--seconds", type=int, default=60, help="no death is begun after this long")
    args = parser.parse_args(argv)
    deaths = args.words[0] == "deaths"
    words = args.words[1:] if deaths else args.words
    known = list(bkp_flows.FLOWS) + ([] if deaths else ["proof"])
    if len(words) != 2 or words[0] not in known:
        parser.error("[deaths] <%s> <serial>, or proof <serial>" % "|".join(bkp_flows.FLOWS))
    name, serial = words
    label = ("deaths " if deaths else "") + name
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(line_buffering=True)
    try:
        bench = MsgDevice(bkp_device.safe_device(serial), Verdict())
        if deaths:
            code, note = _deaths(bench, name, args.out, args.seconds)
        else:
            code, note = _proof(bench, args.out) if name == "proof" else _plain(bench, name)
    except bkp_device.NotBuilt as error:
        code, note = NOT_BUILT, ": %s" % error
    except Exception as error:  # noqa: BLE001 - only the type and our own words are printed.
        code, note = NOT_SHOWN, ": stopped, %s at %s" % (labkit.why(error), where(error))
    print("%s: %s%s" % (label, WORDS[code], note))
    return code


if __name__ == "__main__":
    sys.exit(main())
