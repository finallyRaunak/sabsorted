#!/usr/bin/env python3
"""Proves receiving, sending and alerts on a test emulator: `messaging.py <proof> <serial>`.

Needs the debug build of the foss variant (`:app:assembleFossDebug`), which the first run of a proof
installs afresh. A run takes about a minute; give the same command until it says complete.
Every message is made up and numbered, so that a lost, a doubled and a silent one are counted from
Android's store, the held files and the event log, never from the app's word alone.
"""

import argparse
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
from msgdevice import MsgDevice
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
                      for f in reversed(traceback.extract_tb(error.__traceback__)[-4:]))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("proof", choices=list(PROOFS))
    parser.add_argument("serial")
    parser.add_argument("--out", default=str(Path(tempfile.gettempdir()) / "sabsorted-messaging"),
                        help="where the results are kept; a case found there is not done again")
    parser.add_argument("--seconds", type=int, default=60, help="no case is begun after this long")
    parser.add_argument("--flows", nargs="+", help="only these flows of a proof that has flows")
    parser.add_argument("--trial", action="store_true", help="small sizes, to try the proof itself")
    args = parser.parse_args(argv)
    sys.stdout.reconfigure(line_buffering=True)
    server = mmsc.Mmsc(slow_seconds=25).start()
    try:
        device = labkit.Device(args.serial)
        bench = MsgDevice(device, Verdict())
        path = Path(args.out) / ("%s-api%s%s.json" % (args.proof, device.api, "-trial" if args.trial else ""))
        begun = path.exists()
        run = Run(path, args.seconds)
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
        line, code = run.summary(complete)
    except Exception as error:  # noqa: BLE001 - only the type and our own words are printed.
        print("STOPPED %s: %s at %s" % (args.proof, labkit.why(error), where(error)))
        return 2
    finally:
        server.stop()
    print("%s: %s (%s)" % (args.proof, line, path))
    return code


if __name__ == "__main__":
    sys.exit(main())
