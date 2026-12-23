#!/usr/bin/env bash
# Turns a checkout of moeru-ai/airi (at the commit in UPSTREAM_COMMIT) into the custom app.
#
#   custom/           your changed files, byte for byte as in the uploaded source
#   fixes/            what was changed on top so that it builds and runs on a P40
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
airi=${1:?usage: apply.sh <path to an airi checkout>}

cp -R "$here/custom/." "$airi/"
git -C "$airi" apply "$here/fixes/fixes.patch"
cp "$here/fixes/webview-compat.js" "$airi/apps/stage-pocket/public/"
