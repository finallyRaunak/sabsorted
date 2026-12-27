#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Usage: changed-areas.sh <base-sha>
# Prints which parts of the project changed since the branch left <base-sha>, as
# parser=, app= and ui= lines for $GITHUB_OUTPUT. Without a usable base, or for a
# file it does not know, it reports everything: a needless job beats a skipped one.
set -euo pipefail

base="${1:-}"
parser=false
app=false
ui=false

everything() {
    parser=true
    app=true
    ui=true
}

list="$(mktemp)"
trap 'rm -f "$list"' EXIT

# Compare with the merge base. No rename detection: a moved file counts at both paths.
if [ -n "$base" ] && fork="$(git merge-base "$base" HEAD 2> /dev/null)" &&
    git diff --name-only --no-renames -z "$fork" HEAD -- > "$list"; then
    while IFS= read -r -d '' file; do
        case "$file" in
            # Nothing is built from these.
            *.md | docs/* | design/* | LICENSE* | .gitignore | .github/dependabot.yml | .github/ISSUE_TEMPLATE/*) ;;
            # Shared build and CI files.
            *.gradle | *.gradle.kts | gradle.properties | */gradle.properties | gradlew | gradlew.bat) everything ;;
            gradle/* | config/* | .editorconfig | scripts/ci/* | .github/*) everything ;;
            # The app depends on the parser.
            parser/*)
                parser=true
                app=true
                ;;
            app/*)
                app=true
                case "$file" in
                    app/src/*/ui/* | app/src/*/res/* | app/src/test/screenshots/* | *ScreenshotTest.kt) ui=true ;;
                esac
                ;;
            *) everything ;;
        esac
    done < "$list"
else
    everything
fi

printf 'parser=%s\napp=%s\nui=%s\n' "$parser" "$app" "$ui"
