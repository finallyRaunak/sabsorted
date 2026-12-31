#!/usr/bin/env python3
"""Proves receiving, sending and alerts on a test emulator: `messaging.py <proof> <serial>`.

Needs the debug build of the foss variant (`:app:assembleFossDebug`), which the first run of a proof
installs afresh. A run takes about a minute (`--seconds`); give the same command until it says complete. With `--part`
or `--flows` it ends with 4 and "the part asked is done"; only a run without them can say complete.
Every message is made up and numbered, so that a lost, a doubled and a silent one are counted from
Android's store, the held files and the event log, never from the app's word alone.
"""

import argparse
import hashlib
import sys
import tempfile
import traceback
from pathlib import Path

import labkit
import mmsc
from datamarks import Verdict
from msg_alerts import alerts
from msg_marker import marker
from msg_pictures import pictures
from msg_receive import burst, cold, receive_deaths
from msg_send import send_deaths, sims
from msg_withdrawn import withdrawn
from msgdevice import APK, MsgDevice
from msgrun import Run, TimeUp

PROOFS = {
    "receive-deaths": receive_deaths,
    "cold": cold,
    "burst": burst,
    "send-deaths": send_deaths,
    "sims": sims,
    "pictures": pictures,
    "withdrawn": withdrawn,
    "marker": marker,
    "alerts": alerts,
}


def where(error):
    """The lines of these scripts an error came through: no text of a command is in them."""
    return " < ".join("%s:%d" % (Path(f.filename).name, f.lineno)
                      for f in reversed(traceback.extract_tb(error.__traceback__)[-9:]))


def stamp():
    """The build and the scripts, so that results of others are never taken for these."""
    scripts = hashlib.sha256()
    for path in sorted(Path(__file__).resolve().parent.glob("*.py")):
        scripts.update(path.read_bytes())
    return "apk %s scripts %s" % (hashlib.sha256(Path(APK).read_bytes()).hexdigest()[:12], scripts.hexdigest()[:12])


def part(value):
    index, _, of = value.partition("/")
    if not (index.isdigit() and of.isdigit() and 1 <= int(index) <= int(of)):
        raise argparse.ArgumentTypeError("I/N, such as 1/4")
    return int(index), int(of)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("proof", choices=list(PROOFS))
    parser.add_argument("serial")
    parser.add_argument("--out", default=str(Path(tempfile.gettempdir()) / "sabsorted-messaging"),
                        help="where the results are kept; a case found there is not done again")
    parser.add_argument("--seconds", type=int, default=60, help="no case is begun after this long")
    parser.add_argument("--flows", nargs="+", help="only these flows of a proof that has flows")
    parser.add_argument("--part", type=part, help="I/N: only the I-th of every N cases; run all, then once without")
    parser.add_argument("--trial", action="store_true", help="small sizes, to try the proof itself")
    args = parser.parse_args(argv)
    sys.stdout.reconfigure(line_buffering=True)
    server = mmsc.Mmsc(slow_seconds=25).start()
    try:
        device = labkit.Device(args.serial)
        bench = MsgDevice(device, Verdict())
        path = Path(args.out) / ("%s-api%s%s.json" % (args.proof, device.api, "-trial" if args.trial else ""))
        run = Run(path, args.seconds, stamp=stamp(), part=args.part)
        begun = bool(run.cases)
        bench.prepare(fresh=not begun)
        complete = False
        try:
            PROOFS[args.proof](run, bench, args, server)
            complete = True
        except TimeUp:
            pass
        finally:
            if bench.base is not None:
                bench.remove_above(*bench.base)
            bench.finish()
        line, code = run.summary(complete, part=bool(args.part or args.flows))
    except Exception as error:  # noqa: BLE001 - only the type and our own words are printed.
        print("STOPPED %s: %s at %s" % (args.proof, labkit.why(error), where(error)))
        return 2
    finally:
        server.stop()
    print("%s: %s (%s)" % (args.proof, line, path))
    return code


if __name__ == "__main__":
    sys.exit(main())
