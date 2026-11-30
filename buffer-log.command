#!/bin/zsh
# 1.0.12: saves the phone's whole log to buffer-log.txt, for checking the buffer mode. Phone plugged in.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
if ! adb get-state >/dev/null 2>&1; then
  echo "No phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  exit 1
fi
adb logcat -d -v time > buffer-log.txt
echo "Saved buffer-log.txt ($(wc -l < buffer-log.txt | tr -d ' ') lines) in $PWD."
echo "Buffer lines:"
grep "YonderBuffer" buffer-log.txt
