#!/usr/bin/env bash
# Builds the release APK, signs it with the local debug key and installs it on the watch.
#
# Signing with the debug key lets the release build install over a debug build (and the other way
# round) without losing data. The app is then compiled ahead of time from its baseline profile, so
# it is smooth from the first launch, and opened.
#
#   scripts/install-release.sh              # the connected watch (connects over Wi-Fi if needed)
#   scripts/install-release.sh <serial>     # a specific device from `adb devices`
#
# $ANDROID_SERIAL also picks the device. For Play Store distribution, sign with a real release key.

set -euo pipefail

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
package="com.example.concentrato"
activity="$package/.presentation.MainActivity"

case "${1:-}" in
  -h|--help) sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
esac

# --- tools ---
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
if command -v adb >/dev/null 2>&1; then ADB=adb; else ADB="$sdk/platform-tools/adb"; fi
[[ -x "$ADB" ]] || command -v "$ADB" >/dev/null || { echo "adb not found. Set ANDROID_HOME." >&2; exit 1; }

build_tools="$(ls -d "$sdk"/build-tools/*/ 2>/dev/null | sort -V | tail -1)"
[[ -n "$build_tools" && -x "$build_tools/apksigner" ]] || { echo "No build-tools with apksigner in $sdk/build-tools." >&2; exit 1; }

# Gradle and apksigner need a JDK; fall back to the one bundled with Android Studio.
if [[ -z "${JAVA_HOME:-}" ]] && ! /usr/libexec/java_home >/dev/null 2>&1; then
  studio_jbr="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  [[ -d "$studio_jbr" ]] || { echo "No JDK found. Set JAVA_HOME." >&2; exit 1; }
  export JAVA_HOME="$studio_jbr"
fi
[[ -n "${JAVA_HOME:-}" ]] && export PATH="$JAVA_HOME/bin:$PATH"

keystore="$HOME/.android/debug.keystore"
[[ -f "$keystore" ]] || { echo "No debug keystore at $keystore. Build a debug variant once to create it." >&2; exit 1; }

# --- device ---
"$ADB" start-server >/dev/null
devices() { "$ADB" devices | awk 'NR > 1 && $2 == "device" { print $1 }'; }

serial="${1:-${ANDROID_SERIAL:-}}"
if [[ -z "$serial" ]]; then
  if [[ -z "$(devices)" ]]; then
    echo "No device connected; connecting to the watch over Wi-Fi."
    "$repo_root/scripts/watch-connect.sh"
  fi
  # The watch can be listed twice (as IP:port and by its mDNS name); either works, so prefer the
  # IP:port entry, then fall back to the only device.
  serial="$(devices | grep -E ':[0-9]+$' | head -1 || true)"
  if [[ -z "$serial" ]]; then
    if [[ "$(devices | wc -l | tr -d ' ')" == 1 ]]; then
      serial="$(devices)"
    else
      echo "Several devices connected; pass one as the argument:" >&2
      devices >&2
      exit 1
    fi
  fi
fi
adb_dev() { "$ADB" -s "$serial" "$@"; }
echo "Device: $serial ($(adb_dev shell getprop ro.product.model | tr -d '\r'))"

# --- build and sign ---
out="$repo_root/app/build/outputs/apk/release"
(cd "$repo_root" && ./gradlew :app:assembleRelease -q)
"$build_tools/zipalign" -f -p 4 "$out/app-release-unsigned.apk" "$out/app-release-aligned.apk"
"$build_tools/apksigner" sign \
  --ks "$keystore" --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android \
  --out "$out/app-release.apk" "$out/app-release-aligned.apk" 2>/dev/null
echo "Built $(du -h "$out/app-release.apk" | cut -f1 | tr -d ' ') release APK."

# --- install ---
adb_dev install -r "$out/app-release.apk" | tail -1
# Compile now from the bundled baseline profile instead of waiting for the watch's idle maintenance.
adb_dev shell cmd package compile -m speed-profile -f "$package" | tail -1
# Opening the app also re-posts its alarms and notifications.
adb_dev shell am start -n "$activity" >/dev/null
echo "Installed and opened on $serial."
