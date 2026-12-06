#!/usr/bin/env bash
set -euo pipefail

logs="$RUNNER_TEMP/notification-evidence"
derived="$RUNNER_TEMP/chicken-day"
bundle=com.mkinnqijn.chickenday
mkdir -p "$logs"

xcodebuild -version | tee "$logs/xcode-version.log"
xcrun simctl list devices available -j > "$logs/available-simulators.json"
uuid=$(python3 - "$logs/available-simulators.json" <<'PY'
import json
import sys
with open(sys.argv[1]) as source:
    devices = json.load(source)["devices"]
print(next(d["udid"] for runtime, entries in devices.items() if "iOS-" in runtime
           for d in entries if d["name"].startswith("iPhone")))
PY
)
echo "IOS_SIMULATOR_UDID=$uuid" >> "$GITHUB_ENV"
xcrun simctl boot "$uuid"
xcrun simctl bootstatus "$uuid" -b
xcrun simctl spawn "$uuid" defaults write NSGlobalDomain AppleLanguages -array en
xcrun simctl spawn "$uuid" defaults write NSGlobalDomain AppleLocale -string en_US
xcrun simctl spawn "$uuid" date | tee "$logs/simulator-clock.log"

destination="platform=iOS Simulator,id=$uuid"
xcodebuild -jobs 1 -project iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug \
    -destination "$destination" -derivedDataPath "$derived" CODE_SIGNING_ALLOWED=NO \
    CHICKEN_SUPABASE_URL= CHICKEN_SUPABASE_PUBLISHABLE_KEY= build-for-testing \
    2>&1 | tee "$logs/build-for-testing.log"
product="$derived/Build/Products/Debug-iphonesimulator/ChickenDay.app"
test -z "$(/usr/libexec/PlistBuddy -c 'Print :ChickenSupabaseUrl' "$product/Info.plist")"
test -z "$(/usr/libexec/PlistBuddy -c 'Print :ChickenSupabasePublishableKey' "$product/Info.plist")"
xcrun simctl install "$uuid" "$product"
xcrun simctl launch "$uuid" "$bundle" -AppleLanguages '(en)' -AppleLocale en_US
container=$(xcrun simctl get_app_container "$uuid" "$bundle" data)
db="$container/Documents/todo_database"
for attempt in {1..40}; do
    if [[ -f "$db" ]] && [[ "$(sqlite3 "$db" "select count(*) from sqlite_master where name='todo_items'")" = 1 ]]; then
        break
    fi
    sleep 1
done
test -f "$db"
xcrun simctl terminate "$uuid" "$bundle"

xcrun simctl io "$uuid" recordVideo --codec=h264 "$logs/system-notification-interaction.mp4" > "$logs/video.log" 2>&1 &
recorder=$!
xcrun simctl spawn "$uuid" log stream --level info --style compact \
    --predicate 'subsystem == "com.apple.usernotifications" OR process == "usernotificationsd" OR (process == "SpringBoard" AND eventMessage CONTAINS[c] "notification")' \
    > "$logs/system-notifications.log" 2>&1 &
system_log=$!
finish() {
    xcrun simctl io "$uuid" screenshot "$logs/final-simulator.png" || true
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
