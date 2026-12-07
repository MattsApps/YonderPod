#!/bin/zsh
# Saves the show page's "Header gap" lines from the phone to header-log.txt.
# Open a show's page on the phone first, then plug it in, unlock it and double-click this file.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
if ! adb get-state >/dev/null 2>&1; then
  echo "No phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  exit 1
fi
adb logcat -d -v time | grep -E "Header gap" > header-log.txt
echo "Saved header-log.txt ($(wc -l < header-log.txt | tr -d ' ') lines). You can close this window."
