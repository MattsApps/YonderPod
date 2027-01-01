#!/bin/zsh
# Saves Zennor's smart play memory, the playlist and what's loaded to smartplay-state.txt (1.0.22). Phone plugged in.
cd "$(dirname "$0")"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export PATH="$ANDROID_HOME/platform-tools:$PATH"
P=com.mattsapps.yonderpod
if ! adb get-state >/dev/null 2>&1; then
  echo "No phone found. Plug it in, unlock it, accept the USB debugging prompt, then run this again."
  exit 1
fi
T=$(mktemp -d)
for f in Antennapod.db Antennapod.db-wal Antennapod.db-shm smartplay.db smartplay.db-wal smartplay.db-shm; do
  adb exec-out run-as $P cat databases/$f > "$T/$f" 2>/dev/null
  [ "$(head -c 4 "$T/$f")" = "cat:" ] && rm -f "$T/$f"
done
{
  echo "==== Zennor smart play state, saved $(date) ===="
  adb shell dumpsys package $P | grep -E "versionName|versionCode" | head -2
  echo
  echo "==== Smart plays ===="
  sqlite3 -header -column "$T/smartplay.db" "select id, name, position from smart_plays order by position;"
  echo
  for x in SmartPlayPlaylists SmartPlayState YonderNextUp; do
    echo "==== $x ===="
    adb exec-out run-as $P cat shared_prefs/$x.xml 2>&1
    echo
  done
  echo "==== Playlist (in order) ===="
  sqlite3 -header -column "$T/Antennapod.db" "select q.id as slot, i.id as item, m.id as media, f.id as feed, substr(f.title,1,30) as show, substr(i.title,1,40) as episode, m.position/60000 as pos_min, i.read as played from Queue q join FeedItems i on i.id = q.feeditem left join FeedMedia m on m.feeditem = i.id left join Feeds f on f.id = i.feed order by q.id;"
  echo
  echo "==== Smart play rules ===="
  sqlite3 "$T/smartplay.db" "select id || ' ' || name || ': ' || definition from smart_plays order by position;"
  echo
  echo "==== Unplayed downloads, longest on the phone first (1.0.37) ===="
  sqlite3 -header -column "$T/Antennapod.db" "select i.id as item, f.id as feed, substr(f.title,1,30) as show, substr(i.title,1,40) as episode, datetime(m.downloaded/1000,'unixepoch','localtime') as on_phone_since, date(i.pubDate/1000,'unixepoch','localtime') as released, m.position/60000 as pos_min, f.tags as categories from FeedItems i join FeedMedia m on m.feeditem = i.id join Feeds f on f.id = i.feed where m.downloaded > 0 and i.read != 1 order by m.downloaded;"
  echo
  echo "==== Shows set to stream (1.0.37) ===="
  sqlite3 -header -column "$T/smartplay.db" "select feed_id, mode, episode_count from feed_download_settings where mode like 'STREAM%';"
  echo
  echo "==== Recorded and Files episodes that are half-played or recently played ===="
  sqlite3 -header -column "$T/Antennapod.db" "select i.id as item, m.id as media, f.id as feed, substr(f.title,1,30) as show, substr(f.download_url,1,30) as url, substr(i.title,1,40) as episode, m.position/60000 as pos_min, i.read as played, datetime(m.last_played_time/1000,'unixepoch','localtime') as last_played from FeedItems i join FeedMedia m on m.feeditem = i.id join Feeds f on f.id = i.feed where (f.download_url like 'antennapod_local:%' or f.title like '%NTS%') and (m.position > 0 or m.last_played_time > 0) order by m.last_played_time desc limit 30;"
  echo
  echo "==== Episode end log on the phone (last 60 lines) ===="
  adb exec-out run-as $P cat no_backup/episode-end-log.txt 2>&1 | tail -60
} > smartplay-state.txt 2>&1
rm -rf "$T"
echo "Saved smartplay-state.txt. You can close this window."
