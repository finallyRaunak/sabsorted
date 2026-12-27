#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Usage: write-fake-google-services.sh <path>
# Writes a made-up Firebase config, so that CI can build the play variant. It belongs
# to no project and an app built with it cannot reach Firebase. An existing file is
# never overwritten.
set -euo pipefail

if [ "$#" -ne 1 ] || [ -z "$1" ]; then
    echo "Usage: $0 <path>" >&2
    exit 2
fi
path="$1"

if [ -e "$path" ] || [ -L "$path" ]; then
    echo "::error::$path already exists and is not overwritten."
    exit 1
fi

# noclobber: also fails if the file appears after the check above.
set -o noclobber
cat > "$path" <<'JSON'
{
  "project_info": {
    "project_number": "000000000000",
    "project_id": "fake-project-for-ci"
  },
  "client": [
    {
      "client_info": {
        "mobilesdk_app_id": "1:000000000000:android:0000000000000000",
        "android_client_info": {
          "package_name": "com.itoolverse.sabsorted"
        }
      },
      "api_key": [
        {
          "current_key": "fake-key-for-ci-builds-only"
        }
      ]
    }
  ],
  "configuration_version": "1"
}
JSON
echo "Wrote a made-up Firebase config to $path"
