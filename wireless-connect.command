#!/bin/zsh
# Connects the phone over Wi-Fi (Wireless debugging) instead of USB, so build-and-install.command works.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
echo "On the phone: Settings > Developer options > Wireless debugging (turn it on, tap it)."
echo
read "PAIRNOW?Pair first? Needed the first time, or if connecting fails (y/n): "
if [[ "$PAIRNOW" == [yY]* ]]; then
  echo "Tap 'Pair device with pairing code'. Keep that box open."
  read "PAIRADDR?Type the IP address & Port shown in the box (like 192.168.1.20:37099): "
  read "PAIRCODE?Type the Wi-Fi pairing code (6 digits): "
  [[ "$PAIRADDR" != *:* ]] && PAIRADDR="${PAIRADDR%.*}:${PAIRADDR##*.}"
  adb pair "$PAIRADDR" "$PAIRCODE"
  echo
fi
echo "Now look at the main Wireless debugging screen (not the pairing box)."
read "ADDR?Type the IP address & Port shown there (the port is different from the pairing one): "
[[ "$ADDR" != *:* ]] && ADDR="${ADDR%.*}:${ADDR##*.}"
adb connect "$ADDR"
echo
adb devices -l
if adb get-state >/dev/null 2>&1; then
  echo "Connected. You can now run build-and-install.command."
else
  echo "Not connected yet. Check the phone and Mac are on the same Wi-Fi, then run this again and pair first."
fi
