#!/usr/bin/env bash
# Builds the simulator: Espressif's QEMU with qemu.patch, into build/. Once, and after the patch or the
# revision changes. JOBS says how many compilers run at a time.
#
#   Debian, Ubuntu: apt install git ninja-build python3-venv pkg-config gcc flex bison \
#     libglib2.0-dev libpixman-1-dev libgcrypt20-dev libslirp-dev libgtk-3-dev
#   Arch: pacman -S git ninja python pkgconf gcc flex bison glib2 pixman libgcrypt libslirp gtk3
#   macOS: brew install ninja pkgconf glib pixman libgcrypt libslirp
#
# Without GTK (or Cocoa) there is no window, and everything else works.
set -euo pipefail

revision=a5232bd9e171ed93063f82efed26cd4f47d9fadd
here="$(cd "$(dirname "$0")" && pwd)"
source="$here/build/qemu"
# The patch that the source has, so that an unchanged one isn't built again.
applied="$here/build/applied.patch"

if [[ ! -d "$source/.git" ]]; then
  mkdir -p "$source"
  git -C "$source" init --quiet
  git -C "$source" remote add origin https://github.com/espressif/qemu.git
fi
if [[ "$(git -C "$source" rev-parse --verify --quiet HEAD || true)" != "$revision" ]]; then
  git -C "$source" fetch --quiet --depth 1 origin "$revision"
  rm -f "$applied"
  git -C "$source" -c advice.detachedHead=false checkout --quiet --force "$revision"
fi

if ! cmp --silent "$here/qemu.patch" "$applied"; then
  rm -f "$applied"
  git -C "$source" reset --quiet --hard "$revision"
  git -C "$source" clean --quiet --force -d
  git -C "$source" apply --whitespace=nowarn "$here/qemu.patch"
  cp "$here/qemu.patch" "$applied"
fi

mkdir -p "$source/build" "$here/build/bin"
cd "$source/build"
if [[ ! -f build.ninja ]]; then
  ../configure --target-list=xtensa-softmmu --enable-gcrypt --enable-slirp --disable-docs \
    --disable-tools --disable-guest-agent --disable-werror
fi
ninja -j "${JOBS:-$(getconf _NPROCESSORS_ONLN)}" qemu-system-xtensa
ln -sf "$source/build/qemu-system-xtensa" "$here/build/bin/qemu-system-xtensa"
echo "Built $here/build/bin/qemu-system-xtensa"
