#!/bin/zsh
# Checks Apple's topic charts and Matt's picks, and saves the answers to apple-check.txt (1.0.38). No phone needed.
cd "$(dirname "$0")"
OUT=apple-check.txt
C=nz
echo "==== Apple check, saved $(date) ====" > $OUT
echo "==== Topic charts ($C) ====" >> $OUT
for t in Comedy:1303 News:1489 Politics:1527 "True crime:1488" History:1487 Science:1533 Sport:1545 "Society and culture:1324" Business:1321 Technology:1318 Arts:1301 Health:1512 Education:1304 Music:1310 Fiction:1483 "Kids and family:1305" Religion:1314 "TV and film:1309"; do
  name=${t%%:*}; id=${t##*:}
  echo "Checking $name"
  curl -s -m 20 "https://itunes.apple.com/$C/rss/toppodcasts/limit=25/genre=$id/explicit=true/json" \
    | plutil -convert xml1 -o - - 2>/dev/null > /tmp/zennor-chart.xml
  {
    echo "$name ($id): $(grep -c '<key>im:name</key>' /tmp/zennor-chart.xml) shows, $(grep -c '<key>summary</key>' /tmp/zennor-chart.xml) with descriptions"
    grep -A4 '<key>im:name</key>' /tmp/zennor-chart.xml | grep '<string>' | head -3
    echo "  categories: $(grep -A12 '<key>category</key>' /tmp/zennor-chart.xml | grep -A1 '<key>label</key>' | grep '<string>' | sort | uniq -c | sort -rn | head -3 | tr -s ' ' | tr '\n' ';')"
  } >> $OUT
  sleep 1
done
echo "==== Matt's picks ====" >> $OUT
for q in "Answer Me This" "Crushed Margaret Cabourn-Smith" "The Bugle" "Three Bean Salad" "You're Dead to Me" "Freakonomics Radio" "Bear Hunt" "The Rest Is Politics" "Pod Save the World"; do
  echo "Looking up $q"
  echo "---- $q" >> $OUT
  curl -s -m 20 -G "https://itunes.apple.com/search" --data-urlencode "term=$q" -d media=podcast -d limit=6 -d country=$C > /tmp/zennor-pick.json
  for i in 0 1 2 3 4 5; do
    id=$(plutil -extract results.$i.collectionId raw -o - /tmp/zennor-pick.json 2>/dev/null) || break
    [[ "$id" == <-> ]] || break
    title=$(plutil -extract results.$i.collectionName raw -o - /tmp/zennor-pick.json 2>/dev/null)
    maker=$(plutil -extract results.$i.artistName raw -o - /tmp/zennor-pick.json 2>/dev/null)
    feed=$(plutil -extract results.$i.feedUrl raw -o - /tmp/zennor-pick.json 2>/dev/null)
    kind=$(curl -sL -m 30 "$feed" | tr '\n' ' ' | grep -o '<itunes:type>[^/]*</itunes:type>' | head -1)
    echo "$id | $title | $maker | $feed | ${kind:-no type}" >> $OUT
  done
  sleep 1
done
rm -f /tmp/zennor-chart.xml /tmp/zennor-pick.json
echo
echo "Saved apple-check.txt. You can close this window."
