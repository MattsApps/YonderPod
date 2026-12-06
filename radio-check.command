#!/bin/zsh
# Saves Yonder's recorded-show settings, waiting downloads and alarms to radio-check.txt (1.0.14). Phone plugged in.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
P=com.mattsapps.yonderpod
if ! adb get-state >/dev/null 2>&1; then
  echo "No phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  exit 1
fi
T=$(mktemp -d)
for f in recordings.db recordings.db-wal recordings.db-shm; do
  adb exec-out run-as $P cat databases/$f > "$T/$f" 2>/dev/null
done
# WorkManager's database lives in databases/ (newer WorkManager) or no_backup/ (older); a missing file's error
# text must not be taken for the database, so the folder whose copy starts "SQLite format 3" is used (1.0.15).
for d in databases no_backup files; do
  adb exec-out run-as $P cat $d/androidx.work.workdb > "$T/androidx.work.workdb" 2>/dev/null
  if [ "$(head -c 15 "$T/androidx.work.workdb")" = "SQLite format 3" ]; then
    for f in androidx.work.workdb-wal androidx.work.workdb-shm; do
      adb exec-out run-as $P cat $d/$f > "$T/$f" 2>/dev/null
      [ "$(head -c 4 "$T/$f")" = "cat:" ] && rm -f "$T/$f"
    done
    break
  fi
done
{
  echo "==== Yonder radio check, saved $(date) ===="
  adb shell dumpsys package $P | grep -E "versionName|versionCode" | head -2
  echo
  echo "==== Recorded shows ===="
  sqlite3 -header -column "$T/recordings.db" "select id, name, zone, weekdays, start_minute, end_minute, method, rewind, prefer_live as live_next, stopped, mobile, substr(source, 1, instr(source || '?', '?') - 1) as source, status, datetime(last_saved/1000,'unixepoch','localtime') as last_saved, datetime(last_missed/1000,'unixepoch','localtime') as last_missed, datetime(created/1000,'unixepoch','localtime') as created from shows;"
  echo
  echo "==== Waiting to be published ===="
  sqlite3 -header -column "$T/recordings.db" "select id, show, datetime(airing_start/1000,'unixepoch','localtime') as airing from pending;"
  echo
  echo "==== Recording downloads (WorkManager) ===="
  sqlite3 -header -column "$T/androidx.work.workdb" "select w.id, n.name, w.state, w.run_attempt_count as tries, datetime(w.last_enqueue_time/1000,'unixepoch','localtime') as enqueued, w.initial_delay/60000 as delay_min, w.required_network_type as network from workspec w left join workname n on n.work_spec_id = w.id where w.worker_class_name like '%Recording%' order by w.last_enqueue_time desc limit 30;"
  echo
  echo "==== Recording alarms ===="
  adb shell dumpsys alarm | grep -B2 -A3 "yonderpod-recording" | head -40
  echo
  echo "==== Recording settings flags ===="
  adb exec-out run-as $P cat shared_prefs/YonderRecordings.xml 2>&1 | grep -iE "recheck|quickUnsupported|methodsRechecked"
  echo
  echo "==== Recording check log (last 60 lines) ===="
  adb exec-out run-as $P cat no_backup/recording-check-log.txt 2>&1 | tail -60
} > radio-check.txt 2>&1
rm -rf "$T"
echo "Saved radio-check.txt. You can close this window."
