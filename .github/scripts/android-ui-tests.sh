#!/usr/bin/env bash
set -euo pipefail

logs="${RUNNER_TEMP:?}/android-logs"
mkdir -p "$logs"
collect_logs() {
  adb logcat -d -v threadtime > "$logs/logcat.txt" || true
  adb exec-out screencap -p > "$logs/final-screen.png" || true
}
trap collect_logs EXIT

./gradlew :androidApp:connectedDebugAndroidTest --console=plain 2>&1 | tee "$logs/ui-tests.log"

screenshots=androidApp/build/outputs/connected_android_test_additional_output
for page in courses courses-with-data settings overview overview-with-data agenda todo-editor agenda-widget-hide-target; do
  if [[ -z "$(find "$screenshots" -name "$page.png" -print -quit)" ]]; then
    echo "Missing Android UI screenshot: $page.png" >&2
    exit 1
  fi
done
