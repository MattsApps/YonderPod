package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import de.danoeh.antennapod.event.FeedItemEvent;
import de.danoeh.antennapod.event.PlayerErrorEvent;
import de.danoeh.antennapod.event.PlayerStatusEvent;
import de.danoeh.antennapod.event.QueueEvent;
import de.danoeh.antennapod.event.playback.PlaybackStartedEvent;
import de.danoeh.antennapod.event.playback.RebuildSmartPlayEvent;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedCounter;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.FeedPreferences;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.smartplay.ManualEdits;
import de.danoeh.antennapod.smartplay.PlaylistMemory;
import de.danoeh.antennapod.smartplay.SmartPlayDefinition;
import de.danoeh.antennapod.smartplay.SmartPlayEngine;
import de.danoeh.antennapod.smartplay.SmartPlayEpisode;
import de.danoeh.antennapod.smartplay.SmartPlayLists;
import de.danoeh.antennapod.smartplay.download.DownloadEpisode;
import de.danoeh.antennapod.smartplay.download.DownloadPlanner;
import de.danoeh.antennapod.smartplay.download.ShowDownloadSettings;
import de.danoeh.antennapod.net.common.NetworkUtils;
import de.danoeh.antennapod.playback.service.NextUpRule;
import de.danoeh.antennapod.playback.service.PlaybackServiceStarter;
import de.danoeh.antennapod.playback.service.internal.StreamPermission;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.preferences.NextUpPreferences;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.storage.preferences.UserPreferences;

public class SmartPlayQueueManager {
    private static final String TAG = "SmartPlayQueue";
    private static final long UPDATE_DELAY_MS = 3000;
    private static final String PREF_ENQUEUE_DOWNLOADED = "prefEnqueueDownloaded";
    private static final String PREF_SKIP_KEEPS_EPISODE = "prefSkipKeepsEpisode";
    private static final String STATE_PREFS = "SmartPlayState";
    private static final String KEY_ACTIVE_ID = "activeId";
    private static final String KEY_ACTIVE_NAME = "activeName";
    private static final String KEY_PREVIOUS_ID = "previousId";
    /** 1.0.5: the Smart Play the Podcasts world plays from (the last visible one highlighted). */
    private static final String KEY_PODCASTS_ID = "podcastsId";
    private static final String KEY_LEFT_LIST = "leftList";
    private static final String KEY_PAUSED = "paused";
    private static final String KEY_FEED_QUEUE_ACTION_CLEARED = "feedQueueActionCleared";
    private static final String KEY_COUNTER_SET = "subscriptionCounterSet";
    /** The Smart Play whose list is in the playlist right now (0.9.36). */
    private static final String KEY_QUEUE_OWNER = "queueOwner";
    private static final String KEY_UPGRADED_0936 = "upgraded0936";
    private static final String KEY_CLEANED_1022 = "otherWorldsCleared1022";
    private static final String KEY_CLEANED_1024 = "otherWorldsCleared1024";
    private static final String MEMORY_PREFS = "SmartPlayPlaylists";
    private static final String KEY_MEMORY = "memory";

    private static SmartPlayQueueManager instance;

    private final Context context;
    private final ManualEditStore editStore;
    private final SmartPlayEngine engine = new SmartPlayEngine();
    private final SmartPlayStore store;
    private final SharedPreferences state;
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    private ScheduledFuture<?> pendingUpdate;
    private volatile String activeName = "";
    private final SharedPreferences memoryPrefs;
    private final Object memoryLock = new Object();
    private PlaylistMemory memory;

    private SmartPlayQueueManager(Context context) {
        this.context = context.getApplicationContext();
        this.editStore = new ManualEditStore(this.context);
        this.store = SmartPlayStore.getInstance(this.context);
        this.state = this.context.getSharedPreferences(STATE_PREFS, Context.MODE_PRIVATE);
        this.memoryPrefs = this.context.getSharedPreferences(MEMORY_PREFS, Context.MODE_PRIVATE);
        this.memory = PlaylistMemory.parse(memoryPrefs.getString(KEY_MEMORY, ""));
    }

    private interface MemoryEdit {
        void apply(PlaylistMemory memory);
    }

    private void editMemory(MemoryEdit edit) {
        synchronized (memoryLock) {
            edit.apply(memory);
            memoryPrefs.edit().putString(KEY_MEMORY, memory.serialize()).apply();
        }
    }

    private PlaylistMemory memoryCopy() {
        synchronized (memoryLock) {
            return PlaylistMemory.parse(memory.serialize());
        }
    }

    public static synchronized void init(Context context) {
        if (instance != null) {
            return;
        }
        instance = new SmartPlayQueueManager(context);
        Context app = context.getApplicationContext();
        // 1.0.21: the widget takes the colours of the world of what's playing.
        de.danoeh.antennapod.ui.widget.WidgetUpdater.setWorldOf(PlayingWorld::of);
        NextUpRule.setFilesNext((finished, moveOn) -> {
            NextUpRule.FilesPick pick = FilesOrder.after(app, finished, moveOn);
            if (pick != null && pick.item != null && pick.item.getMedia() != null) {
                NextUpPreferences.startWorld(pick.item.getMedia().getId(), NextUpPreferences.WORLD_FILES);
            }
            return pick;
        });
        NextUpRule.setSmartPlayOrigin(instance::playedFromSmartPlay);
        NextUpRule.setOnPhone(cantPlay -> OnPhoneNext.next(app, instance, cantPlay));
        NextUpRule.setWorldNext((finished, world) -> {
            if (world == NextUpPreferences.WORLD_FILES) {
                return null;
            }
            FeedItem next = WorldOf.next(app, finished, world);
            if (next != null && next.getMedia() != null) {
                NextUpPreferences.startWorld(next.getMedia().getId(), world);
                return next;
            }
            if (!NextUpPreferences.keepPlaying()) {
                return null;
            }
            next = instance.podcastsNext();
            if (next != null && next.getMedia() != null) {
                NextUpPreferences.startWorld(next.getMedia().getId(), NextUpPreferences.WORLD_SMART_PLAY);
            }
            return next;
        });
        instance.start();
    }

    public static synchronized SmartPlayQueueManager getInstance() {
        return instance;
    }

    private void start() {
        disableConflictingQueueSettings();
        EventBus.getDefault().register(this);
        executor.execute(this::activeSmartPlay);
        executor.execute(this::upgradeOnce);
        executor.execute(this::cleanUpOtherWorldsOnce);
        executor.execute(this::dropUninvitedOnce);
        executor.execute(this::purge);
        executor.execute(this::clearPerFeedQueueActionOnce);
        scheduleUpdate();
    }

    /**
     * 0.9.36: the hand-added list every Smart Play shared moves into the highlighted Smart Play, in its order.
     * Half-played episodes stay on top of the highlighted Smart Play. Nothing else changes.
     */
    private void upgradeOnce() {
        if (state.getBoolean(KEY_UPGRADED_0936, false)) {
            return;
        }
        try {
            long active = state.getLong(KEY_ACTIVE_ID, -1);
            List<Long> queueIds = new ArrayList<>();
            for (FeedItem item : DBReader.getQueue()) {
                queueIds.add(item.getId());
            }
            Set<Long> shared = editStore.load().getHandAddedIds();
            List<Long> halfPlayed = new ArrayList<>();
            for (FeedItem item : DBReader.getEpisodes(0, Integer.MAX_VALUE,
                    new FeedItemFilter(FeedItemFilter.PAUSED, FeedItemFilter.UNPLAYED), SortOrder.DATE_NEW_OLD)) {
                halfPlayed.add(item.getId());
            }
            FeedMedia loaded = DBReader.getFeedMedia(PlaybackPreferences.getCurrentlyPlayingFeedMediaId());
            long loadedId = loaded != null && !loaded.isLiveRadio() ? loaded.getItemId() : -1;
            PlaylistMemory upgraded = PlaylistMemory.upgradeFrom0935(active, queueIds, shared, halfPlayed, loadedId);
            editMemory(m -> memory = upgraded);
            editStore.clearHandAdded();
            state.edit().putLong(KEY_QUEUE_OWNER, active).putBoolean(KEY_UPGRADED_0936, true).apply();
            Log.d(TAG, "0.9.36: moved " + shared.size() + " hand-added episode(s) into Smart Play " + active);
        } catch (Exception e) {
            Log.e(TAG, "Could not move the hand-added list", e);
        }
    }

    /**
     * 1.0.22: a recording played by hand brought its extra parts into the highlighted smart play's list, where
     * they were written in as hand-added, and the detour that kept them there never ended (NTS Radio 1 stuck on
     * top of favourites). Those parts leave every smart play once. Episodes people added themselves stay.
     */
    private void cleanUpOtherWorldsOnce() {
        if (state.getBoolean(KEY_CLEANED_1022, false)) {
            return;
        }
        try {
            Set<Long> kept = NextUpPreferences.getDetourKept();
            Set<Long> check = new HashSet<>(kept);
            check.addAll(memoryCopy().allHandAddedIds());
            check.addAll(queueIds());
            Set<Long> wrong = new HashSet<>();
            for (long id : check) {
                FeedItem item = DBReader.getFeedItem(id);
                if (kept.contains(id) || (item != null && item.getItemIdentifier() != null
                        && Recordings.isTailGuid(item.getItemIdentifier()))) {
                    wrong.add(id);
                }
            }
            editMemory(m -> m.forget(wrong));
            NextUpPreferences.setDetourKept(new HashSet<>());
            state.edit().putBoolean(KEY_CLEANED_1022, true).apply();
            Log.d(TAG, "1.0.22: cleared " + wrong.size() + " other-world item(s) from the smart plays " + wrong);
        } catch (Exception e) {
            Log.e(TAG, "Could not clear other-world items", e);
        }
    }

    /**
     * 1.0.24: folder tracks, added files and book chapters that "All feeds" used to pick leave the list once. Those
     * added by hand, or from a folder or book its rules name, stay. (A list otherwise keeps what it has until it runs
     * out or is rebuilt. Recordings already have to be ticked, named or added by hand, or purge drops them.)
     */
    private void dropUninvitedOnce() {
        if (state.getBoolean(KEY_CLEANED_1024, false)) {
            return;
        }
        try {
            SmartPlayDefinition definition = activeSmartPlay();
            List<Long> handAdded = memoryCopy().handAddedIds(state.getLong(KEY_ACTIVE_ID, -1));
            List<FeedItem> queue = DBReader.getQueue();
            List<FeedItem> kept = new ArrayList<>();
            for (FeedItem item : queue) {
                if (handAdded.contains(item.getId()) || !isFilesItem(item) || definition.coversFeed(item.getFeedId(),
                        new HashSet<>(CategoryChips.categoriesOf(item.getFeed())), true)) {
                    kept.add(item);
                }
            }
            if (kept.size() < queue.size()) {
                DBWriter.setQueue(kept).get();
            }
            state.edit().putBoolean(KEY_CLEANED_1024, true).apply();
            Log.d(TAG, "1.0.24: " + (queue.size() - kept.size()) + " folder track(s) or chapter(s) left the list");
        } catch (Exception e) {
            Log.e(TAG, "Could not clear folder tracks from the list", e);
        }
    }

    private void clearPerFeedQueueActionOnce() {
        if (state.getBoolean(KEY_FEED_QUEUE_ACTION_CLEARED, false)) {
            return;
        }
        try {
            for (Feed feed : DBReader.getFeedList()) {
                FeedPreferences preferences = feed.getPreferences();
                if (preferences != null
                        && preferences.getNewEpisodesAction() == FeedPreferences.NewEpisodesAction.ADD_TO_QUEUE) {
                    preferences.setNewEpisodesAction(FeedPreferences.NewEpisodesAction.GLOBAL);
                    DBWriter.setFeedPreferences(preferences).get();
                }
            }
            state.edit().putBoolean(KEY_FEED_QUEUE_ACTION_CLEARED, true).apply();
        } catch (Exception e) {
            Log.e(TAG, "Could not switch off per-show add-to-queue", e);
        }
    }

    private void disableConflictingQueueSettings() {
        UserPreferences.setQueueKeepSorted(false);
        UserPreferences.setEnqueueLocation(UserPreferences.EnqueueLocation.AFTER_CURRENTLY_PLAYING);
        if (!state.getBoolean(KEY_COUNTER_SET, false)) {
            UserPreferences.setFeedCounterSetting(FeedCounter.SHOW_DOWNLOADED);
            state.edit().putBoolean(KEY_COUNTER_SET, true).apply();
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        SharedPreferences.Editor editor = prefs.edit()
                .putBoolean(PREF_ENQUEUE_DOWNLOADED, false)
                .putBoolean(PREF_SKIP_KEEPS_EPISODE, true);
        if (UserPreferences.getNewEpisodesAction() == FeedPreferences.NewEpisodesAction.ADD_TO_QUEUE) {
            editor.putString(UserPreferences.PREF_NEW_EPISODES_ACTION,
                    String.valueOf(FeedPreferences.NewEpisodesAction.ADD_TO_INBOX.code));
        }
        editor.apply();
    }

    public void rebuildNow() {
        executor.execute(() -> update(true));
    }

    public String getActiveName() {
        return activeName;
    }

    public long getActiveId() {
        return state.getLong(KEY_ACTIVE_ID, -1);
    }

    public boolean isPaused() {
        return state.getBoolean(KEY_PAUSED, false);
    }

    /**
     * "Playing from": moves the highlight to this Smart Play. Nothing you can hear changes: the loaded episode
     * carries on, shown at the top of this Smart Play's list, and when it ends this Smart Play takes over. It
     * isn't written into any Smart Play tapped through on the way.
     */
    public void highlight(long smartPlayId) {
        executor.execute(() -> switchTo(smartPlayId));
    }

    /**
     * 1.0.10: the Podcasts world's playlist was asked for (Podcasts Tend or the Podcasts screen) while another
     * world's smart play, e.g. a book's hidden one, is still highlighted. Moves the highlight back to the podcast
     * smart play as a world switch: nothing you can hear changes and the loaded book or file isn't carried in.
     */
    public void returnToPodcasts() {
        executor.execute(() -> {
            long id = podcastsId();
            if (id >= 0 && id != state.getLong(KEY_ACTIVE_ID, -1)) {
                switchWorldTo(id);
            }
        });
    }

    /** Switches and starts playing (audiobooks: Listen). */
    public void activate(long smartPlayId) {
        activate(smartPlayId, null);
    }

    public void activate(long smartPlayId, FeedMedia fallback) {
        executor.execute(() -> {
            switchWorldTo(smartPlayId);
            List<FeedItem> queue = DBReader.getQueue();
            FeedMedia media = !queue.isEmpty() ? queue.get(0).getMedia() : fallback;
            if (media != null) {
                NextUpPreferences.startWorld(media.getId(), NextUpPreferences.WORLD_SMART_PLAY);
                new Handler(Looper.getMainLooper()).post(() -> new PlaybackServiceStarter(context, media)
                        .callEvenIfRunning(true)
                        .start());
            }
        });
    }

    public void activateAndPlay(long smartPlayId, FeedItem chapter) {
        executor.execute(() -> {
            switchWorldTo(smartPlayId);
            try {
                List<FeedItem> newQueue = new ArrayList<>();
                newQueue.add(chapter);
                for (FeedItem item : DBReader.getQueue()) {
                    if (item.getId() != chapter.getId()) {
                        newQueue.add(item);
                    }
                }
                DBWriter.setQueue(newQueue).get();
            } catch (Exception e) {
                Log.e(TAG, "Could not put book first", e);
            }
            NextUpPreferences.startWorld(chapter.getMedia().getId(), NextUpPreferences.WORLD_SMART_PLAY);
            new Handler(Looper.getMainLooper()).post(() -> new PlaybackServiceStarter(context, chapter.getMedia())
                    .callEvenIfRunning(true)
                    .start());
        });
    }

    /**
     * 1.0.5: play on the Podcasts circle switches to the Podcasts Smart Play and plays media (null: its first).
     * Whatever another world was playing stays paused where it was and doesn't come back by itself.
     * 1.0.30: nothingToPlay runs on the main thread if there turns out to be nothing.
     */
    public void playPodcasts(@Nullable FeedMedia media, Runnable nothingToPlay) {
        executor.execute(() -> {
            long id = podcastsId();
            if (id != state.getLong(KEY_ACTIVE_ID, -1)) {
                switchWorldTo(id);
            }
            FeedMedia play = media;
            if (play == null) {
                FeedItem first = NextUpRule.firstInPlaylist(DBReader.getQueue());
                if (first == null) {
                    update(true);
                    first = NextUpRule.firstInPlaylist(DBReader.getQueue());
                }
                play = first != null ? first.getMedia() : null;
            }
            if (play == null) {
                new Handler(Looper.getMainLooper()).post(nothingToPlay);
                return;
            }
            NextUpPreferences.startWorld(play.getId(), NextUpPreferences.WORLD_SMART_PLAY);
            FeedMedia start = play;
            new Handler(Looper.getMainLooper()).post(() -> new PlaybackServiceStarter(context, start)
                    .callEvenIfRunning(true)
                    .start());
        });
    }

    /**
     * 1.0.5: Radio or added files ran out in "keep playing": switch to the Podcasts Smart Play and return its
     * first episode. Waits for the switch, so never call it on the executor.
     */
    @Nullable
    FeedItem podcastsNext() {
        try {
            return executor.submit(() -> {
                long id = podcastsId();
                if (id != state.getLong(KEY_ACTIVE_ID, -1)) {
                    switchWorldTo(id);
                }
                FeedItem first = NextUpRule.firstInPlaylist(DBReader.getQueue());
                if (first == null) {
                    update(true);
                    first = NextUpRule.firstInPlaylist(DBReader.getQueue());
                }
                return first;
            }).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e(TAG, "Could not move on to Podcasts", e);
            return null;
        }
    }

    /**
     * 1.0.32: the next episode in the podcast smart play that's on the phone, after one that can't play. If there's
     * none, whatever was highlighted stays highlighted. Waits, so never call it on the executor.
     */
    @Nullable
    FeedItem podcastsOnPhone(long afterItemId, Predicate<FeedItem> playable) {
        try {
            return executor.submit(() -> {
                long id = podcastsId();
                long before = state.getLong(KEY_ACTIVE_ID, -1);
                if (id != before) {
                    switchWorldTo(id);
                }
                List<FeedItem> queue = DBReader.getQueue();
                if (queue.isEmpty()) {
                    update(true);
                    queue = DBReader.getQueue();
                }
                FeedItem next = NextUpRule.nextOnPhoneIn(queue, afterItemId, playable);
                if (next == null && id != before && before >= 0) {
                    switchWorldTo(before);
                }
                return next;
            }).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e(TAG, "Could not look for a podcast on the phone", e);
            return null;
        }
    }

    /** The Podcasts world's Smart Play: the last visible one highlighted, else the first visible one. */
    public long podcastsId() {
        List<SmartPlayStore.StoredSmartPlay> visible = AutoSmartPlays.visible(context, store.getAll());
        if (visible.isEmpty()) {
            synchronized (this) {
                visible = AutoSmartPlays.visible(context, store.getAll());
                if (visible.isEmpty()) {
                    store.insert(SmartPlayLists.stuff());
                    visible = AutoSmartPlays.visible(context, store.getAll());
                }
            }
        }
        long saved = state.getLong(KEY_PODCASTS_ID, -1);
        for (SmartPlayStore.StoredSmartPlay stored : visible) {
            if (stored.getId() == saved) {
                return saved;
            }
        }
        return visible.isEmpty() ? -1 : visible.get(0).getId();
    }

    List<FeedItem> podcastsListAsLeft() {
        List<FeedItem> items = new ArrayList<>();
        String[] saved = state.getString(KEY_LEFT_LIST, "").split(":");
        if (saved.length < 2 || !saved[0].equals(String.valueOf(podcastsId()))) {
            return items;
        }
        for (String id : saved[1].split(",")) {
            FeedItem item = DBReader.getFeedItem(Long.parseLong(id));
            if (item != null && item.getMedia() != null && !item.isPlayed()) {
                items.add(item);
            }
        }
        return items;
    }

    public String podcastsName() {
        SmartPlayStore.StoredSmartPlay stored = store.get(podcastsId());
        return stored != null ? stored.getDefinition().getName() : "";
    }

    /** Active hours: moves the highlight at the boundary, without interrupting the loaded episode. */
    public void switchByHours(long smartPlayId) {
        executor.execute(() -> {
            if (smartPlayId == state.getLong(KEY_ACTIVE_ID, -1)) {
                return;
            }
            switchTo(smartPlayId);
        });
    }

    /** On the executor. Keeps the old Smart Play's hand-added slots, moves the highlight, builds the new list. */
    private void switchTo(long smartPlayId) {
        noteLoaded();
        long old = state.getLong(KEY_ACTIVE_ID, -1);
        if (old >= 0 && old != smartPlayId && state.getLong(KEY_QUEUE_OWNER, -1) == old) {
            List<Long> queueIds = queueIds();
            editMemory(m -> m.snapshot(old, queueIds));
            if (old == podcastsId()) {
                state.edit().putString(KEY_LEFT_LIST, old + ":" + TextUtils.join(",", queueIds)).apply();
            }
        }
        setActive(smartPlayId);
        if (old != smartPlayId) {
            editMemory(m -> m.onHighlightMoved(smartPlayId));
            if (isFilesItem(memoryCopy().getCarriedEpisode())) {
                // 1.0.22: a folder track or book chapter is never shown in another smart play.
                editMemory(PlaylistMemory::dropCarry);
            }
        }
        update(true);
    }

    /**
     * 1.0.24: true if a folder track or book chapter played from a podcast smart play's list, so what comes next is
     * the smart play's. inList: it's in the list now. A book's own hidden smart play isn't a podcast one.
     */
    private boolean playedFromSmartPlay(FeedItem finished, boolean inList) {
        long origin = memoryCopy().originOf(finished.getId());
        if (origin < 0 && inList) {
            origin = state.getLong(KEY_ACTIVE_ID, -1);
        }
        SmartPlayStore.StoredSmartPlay stored = origin >= 0 ? store.get(origin) : null;
        return stored != null && !AutoSmartPlays.isHidden(context, stored);
    }

    private boolean isFilesItem(long itemId) {
        return itemId >= 0 && isFilesItem(DBReader.getFeedItem(itemId));
    }

    private boolean isFilesItem(@Nullable FeedItem item) {
        if (item == null) {
            return false;
        }
        Feed feed = item.getFeed() != null ? item.getFeed() : DBReader.getFeed(item.getFeedId(), false, 0, 0);
        return FilesOrder.isFolder(feed) || LocalFolders.isAddedFiles(feed) || Books.isBook(context, item.getFeedId());
    }

    /** 1.0.5: switching world. Like switchTo, but the loaded episode isn't carried into the new list. */
    private void switchWorldTo(long smartPlayId) {
        noteLoaded();
        long old = state.getLong(KEY_ACTIVE_ID, -1);
        if (old >= 0 && old != smartPlayId && state.getLong(KEY_QUEUE_OWNER, -1) == old) {
            List<Long> queueIds = queueIds();
            editMemory(m -> m.snapshot(old, queueIds));
            if (old == podcastsId()) {
                state.edit().putString(KEY_LEFT_LIST, old + ":" + TextUtils.join(",", queueIds)).apply();
            }
        }
        setActive(smartPlayId);
        editMemory(PlaylistMemory::dropCarry);
        update(true);
    }

    private void setActive(long smartPlayId) {
        long current = state.getLong(KEY_ACTIVE_ID, -1);
        SharedPreferences.Editor editor = state.edit().putLong(KEY_ACTIVE_ID, smartPlayId);
        if (current >= 0 && current != smartPlayId) {
            editor.putLong(KEY_PREVIOUS_ID, current);
        }
        SmartPlayStore.StoredSmartPlay stored = store.get(smartPlayId);
        if (stored != null && !AutoSmartPlays.isHidden(context, stored)) {
            editor.putLong(KEY_PODCASTS_ID, smartPlayId);
        }
        editor.apply();
    }

    public void onSmartPlayDeleted(long smartPlayId) {
        executor.execute(() -> {
            editMemory(m -> m.forgetSmartPlay(smartPlayId));
            if (smartPlayId != state.getLong(KEY_ACTIVE_ID, -1)) {
                activeSmartPlay();
                return;
            }
            long previous = state.getLong(KEY_PREVIOUS_ID, -1);
            long next = -1;
            for (SmartPlayStore.StoredSmartPlay stored : store.getAll()) {
                if (stored.getId() == previous) {
                    next = previous;
                    break;
                }
                if (next < 0) {
                    next = stored.getId();
                }
            }
            state.edit().putLong(KEY_ACTIVE_ID, next).remove(KEY_PREVIOUS_ID).putLong(KEY_QUEUE_OWNER, -1).apply();
            long highlighted = next;
            editMemory(m -> m.onHighlightMoved(highlighted));
            update(true);
        });
    }

    public void onSmartPlaysChanged() {
        executor.execute(this::activeSmartPlay);
    }

    /** Play next: straight after the current episode, in the highlighted Smart Play. */
    public void playNext(FeedItem item) {
        executor.execute(() -> {
            makePlayable(item);
            // Each goes straight after the playing episode, so a recording's parts are added last part first.
            List<FeedItem> adding = withExtraParts(item);
            for (int i = adding.size() - 1; i >= 0; i--) {
                playNextNow(adding.get(i));
            }
        });
    }

    /**
     * 1.0.24: a recording added by hand brings its extra parts, each added by hand too, so they play after it in
     * that smart play (the show itself may not play there).
     */
    private static List<FeedItem> withExtraParts(FeedItem item) {
        List<FeedItem> all = new ArrayList<>();
        all.add(item);
        Feed feed = item.getFeed() != null ? item.getFeed() : DBReader.getFeed(item.getFeedId(), false, 0, 0);
        if (Recordings.isRecordingsFeed(feed)) {
            all.addAll(Recordings.extraPartsOf(feed.getId(), item.getItemIdentifier()));
        }
        return all;
    }

    /**
     * An episode already played counts as unplayed again, from the beginning, when it's added by hand, as a smart
     * play drops anything played. Folder tracks and book chapters since 1.0.24, podcasts since 1.0.26 (adding it
     * says "I want to hear this soon"). A recording plays once, so it's left as it is.
     */
    private void makePlayable(FeedItem item) {
        if (!item.isPlayed()) {
            return;
        }
        Feed feed = item.getFeed() != null ? item.getFeed() : DBReader.getFeed(item.getFeedId(), false, 0, 0);
        if (Recordings.isRecordingsFeed(feed)) {
            return;
        }
        try {
            DBWriter.markItemsPlayed(FeedItem.UNPLAYED, true, Collections.singletonList(item)).get();
        } catch (Exception e) {
            Log.e(TAG, "Could not mark " + item.getTitle() + " unplayed", e);
        }
    }

    private void playNextNow(FeedItem item) {
        try {
            List<FeedItem> queue = DBReader.getQueue();
            long playingMediaId = PlaybackPreferences.getCurrentlyPlayingFeedMediaId();
            int existing = -1;
            for (int i = 0; i < queue.size(); i++) {
                if (queue.get(i).getId() == item.getId()) {
                    existing = i;
                }
            }
            if (existing >= 0) {
                queue.remove(existing);
            }
            int target = 0;
            for (int i = 0; i < queue.size(); i++) {
                FeedMedia media = queue.get(i).getMedia();
                if (media != null && media.getId() == playingMediaId) {
                    target = i + 1;
                }
            }
            editStore.unmarkRemoved(item.getId());
            long active = state.getLong(KEY_ACTIVE_ID, -1);
            int slot = target;
            editMemory(m -> m.handAdd(active, item.getId(), slot));
            if (existing >= 0) {
                DBWriter.moveQueueItem(existing, target, true).get();
            } else {
                DBWriter.addQueueItemAt(context, item.getId(), target).get();
            }
        } catch (Exception e) {
            Log.e(TAG, "Play next failed", e);
        }
    }

    /**
     * Add to playlist: next to play in that Smart Play, after any episodes already hand-added at its top, so
     * several play in the order added. The highlighted Smart Play's list changes now; another one's when it's
     * next highlighted.
     */
    public void addToPlaylist(long smartPlayId, List<FeedItem> items) {
        executor.execute(() -> {
            long active = state.getLong(KEY_ACTIVE_ID, -1);
            List<FeedItem> adding = new ArrayList<>();
            for (FeedItem item : items) {
                for (FeedItem part : withExtraParts(item)) {
                    adding.removeIf(added -> added.getId() == part.getId());
                    adding.add(part);
                }
            }
            for (FeedItem item : adding) {
                makePlayable(item);
                if (item.getMedia() == null || item.getMedia().isLiveRadio()) {
                    continue;
                }
                editStore.unmarkRemoved(item.getId());
                if (smartPlayId != active) {
                    editMemory(m -> m.addToPlaylist(smartPlayId, item.getId()));
                    continue;
                }
                try {
                    List<FeedItem> queue = DBReader.getQueue();
                    int existing = -1;
                    for (int i = 0; i < queue.size(); i++) {
                        if (queue.get(i).getId() == item.getId()) {
                            existing = i;
                        }
                    }
                    if (existing >= 0) {
                        queue.remove(existing);
                    }
                    PlaylistMemory now = memoryCopy();
                    long loadedItem = now.getLoaded();
                    int target = !queue.isEmpty() && queue.get(0).getId() == loadedItem ? 1 : 0;
                    while (target < queue.size() && now.isHandAdded(active, queue.get(target).getId())) {
                        target++;
                    }
                    int slot = target;
                    editMemory(m -> m.handAdd(active, item.getId(), slot));
                    if (existing >= 0) {
                        DBWriter.moveQueueItem(existing, target, true).get();
                    } else {
                        DBWriter.addQueueItemAt(context, item.getId(), target).get();
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Add to playlist failed", e);
                }
            }
        });
    }

    /**
     * The play button on a playlist row: plays it now, at the top of the list. The episode it interrupted
     * keeps its normal place: on top of its own Smart Play if it's half-played there, otherwise at the slot
     * this Smart Play's rules give it (or out of this list, if they wouldn't pick it).
     */
    public void playFromList(FeedItem item) {
        executor.execute(() -> {
            try {
                noteLoaded();
                long active = state.getLong(KEY_ACTIVE_ID, -1);
                PlaylistMemory before = memoryCopy();
                long interrupted = before.getLoaded() != item.getId() && before.getLoaded() != before.getDetour()
                        ? before.getLoaded() : -1;
                editMemory(m -> m.onLoaded(item.getId(), true, active));
                List<FeedItem> queue = DBReader.getQueue();
                List<FeedItem> newQueue = new ArrayList<>();
                FeedItem fresh = item;
                for (FeedItem queued : queue) {
                    if (queued.getId() == item.getId()) {
                        fresh = queued;
                    }
                }
                newQueue.add(fresh);
                for (FeedItem queued : queue) {
                    if (queued.getId() != item.getId()) {
                        newQueue.add(queued);
                    }
                }
                PlaylistMemory after = memoryCopy();
                if (interrupted >= 0 && !after.onTopIn(active).contains(interrupted)
                        && !after.isHandAdded(active, interrupted)) {
                    newQueue = placeAtRuleSlot(newQueue, interrupted);
                }
                DBWriter.setQueue(newQueue).get();
                FeedMedia media = fresh.getMedia();
                if (media != null) {
                    // 1.0.8: playing from a smart play's list plays from a smart play, whatever world was
                    // played from before; a recording played here counts as a podcast, even if it's already
                    // loaded (the player doesn't load it again, so it wouldn't be noted again).
                    NextUpPreferences.startWorld(media.getId(), NextUpPreferences.WORLD_SMART_PLAY);
                    if (Recordings.isRecordingsFeed(fresh.getFeed() != null ? fresh.getFeed()
                            : DBReader.getFeed(fresh.getFeedId(), false, 0, 0))) {
                        NextUpPreferences.noteRecordingStarted(media.getId(), true);
                    }
                    new Handler(Looper.getMainLooper()).post(() -> new PlaybackServiceStarter(context, media)
                            .callEvenIfRunning(true)
                            .start());
                }
            } catch (Exception e) {
                Log.e(TAG, "Could not play from the list", e);
            }
        });
    }

    /** Moves an episode to the slot this Smart Play's rules give it, or out of the list if they wouldn't. */
    private List<FeedItem> placeAtRuleSlot(List<FeedItem> list, long episodeId) {
        List<FeedItem> without = new ArrayList<>();
        FeedItem moving = null;
        for (FeedItem item : list) {
            if (item.getId() == episodeId) {
                moving = item;
            } else {
                without.add(item);
            }
        }
        if (moving == null) {
            return list;
        }
        List<Long> fresh = ruleOrder();
        int at = fresh.indexOf(episodeId);
        if (at < 0) {
            Log.d(TAG, "Interrupted " + moving.getTitle() + ": this Smart Play wouldn't pick it");
            return without;
        }
        int target = Math.min(Math.max(1, at), without.size());
        without.add(target, moving);
        Log.d(TAG, "Interrupted " + moving.getTitle() + ": back to slot " + target);
        return without;
    }

    /** Which episodes the highlighted Smart Play's rules would pick, in order, ignoring hand-added ones. */
    private List<Long> ruleOrder() {
        List<Long> ids = new ArrayList<>();
        try {
            SmartPlayDefinition definition = activeSmartPlay();
            Set<Long> streamFeeds = new HashSet<>();
            Map<Long, FeedItem> itemsById = loadCandidates(new ArrayList<>(), streamFeeds);
            List<SmartPlayEpisode> candidates = convertAll(itemsById, streamFeeds);
            long active = state.getLong(KEY_ACTIVE_ID, -1);
            Set<Long> onTop = memoryCopy().onTopIn(active);
            for (SmartPlayEpisode episode : engine.rebuild(definition, candidates, new ArrayList<>(),
                    new ManualEdits(new HashSet<>(), editStore.load().getRemovedIds()), onTop)) {
                ids.add(episode.getId());
            }
        } catch (Exception e) {
            Log.e(TAG, "Could not work out the rule order", e);
        }
        return ids;
    }

    /** Notes which episode is loaded, and whether it came from the highlighted list or is a detour. */
    private void noteLoaded() {
        long mediaId = PlaybackPreferences.getCurrentlyPlayingFeedMediaId();
        if (mediaId == PlaybackPreferences.NO_MEDIA_PLAYING) {
            if (memoryCopy().getLoaded() >= 0) {
                editMemory(PlaylistMemory::onUnloaded);
            }
            return;
        }
        FeedMedia media = DBReader.getFeedMedia(mediaId);
        if (media == null || media.getItem() == null) {
            return;
        }
        endFinishedDetour(media.getItem());
        if (media.isLiveRadio()) {
            return;
        }
        long itemId = media.getItemId();
        if (memoryCopy().getLoaded() == itemId) {
            return;
        }
        boolean fromPlaylist = DBReader.getQueueIDList().contains(itemId)
                && !NextUpPreferences.getDetourKept().contains(itemId);
        long active = state.getLong(KEY_ACTIVE_ID, -1);
        editMemory(m -> m.onLoaded(itemId, fromPlaylist, active));
        Log.d(TAG, "Loaded " + media.getEpisodeTitle() + (fromPlaylist ? " from the playlist" : ", a detour"));
    }

    /**
     * 1.0.22: a detour's extra parts belong to it only while it or one of its parts is loaded. Once anything else
     * is, they're let go and leave the list (purge), so they never stay in a smart play.
     */
    private void endFinishedDetour(FeedItem loaded) {
        Set<Long> kept = NextUpPreferences.getDetourKept();
        if (kept.isEmpty()) {
            return;
        }
        String guid = loaded.getItemIdentifier();
        String main = guid != null && Recordings.isTailGuid(guid) ? Recordings.mainGuidOf(guid) : guid;
        Set<Long> still = new HashSet<>();
        for (long id : kept) {
            FeedItem part = id == loaded.getId() ? loaded : DBReader.getFeedItem(id);
            String partGuid = part != null ? part.getItemIdentifier() : null;
            if (id == loaded.getId() || (main != null && partGuid != null && Recordings.isTailGuid(partGuid)
                    && main.equals(Recordings.mainGuidOf(partGuid)))) {
                still.add(id);
            }
        }
        if (still.size() == kept.size()) {
            return;
        }
        NextUpPreferences.setDetourKept(still);
        Log.d(TAG, "Detour over: let go of " + (kept.size() - still.size()) + " extra part(s)");
        purge();
    }

    private SmartPlayDefinition activeSmartPlay() {
        List<SmartPlayStore.StoredSmartPlay> all = store.getAll();
        if (all.isEmpty() || AutoSmartPlays.visible(context, all).isEmpty()) {
            podcastsId();
            all = store.getAll();
        }
        long activeId = state.getLong(KEY_ACTIVE_ID, -1);
        SmartPlayStore.StoredSmartPlay active = all.get(0);
        for (SmartPlayStore.StoredSmartPlay stored : all) {
            if (stored.getId() == activeId) {
                active = stored;
            }
        }
        if (active.getId() != activeId) {
            state.edit().putLong(KEY_ACTIVE_ID, active.getId()).apply();
        }
        activeName = active.getDefinition().getName();
        if (!activeName.equals(state.getString(KEY_ACTIVE_NAME, null))) {
            state.edit().putString(KEY_ACTIVE_NAME, activeName).apply();
        }
        return active.getDefinition();
    }

    private synchronized void scheduleUpdate() {
        if (pendingUpdate != null) {
            pendingUpdate.cancel(false);
        }
        pendingUpdate = executor.schedule(() -> update(false), UPDATE_DELAY_MS, TimeUnit.MILLISECONDS);
    }

    @Subscribe(threadMode = ThreadMode.POSTING)
    public void onQueueEvent(QueueEvent event) {
        long active = state.getLong(KEY_ACTIVE_ID, -1);
        switch (event.action) {
            case ADDED:
                // 1.0.22: a recording's extra parts, brought in for a detour, are never written into a smart play.
                if (event.item != null && !NextUpPreferences.getDetourKept().contains(event.item.getId())) {
                    long id = event.item.getId();
                    int slot = event.position;
                    editStore.unmarkRemoved(id);
                    editMemory(m -> {
                        if (!m.isHandAdded(active, id)) {
                            m.handAdd(active, id, slot);
                        }
                    });
                }
                break;
            case REMOVED:
                if (event.item != null) {
                    long id = event.item.getId();
                    editStore.markRemoved(id);
                    editMemory(m -> m.removeHandAdded(active, id));
                }
                scheduleUpdate();
                break;
            case CLEARED:
                editMemory(m -> m.clearHandAdded(active));
                state.edit().putBoolean(KEY_PAUSED, true).apply();
                break;
            case IRREVERSIBLE_REMOVED:
                scheduleUpdate();
                break;
            default:
                break;
        }
    }

    @Subscribe(threadMode = ThreadMode.POSTING)
    public void onPlayerStatus(PlayerStatusEvent event) {
        executor.execute(this::noteLoaded);
    }

    /** 1.0.30: Zennor opens on the world of the last thing played, however it was started, even with the app closed. */
    @Subscribe(threadMode = ThreadMode.ASYNC)
    public void onPlaybackStarted(PlaybackStartedEvent event) {
        if (event.media != null) {
            PlayingWorld.remember(context, PlayingWorld.of(context, event.media));
        }
    }

    @Subscribe(threadMode = ThreadMode.POSTING)
    public void onPlayerError(PlayerErrorEvent event) {
        FolderAccess.noteIfUnseen(context, event);
    }

    @Subscribe(threadMode = ThreadMode.POSTING)
    public void onRebuildSmartPlay(RebuildSmartPlayEvent event) {
        rebuildNow();
    }

    @Subscribe(threadMode = ThreadMode.POSTING)
    public void onFeedItemEvent(FeedItemEvent event) {
        for (FeedItem item : event.items) {
            if (item.getMedia() != null && item.getMedia().isDownloaded()) {
                scheduleUpdate();
                return;
            }
        }
    }

    private void update(boolean fullRebuild) {
        if (fullRebuild) {
            state.edit().putBoolean(KEY_PAUSED, false).apply();
        } else if (isPaused()) {
            purge();
            return;
        }
        try {
            noteLoaded();
            SmartPlayDefinition definition = activeSmartPlay();
            long active = state.getLong(KEY_ACTIVE_ID, -1);
            boolean switched = state.getLong(KEY_QUEUE_OWNER, -1) != active;
            PlaylistMemory now = memoryCopy();
            List<Long> handAddedIds = now.handAddedIds(active);
            long carried = now.getCarriedTo() == active ? now.getCarriedEpisode() : -1;
            long loaded = now.getLoaded() != now.getDetour() ? now.getLoaded() : -1;
            long front = carried >= 0 ? carried
                    : switched && loaded >= 0 && now.originOf(loaded) == active ? loaded : -1;

            List<FeedItem> queue = DBReader.getQueue();
            Set<Long> streamFeeds = new HashSet<>();
            Map<Long, FeedItem> itemsById = loadCandidates(queue, streamFeeds);
            List<Long> extra = new ArrayList<>(handAddedIds);
            if (front >= 0) {
                extra.add(front);
            }
            for (long id : extra) {
                if (!itemsById.containsKey(id)) {
                    FeedItem item = DBReader.getFeedItem(id);
                    if (item != null && item.getMedia() != null) {
                        itemsById.put(id, item);
                    }
                }
            }
            long playingItemId = playingItemId(itemsById);
            Map<Long, Set<Long>> playsIn = Recordings.playsInByFeed(context);
            Set<Long> keptHere = detourKept(queue);
            keptHere.addAll(handAddedIds); // 1.0.24: a recording added by hand stays, whatever the show plays in
            Set<Long> dead = deadIds(itemsById.values(), playingItemId, playsIn, keptHere);
            itemsById.keySet().removeAll(dead);
            editStore.forget(dead);
            List<SmartPlayEpisode> candidates = convertAll(itemsById, streamFeeds);
            Map<Long, SmartPlayEpisode> byId = new HashMap<>();
            for (SmartPlayEpisode episode : candidates) {
                byId.put(episode.getId(), episode);
            }
            List<SmartPlayEpisode> current = new ArrayList<>();
            if (!switched) {
                for (FeedItem item : queue) {
                    SmartPlayEpisode episode = byId.get(item.getId());
                    if (episode != null && !dead.contains(item.getId())) {
                        current.add(episode);
                    }
                }
            }

            Set<Long> removed = new HashSet<>(editStore.load().getRemovedIds());
            removed.removeAll(handAddedIds);
            ManualEdits edits = new ManualEdits(handAddedIds, removed);
            Set<Long> onTop = now.onTopIn(active);
            List<SmartPlayEpisode> result;
            if (switched) {
                List<SmartPlayEpisode> handAdded = new ArrayList<>();
                for (long id : handAddedIds) {
                    if (byId.containsKey(id)) {
                        handAdded.add(byId.get(id));
                    }
                }
                result = engine.rebuildWithSlots(definition, candidates, handAdded, now.handAddedSlots(active),
                        edits, onTop);
            } else if (fullRebuild) {
                result = engine.rebuild(definition, candidates, current, edits, onTop);
            } else {
                result = engine.onNewDownloads(definition, candidates, current, edits, onTop);
            }

            pruneEdits(itemsById);

            List<Long> currentIds = new ArrayList<>();
            for (FeedItem item : queue) {
                currentIds.add(item.getId());
            }
            // The loaded episode, carried here by moving the highlight, shows at the top while it's loaded.
            FeedItem frontItem = front >= 0 ? itemsById.get(front) : null;
            boolean putFront = frontItem != null && !frontItem.isPlayed()
                    && (switched || fullRebuild || currentIds.contains(front));
            List<FeedItem> newQueue = new ArrayList<>();
            if (putFront) {
                newQueue.add(frontItem);
            }
            for (SmartPlayEpisode episode : result) {
                FeedItem item = itemsById.get(episode.getId());
                if (item != null && !(putFront && item.getId() == front)) {
                    newQueue.add(item);
                }
            }
            // 1.0.16: a recorded show ticked under "plays in" for this smart play is always queued here, at the
            // end, whatever the rules say (Matt, 6 Dec). Hand-removed recordings stay out.
            addTickedRecordings(newQueue, itemsById.values(), active, removed);
            // A lengthened show's extra part plays straight after its main recording.
            newQueue = Recordings.tailsAfterMain(newQueue, itemsById.values());
            List<Long> resultIds = new ArrayList<>();
            for (FeedItem item : newQueue) {
                resultIds.add(item.getId());
            }
            if (!resultIds.equals(currentIds)) {
                DBWriter.setQueue(newQueue).get();
            }
            if (switched) {
                state.edit().putLong(KEY_QUEUE_OWNER, active).apply();
                Log.d(TAG, "Playing from " + definition.getName() + (front >= 0 ? ", loaded episode on top" : ""));
            }
            Set<Long> halfPlayed = new HashSet<>();
            for (FeedItem item : itemsById.values()) {
                if (item.isInProgress()) {
                    halfPlayed.add(item.getId());
                }
            }
            editMemory(m -> {
                m.snapshot(active, resultIds);
                m.retainOrigins(halfPlayed);
            });
        } catch (Exception e) {
            Log.e(TAG, "Smart Play update failed", e);
        }
    }

    private List<SmartPlayEpisode> convertAll(Map<Long, FeedItem> itemsById, Set<Long> streamFeeds) {
        boolean streamingAllowed = NetworkUtils.isStreamingAllowed();
        Map<Long, Long> playOrderDates = localPlayOrderDates(itemsById);
        List<Feed> allFeeds = DBReader.getFeedList();
        Books.fixListOrderOnce(context, allFeeds);
        Books.detectNewBooks(context, allFeeds);
        Set<Long> books = Books.bookIds(context);
        Map<Long, Long> bookLastPlayed = Books.lastPlayedPerBook(context, books);
        // 1.0.24: "All podcasts" means podcasts: folders, added files, books and recorded shows are only picked by
        // name, or added by hand.
        Set<Long> otherWorlds = new HashSet<>();
        for (Feed feed : allFeeds) {
            if (Recordings.isRecordingsFeed(feed) || LocalFolders.isAddedFiles(feed) || FilesOrder.isFolder(feed)) {
                otherWorlds.add(feed.getId());
            }
        }
        Map<Long, Long> lastHeard = streamFeeds.isEmpty() ? new HashMap<>() : DBReader.getLastPlayedPerFeed();
        List<SmartPlayEpisode> candidates = new ArrayList<>();
        for (FeedItem item : itemsById.values()) {
            boolean mayStream = streamingAllowed || (item.getMedia() != null
                    && StreamPermission.isJustFollowed(String.valueOf(item.getMedia().getId())));
            SmartPlayEpisode episode = SmartPlayEpisodeConverter.convert(item,
                    streamFeeds.contains(item.getFeedId()), mayStream, playOrderDates.get(item.getId()),
                    books.contains(item.getFeedId()), !otherWorlds.contains(item.getFeedId()),
                    lastPlayed(bookLastPlayed, item.getFeedId()), lastPlayed(lastHeard, item.getFeedId()));
            if (episode != null) {
                candidates.add(episode);
            }
        }
        return candidates;
    }

    private static List<Long> queueIds() {
        List<Long> ids = new ArrayList<>();
        for (long id : DBReader.getQueueIDList().toArray()) {
            ids.add(id);
        }
        return ids;
    }

    public void purgeDeadEntries() {
        executor.execute(this::purge);
    }

    private void purge() {
        try {
            activeSmartPlay();
            List<FeedItem> queue = DBReader.getQueue();
            Map<Long, FeedItem> inQueue = new LinkedHashMap<>();
            for (FeedItem item : queue) {
                inQueue.put(item.getId(), item);
            }
            long playingItemId = playingItemId(inQueue);
            Map<Long, Set<Long>> playsIn = Recordings.playsInByFeed(context);
            Set<Long> keptHere = detourKept(queue);
            keptHere.addAll(memoryCopy().handAddedIds(state.getLong(KEY_ACTIVE_ID, -1)));
            Set<Long> dead = deadIds(queue, playingItemId, playsIn, keptHere);
            Set<Long> forget = new HashSet<>(dead);
            List<FeedItem> remembered = new ArrayList<>();
            for (long id : memoryCopy().allHandAddedIds()) {
                if (!inQueue.containsKey(id)) {
                    FeedItem item = DBReader.getFeedItem(id);
                    if (item == null || item.isPlayed()) {
                        forget.add(id);
                    } else {
                        remembered.add(item);
                    }
                }
            }
            // Hand-added to another Smart Play: whether a recording plays in the highlighted one doesn't matter.
            Set<Long> rememberedIds = new HashSet<>();
            for (FeedItem item : remembered) {
                rememberedIds.add(item.getId());
            }
            forget.addAll(deadIds(remembered, playingItemId, playsIn, rememberedIds));
            editStore.forget(forget);
            editMemory(m -> m.forget(forget));
            if (!dead.isEmpty()) {
                List<FeedItem> kept = new ArrayList<>();
                for (FeedItem item : queue) {
                    if (!dead.contains(item.getId())) {
                        kept.add(item);
                    }
                }
                Log.d(TAG, "Dropping " + dead.size() + " dead entries from the list");
                DBWriter.setQueue(kept).get();
            }
        } catch (Exception e) {
            Log.e(TAG, "Could not drop dead entries", e);
        }
    }

    private static Set<Long> detourKept(List<FeedItem> queue) {
        Set<Long> saved = NextUpPreferences.getDetourKept();
        Set<Long> kept = new HashSet<>();
        for (FeedItem item : queue) {
            if (saved.contains(item.getId())) {
                kept.add(item.getId());
            }
        }
        return kept;
    }

    private Set<Long> deadIds(Collection<FeedItem> items, long playingItemId, Map<Long, Set<Long>> playsIn,
                              Set<Long> kept) {
        Set<Long> feedIds = new HashSet<>();
        for (Feed feed : DBReader.getFeedList()) {
            feedIds.add(feed.getId());
        }
        Set<Long> dead = new HashSet<>();
        for (FeedItem item : items) {
            FeedMedia media = item.getMedia();
            Feed feed = item.getFeed();
            boolean gone = media == null || !feedIds.contains(item.getFeedId()) || media.isLiveRadio()
                    || Radio.isRadioFeed(feed);
            if (!gone && Recordings.isRecordingsFeed(feed)) {
                gone = !media.localFileAvailable() || !media.fileExists()
                        || (item.getId() != playingItemId && !kept.contains(item.getId())
                                && !chosenHere(playsIn, item.getFeedId()));
            }
            if (gone) {
                dead.add(item.getId());
            }
        }
        return dead;
    }

    /**
     * 1.0.16: appends saved, unplayed recordings of shows whose "plays in" ticks include this smart play and
     * that its rules didn't pick, oldest first. Shows named in this smart play's own rules aren't ticked (their
     * rules decide), so only the tick adds them.
     */
    private void addTickedRecordings(List<FeedItem> newQueue, Collection<FeedItem> items, long active,
                                     Set<Long> removed) {
        Map<Long, Boolean> tickedByFeed = new HashMap<>();
        for (RecordingStore.Show show : RecordingStore.getInstance(context).getShows()) {
            tickedByFeed.put(show.feedId, Recordings.playsIn(context, show).contains(active));
        }
        Set<Long> inQueue = new HashSet<>();
        for (FeedItem item : newQueue) {
            inQueue.add(item.getId());
        }
        List<FeedItem> add = new ArrayList<>();
        for (FeedItem item : items) {
            if (Recordings.isRecordingsFeed(item.getFeed()) && Boolean.TRUE.equals(tickedByFeed.get(item.getFeedId()))
                    && !item.isPlayed() && !inQueue.contains(item.getId()) && !removed.contains(item.getId())) {
                add.add(item);
            }
        }
        Collections.sort(add, (a, b) -> Long.compare(
                a.getPubDate() != null ? a.getPubDate().getTime() : 0,
                b.getPubDate() != null ? b.getPubDate().getTime() : 0));
        if (!add.isEmpty()) {
            Log.d(TAG, "Ticked recordings added at the end: " + add.size());
        }
        newQueue.addAll(add);
    }

    private boolean chosenHere(Map<Long, Set<Long>> playsIn, long feedId) {
        Set<Long> chosen = playsIn.get(feedId);
        return chosen != null && chosen.contains(state.getLong(KEY_ACTIVE_ID, -1));
    }

    private static long playingItemId(Map<Long, FeedItem> itemsById) {
        if (PlaybackPreferences.getCurrentPlayerStatus() != PlaybackPreferences.PLAYER_STATUS_PLAYING) {
            return -1;
        }
        long playingMediaId = PlaybackPreferences.getCurrentlyPlayingFeedMediaId();
        for (FeedItem item : itemsById.values()) {
            if (item.getMedia() != null && item.getMedia().getId() == playingMediaId) {
                return item.getId();
            }
        }
        return -1;
    }

    private static long lastPlayed(Map<Long, Long> lastPlayedPerFeed, long feedId) {
        Long value = lastPlayedPerFeed.get(feedId);
        return value != null ? value : 0;
    }

    private Map<Long, FeedItem> loadCandidates(List<FeedItem> queue, Set<Long> streamFeeds) {
        Map<Long, FeedItem> itemsById = new LinkedHashMap<>();
        for (FeedItem item : queue) {
            itemsById.put(item.getId(), item);
        }
        addSubscribed(itemsById, DBReader.getEpisodes(0, Integer.MAX_VALUE,
                new FeedItemFilter(FeedItemFilter.DOWNLOADED, FeedItemFilter.UNPLAYED), SortOrder.DATE_NEW_OLD));
        addSubscribed(itemsById, DBReader.getEpisodes(0, Integer.MAX_VALUE,
                new FeedItemFilter(FeedItemFilter.PAUSED, FeedItemFilter.UNPLAYED), SortOrder.DATE_NEW_OLD));
        addStreamable(itemsById, streamFeeds);
        return itemsById;
    }

    private Map<Long, Long> localPlayOrderDates(Map<Long, FeedItem> itemsById) {
        Map<Long, Long> result = new HashMap<>();
        Set<Long> localFeeds = new HashSet<>();
        for (FeedItem item : itemsById.values()) {
            if (item.getFeed() != null && item.getFeed().isLocalFeed()) {
                localFeeds.add(item.getFeedId());
            }
        }
        if (localFeeds.isEmpty()) {
            return result;
        }
        for (Feed feed : DBReader.getFeedList()) {
            if (localFeeds.contains(feed.getId())) {
                LocalFolders.ensureDefaults(context, feed);
                result.putAll(LocalFolders.playOrderDates(context, feed));
            }
        }
        return result;
    }

    private void addStreamable(Map<Long, FeedItem> itemsById, Set<Long> streamFeeds) {
        Map<Long, ShowDownloadSettings> settings = DownloadSettingsRepository.getInstance(context).getAll();
        for (Feed feed : DBReader.getFeedList()) {
            ShowDownloadSettings show = settings.get(feed.getId());
            if (show == null || !show.getMode().streams() || feed.getState() != Feed.STATE_SUBSCRIBED
                    || Recordings.isRecordingsFeed(feed)) {
                continue;
            }
            streamFeeds.add(feed.getId());
            List<FeedItem> items = DBReader.getFeedItemList(feed, new FeedItemFilter(FeedItemFilter.UNPLAYED),
                    SortOrder.DATE_NEW_OLD, 0, Integer.MAX_VALUE);
            Map<Long, FeedItem> byId = new HashMap<>();
            List<DownloadEpisode> episodes = new ArrayList<>();
            for (FeedItem item : items) {
                if (item.getMedia() != null) {
                    byId.put(item.getId(), item);
                    episodes.add(DownloadEpisode.builder(item.getId(),
                            item.getPubDate() != null ? item.getPubDate().getTime() : 0)
                            .played(item.isPlayed()).build());
                }
            }
            for (DownloadEpisode episode : DownloadPlanner.streamable(show, episodes)) {
                if (!itemsById.containsKey(episode.getId())) {
                    itemsById.put(episode.getId(), byId.get(episode.getId()));
                }
            }
        }
    }

    private static void addSubscribed(Map<Long, FeedItem> itemsById, List<FeedItem> items) {
        for (FeedItem item : items) {
            Feed feed = item.getFeed();
            if (feed != null && feed.getState() == Feed.STATE_SUBSCRIBED) {
                itemsById.put(item.getId(), item);
            }
        }
    }

    /** Hand-removed episodes are remembered until they're played or gone. */
    private void pruneEdits(Map<Long, FeedItem> itemsById) {
        Set<Long> keepRemoved = new HashSet<>();
        for (long id : editStore.load().getRemovedIds()) {
            FeedItem item = itemsById.get(id);
            if (item != null && !item.isPlayed()) {
                keepRemoved.add(id);
            }
        }
        editStore.prune(new HashSet<>(), keepRemoved);
    }
}
