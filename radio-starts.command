#!/bin/zsh
# Copies Zennor's diary of live radio starts to radio-starts.txt, slowest first (1.0.35). Phone plugged in and unlocked.
# The diary holds the last 100 starts. First one line for each start, then the steps of each.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
P=com.mattsapps.yonderpod
if ! adb get-state >/dev/null 2>&1; then
  echo "No phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  exit 1
fi
T=$(mktemp)
adb exec-out run-as $P cat no_backup/radio-starts.txt 2>/dev/null | tr -d '\r' | grep -E "^[0-9]+	" | sort -t "	" -k1,1nr > "$T"
if [ ! -s "$T" ]; then
  echo "No radio starts on the phone yet (or this isn't the test build). Play a station, then run this again."
  rm -f "$T"
  exit 1
fi
{
  echo "==== Zennor radio starts, saved $(date) ===="
  echo "$(wc -l < "$T" | tr -d ' ') starts, $(awk -F '\t' '$1 > 5000' "$T" | wc -l | tr -d ' ') over 5 seconds, $(grep -c "GAVE UP" "$T") gave up. Slowest first."
  echo
  awk -F '\t' '{ print NR ". " $2 }' "$T"
  echo
  echo "==== The steps of each start (milliseconds since the tap) ===="
  awk -F '\t' '{ print ""; print NR ". " $2; for (i = 3; i <= NF; i++) print "   " $i }' "$T"
} > radio-starts.txt
rm -f "$T"
head -14 radio-starts.txt
echo
echo "Saved radio-starts.txt. You can close this window."
