package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.service.NextUpRule;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.playback.service.PlaybackServiceStarter;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.preferences.NextUpPreferences;

/**
 * 1.0.22: Files plays on. A folder plays from the track pressed to its last, then the next folder in Files Tend
 * from track 1, back to the top after the last. A book (LibriVox, or a folder flagged "Play as a book") plays to
 * its end, then the next unfinished book in Files Tend, where it was left; none left, it stops. Folders follow
 * folders and books follow books, never Podcasts or Radio. Runs off the main thread.
 */
public final class FilesOrder {
    private static final String TAG = "FilesOrder";
    private static final String PREFS = "FolderBooks";
    private static final String KEY_FEED_IDS = "feedIds";

    private FilesOrder() {
    }

    /** A folder of the user's own audio in Files Tend (not Added files, not a recorded show). */
    public static boolean isFolder(@Nullable Feed feed) {
        return feed != null && feed.isLocalFeed() && !Recordings.isRecordingsFeed(feed)
                && !LocalFolders.isAddedFiles(feed);
    }

    /** "Play as a book" on a folder: it follows the book rules but stays where it is in Files Tend. */
    public static boolean playsAsBook(Context context, long feedId) {
        return flagged(context).contains(feedId);
    }

    public static void setPlaysAsBook(Context context, long feedId, boolean book) {
        Set<Long> ids = flagged(context);
        if (book) {
            ids.add(feedId);
        } else {
            ids.remove(feedId);
        }
        StringBuilder saved = new StringBuilder();
        for (long id : ids) {
            saved.append(saved.length() > 0 ? "," : "").append(id);
        }
        prefs(context).edit().putString(KEY_FEED_IDS, saved.toString()).apply();
    }

    private static Set<Long> flagged(Context context) {
        Set<Long> ids = new HashSet<>();
        for (String id : prefs(context).getString(KEY_FEED_IDS, "").split(",")) {
            try {
                if (!id.isEmpty()) {
                    ids.add(Long.parseLong(id));
                }
            } catch (NumberFormatException ignored) {
                // A damaged entry is skipped.
            }
        }
        return ids;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * Files Tend's order: the folders (alphabetical, as the feed list comes), then the books, most recently
     * played first. A folder marked "This is a book" is listed with the books, as Files Tend shows it.
     */
    static List<Feed> tendOrder(Context context, Set<Long> books) {
        List<Feed> folders = new ArrayList<>();
        List<Feed> bookFeeds = new ArrayList<>();
        for (Feed feed : DBReader.getFeedList()) {
            if (feed.getState() != Feed.STATE_SUBSCRIBED) {
                continue;
            }
            if (books.contains(feed.getId())) {
                bookFeeds.add(feed);
            } else if (isFolder(feed)) {
                folders.add(feed);
            }
        }
        Map<Long, Long> lastPlayed = Books.lastPlayedPerBook(context, books);
        Collections.sort(bookFeeds, (a, b) -> Long.compare(value(lastPlayed, b), value(lastPlayed, a)));
        folders.addAll(bookFeeds);
        return folders;
    }

    private static long value(Map<Long, Long> map, Feed feed) {
        Long value = map.get(feed.getId());
        return value != null ? value : 0;
    }

    @Nullable
    static FeedItem nextIn(List<FeedItem> tracks, long afterId, boolean book) {
        int at = -1;
        for (int i = 0; i < tracks.size(); i++) {
            if (tracks.get(i).getId() == afterId) {
                at = i;
            }
        }
        for (int i = at + 1; i < tracks.size(); i++) {
            FeedItem item = tracks.get(i);
            if (item.getMedia() != null && !(book && item.isPlayed())) {
                return item;
            }
        }
        return null;
    }

    static void playNext(Context context, FeedItem item) {
        Context app = context.getApplicationContext();
        boolean listedBook = Books.isBook(app, item.getFeedId());
        if (listedBook) {
            BookTopUpWorker.request(app, item.getFeedId());
        } else if (!playsAsBook(app, item.getFeedId())) {
            fromTheStart(item);
        }
        NextUpPreferences.startWorld(item.getMedia().getId(), NextUpPreferences.WORLD_FILES);
        new Handler(Looper.getMainLooper()).post(() -> new PlaybackServiceStarter(app, item.getMedia())
                .callEvenIfRunning(true)
                .start());
    }

    /** What plays after a folder track or book chapter; null if finished is neither. */
    @Nullable
    static NextUpRule.FilesPick after(Context context, FeedItem finished, boolean moveOn) {
        Feed feed = DBReader.getFeed(finished.getFeedId(), false, 0, 0);
        if (feed == null || feed.getState() != Feed.STATE_SUBSCRIBED) {
            return null;
        }
        Set<Long> books = Books.bookIds(context);
        boolean listedBook = books.contains(feed.getId());
        boolean book = listedBook || (isFolder(feed) && playsAsBook(context, feed.getId()));
        if (!book && !isFolder(feed)) {
            return null;
        }
        List<FeedItem> tracks = Books.chaptersInOrder(context, feed);
        FeedItem item = nextIn(tracks, finished.getId(), book);
        if (item != null) {
            if (!book) {
                fromTheStart(item);
            }
            return new NextUpRule.FilesPick(item, true, book ? "next chapter" : "next track");
        }
        if (!moveOn) {
            return new NextUpRule.FilesPick(null, false, book ? "end of the book" : "end of the folder");
        }
        List<Feed> order = tendOrder(context, books);
        int me = -1;
        for (int i = 0; i < order.size(); i++) {
            if (order.get(i).getId() == feed.getId()) {
                me = i;
            }
        }
        for (int step = 1; step <= order.size(); step++) {
            Feed other = order.get(Math.floorMod(me + step, order.size()));
            boolean otherBook = books.contains(other.getId()) || playsAsBook(context, other.getId());
            if (FolderAccess.isLost(context, other)) {
                continue; // 1.0.31: it can't play until it's reconnected, and its places stay as they are
            }
            if (!book && !otherBook) {
                for (FeedItem track : Books.chaptersInOrder(context, other)) {
                    if (track.getMedia() != null) {
                        fromTheStart(track);
                        return new NextUpRule.FilesPick(track, false, "the next folder, " + other.getTitle());
                    }
                }
            } else if (book && otherBook && other.getId() != feed.getId()
                    && !Books.isFinished(context, other.getId())) {
                FeedItem resume = Books.progress(context, other).next;
                if (resume != null && resume.getMedia() != null) {
                    return new NextUpRule.FilesPick(resume, false, "the next unfinished book, " + other.getTitle());
                }
            }
        }
        return new NextUpRule.FilesPick(null, false, book ? "no unfinished book left" : "no folder to play");
    }

    /**
     * 1.0.24: "Play all" on a folder: from track 1, then on as play on a track does. A folder flagged "Play as a
     * book" carries on from where it was left instead ("Continue"), or from the start once it's finished. Runs off
     * the main thread; returns false if there's nothing to play.
     */
    static boolean playAll(Context context, Feed feed) {
        Context app = context.getApplicationContext();
        if (FolderAccess.isLost(app, feed)) {
            return false;
        }
        FeedItem start = playsAsBook(app, feed.getId()) ? Books.progress(app, feed).next : null;
        boolean fromStart = start == null;
        if (fromStart) {
            for (FeedItem item : Books.chaptersInOrder(app, feed)) {
                if (item.getMedia() != null) {
                    start = item;
                    break;
                }
            }
        }
        if (start == null || start.getMedia() == null) {
            return false;
        }
        if (fromStart) {
            fromTheStart(start);
        }
        FeedMedia media = start.getMedia();
        NextUpPreferences.startWorld(media.getId(), NextUpPreferences.WORLD_FILES);
        new Handler(Looper.getMainLooper()).post(() -> {
            if (!fromStart) {
                new PlaybackServiceStarter(app, media).callEvenIfRunning(true).start();
                return;
            }
            PlaybackController.bindToMedia3Service(app, controller -> {
                if (controller.getCurrentMediaItem() != null
                        && String.valueOf(media.getId()).equals(controller.getCurrentMediaItem().mediaId)) {
                    controller.seekTo(0); // already loaded part-way through: the player keeps its own place
                }
                new PlaybackServiceStarter(app, media).callEvenIfRunning(true).start();
            });
        });
        return true;
    }

    /** A folder track chosen as next starts at its beginning, as an album does. */
    static void fromTheStart(FeedItem item) {
        FeedMedia media = item.getMedia();
        if (media != null && media.getPosition() > 0) {
            media.setPosition(0);
            try {
                DBWriter.setFeedMediaPlaybackInformation(media).get();
            } catch (Exception e) {
                Log.e(TAG, "Could not start " + item.getTitle() + " from the beginning", e);
            }
        }
    }
}
