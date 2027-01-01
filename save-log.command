#!/bin/zsh
# Saves the phone's whole log as it stands now (nothing is cleared) to matt-log5.txt.
# Plug the phone in and unlock it, then double-click this file.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
if ! adb get-state >/dev/null 2>&1; then
  echo "No phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  exit 1
fi
adb logcat -d -v time > matt-log5.txt
echo "Saved matt-log5.txt ($(wc -l < matt-log5.txt | tr -d ' ') lines) in $PWD. You can close this window."
