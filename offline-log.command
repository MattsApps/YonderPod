#!/bin/zsh
# 1.0.25: saves what Zennor logged about offline playlist rows to offline-log.txt. Phone plugged in.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
if ! adb get-state >/dev/null 2>&1; then
  echo "No phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  exit 1
fi
adb logcat -d -v time | grep -E "OfflineRows" | tail -300 > offline-log.txt
echo "Saved offline-log.txt ($(wc -l < offline-log.txt | tr -d ' ') lines) in $PWD. You can close this window."
