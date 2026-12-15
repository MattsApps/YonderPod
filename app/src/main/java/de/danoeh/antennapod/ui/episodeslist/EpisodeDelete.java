package de.danoeh.antennapod.ui.episodeslist;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;

import androidx.annotation.NonNull;

import org.greenrobot.eventbus.EventBus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.net.download.serviceinterface.DownloadServiceInterface;
import de.danoeh.antennapod.playback.service.PlaybackStatus;
import de.danoeh.antennapod.smartplay.app.AddedFiles;
import de.danoeh.antennapod.smartplay.app.LocalFolders;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.database.LongList;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.appstartintent.MediaButtonStarter;
import de.danoeh.antennapod.ui.view.LocalDeleteModal;

/**
 * 1.0.18: the one delete someone asks for, from every route (left swipe, long-press menus, an episode's own
 * page, multi-select). With "delete removes from playlist and marks played" on (the default) the episode
 * leaves the playlist and is marked played at once; the file goes once the "deleted" message has gone, so
 * undo can put everything back (file kept, back in its playlist place, unplayed, same position). Off: only
 * the file goes (still with undo). A playing episode stops at once and the next one plays, through the
 * player's one "what plays next" rule.
 *
 * <p>Added files go through AddedFiles.confirmRemove as on the long press (Yonder's copy, never the
 * original). Episodes still downloading are cancelled, as before. Pending deletes are kept in preferences,
 * so a delete interrupted by Yonder closing finishes at the next start.
 */
public final class EpisodeDelete {
    private static final String TAG = "EpisodeDelete";
    private static final String PREFS = "YonderPendingDeletes";
    private static final String KEY_MEDIA = "media";
    /** A long snackbar shows for 2.75 s; if the message never shows or never says it's gone, this does. */
    private static final long FALLBACK_MILLIS = 8_000L;
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();

    private EpisodeDelete() {
    }

    public static void delete(@NonNull Context context, @NonNull FeedItem item) {
        delete(context, Collections.singletonList(item));
    }

    /** context: an activity context (the local folder warning and added files dialog need one). */
    public static void delete(@NonNull Context context, @NonNull List<FeedItem> items) {
        if (items.size() == 1 && LocalFolders.isAddedFiles(items.get(0).getFeed())) {
            AddedFiles.confirmRemove(context, items.get(0));
            return;
        }
        List<FeedItem> downloaded = new ArrayList<>();
        for (FeedItem item : items) {
            FeedMedia media = item.getMedia();
            if (media == null) {
                continue;
            }
            if (media.isDownloaded()) {
                if (LocalFolders.isAddedFiles(item.getFeed())) {
                    Log.d(TAG, "Leaving an added file in a multi-select delete: " + item.getTitle());
                } else {
                    downloaded.add(item);
                }
            } else if (DownloadServiceInterface.get().isDownloadingEpisode(media.getDownloadUrl())) {
                DownloadServiceInterface.get().cancel(context, media);
            }
        }
        if (downloaded.isEmpty()) {
            return;
        }
        Context app = context.getApplicationContext();
        LocalDeleteModal.showLocalFeedDeleteWarningIfNecessary(context, downloaded,
                () -> start(app, downloaded, true));
    }

    /**
     * Left swipe in a smart play list on an episode that isn't downloaded: out of the playlist and marked
     * played, with undo. Not a delete, so the setting doesn't change it; a playing one moves on as for delete.
     */
    public static void removeFromPlaylist(@NonNull Context context, @NonNull FeedItem item) {
        if (item.getMedia() == null) {
            return;
        }
        start(context.getApplicationContext(), Collections.singletonList(item), false);
    }

    /** What undo puts back. */
    private static final class Kept {
        final long itemId;
        final long mediaId;
        final int queuePosition;
        final int playState;
        final int position;

        Kept(FeedItem item, int queuePosition) {
            this.itemId = item.getId();
            this.mediaId = item.getMedia().getId();
            this.queuePosition = queuePosition;
            this.playState = item.getPlayState();
            this.position = item.getMedia().getPosition();
        }
    }

    /** files: a delete (the files go when the message has gone); otherwise remove from playlist only. */
    private static void start(Context app, List<FeedItem> items, boolean files) {
        boolean tidy = !files || UserPreferences.shouldDeleteRemoveFromQueue();
        List<Long> mediaIds = new ArrayList<>();
        for (FeedItem item : items) {
            mediaIds.add(item.getMedia().getId());
        }
        if (files) {
            remember(app, mediaIds);
        }
        EXECUTOR.execute(() -> {
            List<Kept> kept = new ArrayList<>();
            List<FeedItem> toTidy = new ArrayList<>();
            try {
                LongList queueIds = DBReader.getQueueIDList();
                for (FeedItem item : items) {
                    kept.add(new Kept(item, queueIds.indexOf(item.getId())));
                    if (PlaybackStatus.isCurrentlyPlaying(item.getMedia())) {
                        // Stops at once and the next one plays. With tidy on, the player takes it out of the
                        // playlist and marks it played after asking the rule (so the rule sees where it was).
                        Log.d(TAG, "Deleting the playing episode: " + item.getTitle());
                        app.sendBroadcast(tidy ? MediaButtonStarter.createDeletedNextIntent(app)
                                : MediaButtonStarter.createIntent(app, KeyEvent.KEYCODE_MEDIA_NEXT));
                    } else if (tidy) {
                        toTidy.add(item);
                    }
                }
                if (!toTidy.isEmpty()) {
                    long[] ids = new long[toTidy.size()];
                    for (int i = 0; i < ids.length; i++) {
                        ids[i] = toTidy.get(i).getId();
                    }
                    DBWriter.removeQueueItem(app, false, ids);
                    DBWriter.markItemsPlayed(FeedItem.PLAYED, true, toTidy);
                }
            } catch (Exception e) {
                Log.e(TAG, "Delete: couldn't tidy the playlist", e);
            }
            Pending pending = new Pending(app, mediaIds, kept, tidy, files);
            MAIN.post(pending::announce);
        });
    }

    private static final class Pending {
        private final Context app;
        private final List<Long> mediaIds;
        private final List<Kept> kept;
        private final boolean tidy;
        private final boolean files;
        private final AtomicBoolean settled = new AtomicBoolean(false);

        Pending(Context app, List<Long> mediaIds, List<Kept> kept, boolean tidy, boolean files) {
            this.app = app;
            this.mediaIds = mediaIds;
            this.kept = kept;
            this.tidy = tidy;
            this.files = files;
        }

        void announce() {
            int count = mediaIds.size();
            String message = app.getResources().getQuantityString(files ? R.plurals.yonder_deleted_message
                    : R.plurals.yonder_removed_from_playlist_message, count, count);
            EventBus.getDefault().post(new MessageEvent(message, context -> undo(),
                    app.getString(R.string.undo), this::deleteFiles));
            MAIN.postDelayed(this::deleteFiles, FALLBACK_MILLIS);
        }

        void deleteFiles() {
            if (!settled.compareAndSet(false, true) || !files) {
                return;
            }
            EXECUTOR.execute(() -> {
                deleteNow(app, mediaIds);
                forget(app, mediaIds);
            });
        }

        void undo() {
            if (!settled.compareAndSet(false, true)) {
                return;
            }
            EXECUTOR.execute(() -> {
                if (files) {
                    forget(app, mediaIds);
                }
                if (!tidy) {
                    return;
                }
                List<Kept> inOrder = new ArrayList<>(kept);
                Collections.sort(inOrder, (a, b) -> Integer.compare(a.queuePosition, b.queuePosition));
                for (Kept k : inOrder) {
                    try {
                        FeedMedia media = DBReader.getFeedMedia(k.mediaId);
                        if (media == null || media.getItem() == null) {
                            Log.d(TAG, "Undo: episode " + k.itemId + " has gone");
                            continue;
                        }
                        media.setPosition(k.position);
                        DBWriter.setFeedMediaPlaybackInformation(media).get();
                        DBWriter.markItemsPlayed(k.playState, false,
                                Collections.singletonList(media.getItem())).get();
                        // 1.0.23: after it's unplayed again, as the smart play drops played episodes.
                        if (k.queuePosition >= 0) {
                            DBWriter.addQueueItemAt(app, k.itemId, k.queuePosition).get();
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Undo failed for episode " + k.itemId, e);
                    }
                }
            });
        }
    }

    private static void deleteNow(Context app, List<Long> mediaIds) {
        for (long id : mediaIds) {
            FeedMedia media = DBReader.getFeedMedia(id);
            if (media != null && media.isDownloaded()) {
                try {
                    DBWriter.deleteFeedMediaOfItem(app, media).get();
                } catch (Exception e) {
                    Log.e(TAG, "Couldn't delete " + media.getEpisodeTitle(), e);
                }
            }
        }
    }

    /** At start: finishes deletes left waiting when Yonder last closed. Call off the main thread is fine. */
    public static void finishLeftovers(Context context) {
        Context app = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            List<Long> left = new ArrayList<>();
            synchronized (LOCK) {
                SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                for (String id : prefs.getStringSet(KEY_MEDIA, Collections.emptySet())) {
                    try {
                        left.add(Long.parseLong(id));
                    } catch (NumberFormatException e) {
                        Log.d(TAG, "Bad pending delete " + id);
                    }
                }
                prefs.edit().remove(KEY_MEDIA).apply();
            }
            if (!left.isEmpty()) {
                Log.d(TAG, "Finishing " + left.size() + " delete(s) left from last time");
                deleteNow(app, left);
            }
        });
    }

    private static void remember(Context app, List<Long> mediaIds) {
        synchronized (LOCK) {
            SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            Set<String> ids = new HashSet<>(prefs.getStringSet(KEY_MEDIA, Collections.emptySet()));
            for (long id : mediaIds) {
                ids.add(String.valueOf(id));
            }
            prefs.edit().putStringSet(KEY_MEDIA, ids).apply();
        }
    }

    private static void forget(Context app, List<Long> mediaIds) {
        synchronized (LOCK) {
            SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            Set<String> ids = new HashSet<>(prefs.getStringSet(KEY_MEDIA, Collections.emptySet()));
            for (long id : mediaIds) {
                ids.remove(String.valueOf(id));
            }
            prefs.edit().putStringSet(KEY_MEDIA, ids).apply();
        }
    }
}
