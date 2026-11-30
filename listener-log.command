#!/bin/zsh
# 1.0.13: shows the User-Agent Yonder sent to each station (live, live pause, recordings) and each station's stored code. Phone plugged in.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
if ! adb get-state >/dev/null 2>&1; then
  echo "No phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  exit 1
fi
adb logcat -d -v time > listener-log.txt
echo "Saved listener-log.txt in $PWD."
echo
echo "== What Yonder sent (newest last) =="
grep -E "YonderListener|LiveBuffer.*User-Agent|Recording requests send User-Agent" listener-log.txt | tail -30
echo
echo "== Each station's code on the phone (tag_<station number>) =="
adb exec-out run-as com.mattsapps.yonderpod cat shared_prefs/YonderRadio.xml 2>&1 | grep "tag_"
