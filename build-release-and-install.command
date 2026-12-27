#!/bin/zsh
# 1.0.12: builds a RELEASE-type Yonder (shrunk and optimised, like the Play version) and installs it on the
# USB-connected phone, over the debug build already there, for measuring cold start.
# It is signed with this Mac's debug key (the same key as the debug builds), so Android treats it as an update:
# nothing is uninstalled and your shows, smart plays and recordings stay. Never upload it to Play.
# If the install is refused, nothing on the phone changes. This script never uninstalls anything.
cd "$(dirname "$0")"
LOG="$PWD/build-log.txt"
exec > >(tee "$LOG") 2>&1

export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export JAVA_OPTS="--enable-native-access=ALL-UNNAMED"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$JAVA_HOME/bin:$PATH"
[ -f local.properties ] || echo "sdk.dir=$ANDROID_HOME" > local.properties

echo "== Phone =="; adb devices -l
if ! adb get-state >/dev/null 2>&1; then
  echo "STOP: no phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  echo "== DONE (no install) =="; exit 1
fi
echo "Phone model: $(adb shell getprop ro.product.model) / Android $(adb shell getprop ro.build.version.release)"
echo "== Podcast apps already on phone =="; adb shell pm list packages | grep -i -E "beyondpod|antennapod|yonderpod"
echo "== Yonder on the phone now =="; adb shell dumpsys package com.mattsapps.yonderpod | grep -E "versionName|versionCode|flags=" | head -4

echo "== Building and installing (release type, debug key) =="
./gradlew --console=plain -PlocalRelease -PownPhone :app:installPlayRelease
RESULT=$?
if [ $RESULT -eq 0 ]; then
  echo "== Yonder on the phone after install (no DEBUGGABLE flag means the release build) =="
  adb shell dumpsys package com.mattsapps.yonderpod | grep -E "versionName|versionCode|flags=" | head -4
  echo "== Podcast apps on phone after install =="; adb shell pm list packages | grep -i -E "beyondpod|antennapod|yonderpod"
elif grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE\|signatures do not match" "$LOG"; then
  echo "STOP: the phone's Yonder was signed with a different key, so Android refused the install."
  echo "Nothing on the phone changed. Do NOT uninstall Yonder. Send build-log.txt to the coding chat."
fi
echo "== DONE (exit $RESULT) =="
