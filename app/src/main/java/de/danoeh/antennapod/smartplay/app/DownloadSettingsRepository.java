package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.FeedPreferences;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.smartplay.download.DownloadMode;
import de.danoeh.antennapod.smartplay.download.ShowDownloadSettings;
import de.danoeh.antennapod.storage.database.DBReader;

/**
 * Each show's download settings.
 *
 * <p>1.0.25, set and forget: a show either follows the usual download settings (Tune › Downloads › Usual
 * download settings, also set by the welcome's Download or stream), so changing them changes it too, or has
 * its own, because someone changed that show on purpose. Books, folders and recordings always have their own
 * (set by Zennor) and never follow the usual. Shows saved before this existed are worked out once: exactly the
 * same as the usual settings means nobody changed them, so they follow; anything different stays its own.
 */
public class DownloadSettingsRepository {
    private static final String TAG = "DownloadSettings";
    private static final String PREFS = "YonderDownloadDefaults";
    private static final String KEY_MODE = "mode";
    private static final String KEY_COUNT = "count";
    private static final String KEY_KEEP = "keep";
    private static final String KEY_AGE = "age";
    private static final String KEY_ALLOW_DELETIONS = "allowDeletions";
    /** False until shows brought over from AntennaPod (an upgrade, or a restored AntennaPod database) are set. */
    private static final String KEY_MIGRATED = "migrated";
    private static final String KEY_LOCAL_PROTECTED = "localProtected";

    private static volatile DownloadSettingsRepository instance;

    private final SmartPlayStore store;
    private final SharedPreferences prefs;
    /** Each show's own settings, as saved (for a show that follows the usual, a copy of them). */
    private volatile Map<Long, ShowDownloadSettings> cache;
    /** Shows that follow the usual download settings. */
    private final Set<Long> followsUsual = ConcurrentHashMap.newKeySet();
    /** Books (their rows' buttons follow the usual Download or Stream choice, 1.0.25). */
    private final Set<Long> books = ConcurrentHashMap.newKeySet();

    private DownloadSettingsRepository(Context context) {
        this.store = SmartPlayStore.getInstance(context);
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static synchronized DownloadSettingsRepository getInstance(Context context) {
        if (instance == null) {
            instance = new DownloadSettingsRepository(context);
        }
        return instance;
    }

    /** The usual download settings. */
    public ShowDownloadSettings getDefaults() {
        ShowDownloadSettings beyondPod = ShowDownloadSettings.beyondPodDefaults();
        DownloadMode mode;
        try {
            mode = DownloadMode.valueOf(prefs.getString(KEY_MODE, beyondPod.getMode().name()));
        } catch (IllegalArgumentException e) {
            mode = beyondPod.getMode();
        }
        return new ShowDownloadSettings(mode,
                prefs.getInt(KEY_COUNT, beyondPod.getEpisodeCount()),
                prefs.getInt(KEY_KEEP, beyondPod.getKeepAtMost()),
                prefs.getInt(KEY_AGE, beyondPod.getDeleteOlderThanDays()),
                prefs.getBoolean(KEY_ALLOW_DELETIONS, beyondPod.isAllowDeletions()));
    }

    /** Whether the usual download settings stream (cheap: one preference, fine on the main thread). */
    public boolean usualStreams() {
        String mode = prefs.getString(KEY_MODE, ShowDownloadSettings.beyondPodDefaults().getMode().name());
        try {
            return DownloadMode.valueOf(mode).streams();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Changes the usual download settings. Every show that follows them changes too (its saved copy is
     * brought up to date, so anything reading the table directly sees the truth).
     */
    public synchronized void setDefaults(ShowDownloadSettings settings) {
        prefs.edit()
                .putString(KEY_MODE, settings.getMode().name())
                .putInt(KEY_COUNT, settings.getEpisodeCount())
                .putInt(KEY_KEEP, settings.getKeepAtMost())
                .putInt(KEY_AGE, settings.getDeleteOlderThanDays())
                .putBoolean(KEY_ALLOW_DELETIONS, settings.isAllowDeletions())
                .commit();
        if (cache == null) {
            return;
        }
        for (long feedId : new ArrayList<>(followsUsual)) {
            store.setDownloadSettings(feedId, settings, true);
            cache.put(feedId, settings);
        }
    }

    /** Every show's settings as they apply now (the usual ones for a show that follows them). */
    public synchronized Map<Long, ShowDownloadSettings> getAll() {
        if (cache == null) {
            load();
        }
        if (!prefs.getBoolean(KEY_MIGRATED, false)) {
            migrateExistingShows();
        }
        if (!prefs.getBoolean(KEY_LOCAL_PROTECTED, false)) {
            protectLocalFolders();
        }
        Map<Long, ShowDownloadSettings> result = new HashMap<>(cache);
        ShowDownloadSettings usual = getDefaults();
        for (long feedId : followsUsual) {
            result.put(feedId, usual);
        }
        return result;
    }

    private void load() {
        Map<Long, ShowDownloadSettings> saved = store.getAllDownloadSettings();
        Map<Long, Integer> follows = store.getFollowsUsual();
        cache = new ConcurrentHashMap<>(saved);
        followsUsual.clear();
        books.clear();
        for (Map.Entry<Long, SmartPlayStore.BookState> book : store.getBookStates().entrySet()) {
            if (book.getValue().isBook) {
                books.add(book.getKey());
            }
        }
        Set<Long> unknown = new HashSet<>();
        for (Map.Entry<Long, Integer> entry : follows.entrySet()) {
            if (entry.getValue() == 1) {
                followsUsual.add(entry.getKey());
            } else if (entry.getValue() == SmartPlayStore.FOLLOWS_USUAL_UNKNOWN) {
                unknown.add(entry.getKey());
            }
        }
        if (!unknown.isEmpty()) {
            workOutFollowsUsual(unknown);
        }
    }

    /**
     * 1.0.25, once for shows saved before "Same as usual" (or restored from an older backup): exactly the same
     * as the usual settings means nobody changed them, so they follow; anything else stays its own.
     */
    private void workOutFollowsUsual(Set<Long> feedIds) {
        ShowDownloadSettings usual = getDefaults();
        Set<Long> local = new HashSet<>();
        for (Feed feed : DBReader.getFeedList()) {
            if (feed.isLocalFeed()) {
                local.add(feed.getId());
            }
        }
        int following = 0;
        for (long feedId : feedIds) {
            ShowDownloadSettings settings = cache.get(feedId);
            boolean follows = settings != null && settings.sameAs(usual) && !local.contains(feedId)
                    && !books.contains(feedId);
            store.setDownloadSettings(feedId, settings != null ? settings : usual, follows);
            if (follows) {
                followsUsual.add(feedId);
                following++;
            }
        }
        Log.d(TAG, "Worked out " + feedIds.size() + " shows: " + following + " follow the usual settings");
    }

    /** A show's settings as they apply now. A show Zennor hasn't seen before follows the usual settings. */
    public synchronized ShowDownloadSettings get(long feedId) {
        Map<Long, ShowDownloadSettings> all = getAll();
        ShowDownloadSettings settings = all.get(feedId);
        if (settings == null) {
            Feed feed = DBReader.getFeed(feedId, false, 0, 0);
            if (feed != null && feed.isLocalFeed()) {
                settings = localDefaults();
                set(feedId, settings);
            } else {
                settings = getDefaults();
                setFollowsUsual(feedId);
            }
        }
        return settings;
    }

    public synchronized Map<Long, ShowDownloadSettings> getForFeeds(List<Feed> feeds) {
        Map<Long, ShowDownloadSettings> all = getAll();
        ShowDownloadSettings usual = getDefaults();
        for (Feed feed : feeds) {
            if (!all.containsKey(feed.getId())) {
                if (feed.isLocalFeed()) {
                    set(feed.getId(), localDefaults());
                    all.put(feed.getId(), localDefaults());
                } else {
                    setFollowsUsual(feed.getId());
                    all.put(feed.getId(), usual);
                }
            }
        }
        return all;
    }

    /** The show gets its own settings (changed on purpose, or set by Zennor for a book, folder or recording). */
    public synchronized void set(long feedId, ShowDownloadSettings settings) {
        if (cache == null) {
            load();
        }
        store.setDownloadSettings(feedId, settings, false);
        cache.put(feedId, settings);
        followsUsual.remove(feedId);
    }

    /** The show follows the usual download settings from now on. */
    public synchronized void setFollowsUsual(long feedId) {
        if (cache == null) {
            load();
        }
        ShowDownloadSettings usual = getDefaults();
        store.setDownloadSettings(feedId, usual, true);
        cache.put(feedId, usual);
        followsUsual.add(feedId);
    }

    /** Imported settings: the same as the usual ones (already set from the same import) means it follows. */
    public synchronized void setImported(long feedId, ShowDownloadSettings settings) {
        if (settings.sameAs(getDefaults())) {
            setFollowsUsual(feedId);
        } else {
            set(feedId, settings);
        }
    }

    /**
     * Books, folders (files marked as books included) and recordings keep their own settings, set by Zennor,
     * so their download settings don't offer "Same as usual" (it would fight a book's chapters-ahead downloads).
     */
    public synchronized boolean canFollowUsual(long feedId) {
        if (cache == null) {
            getAll();
        }
        if (books.contains(feedId)) {
            return false;
        }
        Feed feed = DBReader.getFeed(feedId, false, 0, 0);
        return feed == null || !feed.isLocalFeed();
    }

    public synchronized boolean isFollowingUsual(long feedId) {
        if (cache == null) {
            getAll();
        }
        return followsUsual.contains(feedId);
    }

    /** Books.setBook tells this when a show becomes, or stops being, a book. */
    public void bookChanged(long feedId, boolean isBook) {
        if (isBook) {
            books.add(feedId);
        } else {
            books.remove(feedId);
        }
    }

    /**
     * 1.0.25: whether an episode's row offers Stream rather than Download. A book follows the usual Download or
     * Stream choice (its own settings keep downloading chapters ahead, as before); every other show follows its
     * own settings, which for most shows are the usual ones. A book set to stream on purpose streams too. Read on the main thread, so only from memory:
     * before the settings are first loaded (just after Zennor starts) it goes by the usual choice.
     */
    public static boolean isStreamShow(long feedId) {
        DownloadSettingsRepository repository = instance;
        if (repository == null) {
            return false;
        }
        Map<Long, ShowDownloadSettings> settings = repository.cache;
        if (settings == null || repository.followsUsual.contains(feedId)) {
            return repository.usualStreams();
        }
        ShowDownloadSettings show = settings.get(feedId);
        if (repository.books.contains(feedId)) {
            // A book streams if the usual choice is Stream, or if the book itself was set to stream.
            return repository.usualStreams() || (show != null && show.getMode().streams());
        }
        return show != null ? show.getMode().streams() : repository.usualStreams();
    }

    public boolean isDeletionAllowed(long feedId) {
        ShowDownloadSettings settings = getAll().get(feedId);
        if (settings == null) {
            Feed feed = DBReader.getFeed(feedId, false, 0, 0);
            return feed == null || !feed.isLocalFeed();
        }
        return settings.isAllowDeletions();
    }

    public static ShowDownloadSettings localDefaults() {
        return new ShowDownloadSettings(DownloadMode.MANUAL, 1, ShowDownloadSettings.NO_LIMIT,
                ShowDownloadSettings.NO_LIMIT, false);
    }

    private void protectLocalFolders() {
        for (Feed feed : DBReader.getFeedList()) {
            if (feed.isLocalFeed()) {
                ShowDownloadSettings settings = localDefaults();
                store.setDownloadSettings(feed.getId(), settings, false);
                cache.put(feed.getId(), settings);
                followsUsual.remove(feed.getId());
            }
        }
        prefs.edit().putBoolean(KEY_LOCAL_PROTECTED, true).apply();
    }

    public void markAllAsDownloaded(long feedId) {
        Feed feed = DBReader.getFeed(feedId, false, 0, 0);
        if (feed == null) {
            return;
        }
        List<FeedItem> items = DBReader.getFeedItemList(feed, FeedItemFilter.unfiltered(),
                SortOrder.DATE_NEW_OLD, 0, Integer.MAX_VALUE);
        List<Long> ids = new ArrayList<>();
        for (FeedItem item : items) {
            ids.add(item.getId());
        }
        store.addDownloadHistory(feedId, ids);
    }

    public void clearDownloadHistory(long feedId) {
        store.clearDownloadHistory(feedId);
    }

    /**
     * 1.0.25: an AntennaPod database has just been restored (YonderBackup.restore, before Zennor restarts).
     * Its shows' numbers can match other shows' old settings here, so they all go, and each show is set
     * again from its own AntennaPod setting at the next start.
     */
    public static void forgetForAntennaPodRestore(Context context) {
        SmartPlayStore.getInstance(context).clearAllDownloadSettings();
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_MIGRATED, false)
                .putBoolean(KEY_LOCAL_PROTECTED, false)
                .commit();
    }

    /**
     * Shows brought over from AntennaPod keep what they were used to. AntennaPod has one main automatic
     * download setting, and each show either uses it or is set to always or never. A show that used it
     * follows the usual settings here; always and never become that show's own settings (latest episode,
     * nothing deleted by count; or downloaded by hand). AntennaPod's database export doesn't hold its main
     * setting, so the usual settings stay as the welcome left them.
     */
    private void migrateExistingShows() {
        int following = 0;
        for (Feed feed : DBReader.getFeedList()) {
            if (cache.containsKey(feed.getId()) || feed.isLocalFeed()) {
                continue;
            }
            FeedPreferences preferences = feed.getPreferences();
            FeedPreferences.AutoDownloadSetting setting = preferences != null
                    ? preferences.getAutoDownload() : FeedPreferences.AutoDownloadSetting.GLOBAL;
            if (setting == FeedPreferences.AutoDownloadSetting.ENABLED) {
                set(feed.getId(), new ShowDownloadSettings(DownloadMode.LATEST, 1,
                        ShowDownloadSettings.NO_LIMIT, ShowDownloadSettings.NO_LIMIT, true));
            } else if (setting == FeedPreferences.AutoDownloadSetting.DISABLED) {
                set(feed.getId(), new ShowDownloadSettings(DownloadMode.MANUAL, 1,
                        ShowDownloadSettings.NO_LIMIT, ShowDownloadSettings.NO_LIMIT, true));
            } else {
                setFollowsUsual(feed.getId());
                following++;
            }
        }
        Log.d(TAG, "Shows from AntennaPod set: " + following + " follow the usual settings");
        prefs.edit().putBoolean(KEY_MIGRATED, true).apply();
    }
}
