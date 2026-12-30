#!/usr/bin/env bash
# Builds an image to update a panel with over the network:
#   image.sh [--sample | --demo] <settings> <key> <image>
#
# <settings> and <key> are shell files outside the repository. The first sets what the README lists,
# the second PANEL_KEY. With --sample, the image has the made-up home in it, and with --demo it shows
# the public demo: neither has anything of a real one, unless SAMPLE_HOME names the folder of
# another recording to take instead of the made-up home. The image and what cargo leaves behind have
# those secrets in them, so the image is readable only by you, and the rest is deleted. With
# PANEL_BENCH set, the image has timers for `panel.py bench`.
set -euo pipefail
umask 077

source=
case "${1:-}" in --sample | --demo)
  source=${1#--}
  shift
  ;;
esac
if [ $# -ne 3 ]; then
  echo "usage: image.sh [--sample | --demo] <settings> <key> <image>" >&2
  exit 2
fi
settings=$(realpath "$1") key=$(realpath "$2") image=$(realpath -m "$3")
cd "$(dirname "$0")"
repository=$(git rev-parse --show-toplevel)
for file in "$settings" "$key" "$image"; do
  case "$file" in "$repository"/*)
    echo "$file is in the repository: keep it elsewhere" >&2
    exit 2
    ;;
  esac
done

set -a
# shellcheck source=/dev/null
. "$settings"
# shellcheck source=/dev/null
. "$key"
PANEL_VERSION=$(git describe --always --dirty --exclude '*')${PANEL_WAITS_FOR_WIFI:++wait}
set +a
needed=(WIFI_TEST_SSID WIFI_TEST_PASSWORD PANEL_KEY)
unset PANEL_DEMO
[ -n "${HA_IS_MADE_UP:-}" ] || unset HA_IS_MADE_UP
if [ -n "$source" ]; then
  unset HA_URL HA_TOKEN HA_DASHBOARD HA_IS_MADE_UP
else
  needed+=(HA_URL HA_TOKEN)
fi
if [ "$source" = demo ]; then
  export PANEL_DEMO=yes
  PANEL_VERSION+=+demo
fi
if [ "$source" = sample ] && [ -n "${SAMPLE_HOME:-}" ]; then
  SAMPLE_HOME=$(realpath "$SAMPLE_HOME")
  PANEL_VERSION+=+recorded
else
  unset SAMPLE_HOME
fi
[ -z "${HA_IS_MADE_UP:-}" ] || PANEL_VERSION+=+made-up
features=()
# Roboto in the sizes for the scale only: too small is better than too large, which has no room.
text_scale=$(awk "BEGIN { printf \"%.2f\", ${PANEL_SCALE:-1} * ${PANEL_FONT_SCALE:-1} }")
case ${PANEL_SCALE:-1}/$text_scale in
  1.5/2.00) features+=(--no-default-features --features fonts-1.5x-text-2x) ;;
  */0* | */1.[0-4]*) ;;
  */1.*) features+=(--no-default-features --features fonts-1.5x) ;;
  *) features+=(--no-default-features --features fonts-2x) ;;
esac
if [ -n "${PANEL_BENCH:-}" ]; then
  features+=(--features bench)
  PANEL_VERSION+=+bench
fi
for name in "${needed[@]}"; do
  if [ -z "${!name:-}" ]; then
    echo "$name isn't set" >&2
    exit 2
  fi
done
if [ "${#PANEL_KEY}" -lt 32 ]; then
  echo "PANEL_KEY is shorter than 32 characters" >&2
  exit 2
fi

target=$(mktemp -d)
trap 'rm -rf -- "$target"' EXIT
cargo build --release --locked "${features[@]}" --target-dir "$target"
# Kept beside the image, to find the code an address in a crash is in. It has the secrets too.
elf=$(dirname "$image")/wall-panel-$PANEL_VERSION.elf
rm -f -- "$image" "$elf"
cp "$target/xtensa-esp32s3-none-elf/release/wall-panel" "$elf"
chmod 600 "$elf"
espflash save-image --chip esp32s3 --flash-size 8mb \
  "$target/xtensa-esp32s3-none-elf/release/wall-panel" "$image"
