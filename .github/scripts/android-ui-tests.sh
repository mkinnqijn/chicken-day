#!/usr/bin/env bash
set -euo pipefail

logs="${RUNNER_TEMP:?}/android-logs"
mkdir -p "$logs"
collect_logs() {
  adb logcat -d -v threadtime > "$logs/logcat.txt" || true
  adb exec-out screencap -p > "$logs/final-screen.png" || true
  adb pull /sdcard/Android/data/com.mkinnqijn.chickenday.dev/files/Pictures/chicken-day-ci "$logs/screenshots" || true
}
trap collect_logs EXIT

./gradlew :androidApp:connectedDebugAndroidTest --console=plain 2>&1 | tee "$logs/ui-tests.log"
