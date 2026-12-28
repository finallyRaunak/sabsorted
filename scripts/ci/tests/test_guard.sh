#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Tests for scripts/ci/guard.sh.
set -euo pipefail

script="$(cd "$(dirname "$0")/.." && pwd)/guard.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
failures=0

new_repo() {
  repo="$tmp/$1"
  mkdir -p "$repo"
  git -C "$repo" init -q
}

# track <path>: the file must exist already, or is created empty.
track() {
  mkdir -p "$(dirname "$repo/$1")"
  touch "$repo/$1"
  git -C "$repo" add -f -- "$1"
}

run() {
  status=0
  output="$(cd "$repo" && bash "$script" 2>&1)" || status=$?
}

report() {
  echo "FAIL: $1 (exit $status)"
  printf '%s\n' "$output" | sed 's/^/    /'
  failures=$((failures + 1))
}

# expect_offender <case> <path>
expect_offender() {
  run
  if [ "$status" -ne 1 ] || ! printf '%s\n' "$output" | grep -qF -- "file=$2::"; then
    report "$1"
  fi
}

new_repo clean
track README.md
track 'my dir/A.kt'
run
[ "$status" -eq 0 ] || report "a clean repository passes"

new_repo private
track app/google-services.json
expect_offender "a tracked private file fails" app/google-services.json

new_repo accented
track 'scratchpad/café.md'
expect_offender "a private file with a non-ASCII name fails" 'scratchpad/café.md'

new_repo upper
track app/Upload.JKS
expect_offender "a private file with an upper-case extension fails" app/Upload.JKS

new_repo large
head -c 1048577 /dev/zero > "$repo/big.bin"
track big.bin
expect_offender "a file over 1 MB fails" big.bin

new_repo corrupt
track app/google-services.json
echo 'not an index' > "$repo/.git/index"
run
[ "$status" -ne 0 ] || report "a git listing failure must not pass"

if [ "$failures" -ne 0 ]; then
  echo "$failures guard test(s) failed."
  exit 1
fi
echo "Guard tests passed."
