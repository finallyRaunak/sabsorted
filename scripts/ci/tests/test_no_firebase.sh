#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Tests for check-no-firebase.sh. A stand-in gradlew prints the reports.
set -euo pipefail

ci="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
failures=0

mkdir -p "$tmp/repo/scripts/ci"
cp "$ci/check-no-firebase.sh" "$tmp/repo/scripts/ci/" 2> /dev/null || true
# Prints the file named after the requested configuration, and fails if there is none.
cat > "$tmp/repo/gradlew" <<'FAKE'
#!/bin/sh
while [ $# -gt 0 ]; do
    [ "$1" = "--configuration" ] && name="$2"
    shift
done
cat "$(dirname "$0")/$name"
FAKE
chmod +x "$tmp/repo/gradlew"

good='+--- androidx.core:core-ktx:1.0.0
\--- com.google.dagger:hilt-android:2.0'

check() { # <name> <pass|fail> <debug report> <release report>
    local got=pass out
    printf '%s\n' "$3" > "$tmp/repo/fossDebugRuntimeClasspath"
    printf '%s\n' "$4" > "$tmp/repo/fossReleaseRuntimeClasspath"
    out="$(bash "$tmp/repo/scripts/ci/check-no-firebase.sh" 2>&1)" || got=fail
    if [ "$got" != "$2" ]; then
        echo "FAIL: $1: wanted $2, got $got: $out"
        failures=$((failures + 1))
    fi
}

check "clean" pass "$good" "$good"
for group in com.google.firebase com.google.android.gms com.google.android.play com.google.android.datatransport; do
    check "$group in debug" fail "$good
|    \\--- $group:thing:1.0" "$good"
    check "$group in release" fail "$good" "$good
+--- $group:thing:1.0"
done
check "empty debug report" fail "" "$good"
check "empty release report" fail "$good" "No dependencies"
check "unresolved dependency" fail "$good" "$good
+--- a.b:c:1.0 FAILED"

rm "$tmp/repo/fossReleaseRuntimeClasspath"
printf '%s\n' "$good" > "$tmp/repo/fossDebugRuntimeClasspath"
if bash "$tmp/repo/scripts/ci/check-no-firebase.sh" > /dev/null 2>&1; then
    echo "FAIL: a failing Gradle run passed."
    failures=$((failures + 1))
fi

if [ "$failures" -ne 0 ]; then
    echo "$failures no-Firebase test(s) failed."
    exit 1
fi
echo "no-Firebase tests passed."
