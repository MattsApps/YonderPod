#!/bin/zsh
# Saves what Yonder logged about a radio recording that skips, to skip-log.txt (whole log in skip-log-full.txt). Phone plugged in.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
P=com.mattsapps.yonderpod
if ! adb get-state >/dev/null 2>&1; then
  echo "No phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  exit 1
fi
adb logcat -d -v time > skip-log-full.txt 2>&1
{
  echo "==== Yonder skip log, saved $(date) ===="
  adb shell getprop ro.product.model
  adb shell dumpsys package $P | grep -E "versionName|versionCode" | head -2
  echo
  echo "==== Recorder and recordings ===="
  grep -E "Recorder|Recordings|RecordingService|YonderBuffer" skip-log-full.txt | tail -300
  echo
  echo "==== Player ===="
  grep -E "M3PlaybackService|ExoPlayer|EventLogger|MediaCodec.*(rror|xception)|AudioTrack.*(nderrun|rror)|AudioSink|AndroidRuntime" skip-log-full.txt | tail -300
  echo
  echo "==== Recording check log on the phone (1.0.13; locks and summaries since 1.0.14) ===="
  adb exec-out run-as $P cat no_backup/recording-check-log.txt 2>&1 | tail -200
  echo
  echo "==== Wake locks and Wi-Fi locks Yonder holds right now (1.0.14) ===="
  adb shell dumpsys power | grep -E "yonder:(live|quick)Recording" || echo "No Yonder wake lock held."
  adb shell dumpsys wifi | grep -E "yonder:(live|quick)Recording" | head -5 || true
  echo
  echo "==== Recording files on the phone ===="
  adb exec-out run-as $P sh -c 'ls -laR files 2>/dev/null | grep -iE "record|\.yrec|\.part|^files"' 2>&1 | head -60
  adb exec-out run-as $P sh -c 'ls -la no_backup 2>/dev/null' 2>&1 | head -40
} > skip-log.txt 2>&1
echo "Saved skip-log.txt and skip-log-full.txt. You can close this window."
