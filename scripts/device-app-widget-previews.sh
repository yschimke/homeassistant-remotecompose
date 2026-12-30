#!/usr/bin/env bash
#
# Redraws the pictures that the launcher's and the watch's widget lists show for the device apps'
# widgets (app/src/main/res/drawable{,-night}-nodpi and wear/src/main/res/drawable-nodpi,
# device_app_widget_*.png). The tests that draw them use the apps' made-up homes.
#
# Needs ImageMagick (`convert`).

set -euo pipefail
cd "$(dirname "$0")/.."

./gradlew :app:testDebugUnitTest --tests '*DeviceAppWidgetsTest*' \
  :wear:testDebugUnitTest --tests '*DeviceAppWidgetPicturesTest*' "$@"

shrink() { convert "$1" -strip -dither None -colors 255 "PNG8:$2"; }

# The size each phone widget starts at (app/src/main/res/xml/device_app_widget_*.xml).
for widget in wled:2x1 print-watch:4x2 front-door:4x2 now-playing:4x1 battery-check:4x2; do
  id="${widget%%:*}"
  drawable="device_app_widget_${id//-/_}.png"
  phone="app/build/device-app-widgets/$id-${widget##*:}"
  shrink "$phone.png" "app/src/main/res/drawable-nodpi/$drawable"
  shrink "$phone-night.png" "app/src/main/res/drawable-night-nodpi/$drawable"
  shrink "wear/build/device-app-widgets/$id-picker.png" "wear/src/main/res/drawable-nodpi/$drawable"
done
