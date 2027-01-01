#!/usr/bin/env python3
"""The device under a flow: which one is taken at all, and the debug build's `bkp-*` commands.

The commands return at once and work on; each answers with the file files/lab/backupflow/<command>.json."""

import json

import labkit

FOLDER = "files/lab/backupflow"
ABOUT_SECONDS = 15


class NotBuilt(Exception):
    """The build has no such command, or the lane behind it is not joined."""


def safe_device(serial, runner=labkit.run_adb):
    """The device, or Refused: `labkit.guard` takes an emulator whose AVD name starts with "SabLab_" alone, so
    never a phone and never Medium_Phone. A phone is sent nothing, and an emulator only asked its name.

    The name is asked again before every command, since a port can change hands while a flow runs."""

    def guarded(args, timeout=60):
        if list(args[2:4]) != ["emu", "avd"]:
            labkit.guard(serial, runner)
        return runner(args, timeout=timeout)

    return labkit.Device(serial, guarded)


def send(bench, name, /, **args):
    """Starts a command and returns at once."""
    bench.as_app("mkdir -p %s; rm -f %s/%s.json" % (FOLDER, FOLDER, name))
    # Which process is asked, where one is there already: no answer comes from one that takes its place.
    bench.asked = bench.pid()
    try:
        bench.device.command(name, **args)
    except labkit.LabError:
        pass  # A process ended by a kill point ends the broadcast too.


def wait_for(bench, name, seconds=60):
    """The answer of a command sent before, or None when the process ended or none came in time. A `failed`
    answer is given back too: the store is still to be judged."""
    end = bench.clock() + seconds
    while True:
        text = bench.app_file("%s/%s.json" % (FOLDER, name))
        if text.strip():
            try:
                found = json.loads(text)
            except ValueError:
                found = None  # Half written.
            if found is not None:
                return found
        pid = bench.pid()
        asked = getattr(bench, "asked", None)
        if bench.clock() >= end or not pid or (isinstance(asked, str) and asked and pid != asked):
            return None
        bench.sleep(0.5)


def ask(bench, name, /, seconds=60, **args):
    """A question, not a piece of work: a `failed` answer stops."""
    send(bench, name, **args)
    found = wait_for(bench, name, seconds)
    if found and found.get("failed"):
        raise labkit.LabError("%s failed: %s" % (name, found.get("thrown", "?")))
    return found


def unknown_commands(bench):
    """How often the Lab's log says it was asked for a command it does not have."""
    return sum((e.area, e.step, e.value) == ("PROBE", "ERROR", 1) for e in bench.device.events())


def need(bench, lanes, ask=ask, unknown=unknown_commands):
    """Raises NotBuilt unless `bkp-about` says that every lane of `lanes` is joined."""
    before = unknown(bench)
    found = ask(bench, "bkp-about", seconds=ABOUT_SECONDS)
    if found is None:
        if unknown(bench) > before:
            raise NotBuilt("the build has no bkp commands")
        raise labkit.LabError("bkp-about gave no answer")
    missing = [lane for lane in lanes if not found.get(lane)]
    if missing:
        raise NotBuilt("not joined: " + ", ".join(missing))
