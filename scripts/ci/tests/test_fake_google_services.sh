#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Tests for write-fake-google-services.sh.
set -euo pipefail

script="$(cd "$(dirname "$0")/.." && pwd)/write-fake-google-services.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
failures=0

fail() {
    echo "FAIL: $1"
    failures=$((failures + 1))
}

refuses() { # <name> <argument>...
    local name="$1"
    shift
    if bash "$script" "$@" > /dev/null 2>&1; then
        fail "$name: passed"
    fi
}

out="$tmp/with space/google-services.json"
mkdir -p "$tmp/with space"
bash "$script" "$out" > /dev/null || fail "writing a new file failed"

# What the Gradle plugin reads, for the package of the app.
python3 -I - "$out" <<'PY' || fail "not the expected config"
import json, sys

with open(sys.argv[1], encoding="utf-8") as file:
    config = json.load(file)
assert config["project_info"]["project_number"].isdigit()
assert "fake" in config["project_info"]["project_id"]
(client,) = config["client"]
info = client["client_info"]
assert info["android_client_info"]["package_name"] == "com.itoolverse.sabsorted"
number = config["project_info"]["project_number"]
assert info["mobilesdk_app_id"].startswith(f"1:{number}:android:")
assert "fake" in client["api_key"][0]["current_key"]
PY

# Nothing that a secret scanner would take for a Google API key.
if grep -q 'AIza' "$out" 2> /dev/null; then
    fail "looks like a real API key"
fi

echo "keep me" > "$tmp/existing.json"
refuses "existing file" "$tmp/existing.json"
[ "$(cat "$tmp/existing.json")" = "keep me" ] || fail "existing file was changed"

: > "$tmp/empty.json"
refuses "existing empty file" "$tmp/empty.json"
[ ! -s "$tmp/empty.json" ] || fail "existing empty file was changed"

ln -s "$tmp/target.json" "$tmp/link.json"
refuses "dangling link" "$tmp/link.json"
[ ! -e "$tmp/target.json" ] || fail "wrote through a link"

refuses "no argument"
refuses "empty argument" ""
refuses "two arguments" "$tmp/a.json" "$tmp/b.json"
refuses "missing folder" "$tmp/nowhere/google-services.json"

if [ "$failures" -ne 0 ]; then
    echo "$failures fake-config test(s) failed."
    exit 1
fi
echo "fake-config tests passed."
