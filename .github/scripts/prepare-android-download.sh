#!/usr/bin/env bash
set -euo pipefail

input_dir=androidApp/build/outputs/apk/optimized
if [[ -z ${UPLOAD_KEYSTORE_B64:-} && -z ${UPLOAD_KEYSTORE_PASSWORD:-} ]]; then
  printf 'artifact_name=android-optimized-apks\napk_glob=%s/*.apk\n' "$input_dir" >> "$GITHUB_OUTPUT"
  echo '### Android APK: temporary debug signing (not for upgrades)' >> "$GITHUB_STEP_SUMMARY"
  exit 0
fi
if [[ -z ${UPLOAD_KEYSTORE_B64:-} || -z ${UPLOAD_KEYSTORE_PASSWORD:-} ]]; then
  echo '::error::Both Android test signing secrets must be configured together.'
  exit 1
fi

shopt -s nullglob
apks=("$input_dir"/*.apk)
if (( ${#apks[@]} == 0 )); then
  echo '::error::No optimized Android APKs to sign.'
  exit 1
fi

umask 077
key_dir=$(mktemp -d "${RUNNER_TEMP:?}/chicken-android-key.XXXXXX")
trap 'rm -rf -- "$key_dir"' EXIT
key=$key_dir/test.keystore
printf '%s' "$UPLOAD_KEYSTORE_B64" | base64 --decode > "$key"
unset UPLOAD_KEYSTORE_B64
fingerprint=$(keytool -exportcert -keystore "$key" -alias androiddebugkey \
  -storepass:env UPLOAD_KEYSTORE_PASSWORD | sha256sum | awk '{ print $1 }')

apksigner="${ANDROID_HOME:?}/build-tools/36.0.0/apksigner"
out_dir=$(mktemp -d "$RUNNER_TEMP/chicken-android-upgradeable.XXXXXX")
for apk in "${apks[@]}"; do
  signed=$out_dir/${apk##*/}
  "$apksigner" sign --ks "$key" --ks-key-alias androiddebugkey \
    --ks-pass env:UPLOAD_KEYSTORE_PASSWORD --key-pass env:UPLOAD_KEYSTORE_PASSWORD \
    --out "$signed" "$apk"
  actual=$("$apksigner" verify --print-certs "$signed" |
    awk '/^Signer #[0-9]+ certificate SHA-256 digest:/ { print tolower($NF) }')
  if [[ "$actual" != "$fingerprint" ]]; then
    echo '::error::APK certificate does not match the configured Android test key.'
    exit 1
  fi
done
printf 'artifact_name=android-upgradeable-apks\napk_glob=%s/*.apk\n' "$out_dir" >> "$GITHUB_OUTPUT"
printf '### Android APK: persistent test signing\n\nCertificate SHA-256: `%s`\n' "$fingerprint" >> "$GITHUB_STEP_SUMMARY"
