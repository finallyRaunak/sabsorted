#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Usage: check-permissions.sh <apk or merged manifest .xml> <allow-list> [<extra allow-list>...]
# Fails unless the permissions the APK or manifest asks for are exactly those in the allow-lists
# taken together (one per line, # starts a comment). An APK is read with aapt2 from ANDROID_HOME,
# else from the sdk.dir of local.properties.
set -euo pipefail

if [ "$#" -lt 2 ]; then
    echo "Usage: $0 <apk or manifest> <allow-list> [<extra allow-list>...]" >&2
    exit 2
fi
apk="$1"
shift
lists=("$@")
allow="${lists[*]}"
root="$(cd "$(dirname "$0")/../.." && pwd)"

die() {
    echo "::error::$1"
    exit 1
}

kind=APK
[[ "$apk" != *.xml ]] || kind=manifest
[ -f "$apk" ] || die "$kind not found: $apk"
for list in "${lists[@]}"; do
    [ -f "$list" ] || die "Allow-list not found: $list"
done

if [ "$kind" = manifest ]; then
    report="$(python3 - "$apk" <<'PY'
import sys
import xml.etree.ElementTree

manifest = xml.etree.ElementTree.parse(sys.argv[1]).getroot()
if manifest.tag != "manifest":
    sys.exit("not a manifest")
for element in manifest:
    if element.tag in ("uses-permission", "uses-permission-sdk-23"):
        print("%s: name='%s'" % (element.tag, element.attrib["{http://schemas.android.com/apk/res/android}name"]))
PY
)" || die "$apk could not be read"
else
    sdk="${ANDROID_HOME:-}"
    if [ -z "$sdk" ] && [ -f "$root/local.properties" ]; then
        sdk="$(sed -n 's/^sdk\.dir=//p' "$root/local.properties")"
    fi
    [ -n "$sdk" ] || die "Android SDK not found: set ANDROID_HOME or sdk.dir in local.properties."

    # The newest build-tools that are installed.
    aapt2="$(printf '%s\n' "$sdk"/build-tools/*/aapt2 | sort -V | tail -n 1)"
    [ -x "$aapt2" ] || die "aapt2 not found under $sdk/build-tools."

    report="$("$aapt2" dump permissions "$apk")" || die "aapt2 could not read $apk"
    grep -q '^package: ' <<< "$report" || die "aapt2 reported no package for $apk"
fi

found="$(sed -n "s/^uses-permission[a-z0-9-]*: name='\([^']*\)'.*/\1/p" <<< "$report" | LC_ALL=C sort -u)"
allowed="$(sed -e 's/#.*//' -e 's/[[:space:]]//g' -e '/^$/d' "${lists[@]}" | LC_ALL=C sort -u)"

extra="$(LC_ALL=C comm -23 <(printf '%s\n' "$found") <(printf '%s\n' "$allowed") | sed '/^$/d')"
missing="$(LC_ALL=C comm -13 <(printf '%s\n' "$found") <(printf '%s\n' "$allowed") | sed '/^$/d')"

for name in $extra; do
    echo "::error::Not allowed: $name (in the $kind, not in $allow)"
done
for name in $missing; do
    echo "::error::No longer present: $name (in $allow, not in the $kind)"
done
[ -z "$extra$missing" ] || exit 1
echo "Permission check passed: $apk matches $allow."
