#!/usr/bin/env bash
# Connects adb to the watch over Wi-Fi, pairing first if needed.
#
# The watch's IP and ports change, so they are found over mDNS (the watch advertises them while
# Wireless debugging is on). The pairing code also changes each time, so the script asks for the
# one on screen once the watch's Pair new device dialog is open.
#
#   scripts/watch-connect.sh            # connect, pairing if the watch isn't paired yet
#   scripts/watch-connect.sh --pair     # always pair first (e.g. after the watch forgot this computer)

set -euo pipefail

force_pair=false
for arg in "$@"; do
  case "$arg" in
    --pair) force_pair=true ;;
    -h|--help) sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "Unknown argument: $arg (see --help)" >&2; exit 2 ;;
  esac
done

# --- adb ---
if command -v adb >/dev/null 2>&1; then
  ADB=adb
else
  ADB="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}/platform-tools/adb"
  [[ -x "$ADB" ]] || { echo "adb not found. Install Android SDK platform-tools or set ANDROID_HOME." >&2; exit 1; }
fi
"$ADB" start-server >/dev/null

# Prints the IP:port of the first advertised service of type $1, or nothing.
service_addr() {
  "$ADB" mdns services 2>/dev/null | awk -v t="$1" '$2 ~ t { print $3; exit }'
}

# Waits up to $2 seconds for a service of type $1 and prints its IP:port.
wait_for_service() {
  local type="$1" secs="$2" addr=""
  for ((i = 0; i < secs; i++)); do
    addr="$(service_addr "$type")"
    [[ -n "$addr" ]] && { echo "$addr"; return 0; }
    sleep 1
  done
  return 1
}

# A wireless device already in `adb devices`, if any.
connected_device() {
  "$ADB" devices | awk 'NR > 1 && $2 == "device" && ($1 ~ /_adb-tls-connect/ || $1 ~ /:[0-9]+$/) { print $1; exit }'
}

# Tries to connect to the advertised connect service within $1 seconds.
try_connect() {
  local addr
  addr="$(wait_for_service _adb-tls-connect "$1")" || return 1
  "$ADB" connect "$addr" | grep -q "connected to" || return 1
  echo "Connected to $addr"
}

# --- already connected? ---
if ! $force_pair; then
  if dev="$(connected_device)" && [[ -n "$dev" ]]; then
    echo "Already connected: $dev"
    exit 0
  fi
  echo "Looking for the watch (Wireless debugging must be on)..."
  if try_connect 8; then exit 0; fi
  echo "Couldn't connect without pairing."
fi

# --- pair ---
echo "On the watch: Wireless debugging → Pair new device. Waiting for it..."
if ! pair_addr="$(wait_for_service _adb-tls-pairing 60)"; then
  echo "The watch didn't show up over mDNS."
  read -r -p "Enter the IP:port shown under the pairing code: " pair_addr
fi
paired=false
for attempt in 1 2; do
  read -r -p "Pairing code shown on the watch: " code
  code="$(echo "$code" | tr -d '[:space:]')"
  if "$ADB" pair "$pair_addr" "$code" | tee /dev/stderr | grep -q "Successfully paired"; then
    paired=true
    break
  fi
done
$paired || exit 1

# --- connect ---
# adb often connects on its own right after pairing.
for ((i = 0; i < 5; i++)); do
  if dev="$(connected_device)" && [[ -n "$dev" ]]; then
    echo "Connected: $dev"
    exit 0
  fi
  sleep 1
done
if try_connect 20; then exit 0; fi

echo "Paired, but couldn't connect automatically. Use the IP:port on the Wireless debugging screen:" >&2
echo "  $ADB connect <watch-ip>:<port>" >&2
exit 1
