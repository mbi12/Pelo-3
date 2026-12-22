#!/bin/sh
# Build the Huawei P40 (Android 11 / EMUI 11, API 30, arm64-v8a) flavor of Droid.
#
# Prerequisites (same as the upstream README): JDK 17 and the Android SDK
# (command-line tools + NDK r30.0.16248370, platforms;android-37).
# The p40 flavor uses minSdk/targetSdk 30 and the dataSync foreground-service
# type; see P40-README.md. Run from the droid/ project root.
#
# Usage: scripts/build-p40.sh [debug|release]   (default: debug)
set -eu
cd "$(dirname "$0")/.."

TYPE="${1:-debug}"
case "$TYPE" in
    debug)   TASK=assembleP40Debug ;;
    release) TASK=assembleP40Release ;;
    *) echo "usage: $0 [debug|release]" >&2; exit 2 ;;
esac

# A debug build needs no keystore. A release build uses keystore.properties
# in the project root, exactly like the modern flavor; without one the
# release task will fail on signing (by design, upstream).
./gradlew "$TASK" --console=plain

echo
echo "P40 APKs:"
find app/build/outputs/apk/p40 -name "*arm64-v8a*.apk" -exec ls -lh {} \; || true
echo
echo "Install the arm64-v8a one on the phone, e.g.:"
echo "  adb install -r app/build/outputs/apk/p40/$TYPE/app-p40-arm64-v8a-$TYPE.apk"
