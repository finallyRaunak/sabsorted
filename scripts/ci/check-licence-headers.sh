#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Fails if a tracked source file does not start with the licence header.
# Usage: check-licence-headers.sh [repository root]
# The Gradle wrapper script has no extension, so it is not checked.
set -euo pipefail

cd "${1:-.}"
git rev-parse --is-inside-work-tree > /dev/null

fail=0
list="$(mktemp)"
trap 'rm -f "$list"' EXIT
# Listed first: a failure inside a process substitution would go unnoticed.
git ls-files -z -- '*.kt' '*.kts' '*.sh' '*.py' > "$list" || exit 2

while IFS= read -r -d '' file; do
  [ -f "$file" ] || continue
  case "$file" in
    *.kt | *.kts) mark='//' ;;
    *) mark='#' ;;
  esac
  expected="$mark SabSorted: SMS Organizer
$mark Copyright (C) 2026 The SabSorted authors
$mark SPDX-License-Identifier: GPL-3.0-or-later"
  # The first three lines, not counting a shebang.
  actual="$(awk 'NR == 1 && /^#!/ { next } { print; if (++n == 3) exit }' < "$file")"
  if [ "$actual" != "$expected" ]; then
    echo "::error file=$file::Missing or wrong licence header."
    fail=1
  fi
done < "$list"

if [ "$fail" -ne 0 ]; then
  echo "Licence header check failed."
  exit 1
fi
echo "Licence header check passed."
