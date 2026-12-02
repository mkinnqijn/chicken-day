#!/usr/bin/env bash
set -euo pipefail

# This step runs on the disposable Linux runner dedicated to Android.
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_OS:-}" == Linux ]]
avd_home="${ANDROID_AVD_HOME:-${ANDROID_USER_HOME:-$HOME/.android}/avd}"
required_kib=$((9 * 1024 * 1024))

available_kib() {
  df -Pk "$avd_home" | awk 'NR == 2 { print $4 }'
}

# This app packages prebuilt native libraries and does not compile with the NDK.
if (( $(available_kib) < required_kib )); then
  sudo rm -rf "${ANDROID_HOME:?}/ndk"
fi
if (( $(available_kib) < required_kib )); then
  sudo rm -rf /usr/share/dotnet
fi

df -h "$avd_home" | tee "${RUNNER_TEMP:?}/android-logs/emulator-disk.txt"
if (( $(available_kib) < required_kib )); then
  echo "The hosted runner needs 9 GiB free for the Pixel userdata partition and UI tests." >&2
  exit 1
fi
