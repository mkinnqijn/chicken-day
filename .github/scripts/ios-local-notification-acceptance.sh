#!/usr/bin/env bash
set -euo pipefail

logs="$RUNNER_TEMP/notification-evidence"
derived="$RUNNER_TEMP/chicken-day"
bundle=com.mkinnqijn.chickenday
mkdir -p "$logs"

for tool in xcodebuild xcrun python3 sqlite3; do
    if ! command -v "$tool" >/dev/null; then
        printf 'Required runner tool unavailable: %s\n' "$tool" >&2
        exit 1
    fi
done

optional_diagnostic() {
    if ! "$@"; then
        printf 'Optional runner command failed: %s\n' "$*" >&2
    fi
}

xcodebuild -version | tee "$logs/xcode-version.log"
xcrun simctl list devices available -j > "$logs/available-simulators.json"
uuid=$(python3 - "$logs/available-simulators.json" <<'PY'
import json
import sys
with open(sys.argv[1]) as source:
    devices = json.load(source)["devices"]
eligible = (d for runtime, entries in devices.items() if "iOS-" in runtime
            for d in entries if d["name"].startswith("iPhone") and d.get("isAvailable", True))
device = next(eligible, None)
if device is None:
    sys.exit("No available iPhone simulator")
print(device["udid"])
PY
)
echo "IOS_SIMULATOR_UDID=$uuid" >> "$GITHUB_ENV"
xcrun simctl boot "$uuid"
xcrun simctl bootstatus "$uuid" -b
trap 'optional_diagnostic xcrun simctl io "$uuid" screenshot "$logs/final-simulator.png"' EXIT
optional_diagnostic xcrun simctl io "$uuid" screenshot "$logs/booted-simulator.png"
optional_diagnostic xcrun simctl spawn "$uuid" defaults write NSGlobalDomain AppleLanguages -array en
optional_diagnostic xcrun simctl spawn "$uuid" defaults write NSGlobalDomain AppleLocale -string en_US
optional_diagnostic date -u | tee "$logs/runner-clock.log" || true

destination="platform=iOS Simulator,id=$uuid"
xcodebuild -jobs 1 -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug \
    -destination "$destination" -derivedDataPath "$derived" CODE_SIGNING_ALLOWED=NO \
    CHICKEN_SUPABASE_URL= CHICKEN_SUPABASE_PUBLISHABLE_KEY= build-for-testing \
    2>&1 | tee "$logs/build-for-testing.log"
product="$derived/Build/Products/Debug-iphonesimulator/ChickenDay.app"
python3 - "$product/Info.plist" "$bundle" <<'PY'
import plistlib
import sys
with open(sys.argv[1], "rb") as source:
    info = plistlib.load(source)
if info.get("CFBundleIdentifier") != sys.argv[2]:
    sys.exit("Built simulator app has an unexpected bundle identifier")
for key in ("ChickenSupabaseUrl", "ChickenSupabasePublishableKey"):
    if info.get(key):
        sys.exit(f"Refusing to launch an app with configured cloud access: {key}")
PY
xcrun simctl install "$uuid" "$product" 2>&1 | tee "$logs/install.log"
xcrun simctl launch "$uuid" "$bundle" -AppleLanguages '(en)' -AppleLocale en_US \
    2>&1 | tee "$logs/launch.log"
container=$(xcrun simctl get_app_container "$uuid" "$bundle" data)
db="$container/Documents/todo_database"
todo_schema_ready() {
    [[ -f "$db" ]] && [[ "$(sqlite3 -readonly "$db" "select count(*) from sqlite_master where name='todo_items'" 2>/dev/null)" = 1 ]]
}
for attempt in {1..40}; do
    if todo_schema_ready; then
        break
    fi
    sleep 1
done
if ! todo_schema_ready; then
    printf 'Chicken Day did not initialize the synthetic to-do database at %s\n' "$db" >&2
    exit 1
fi
xcrun simctl terminate "$uuid" "$bundle"

xcrun simctl io "$uuid" recordVideo --codec=h264 "$logs/system-notification-interaction.mp4" > "$logs/video.log" 2>&1 &
recorder=$!
xcrun simctl spawn "$uuid" log stream --level info --style compact \
    --predicate 'subsystem == "com.apple.usernotifications" OR process == "usernotificationsd" OR (process == "SpringBoard" AND eventMessage CONTAINS[c] "notification")' \
    > "$logs/system-notifications.log" 2>&1 &
system_log=$!
finish() {
    optional_diagnostic xcrun simctl io "$uuid" screenshot "$logs/final-simulator.png"
    kill -INT "$recorder" 2>/dev/null || true
    kill -TERM "$system_log" 2>/dev/null || true
    for attempt in {1..10}; do
        kill -0 "$recorder" 2>/dev/null || break
        sleep 1
    done
    kill -TERM "$recorder" 2>/dev/null || true
    wait "$recorder" "$system_log" 2>/dev/null || true
    sqlite3 -header -column "$db" 'SELECT id, title, isCompleted, deletedAt, reminderMode, startTime FROM todo_items WHERE id BETWEEN 91001 AND 91005 ORDER BY id' \
        > "$logs/synthetic-todo-db-after.log" || true
}
trap finish EXIT
python3 .github/scripts/ios-notification-fixtures.py "$db" | tee "$logs/fixtures.log"
xcodebuild -jobs 1 -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug \
    -destination "$destination" -derivedDataPath "$derived" -parallel-testing-enabled NO \
    -resultBundlePath "$logs/LocalNotificationAcceptance.xcresult" \
    -only-testing:ChickenDayUITests/LocalNotificationAcceptanceTests \
    CODE_SIGNING_ALLOWED=NO test-without-building 2>&1 | tee "$logs/notification-ui-tests.log"
