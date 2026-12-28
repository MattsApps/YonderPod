#!/bin/zsh
# 1.0.12: records Zennor's cold-start timing lines into cold-start-log.txt (added to the end, never replaced).
# Phone plugged in and unlocked. It walks you through: 1 warm-up, then 5 starts from the widget, then 5 from the
# app icon. Each run: pause Zennor, swipe it away in Recents, then start it the way it asks.
# A run where Zennor was still running isn't a cold start: it's marked "not cold" and asked again.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
OUT="$PWD/cold-start-log.txt"
PKG=com.mattsapps.yonderpod
if ! adb get-state >/dev/null 2>&1; then
  echo "No phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  exit 1
fi
{
  echo
  echo "######## $(date '+%Y-%m-%d %H:%M') ########"
  echo "Phone: $(adb shell getprop ro.product.model) / Android $(adb shell getprop ro.build.version.release)"
  adb shell dumpsys package $PKG | grep -E "versionName|flags=" | head -2
} >> "$OUT"

one_run() {
  local label="$1" how="$2"
  while true; do
    echo
    echo "---- $label ----"
    echo "Pause Zennor if it's playing, swipe it away in Recents, go to the home screen, then press Enter."
    read
    adb shell am kill $PKG
    sleep 2
    if adb shell pidof $PKG >/dev/null 2>&1; then
      echo "Zennor is still running. Wait 10 seconds, swipe it away again, then press Enter."
      read
      adb shell am kill $PKG
      sleep 2
    fi
    adb logcat -c
    echo "$how When you hear sound, press Enter."
    read
    sleep 1
    local lines
    lines=$(adb logcat -d -v time -s ColdStart:I ActivityTaskManager:I | grep -E "ColdStart|Displayed.*yonderpod")
    if echo "$lines" | grep -q "Application setup starts"; then
      { echo "== $label (cold) =="; echo "$lines"; } >> "$OUT"
      echo "Saved."
      echo "$lines" | grep -E "first audio|Displayed"
      return
    fi
    { echo "== $label (not cold: Zennor was still running, not counted) =="; echo "$lines"; } >> "$OUT"
    echo "That wasn't a cold start (Zennor was still running). Let's do it again."
  done
}

echo "Turn Bluetooth off and unplug any headphones, so the sound comes from the phone's own speaker."
echo "Use the same downloaded episode throughout."

one_run "warm-up (not counted)" "Tap the widget's play button."
for i in 1 2 3 4 5; do one_run "widget $i" "Tap the widget's play button."; done
for i in 1 2 3 4 5; do one_run "app icon $i" "Tap Zennor's app icon, then tap the big play button as soon as you can see it."; done
echo
echo "All done. Saved in cold-start-log.txt. Pause Zennor if you like; you can close this window."
