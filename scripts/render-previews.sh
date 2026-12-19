#!/usr/bin/env bash
#
# Clean-render all @Preview composables in :previews to PNG.
#
# The compose-preview plugin isn't declared in this build: the compose-preview CLI injects it
# with an init script, so its tasks (`composePreviewRenderAll`, …) exist only on a Gradle run
# that passes that script. Install the CLI from https://preview.coo.ee/start/.
#
# The plugin's render cache doesn't drop stale outputs when a @Preview function is renamed;
# wipe the renders directory so every output is current. Output lands in
# `previews/build/compose-previews/renders/`.

set -euo pipefail
cd "$(dirname "$0")/.."

if ! command -v compose-preview >/dev/null 2>&1; then
  echo "render-previews.sh needs the compose-preview CLI on PATH (https://preview.coo.ee/start/)" >&2
  exit 1
fi
init_script="$(compose-preview init-script)"

rm -rf previews/build/compose-previews/renders
./gradlew --init-script "$init_script" :previews:composePreviewRenderAll \
  --rerun-tasks --no-daemon --no-configuration-cache "$@"
