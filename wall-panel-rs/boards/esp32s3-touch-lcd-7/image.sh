#!/usr/bin/env bash
# Builds an update for a panel that takes ESP-IDF apps over the network, ESPHome's for one:
#   image.sh <settings> <image> [cargo build options]
#
# <settings> is a shell file outside the repository that sets what the README lists. Both the
# image and what cargo leaves behind have the password and the token in them, so the image is
# readable only by you, and the rest is deleted.
set -euo pipefail
umask 077

if [ $# -lt 2 ]; then
  echo "usage: image.sh <settings> <image> [cargo build options]" >&2
  exit 2
fi
settings=$(realpath "$1") image=$(realpath -m "$2")
shift 2
cd "$(dirname "$0")"
repository=$(git rev-parse --show-toplevel)
for file in "$settings" "$image"; do
  case "$file" in "$repository"/*)
    echo "$file is in the repository: keep it elsewhere" >&2
    exit 2
    ;;
  esac
done

set -a
# shellcheck source=/dev/null
. "$settings"
set +a
for name in WIFI_TEST_SSID WIFI_TEST_PASSWORD HA_URL HA_TOKEN; do
  if [ -z "${!name:-}" ]; then
    echo "$settings doesn't set $name" >&2
    exit 2
  fi
done

target=$(mktemp -d)
trap 'rm -rf -- "$target"' EXIT
cargo build --release --locked --target-dir "$target" "$@"
rm -f -- "$image"
espflash save-image --chip esp32s3 --flash-size 8mb \
  "$target/xtensa-esp32s3-none-elf/release/wall-panel" "$image"
