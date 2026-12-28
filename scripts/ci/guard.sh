#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Fails the build if a file that must never be public is tracked by git.
set -euo pipefail

fail=0
count=0
list="$(mktemp)"
trap 'rm -f "$list"' EXIT
# Listed first: a failure inside a process substitution would go unnoticed.
git ls-files -z > "$list" || exit 2

forbidden='(^|/)scratchpad/|(^|/)CLAUDE\.local\.md$|(^|/)google-services\.json$|(^|/)(keystore|signing|local)\.properties$|(^|/)\.env(\..*)?$|service-account.*\.json$|\.(jks|keystore|p12|pem|ssbak|hprof|db|db-shm|db-wal|sqlite|jpg|jpeg)$'

# Upload.JKS is as private as upload.jks.
shopt -s nocasematch
while IFS= read -r -d '' file; do
  count=$((count + 1))
  if [[ "$file" =~ $forbidden ]]; then
    echo "::error file=$file::This file must not be committed."
    fail=1
  fi
done < "$list"

# No tracked file above 1 MB.
while IFS= read -r -d '' file; do
  [ -f "$file" ] || continue
  size=$(wc -c < "$file")
  if [ "$size" -gt 1048576 ]; then
    echo "::error file=$file::File is larger than 1 MB ($size bytes)."
    fail=1
  fi
done < "$list"

if [ "$fail" -ne 0 ]; then
  echo "Guard failed."
  exit 1
fi
echo "Guard passed: $count tracked files checked."
