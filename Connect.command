#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
adb="${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb"
if [[ ! -x "$adb" ]]; then
    adb="$(command -v adb || true)"
fi
if [[ -z "$adb" ]]; then
    echo "Install Android SDK Platform Tools, then run Connect.command again."
    exit 1
fi
if [[ "${1:-}" == disconnect ]]; then
    "$adb" -d reverse --remove tcp:8765
    echo "USB forwarding removed."
    exit
fi
if ! "$adb" -d get-state 2>/dev/null | grep -qx device; then
    echo "Connect one USB phone. Enable USB debugging and accept the prompt on the phone."
    exit 1
fi
"$adb" -d reverse tcp:8765 tcp:8765
echo "USB ready. Choose Start sharing on the Mac. Enter the code under Mac > Pair Mac on Android."
echo "To disconnect, stop sharing and unplug USB."
open mac/VYRA.app
