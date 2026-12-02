#!/bin/zsh
# Shows any wake lock or Wi-Fi lock Yonder holds right now (1.0.14). Phone plugged in.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
if ! adb get-state >/dev/null 2>&1; then
  echo "No phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  exit 1
fi
echo "==== Wake locks held by Yonder, $(date) ===="
adb shell dumpsys power | grep -E "yonder:(live|quick)Recording" || echo "None: Yonder holds no wake lock."
echo
echo "==== Wi-Fi locks held by Yonder ===="
adb shell dumpsys wifi | grep -E "yonder:(live|quick)Recording" | head -5 || true
echo
echo "==== Last lock lines in the recording check log ===="
adb exec-out run-as com.mattsapps.yonderpod cat no_backup/recording-check-log.txt 2>/dev/null | grep -E "Locks:|Summary:" | tail -12
