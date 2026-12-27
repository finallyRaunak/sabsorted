#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Tests for scripts/ci/check-licence-headers.sh.
set -euo pipefail

script="$(cd "$(dirname "$0")/.." && pwd)/check-licence-headers.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
failures=0

slash_header='// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later'
hash_header='# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later'

new_repo() {
  repo="$tmp/$1"
  mkdir -p "$repo"
  git -C "$repo" init -q
}

# write <path> <content>, then track it
write() {
  mkdir -p "$(dirname "$repo/$1")"
  printf '%s\n' "$2" > "$repo/$1"
  git -C "$repo" add -- "$1"
}

run() {
  status=0
  output="$(bash "$script" "$@" 2>&1)" || status=$?
}

report() {
  echo "FAIL: $1 (exit $status)"
  echo "$output" | sed 's/^/    /'
  failures=$((failures + 1))
}

expect_pass() {
  run "$repo"
  [ "$status" -eq 0 ] || report "$1"
}

# expect_offender <case> <path>
expect_offender() {
  run "$repo"
  if [ "$status" -ne 1 ] || ! printf '%s\n' "$output" | grep -qF -- "file=$2::"; then
    report "$1"
  fi
}

new_repo good
write A.kt "$slash_header"
write build.gradle.kts "$slash_header"
write tool.py "$hash_header"
write gradlew '#!/bin/sh'
write notes.txt 'no header needed'
printf 'untracked\n' > "$repo/Untracked.kt"
expect_pass "headers present"

new_repo shebang
write run.sh "#!/usr/bin/env bash
$hash_header"
write tool.py "#!/usr/bin/env python3
$hash_header"
expect_pass "header after a shebang"

new_repo missing
write src/B.kt 'package b'
expect_offender "missing header" src/B.kt

new_repo spdx
write C.kt "${slash_header/GPL-3.0-or-later/MIT}"
expect_offender "wrong SPDX identifier" C.kt

new_repo style
write D.kt "$hash_header"
expect_offender "wrong comment style" D.kt

new_repo late
write run.sh "#!/usr/bin/env bash
set -e
$hash_header"
expect_offender "header not at the top" run.sh

new_repo spaces
write 'my dir/E file.kt' 'package e'
write F.py 'pass'
expect_offender "file name with a space" 'my dir/E file.kt'
expect_offender "every offender is listed" F.py

new_repo deleted
write H.kt 'package h'
rm "$repo/H.kt"
expect_pass "a tracked file that was deleted is skipped"

new_repo corrupt
write I.kt "$slash_header"
echo 'not an index' > "$repo/.git/index"
run "$repo"
[ "$status" -ne 0 ] || report "a git listing failure must not pass"

new_repo default_root
write G.kt 'package g'
status=0
output="$(cd "$repo" && bash "$script" 2>&1)" || status=$?
[ "$status" -eq 1 ] || report "root defaults to the current directory"

mkdir "$tmp/plain"
run "$tmp/plain"
[ "$status" -ne 0 ] || report "a directory outside git must not pass"

if [ "$failures" -ne 0 ]; then
  echo "$failures licence header test(s) failed."
  exit 1
fi
echo "Licence header tests passed."
