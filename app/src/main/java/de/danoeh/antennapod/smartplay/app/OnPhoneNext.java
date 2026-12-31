package de.danoeh.antennapod.smartplay.app;

import android.content.Context;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.playback.service.NextUpRule;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.NextUpPreferences;
import de.danoeh.antennapod.storage.preferences.UserPreferences;

/**
 * 1.0.32: something can't play right now, and play was pressed again on the widget, the notification or headphones:
 * the next thing already on the phone. The same world first, then Podcasts, Files and Radio, leaving out a hidden
 * world. Each world chooses as it does anyway, passing over anything that would stream, live radio included. What
 * couldn't play isn't touched. The world chosen becomes the one played from, as pressing play in it would make it.
 * Runs off the main thread.
 */
final class OnPhoneNext {
    private OnPhoneNext() {
    }

    @Nullable
    static FeedItem next(Context context, SmartPlayQueueManager manager, @Nullable FeedMedia cantPlay) {
        FeedItem original = cantPlay != null ? cantPlay.getItem() : null;
        int from = original != null ? WorldOf.of(cantPlay, WorldOf.filesBooks(context)) : WorldOf.NONE;
        List<Integer> tried = new ArrayList<>();
        for (int world : new int[] {from, WorldSurface.PODCASTS, WorldSurface.BOOKS, WorldSurface.RADIO}) {
            if (world == WorldOf.NONE || tried.contains(world)
                    || (world != WorldSurface.PODCASTS && !UserPreferences.isWorldShown(world))) {
                continue;
            }
            tried.add(world);
            FeedItem next;
            int playedFrom;
            if (world == WorldSurface.PODCASTS) {
                next = manager.podcastsOnPhone(original != null ? original.getId() : -1,
                        item -> playable(context, item));
                playedFrom = NextUpPreferences.WORLD_SMART_PLAY;
            } else if (world == WorldSurface.BOOKS) {
                next = files(context, original);
                playedFrom = next != null && LocalFolders.isAddedFiles(feedOf(next))
                        ? NextUpPreferences.WORLD_ADDED_FILES : NextUpPreferences.WORLD_FILES;
            } else {
                next = radio(context, original, from == WorldSurface.RADIO);
                playedFrom = NextUpPreferences.WORLD_RADIO;
            }
            if (next != null && next.getMedia() != null) {
                NextUpPreferences.startWorld(next.getMedia().getId(), playedFrom);
                return next;
            }
        }
        return null;
    }

    private static boolean playable(Context context, @Nullable FeedItem item) {
        return item != null && NextUpRule.isOnPhone(item) && !FolderAccess.isLost(context, feedOf(item))
                && !FolderAccess.isFileLost(context, item.getMedia());
    }

    @Nullable
    private static Feed feedOf(FeedItem item) {
        return item.getFeed() != null ? item.getFeed() : DBReader.getFeed(item.getFeedId(), false, 0, 0);
    }

    /** From a folder or book: its next track or chapter, then the next of its kind. Otherwise what Files offers. */
    @Nullable
    private static FeedItem files(Context context, @Nullable FeedItem original) {
        Set<Long> books = Books.bookIds(context);
        List<Feed> feeds = FilesOrder.tendOrder(context, books);
        int me = -1;
        for (int i = 0; i < feeds.size(); i++) {
            if (original != null && feeds.get(i).getId() == original.getFeedId()) {
                me = i;
            }
        }
        if (me >= 0) {
            boolean book = isBook(context, feeds.get(me), books);
            boolean passed = false;
            for (FeedItem item : Books.chaptersInOrder(context, feeds.get(me))) {
                if (item.getId() == original.getId()) {
                    passed = true;
                } else if (passed && !(book && item.isPlayed()) && playable(context, item)) {
                    return book ? item : fromTheStart(item);
                }
            }
            for (int step = 1; step < feeds.size(); step++) {
                Feed other = feeds.get((me + step) % feeds.size());
                if (isBook(context, other, books) != book) {
                    continue;
                }
                FeedItem next = book ? resume(context, other, books) : firstTrack(context, other);
                if (next != null) {
                    return book ? next : fromTheStart(next);
                }
            }
        }
        return lastPlayed(context, feeds, books);
    }

    /** As the Files circle: the folder, book or added file played most recently that still has something to play. */
    @Nullable
    private static FeedItem lastPlayed(Context context, List<Feed> feeds, Set<Long> books) {
        Set<Long> ids = new HashSet<>();
        for (Feed feed : feeds) {
            ids.add(feed.getId());
        }
        Map<Long, Long> lastPlayed = Books.lastPlayedPerBook(context, ids);
        FeedItem best = null;
        long bestAt = -1;
        for (Feed feed : feeds) {
            Long played = lastPlayed.get(feed.getId());
            long at = played != null ? played : 0;
            FeedItem next = at > bestAt ? resume(context, feed, books) : null;
            if (next != null) {
                best = next;
                bestAt = at;
            }
        }
        for (Feed feed : DBReader.getFeedList()) {
            if (feed.getState() != Feed.STATE_SUBSCRIBED || !LocalFolders.isAddedFiles(feed)) {
                continue;
            }
            for (FeedItem item : DBReader.getFeedItemList(feed, FeedItemFilter.unfiltered(),
                    SortOrder.DATE_NEW_OLD, 0, Integer.MAX_VALUE)) {
                if (item.getMedia() != null && !item.isPlayed()
                        && item.getMedia().getLastPlayedTimeStatistics() > bestAt && playable(context, item)) {
                    best = item;
                    bestAt = item.getMedia().getLastPlayedTimeStatistics();
                }
            }
        }
        return best;
    }

    private static boolean isBook(Context context, Feed feed, Set<Long> books) {
        return books.contains(feed.getId()) || FilesOrder.playsAsBook(context, feed.getId());
    }

    /** Where it was left, or its first unplayed track or chapter on the phone. */
    @Nullable
    private static FeedItem resume(Context context, Feed feed, Set<Long> books) {
        if (books.contains(feed.getId()) && Books.isFinished(context, feed.getId())) {
            return null;
        }
        FeedItem next = Books.progress(context, feed).next;
        if (playable(context, next)) {
            return next;
        }
        for (FeedItem item : Books.chaptersInOrder(context, feed)) {
            if (!item.isPlayed() && playable(context, item)) {
                return item;
            }
        }
        return null;
    }

    @Nullable
    private static FeedItem firstTrack(Context context, Feed feed) {
        for (FeedItem item : Books.chaptersInOrder(context, feed)) {
            if (playable(context, item)) {
                return item;
            }
        }
        return null;
    }

    private static FeedItem fromTheStart(FeedItem item) {
        FilesOrder.fromTheStart(item);
        return item;
    }

    /** The recording the Radio circle offers (coming from another world), otherwise the next one ready. */
    @Nullable
    private static FeedItem radio(Context context, @Nullable FeedItem original, boolean fromRadio) {
        if (!fromRadio) {
            FeedMedia last = DBReader.getFeedMedia(NextUpPreferences.getRadioLast());
            if (last != null && last.getItem() != null && !last.isLiveRadio() && !last.getItem().isPlayed()
                    && Recordings.isRecordingsFeed(feedOf(last.getItem())) && playable(context, last.getItem())) {
                return last.getItem();
            }
        }
        FeedItem next = WorldOf.nextRecording(context, original != null ? original.getId() : -1);
        return playable(context, next) ? next : null;
    }
}
