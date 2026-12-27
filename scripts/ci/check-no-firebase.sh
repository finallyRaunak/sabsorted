#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Fails if a Firebase or Google Play library is on a runtime classpath of the foss build.
set -euo pipefail

cd "$(dirname "$0")/../.."

forbidden='com\.google\.(firebase|android\.gms|android\.play|android\.datatransport)[.:]'
fail=0

for configuration in fossDebugRuntimeClasspath fossReleaseRuntimeClasspath; do
    report="$(./gradlew :app:dependencies --configuration "$configuration" --console=plain)"

    # A report without a single dependency line proves nothing.
    if ! grep -qE '[+\\]--- ' <<< "$report"; then
        echo "::error::The dependency report of $configuration is empty."
        exit 1
    fi
    if grep -E ' FAILED$' <<< "$report"; then
        echo "::error::$configuration has dependencies that could not be resolved."
        fail=1
    fi
    if grep -E "$forbidden" <<< "$report"; then
        echo "::error::$configuration contains a library that the foss build must not have."
        fail=1
    fi
done

[ "$fail" -eq 0 ] || exit 1
echo "No Firebase or Google Play library in the foss build."
