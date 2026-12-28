#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Tests for check-permissions.sh. A stand-in aapt2 prints the report, so no APK or SDK is needed.
set -euo pipefail

ci="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
failures=0

# A copy of the script in its own tree, so that its local.properties fallback can be tested.
mkdir -p "$tmp/repo/scripts/ci" "$tmp/sdk/build-tools/9.0.0" "$tmp/sdk/build-tools/36.0.0"
cp "$ci/check-permissions.sh" "$tmp/repo/scripts/ci/" 2> /dev/null || true
printf '#!/bin/sh\nexit 9\n' > "$tmp/sdk/build-tools/9.0.0/aapt2"
printf '#!/bin/sh\ncat "%s"\n' "$tmp/report" > "$tmp/sdk/build-tools/36.0.0/aapt2"
chmod +x "$tmp"/sdk/build-tools/*/aapt2
touch "$tmp/app.apk"

report() {
    printf '%s\n' "package: com.example.app" "$@" > "$tmp/report"
}

check() { # <name> <pass|fail> <text expected in the output> <allow-list line>...
    local name="$1" want="$2" text="$3" got=pass out
    shift 3
    printf '%s\n' "$@" > "$tmp/allow.txt"
    out="$(ANDROID_HOME="$tmp/sdk" bash "$tmp/repo/scripts/ci/check-permissions.sh" \
        "$tmp/app.apk" "$tmp/allow.txt" 2>&1)" || got=fail
    if [ "$got" != "$want" ] || [[ "$out" != *"$text"* ]]; then
        echo "FAIL: $name: wanted $want with [$text], got $got: $out"
        failures=$((failures + 1))
    fi
}

report "uses-permission: name='a.ONE'" "uses-permission: name='a.TWO' maxSdkVersion='30'" "permission: a.DECLARED"
check "same set" pass "passed" a.ONE a.TWO
check "comments, blanks and spaces" pass "passed" "# heading" "" "  a.TWO  # why" $'a.ONE\r'
check "extra permission" fail "Not allowed: a.TWO" a.ONE
check "missing permission" fail "No longer present: a.THREE" a.ONE a.TWO a.THREE
check "name is matched whole" fail "Not allowed: a.ONE" a.ONE.MORE a.TWO

report "uses-permission-sdk-23: name='a.LATE'"
check "sdk-23 permission counts" fail "Not allowed: a.LATE" "# none"

report
check "no permissions" pass "passed" "# none"

echo "nothing useful" > "$tmp/report"
check "unreadable report" fail "no package" "# none"

# Further lists add to the first one: the union is allowed, and all of it is required.
report "uses-permission: name='a.ONE'" "uses-permission: name='a.TWO'"
printf 'a.ONE\n' > "$tmp/allow.txt"
union() { # <name> <pass|fail> <text expected in the output> <extra-list line>...
    local name="$1" want="$2" text="$3" got=pass out
    shift 3
    printf '%s\n' "$@" > "$tmp/extra.txt"
    out="$(ANDROID_HOME="$tmp/sdk" bash "$tmp/repo/scripts/ci/check-permissions.sh" \
        "$tmp/app.apk" "$tmp/allow.txt" "$tmp/extra.txt" 2>&1)" || got=fail
    if [ "$got" != "$want" ] || [[ "$out" != *"$text"* ]]; then
        echo "FAIL: $name: wanted $want with [$text], got $got: $out"
        failures=$((failures + 1))
    fi
}
union "union of two lists" pass "passed" a.TWO
union "a name in both lists" pass "passed" a.ONE a.TWO
union "missing from the second list" fail "No longer present: a.THREE" a.TWO a.THREE
union "in neither list" fail "Not allowed: a.TWO" "# none"
rm "$tmp/extra.txt"
if out="$(ANDROID_HOME="$tmp/sdk" bash "$tmp/repo/scripts/ci/check-permissions.sh" \
    "$tmp/app.apk" "$tmp/allow.txt" "$tmp/extra.txt" 2>&1)" || [[ "$out" != *"Allow-list not found"* ]]; then
    echo "FAIL: missing second list: $out"
    failures=$((failures + 1))
fi

report "uses-permission: name='a.ONE'"
rm "$tmp/app.apk"
check "missing APK" fail "APK not found" a.ONE
touch "$tmp/app.apk"

# A good-looking report does not count when aapt2 itself fails.
mkdir -p "$tmp/sdk/build-tools/99.0.0"
printf '#!/bin/sh\ncat "%s"\nexit 1\n' "$tmp/report" > "$tmp/sdk/build-tools/99.0.0/aapt2"
chmod +x "$tmp/sdk/build-tools/99.0.0/aapt2"
check "failing aapt2" fail "aapt2 could not read" a.ONE
rm -r "$tmp/sdk/build-tools/99.0.0"

# Without ANDROID_HOME the SDK comes from local.properties.
printf 'sdk.dir=%s\n' "$tmp/sdk" > "$tmp/repo/local.properties"
printf 'a.ONE\n' > "$tmp/allow.txt"
if ! out="$(env -u ANDROID_HOME bash "$tmp/repo/scripts/ci/check-permissions.sh" "$tmp/app.apk" "$tmp/allow.txt" 2>&1)"; then
    echo "FAIL: local.properties: $out"
    failures=$((failures + 1))
fi

# A merged manifest is read as it is, without aapt2 or an SDK.
manifest() { # <element line>...
    printf '%s\n' '<?xml version="1.0" encoding="utf-8"?>' \
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.example.app">' \
        "$@" '</manifest>' > "$tmp/AndroidManifest.xml"
}
xml() { # <name> <pass|fail> <text expected in the output> <allow-list line>...
    local name="$1" want="$2" text="$3" got=pass out
    shift 3
    printf '%s\n' "$@" > "$tmp/allow.txt"
    out="$(env -u ANDROID_HOME bash "$tmp/repo/scripts/ci/check-permissions.sh" \
        "$tmp/AndroidManifest.xml" "$tmp/allow.txt" 2>&1)" || got=fail
    if [ "$got" != "$want" ] || [[ "$out" != *"$text"* ]]; then
        echo "FAIL: $name: wanted $want with [$text], got $got: $out"
        failures=$((failures + 1))
    fi
}
rm "$tmp/repo/local.properties"
manifest '<uses-permission android:name="a.ONE" />' \
    '<uses-permission
        android:maxSdkVersion="30"
        android:name="a.TWO" />' \
    '<uses-permission-sdk-23 android:name="a.LATE" />' '<permission android:name="a.DECLARED" />'
xml "manifest: same set" pass "passed" a.ONE a.TWO a.LATE
xml "manifest: extra permission" fail "Not allowed: a.TWO" a.ONE a.LATE
xml "manifest: missing permission" fail "No longer present: a.THREE" a.ONE a.TWO a.LATE a.THREE
manifest '<!-- <uses-permission android:name="a.COMMENT" /> -->'
xml "manifest: a comment is no permission" pass "passed" "# none"
echo "nothing useful" > "$tmp/AndroidManifest.xml"
xml "manifest: unreadable" fail "could not be read" "# none"
printf '<other />\n' > "$tmp/AndroidManifest.xml"
xml "manifest: not a manifest" fail "could not be read" "# none"

if [ "$failures" -ne 0 ]; then
    echo "$failures permission test(s) failed."
    exit 1
fi
echo "permission tests passed."
