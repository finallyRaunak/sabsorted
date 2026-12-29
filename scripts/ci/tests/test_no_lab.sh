#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Tests for check-no-lab.sh. The APKs are small zip files made here, so no SDK is needed.
set -euo pipefail

script="$(cd "$(dirname "$0")/.." && pwd)/check-no-lab.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
failures=0

# <entry name> <text> <encoding>: an APK with a clean manifest and dex, plus that entry.
apk() {
    python3 - "$tmp/app.apk" "$1" "$2" "$3" <<'PY'
import sys
import zipfile

path, name, text, encoding = sys.argv[1:]
entries = {"AndroidManifest.xml": b"\x00com.itoolverse.sabsorted\x00", "classes.dex": b"dex\n\x00labels/label\x00"}
entries[name] = entries.get(name, b"") + b"\x01" + text.encode(encoding) + b"\x00"
with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as apk:
    for entry, data in entries.items():
        apk.writestr(entry, data)
PY
}

printf '%s\n' "# compiler: R8" "com.itoolverse.sabsorted.MainActivity -> com.itoolverse.sabsorted.MainActivity:" \
    "    1:2:void onCreate(android.os.Bundle):3:4 -> onCreate" "androidx.workflow.Step -> a.b:" > "$tmp/mapping.txt"
cp "$tmp/mapping.txt" "$tmp/clean.txt"

check() { # <name> <pass|fail> <text expected in the output>
    local got=pass out
    out="$(bash "$script" "$tmp/app.apk" "$tmp/mapping.txt" 2>&1)" || got=fail
    if [ "$got" != "$2" ] || [[ "$out" != *"$3"* ]]; then
        echo "FAIL: $1: wanted $2 with [$3], got $got: $out"
        failures=$((failures + 1))
    fi
}

apk assets/a.txt "nothing of interest" utf-8
check "clean APK" pass "No Lab code"

for text in Lcom/itoolverse/sabsorted/lab/LabLog\; com.itoolverse.sabsorted.lab.LabActivity lab_home_title \
    com/itoolverse/sabsorted/parser/fixtures/MadeUpSms com/google/crypto/tink/Aead org/bouncycastle/crypto/Digest \
    androidx/work/Worker androidx.work.impl.WorkDatabase androidx/navigation3/runtime/NavKey; do
    for entry in classes.dex AndroidManifest.xml resources.arsc; do
        for encoding in utf-8 utf-16-le; do
            apk "$entry" "$text" "$encoding"
            check "$text in $entry as $encoding" fail "$entry"
        done
    done
done

apk res/xml/lab_file_paths.xml "x" utf-8
check "entry name" fail "res/xml/lab_file_paths.xml"

apk META-INF/androidx.work_work-runtime.version "2.12.0" utf-8
check "library version file" fail "META-INF"

# R8 renames classes, so the APK says nothing; the mapping file still holds the original names.
apk assets/a.txt "nothing of interest" utf-8
for name in com.itoolverse.sabsorted.lab.LabLog com.itoolverse.sabsorted.parser.fixtures.MadeUpSms \
    com.google.crypto.tink.Aead org.bouncycastle.util.encoders.Hex androidx.work.Worker \
    androidx.navigation3.runtime.NavKey; do
    { cat "$tmp/clean.txt"; echo "$name -> a.c:"; } > "$tmp/mapping.txt"
    check "renamed $name" fail "$name"
    # A class that R8 inlined has no line of its own, only its methods under another class.
    { cat "$tmp/clean.txt"; echo "    1:1:void $name.run():5:5 -> onCreate"; } > "$tmp/mapping.txt"
    check "inlined $name" fail "$name"
done
: > "$tmp/mapping.txt"
check "empty mapping" fail "mapping"
echo "# compiler: R8" > "$tmp/mapping.txt"
check "mapping without a class" fail "no class"
rm "$tmp/mapping.txt"
check "missing mapping" fail "Mapping file not found"
if out="$(bash "$script" "$tmp/app.apk" 2>&1)" || [[ "$out" != *"Usage"* ]]; then
    echo "FAIL: the mapping file is required: $out"
    failures=$((failures + 1))
fi
cp "$tmp/clean.txt" "$tmp/mapping.txt"

rm "$tmp/app.apk"
check "missing APK" fail "APK not found"
echo "not a zip" > "$tmp/app.apk"
check "not an APK" fail "could not be read"
python3 -c 'import sys, zipfile; zipfile.ZipFile(sys.argv[1], "w").writestr("a.txt", "x")' "$tmp/app.apk"
check "an APK without code proves nothing" fail "no dex"

if [ "$failures" -ne 0 ]; then
    echo "$failures no-lab test(s) failed."
    exit 1
fi
echo "no-lab tests passed."
