#!/usr/bin/env bash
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
            # Inside a module the folder decides, so this comes before the Markdown rule.
            app/*.gradle | app/*.gradle.kts | parser/*.gradle | parser/*.gradle.kts) everything ;;
            */gradle.properties) everything ;;
            app/*)
                app=true
                case "$file" in
                    app/src/*/ui/* | app/src/*/res/* | app/src/*/assets/*) ui=true ;;
                    # The debug-only Lab keeps its screens beside its other code.
                    app/src/*/lab/*) ui=true ;;
                    app/src/test/resources/* | app/src/test/screenshots/*) ui=true ;;
                    app/src/test/*Screenshot*.kt | *ScreenshotTest.kt) ui=true ;;
                    # Alerts are pictured too.
                    app/src/*/messaging/alert/*) ui=true ;;
                esac
                ;;
            # The app depends on the parser, and its alerts draw what the parser finds.
            parser/src/main/*)
                parser=true
                app=true
                ui=true
                ;;
            parser/src/*)
                parser=true
                app=true
                ;;
            # A test of the app compares its theme and fonts with these.
            design/tokens/* | design/fonts/*) app=true ;;
            # Nothing is built from these.
            *.md | docs/* | design/* | LICENSE* | .gitignore | .github/dependabot.yml | .github/ISSUE_TEMPLATE/*) ;;
            parser/*)
                parser=true
                app=true
                ;;
            # Shared build and CI files (Gradle, config, scripts, workflows), and anything unknown.
            *) everything ;;
        esac
    done < "$list"
else
    everything
fi

printf 'parser=%s\napp=%s\nui=%s\n' "$parser" "$app" "$ui"
