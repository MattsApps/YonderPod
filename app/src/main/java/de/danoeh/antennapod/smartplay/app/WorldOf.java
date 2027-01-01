package de.danoeh.antennapod.smartplay.app;

import android.content.Context;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.playback.service.Media3PlaybackService;
import de.danoeh.antennapod.smartplay.worlds.WorldPages;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.NextUpPreferences;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.storage.preferences.UserPreferences;

/**
 * Which world something belongs to (1.0.2: each world offers its own). Live radio is Radio. Books, own-audio
 * folders and Added files are Files while the Files world is shown (with it hidden they join Podcasts, as the
 * Podcasts screen already did for books). Radio recordings are Radio unless played inside a podcast smart play
 * (1.0.7). Everything else is Podcasts. Runs off the main thread: it may read the database.
 */
final class WorldOf {
    static final int NONE = -1;
    /** How far back to look for the last podcast played. */
    private static final int RECENT = 40;

    private WorldOf() {
    }

    /** Book ids when the Files world is shown, otherwise none (books then count as podcasts). */
    static Set<Long> filesBooks(Context context) {
        return UserPreferences.isWorldShown(WorldPages.BOOKS) ? Books.bookIds(context) : new HashSet<>();
    }

    static int of(@Nullable FeedMedia media, Set<Long> books) {
        if (media == null) {
            return NONE;
        }
        if (media.isLiveRadio()) {
            return WorldSurface.RADIO;
        }
        FeedItem item = media.getItem();
        if (item != null && isRadioRecording(media) && UserPreferences.isWorldShown(WorldPages.RADIO)) {
            return WorldSurface.RADIO;
        }
        if (item != null && UserPreferences.isWorldShown(WorldPages.BOOKS)) {
            Feed feed = item.getFeed();
            if (books.contains(item.getFeedId())
                    || (feed != null && (LocalFolders.isAddedFiles(feed)
                    || (feed.isLocalFeed() && !Recordings.isRecordingsFeed(feed))))) {
                return WorldSurface.BOOKS;
            }
        }
        return WorldSurface.PODCASTS;
    }

    /** The world of what is playing right now (not paused), or NONE. */
    static int playing(Context context) {
        if (!Media3PlaybackService.isRunning
                || PlaybackPreferences.getCurrentPlayerStatus() != PlaybackPreferences.PLAYER_STATUS_PLAYING) {
            return NONE;
        }
        long id = PlaybackPreferences.getCurrentlyPlayingFeedMediaId();
        if (id == PlaybackPreferences.NO_MEDIA_PLAYING) {
            return NONE;
        }
        return of(DBReader.getFeedMedia(id), filesBooks(context));
    }

    /**
     * The podcast played most recently, if it can be resumed (not finished, show still followed); null if the
     * latest podcast was finished or none has been played, so the caller falls back to what play would play.
     * An episode marked played but with a place kept is part-way through, not finished (1.0.10).
     */
    @Nullable
    static FeedMedia lastPodcast(Set<Long> books) {
        List<FeedItem> recent = DBReader.getRecentlyPlayed(RECENT);
        for (FeedItem item : recent) {
            FeedMedia media = item.getMedia();
            if (media == null || of(media, books) != WorldSurface.PODCASTS) {
                continue;
            }
            Feed feed = item.getFeed();
            boolean followed = feed != null && feed.getState() == Feed.STATE_SUBSCRIBED;
            // 1.0.10: finished means marked played with no place kept. Marking played clears the place, so a
            // played episode with a place was started again afterwards and is part-way through (seen on a show
            // whose whole back catalogue was marked played, yet still downloaded and in the smart play).
            boolean finished = item.isPlayed() && media.getPosition() <= 0;
            return !finished && followed ? media : null;
        }
        return null;
    }

    /**
     * 1.0.10: the podcast played most recently, finished or not, for the Podcasts screen to show while another
     * world's smart play (a book's, say) is highlighted. Null if no podcast has been played.
     */
    @Nullable
    static FeedMedia lastPodcastPlayed(Set<Long> books) {
        for (FeedItem item : DBReader.getRecentlyPlayed(RECENT)) {
            FeedMedia media = item.getMedia();
            if (media != null && of(media, books) == WorldSurface.PODCASTS) {
                return media;
            }
        }
        return null;
    }

    /**
     * 1.0.7: a radio recording belongs to Radio unless it was played inside a podcast smart play (noted by the
     * player as each recording starts, NextUpPreferences.noteRecordingStarted). 1.0.5 worked this out from the
     * world being played from now, so a recording played from its show's page, the next recording in Radio, and
     * every recording once another world was played all counted as podcasts.
     */
    static boolean isRadioRecording(FeedMedia media) {
        FeedItem item = media.getItem();
        if (item == null) {
            return false;
        }
        Feed feed = item.getFeed() != null ? item.getFeed() : DBReader.getFeed(item.getFeedId(), false, 0, 0);
        return Recordings.isRecordingsFeed(feed) && !NextUpPreferences.isPodcastRecording(media.getId());
    }

    /** 1.0.5: what carries on in Radio (the next ready recording, then the station live) or among added files. */
    @Nullable
    static FeedItem next(Context context, FeedItem finished, int world) {
        FeedItem next = following(context, finished, world);
        if (next != null && next.getMedia() != null && next.getMedia().isLiveRadio()) {
            Radio.setLastStation(context, next.getId());
        }
        return next;
    }

    @Nullable
    static FeedItem following(Context context, FeedItem finished, int world) {
        List<FeedItem> candidates = new ArrayList<>();
        if (world == NextUpPreferences.WORLD_RADIO) {
            candidates = readyRecordings(context, finished);
        } else if (world == NextUpPreferences.WORLD_ADDED_FILES) {
            for (Feed feed : DBReader.getFeedList()) {
                if (feed.getState() == Feed.STATE_SUBSCRIBED && LocalFolders.isAddedFiles(feed)) {
                    candidates.addAll(DBReader.getFeedItemList(feed, FeedItemFilter.unfiltered(),
                            SortOrder.DATE_NEW_OLD, 0, Integer.MAX_VALUE));
                }
            }
        }
        FeedItem following = following(candidates, finished.getId());
        if (following != null) {
            return following;
        }
        if (world == NextUpPreferences.WORLD_RADIO) {
            // No more ready recordings: we're in Radio, so the station the last one came from plays live.
            RecordingStore.Show show = RecordingStore.getInstance(context).showForFeed(finished.getFeedId());
            FeedItem station = show != null ? DBReader.getFeedItem(show.stationItemId) : null;
            if (station != null && station.getMedia() != null) {
                return station;
            }
        }
        return null;
    }

    /** 1.0.32: the next ready recording only, never the station live. */
    @Nullable
    static FeedItem nextRecording(Context context, long finishedItemId) {
        return following(readyRecordings(context, null), finishedItemId);
    }

    static Map<Long, List<Integer>> stationCounts(Context context) {
        Map<Long, List<Integer>> counts = new HashMap<>();
        for (RecordingStore.Show show : RecordingStore.getInstance(context).getShows()) {
            List<Integer> before = counts.get(show.stationItemId);
            int shows = (before != null ? before.get(0) : 0) + (show.stopped ? 0 : 1);
            int ready = (before != null ? before.get(1) : 0) + readyFrom(show).size();
            counts.put(show.stationItemId, Arrays.asList(shows, ready));
        }
        return counts;
    }

    private static List<FeedItem> readyRecordings(Context context, @Nullable FeedItem finished) {
        List<FeedItem> recordings = new ArrayList<>();
        for (RecordingStore.Show show : RecordingStore.getInstance(context).getShows()) {
            recordings.addAll(readyFrom(show));
        }
        if (finished != null) {
            recordings.removeIf(item -> item.getId() == finished.getId());
            recordings.add(finished);
        }
        Collections.sort(recordings, (a, b) -> time(a) != time(b) ? Long.compare(time(b), time(a))
                : Long.compare(b.getId(), a.getId()));
        return recordings;
    }

    private static List<FeedItem> readyFrom(RecordingStore.Show show) {
        List<FeedItem> recordings = new ArrayList<>();
        Feed feed = DBReader.getFeed(show.feedId, false, 0, 0);
        if (feed == null) {
            return recordings;
        }
        for (FeedItem item : DBReader.getFeedItemList(feed, new FeedItemFilter(FeedItemFilter.UNPLAYED),
                SortOrder.DATE_NEW_OLD, 0, Integer.MAX_VALUE)) {
            if (item.getMedia() != null && (item.getItemIdentifier() == null
                    || !Recordings.isTailGuid(item.getItemIdentifier()))) {
                recordings.add(item);
            }
        }
        return recordings;
    }

    @Nullable
    private static FeedItem following(List<FeedItem> candidates, long finishedItemId) {
        int at = -1;
        for (int i = 0; i < candidates.size(); i++) {
            if (candidates.get(i).getId() == finishedItemId) {
                at = i;
            }
        }
        for (int step = 1; step <= candidates.size(); step++) {
            FeedItem item = candidates.get(Math.floorMod(at + step, candidates.size()));
            if (item.getId() != finishedItemId && item.getMedia() != null && !item.isPlayed()) {
                return item;
            }
        }
        return null;
    }

    private static long time(FeedItem item) {
        return item.getPubDate() != null ? item.getPubDate().getTime() : 0;
    }
}
