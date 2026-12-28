#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Usage: check-no-lab.sh <release apk> <R8 mapping file of that build>
# Fails when any entry of the APK (dex, manifest, resources or any other file) or its name
# mentions the debug-only Lab, the made-up test messages or a library that only the Lab uses.
# Text is looked for as UTF-8 and as UTF-16, which binary XML and resource tables may use.
# R8 renames classes, which the APK then no longer shows, so the original names in the mapping
# file are checked too: app/build/outputs/mapping/<variant>/mapping.txt
set -euo pipefail

if [ "$#" -ne 2 ]; then
    echo "Usage: $0 <apk> <mapping file>" >&2
    exit 2
fi
if [ ! -f "$1" ]; then
    echo "::error::APK not found: $1"
    exit 1
fi
if [ ! -s "$2" ]; then
    echo "::error::Mapping file not found or empty: $2"
    exit 1
fi

python3 - "$1" "$2" <<'PY'
import re
import sys
import zipfile

FORBIDDEN = [
    "sabsorted/lab",
    "sabsorted.lab",
    "lab_",
    "parser/fixtures",
    # Tink, Bouncy Castle, WorkManager and Navigation 3, as class and as package names.
    "com/google/crypto/tink",
    "com.google.crypto.tink",
    "org/bouncycastle",
    "org.bouncycastle",
    "androidx/work",
    "androidx.work",
    "androidx/navigation3",
    "androidx.navigation3",
]
NEEDLES = [(text, text.encode(encoding)) for text in FORBIDDEN for encoding in ("utf-8", "utf-16-le")]

# Packages of which no class may have gone into the build, whatever R8 named it.
PACKAGES = [
    "com.itoolverse.sabsorted.lab",
    "com.itoolverse.sabsorted.parser.fixtures",
    "com.google.crypto.tink",
    "org.bouncycastle",
    "androidx.work",
    "androidx.navigation3",
]
ORIGINAL = re.compile(r"(?<![\w.$])(?:%s)\.[\w$.]*" % "|".join(map(re.escape, PACKAGES)))

path, mapping = sys.argv[1:]
classes = 0
renamed = set()
try:
    with open(mapping, encoding="utf-8") as lines:
        for line in lines:
            if line.lstrip().startswith("#"):
                continue
            classes += not line.startswith(" ") and " -> " in line
            # Class lines and, for what R8 inlined, the member lines below them.
            renamed.update(name.rstrip(".") for name in ORIGINAL.findall(line))
except (OSError, UnicodeError) as error:
    sys.exit("::error::%s could not be read: %s" % (mapping, error))
if not classes:
    sys.exit("::error::%s lists no class, so it proves nothing." % mapping)

found = []
try:
    with zipfile.ZipFile(path) as apk:
        names = apk.namelist()
        for name in names:
            data = name.encode() + b"\x00" + apk.read(name)
            found += sorted({(name, text) for text, needle in NEEDLES if needle in data})
except (OSError, zipfile.BadZipFile) as error:
    sys.exit("::error::%s could not be read: %s" % (path, error))

# An APK without code or a manifest would pass for the wrong reason.
if "AndroidManifest.xml" not in names or not any(name.endswith(".dex") for name in names):
    sys.exit("::error::%s has no dex or no manifest." % path)

for name, text in found:
    print("::error::%s mentions %s" % (name, text))
for name in sorted(renamed):
    print("::error::%s holds %s" % (mapping, name))
if found or renamed:
    sys.exit("Lab code check failed: %s" % path)
print("No Lab code in %s (%d entries and %d mapped classes checked)." % (path, len(names), classes))
PY
