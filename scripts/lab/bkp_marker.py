#!/usr/bin/env python3
"""The made-up marker of a flow's messages, searched for where it must never be: the log, the job data, the names
of files, and files outside the app's databases and the backup. The log and the app's user are read as the
messaging proof does."""

import shlex

import msg_marker
import msgjudge
from msg_marker import MARK, OWN
from msgdevice import PKG, SENDER

# The passphrase the Lab's commands set, never sent from here: finding it anywhere is a leak too.
PASSPHRASE = "zq7marker made up passphrase"
FOLDER = "files/lab/backupflow"
# The XML file a flow writes. It is not encrypted, and is the one place outside that may hold a text.
EXPORT = FOLDER + "/export.xml"
BACKUPS = "/sdcard/Documents/SabSorted"
# The marker, and the made-up numbers the flows write.
PATTERN = "%s|[+]15550[0-9]{6}|[+]447700900[0-9]{3}" % MARK


def start(bench):
    """Empties the logs. Returns (the app's ids, what is to be filled)."""
    bench.shell("logcat -G 16M")
    bench.device.clear_log("-b main,system,events,radio,crash", bench.sleep)
    return msg_marker._app_ids(bench), {"ours": 0, "marker": [], "number": [], "tags": []}


def _found(bench, script):
    return sorted(bench.ask("sh -c %s" % shlex.quote(script), 600).split())


def look(bench, app, lines):
    """What there is to judge. Takes the log, and empties it."""
    msg_marker._log(bench, app, lines)
    inside = "grep -rlE '%s' . 2>/dev/null || true" % PATTERN
    named = "find . -name '*%s*' 2>/dev/null || true" % MARK
    as_app = "run-as %s sh -c %%s" % PKG
    files = bench.ask(as_app % shlex.quote(inside), 600).split()
    names = bench.ask(as_app % shlex.quote(named), 600).split()
    root = "su 0 " if bench.rooted else ""
    # The shared storage, and the app's own folder there. A backup that holds the marker was not encrypted.
    # A passphrase's hint is in a protected file's open header by design: a file that holds only that does not count.
    held = "|".join((MARK + "(-made-up-hint)?", PATTERN.split("|", 1)[1]))
    shared = _found(bench, root + "sh -c " + shlex.quote(
        "grep -rlE '%s' /sdcard/ 2>/dev/null | while read -r f; do grep -aoE '%s' \"$f\" | grep -qv made-up-hint "
        "&& echo \"$f\"; done; true" % (PATTERN, held)))
    shared_names = _found(bench, root + "find /sdcard/ -name '*%s*' 2>/dev/null || true" % MARK)
    # The passphrase may be nowhere, not even where a message may be.
    secret = "grep -rl '%s' . 2>/dev/null || true" % PASSPHRASE
    secret = bench.ask(as_app % shlex.quote(secret), 600).split()
    # WorkManager's database: searched with the other files, and told apart to show that it was there to search.
    work = bench.ask(as_app % shlex.quote("find . -name 'androidx.work.workdb*' 2>/dev/null || true"), 600).split()
    return {"log": lines["marker"] + [line for line in lines["number"] if line["ours"]],
            "jobs": bench.shell("dumpsys jobscheduler", 300),
            "files": [name.removeprefix("./") for name in files],
            "names": [name.removeprefix("./") for name in names] + shared_names,
            "shared": shared, "secret": secret, "work": work, "app_lines": lines["ours"]}


def judged(found):
    """`leaked`: it is where it must not be. `seen`: the search found it where it must be, and saw the app's own
    log lines; without that, finding nothing says nothing."""
    outside = [name for name in found["files"] if name != EXPORT and not name.startswith(OWN)]
    jobs = any(word in found["jobs"] for word in (MARK, SENDER, PASSPHRASE))
    log = msgjudge.log_verdict(found["log"])["leaked"]
    secret = found.get("secret", [])
    return {"leaked": bool(log or jobs or outside or found["names"] or found["shared"] or secret),
            "seen": any(name.startswith("databases/") for name in found["files"]) and bool(found["app_lines"]),
            "log": sorted({(line["process"], line["tag"]) for line in found["log"]}),
            "jobs_hold": jobs, "files_outside": len(outside), "named": len(found["names"]),
            "shared": len(found["shared"]), "secret": len(secret), "work_files": len(found.get("work", []))}
