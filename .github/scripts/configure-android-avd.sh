#!/usr/bin/env bash
set -euo pipefail

avd_home="${ANDROID_AVD_HOME:-${ANDROID_USER_HOME:-$HOME/.android}/avd}"
config="$avd_home/chicken-day-ci.avd/config.ini"

# Replace the profile's entry so the emulator sees only one userdata size.
sed -i '/^disk[.]dataPartition[.]size[[:space:]]*=/d' "$config"
printf '\ndisk.dataPartition.size=2147483648\n' >> "$config"
df -h "$avd_home" | tee "${RUNNER_TEMP:?}/android-logs/emulator-disk.txt"
