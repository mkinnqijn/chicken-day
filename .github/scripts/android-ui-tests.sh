#!/usr/bin/env bash
set -euo pipefail

logs="${RUNNER_TEMP:?}/android-logs"
mkdir -p "$logs"
collect_logs() {
  adb logcat -d -v threadtime > "$logs/logcat.txt" || true
  adb exec-out screencap -p > "$logs/final-screen.png" || true
}
trap collect_logs EXIT

# Exercise IME layout on the disposable emulator even when the AVD has a hardware keyboard.
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  adb shell settings put secure show_ime_with_hard_keyboard 1
fi

./gradlew :androidApp:connectedDebugAndroidTest --console=plain 2>&1 | tee "$logs/ui-tests.log"

screenshots=androidApp/build/outputs/connected_android_test_additional_output
for page in courses courses-with-data settings overview overview-with-data agenda todo-editor agenda-widget-hide-target \
  quick-add-widget-cold quick-add-in-app quick-add-widget-warm; do
  if [[ -z "$(find "$screenshots" -name "$page.png" -print -quit)" ]]; then
    echo "Missing Android UI screenshot: $page.png" >&2
    exit 1
  fi
done

# Test the actual R8 build too. Use only the disposable CI emulator.
app=com.mkinnqijn.chickenday.dev
adb install -r -g androidApp/build/outputs/apk/optimized/*-x86_64-optimized.apk
adb shell am force-stop "$app"
adb shell am start -W -n "$app/com.xingheyuzhuan.shiguangschedule.MainActivity" | tee "$logs/optimized-launch.txt"
PYTHONDONTWRITEBYTECODE=1 python3 .github/scripts/test-check-android-tabs.py
python3 .github/scripts/check-android-tabs.py
adb shell dumpsys gfxinfo "$app" framestats > "$logs/optimized-frames.txt"
