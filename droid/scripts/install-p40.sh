#!/bin/sh
# Install the built P40 (arm64-v8a) APK on a Huawei P40 over USB.
# Enable Developer options + USB debugging on the phone first, then plug it in.
#
# Usage: scripts/install-p40.sh [path-to-apk]
# With no argument it picks the newest app-p40-arm64-v8a-*.apk under
# app/build/outputs/apk/p40/ (run scripts/build-p40.sh first).
set -eu
cd "$(dirname "$0")/.."

if [ $# -ge 1 ]; then
    APK="$1"
else
    APK=$(find app/build/outputs/apk/p40 -name 'app-p40-arm64-v8a-*.apk' \
        -print0 2>/dev/null | xargs -0 ls -t 2>/dev/null | head -n 1 || true)
fi

if [ -z "${APK:-}" ] || [ ! -f "$APK" ]; then
    echo "No P40 APK found. Build one first: scripts/build-p40.sh" >&2
    exit 1
fi

command -v adb >/dev/null 2>&1 || { echo "adb not found (Android SDK platform-tools)." >&2; exit 1; }
echo "Installing $APK ..."
adb install -r "$APK"
echo "Done. On the phone: open Droid, follow Dash, and finish setup."
echo "Note: without root the helper needs Wireless debugging (Android 11 / EMUI 11)."
