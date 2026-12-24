#!/usr/bin/env bash
# Pull screenshots before emulator-runner shuts down the device, including failed runs.
set -u
# Build first, then run one module's tests at a time. The modules share one emulator, and tests that
# wait for its keyboard or launcher time out while Gradle still builds the rest or runs others there.
./gradlew assembleDebugAndroidTest -x :wear:assembleDebugAndroidTest --stacktrace &&
  ./gradlew connectedDebugAndroidTest -x :wear:connectedDebugAndroidTest --max-workers=1 --stacktrace
widget_test_status=$?
mkdir -p build/widget-test-screenshots
adb pull /sdcard/Pictures/TerrazzoWidgetTests build/widget-test-screenshots || true
adb pull /sdcard/Download/TerrazzoWidgetTests build/widget-test-screenshots || true
exit "$widget_test_status"
