#!/usr/bin/env bash
# Builds an image to update a panel with over the network:
#   image.sh [--sample] <settings> <key> <image>
#
# <settings> and <key> are shell files outside the repository. The first sets what the README lists,
# the second PANEL_KEY. With --sample, the image has the made-up home in it, and nothing of a real
# one. The image and what cargo leaves behind have those secrets in them, so the image is readable
# only by you, and the rest is deleted.
set -euo pipefail
umask 077

is_sample=
if [ "${1:-}" = --sample ]; then
  is_sample=yes
  shift
fi
if [ $# -ne 3 ]; then
  echo "usage: image.sh [--sample] <settings> <key> <image>" >&2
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
if [ -n "$is_sample" ]; then
  unset HA_URL HA_TOKEN HA_DASHBOARD
else
  needed+=(HA_URL HA_TOKEN)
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
cargo build --release --locked --target-dir "$target"
# Kept beside the image, to find the code an address in a crash is in. It has the secrets too.
elf=$(dirname "$image")/wall-panel-$PANEL_VERSION.elf
rm -f -- "$image" "$elf"
cp "$target/xtensa-esp32s3-none-elf/release/wall-panel" "$elf"
chmod 600 "$elf"
espflash save-image --chip esp32s3 --flash-size 8mb \
  "$target/xtensa-esp32s3-none-elf/release/wall-panel" "$image"
