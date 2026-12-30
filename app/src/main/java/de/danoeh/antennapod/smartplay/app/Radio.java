package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.util.Log;

import org.greenrobot.eventbus.EventBus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.FeedPreferences;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.database.FeedDatabaseWriter;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.storage.preferences.RadioPreferences;

public final class Radio {
    private static final String TAG = "Radio";

    private Radio() {
    }

    public static boolean isRadioFeed(Feed feed) {
        return feed != null && Feed.RADIO_DOWNLOAD_URL.equals(feed.getDownloadUrl());
    }

    public static synchronized Feed radioFeed(Context context) {
        for (Feed feed : DBReader.getFeedList()) {
            if (isRadioFeed(feed)) {
                return withItems(feed.getId());
            }
        }
        Feed feed = new Feed(Feed.RADIO_DOWNLOAD_URL, null, context.getString(R.string.radio_title));
        feed.setState(Feed.STATE_NOT_SUBSCRIBED);
        feed.setItems(new ArrayList<>());
        Feed saved = FeedDatabaseWriter.updateFeed(context, feed, false);
        FeedPreferences preferences = saved.getPreferences();
        if (preferences != null) {
            preferences.setKeepUpdated(false);
            try {
                DBWriter.setFeedPreferences(preferences).get();
            } catch (Exception e) {
                Log.e(TAG, "Could not save preferences", e);
            }
        }
        return withItems(saved.getId());
    }

    private static Feed withItems(long feedId) {
        Feed full = DBReader.getFeed(feedId, false, 0, Integer.MAX_VALUE);
        if (full.getItems() == null) {
            full.setItems(new ArrayList<>());
        }
        return full;
    }

    public static List<FeedItem> stations(Context context) {
        List<FeedItem> result = new ArrayList<>();
        for (FeedItem item : radioFeed(context).getItems()) {
            if (item.getMedia() != null) {
                result.add(item);
            }
        }
        Collections.sort(result, (a, b) -> a.getTitle().toLowerCase(Locale.getDefault())
                .compareTo(b.getTitle().toLowerCase(Locale.getDefault())));
        return result;
    }

    public static synchronized FeedItem add(Context context, String name, String streamUrl, String mimeType,
                                            String homepage, String logoUrl, RadioPreferences.Station details) {
        Feed feed = radioFeed(context);
        for (FeedItem existing : feed.getItems()) {
            if (existing.getMedia() != null && streamUrl.equals(existing.getMedia().getDownloadUrl())) {
                return existing;
            }
        }
        String guid = Feed.RADIO_GUID_PREFIX + UUID.randomUUID();
        FeedItem item = new FeedItem(0, name, guid, homepage, new Date(), FeedItem.UNPLAYED, feed);
        item.disableAutoDownload();
        if (logoUrl != null && !logoUrl.isEmpty()) {
            item.setImageUrl(logoUrl);
        }
        FeedMedia media = new FeedMedia(0, item, 0, 0, 0, mimeType, null, streamUrl, 0, null, 0, 0);
        item.setMedia(media);
        feed.getItems().add(item);
        FeedDatabaseWriter.updateFeed(context, feed, false);
        FeedItem saved = DBReader.getFeedItemByGuidOrEpisodeUrl(guid, streamUrl);
        if (saved != null) {
            RadioPreferences.set(saved.getId(), details);
            RadioPreferences.listenerTag(saved.getId());
        }
        EventBus.getDefault().post(new ChangedEvent());
        return saved != null ? saved : item;
    }

    public static final class ChangedEvent {
    }

    public static void update(FeedItem station, String name, String logoUrl, RadioPreferences.Quality quality,
                              String streamUrl) {
        try {
            station.setTitle(name);
            station.setImageUrl(logoUrl == null || logoUrl.isEmpty() ? null : logoUrl);
            DBWriter.setFeedItem(station, false).get();
            FeedMedia media = station.getMedia();
            if (media != null && streamUrl != null && streamUrl.startsWith("http")
                    && !streamUrl.equals(media.getDownloadUrl())) {
                String mimeType = media.getMimeType();
                try {
                    StreamCheck.Result check = StreamCheck.check(streamUrl);
                    streamUrl = check.streamUrl;
                    mimeType = check.mimeType;
                } catch (Exception e) {
                    Log.d(TAG, "Could not check " + streamUrl);
                }
                media.setStreamUrl(streamUrl, mimeType);
                DBWriter.setFeedMedia(media).get();
            }
            RadioPreferences.set(station.getId(), RadioPreferences.get(station.getId()).withQuality(quality));
        } catch (Exception e) {
            Log.e(TAG, "Could not save station", e);
        }
        EventBus.getDefault().post(new ChangedEvent());
    }

    /**
     * Deletes a station and everything recorded from it, now (0.9.34). Callers stop playback first (live, live
     * pause or one of its recordings: see RadioFragment). For each recorded show: a recording running now is
     * thrown away, its schedule and alarms are cancelled, held and saved recordings are deleted with their files,
     * and the show's page goes (Recordings.remove, the same as "delete this show").
     */
    public static void delete(Context context, FeedItem station) {
        for (RecordingStore.Show show : Recordings.showsFor(context, station.getId())) {
            try {
                Recordings.remove(context, show);
            } catch (Exception e) {
                Log.e(TAG, "Could not delete recorded show " + show.name, e);
            }
        }
        try {
            DBWriter.deleteFeedItems(context, Collections.singletonList(station)).get();
            HomeShortcuts.stationDeleted(context, station);
            RadioPreferences.remove(station.getId());
            Recordings.dropDeadEntries();
        } catch (Exception e) {
            Log.e(TAG, "Could not delete station", e);
        }
        EventBus.getDefault().post(new ChangedEvent());
    }

    /** True if what's loaded is this station, live or behind live, or one of its recordings. Off the main thread. */
    static boolean isLoadedFrom(Context context, FeedItem station, FeedMedia loaded) {
        if (loaded.getItem() == null) {
            return false;
        }
        if (loaded.getItem().getId() == station.getId()) {
            return true;
        }
        for (RecordingStore.Show show : Recordings.showsFor(context, station.getId())) {
            if (loaded.getItem().getFeedId() == show.feedId) {
                return true;
            }
        }
        return false;
    }

    private static final String STATE_PREFS = "YonderRadioState";
    private static final String KEY_LAST_STATION = "lastStation";
    private static final String KEY_SHORT_NAME = "shortName-";

    public static void setLastStation(Context context, long stationItemId) {
        context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_STATION, stationItemId).apply();
    }

    public static FeedItem lastStation(Context context) {
        FeedMedia current = DBReader.getFeedMedia(PlaybackPreferences.getCurrentlyPlayingFeedMediaId());
        if (current != null && current.isLiveRadio() && current.getItem() != null) {
            return current.getItem();
        }
        long id = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_STATION, -1);
        // 1.0.30: found by itself, so the play circle needn't wait for every station to be read.
        FeedItem last = id > 0 ? DBReader.getFeedItem(id) : null;
        if (last != null && last.getMedia() != null && isRadioFeed(last.getFeed())) {
            return last;
        }
        List<FeedItem> stations = stations(context);
        for (FeedItem station : stations) {
            if (station.getId() == id) {
                return station;
            }
        }
        return stations.isEmpty() ? null : stations.get(0);
    }

    public static String shortName(Context context, FeedItem station) {
        String name = context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_SHORT_NAME + station.getId(), "");
        return name.isEmpty() ? (station.getTitle() != null ? station.getTitle() : "") : name;
    }

    public static void setShortName(Context context, long stationItemId, String name) {
        context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_SHORT_NAME + stationItemId, name == null ? "" : name.trim()).apply();
    }

    public static boolean isPlaying(FeedItem station) {
        return station.getMedia() != null
                && PlaybackPreferences.getCurrentlyPlayingFeedMediaId() == station.getMedia().getId();
    }
}
