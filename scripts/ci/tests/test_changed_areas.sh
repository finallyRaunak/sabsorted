#!/usr/bin/env bash
# Tests for changed-areas.sh, run against throw-away git repositories.
set -euo pipefail

script="$(cd "$(dirname "$0")/.." && pwd)/changed-areas.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
failures=0

commit() {
    git add -A
    git -c user.name=test -c user.email=test@example.invalid -c commit.gpgsign=false \
        commit -q --allow-empty -m change
}

new_repo() {
    rm -rf "$tmp/repo"
    git init -q -b main "$tmp/repo"
    cd "$tmp/repo"
    mkdir -p app/src/main/kotlin
    echo seed > app/src/main/kotlin/Seed.kt
    commit
}

expect() { # <name> <parser> <app> <ui> <actual output>
    local want
    want="$(printf 'parser=%s\napp=%s\nui=%s' "$2" "$3" "$4")"
    if [ "$5" != "$want" ]; then
        echo "FAIL: $1: wanted [${want//$'\n'/ }] got [${5//$'\n'/ }]"
        failures=$((failures + 1))
    fi
}

check() { # <parser> <app> <ui> <changed file>...
    local parser="$1" app="$2" ui="$3" base file
    shift 3
    new_repo
    base="$(git rev-parse HEAD)"
    for file in "$@"; do
        mkdir -p "$(dirname "$file")"
        echo changed > "$file"
    done
    commit
    expect "$*" "$parser" "$app" "$ui" "$(bash "$script" "$base")"
}

check true true true parser/src/main/kotlin/A.kt
check true true false parser/src/test/kotlin/ATest.kt
check true true false parser/src/testFixtures/kotlin/Cases.kt
check false true true app/src/main/kotlin/com/x/messaging/alert/AlertBuilder.kt
check false true true app/src/test/kotlin/com/x/messaging/alert/AlertRig.kt
check false true false app/src/main/kotlin/com/x/messaging/send/Send.kt
check false true false app/src/main/kotlin/com/x/data/Store.kt
check false true false app/src/main/AndroidManifest.xml
check false true true app/src/main/kotlin/com/x/ui/home/Home.kt
check false true true app/src/main/res/values/strings.xml
check false true true app/src/foss/res/values/strings.xml
check false true true app/src/test/screenshots/home-light.png
check false true true app/src/test/kotlin/com/x/HomeScreenshotTest.kt
check false true true app/src/test/resources/robolectric.properties
check false true true app/src/test/kotlin/com/x/ScreenshotHarness.kt
check false true true app/src/test/kotlin/com/x/HomeScreenshots.kt
check false true true app/src/main/assets/fonts/a.ttf
check false true true app/src/foss/assets/sample.json
# The debug-only Lab has screens of its own.
check false true true app/src/debug/kotlin/com/x/lab/LabHomeScreen.kt
check false true true app/src/testDebug/kotlin/com/x/lab/LabScreensScreenshotTest.kt

# Inside a module the folder decides, also for Markdown.
check false true false app/README.md
check false true true app/src/main/assets/help.md
check true true false parser/src/test/resources/cases.md

for file in build.gradle.kts settings.gradle.kts gradle.properties gradlew gradlew.bat \
    app/build.gradle.kts parser/build.gradle.kts gradle/libs.versions.toml \
    config/permissions/foss.txt .editorconfig scripts/ci/guard.sh \
    .github/workflows/ci.yml .github/actions/setup-build/action.yml something-new/file.txt; do
    check true true true "$file"
done

for file in README.md parser/notes.md docs/roadmap.md docs/a/b.png design/mockups/a.css \
    LICENSE .gitignore .github/dependabot.yml .github/ISSUE_TEMPLATE/config.yml; do
    check false false false "$file"
done

# Tests of the app read the tokens and the fonts.
check false true false design/tokens/tokens.css
check false true false design/fonts/a.ttf

check true true true docs/roadmap.md parser/src/A.kt app/src/main/res/values/a.xml
check false true false "app/src/main/kotlin/name with space.kt"

# No usable base: everything runs.
new_repo
expect "empty base" true true true "$(bash "$script" "")"
expect "no argument" true true true "$(bash "$script")"
expect "unknown base" true true true "$(bash "$script" 0000000000000000000000000000000000000000)"
expect "unrelated history" true true true "$(
    git checkout -q --orphan other
    echo unrelated > other.txt # Otherwise it can be the very same commit as the first one.
    commit
    bash "$script" "$(git rev-parse main)"
)"

# Changes made on the base branch after the branch point are not counted.
new_repo
git checkout -q -b topic
mkdir -p docs && echo doc > docs/a.md && commit
git checkout -q main
mkdir -p parser && echo code > parser/A.kt && commit
base="$(git rev-parse HEAD)"
git checkout -q topic
expect "merge base" false false false "$(bash "$script" "$base")"

# A file moved out of a module still counts for that module.
new_repo
base="$(git rev-parse HEAD)"
mkdir -p docs && git mv app/src/main/kotlin/Seed.kt docs/Seed.kt && commit
expect "moved out" false true false "$(bash "$script" "$base")"

if [ "$failures" -ne 0 ]; then
    echo "$failures changed-areas test(s) failed."
    exit 1
fi
echo "changed-areas tests passed."
