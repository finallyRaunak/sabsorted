#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Usage: check-permissions.sh <apk> <allow-list>
# Fails unless the permissions the APK asks for are exactly those in the allow-list
# (one per line, # starts a comment). Uses aapt2 from ANDROID_HOME, else from the
# sdk.dir of local.properties.
set -euo pipefail

if [ "$#" -ne 2 ]; then
    echo "Usage: $0 <apk> <allow-list>" >&2
    exit 2
fi
apk="$1"
allow="$2"
root="$(cd "$(dirname "$0")/../.." && pwd)"

die() {
    echo "::error::$1"
    exit 1
}

[ -f "$apk" ] || die "APK not found: $apk"
[ -f "$allow" ] || die "Allow-list not found: $allow"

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

found="$(sed -n "s/^uses-permission[a-z0-9-]*: name='\([^']*\)'.*/\1/p" <<< "$report" | LC_ALL=C sort -u)"
allowed="$(sed -e 's/#.*//' -e 's/[[:space:]]//g' -e '/^$/d' "$allow" | LC_ALL=C sort -u)"

extra="$(LC_ALL=C comm -23 <(printf '%s\n' "$found") <(printf '%s\n' "$allowed") | sed '/^$/d')"
missing="$(LC_ALL=C comm -13 <(printf '%s\n' "$found") <(printf '%s\n' "$allowed") | sed '/^$/d')"

for name in $extra; do
    echo "::error::Not allowed: $name (in the APK, not in $allow)"
done
for name in $missing; do
    echo "::error::No longer present: $name (in $allow, not in the APK)"
done
[ -z "$extra$missing" ] || exit 1
echo "Permission check passed: $apk matches $allow."
