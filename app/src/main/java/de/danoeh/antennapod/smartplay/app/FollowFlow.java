package de.danoeh.antennapod.smartplay.app;

import android.app.Activity;
import android.content.Context;
import android.util.Log;
import android.view.ContextThemeWrapper;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.util.Consumer;
import androidx.fragment.app.Fragment;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.OutOfQuotaPolicy;
import androidx.work.WorkManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.greenrobot.eventbus.EventBus;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.FeedPreferences;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.net.discovery.ItunesPodcastSearcher;
import de.danoeh.antennapod.net.download.service.feed.FeedUpdateManagerImpl;
import de.danoeh.antennapod.net.download.service.feed.FeedUpdateWorker;
import de.danoeh.antennapod.playback.service.internal.StreamPermission;
import de.danoeh.antennapod.smartplay.download.DownloadMode;
import de.danoeh.antennapod.smartplay.find.MattsPicks;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.database.FeedDatabaseWriter;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;
import de.danoeh.antennapod.ui.screen.feed.FeedItemlistFragment;
import de.danoeh.antennapod.ui.screen.feed.preferences.TagSettingsDialog;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * 1.0.38: following shows, one or several at once. Once they're followed, one box asks where they belong and shows how
 * each will download, while their feeds are read behind it (downloading nothing). Once the box closes, the mobile
 * data question has been asked if it needs to be, and the feeds have been read, their first episodes download. Closed
 * half way, they stay followed with their settings and the normal refresh picks them up.
 */
public final class FollowFlow {
    private static final String TAG = "FollowFlow";
    private static final String WORK_FOLLOWED = "zennorFollowed-";
    private static final int AT_ONCE = 4;
    /** How long the first downloads wait for slow feeds. One that's slower is read by the job that downloads. */
    private static final long READ_FEEDS_SECONDS = 60;
    /** Feeds of shows just followed, being read or just read. */
    private static final Map<Long, Future<?>> READING = new ConcurrentHashMap<>();

    /** One show to follow. Its address may be Apple's page for it, which is looked up. */
    public static final class Show {
        final String url;
        final String title;
        @Nullable
        final String imageUrl;
        @Nullable
        final MattsPicks.Pick pick;
        /** Whether it's followed now (it may have been already). */
        public boolean followed;

        public Show(String url, String title, @Nullable String imageUrl, @Nullable MattsPicks.Pick pick) {
            this.url = url;
            this.title = title;
            this.imageUrl = imageUrl;
            this.pick = pick;
        }
    }

    private FollowFlow() {
    }

    /** onFollowed gets the shows that weren't followed before, for the box. */
    public static void follow(Fragment fragment, List<Show> shows, Consumer<List<FeedPreferences>> onFollowed,
                              Consumer<Throwable> onError) {
        Context app = fragment.requireContext().getApplicationContext();
        AlertDialog working = new MaterialAlertDialogBuilder(ThemeSwitcher.sheetContext(fragment))
                .setMessage(fragment.getResources().getQuantityString(R.plurals.follow_working, shows.size(),
                        shows.size()))
                .setCancelable(false)
                .show();
        Single.fromCallable(() -> followAll(app, shows))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(followed -> {
                    dismiss(fragment, working);
                    onFollowed.accept(followed);
                }, error -> {
                    Log.e(TAG, Log.getStackTraceString(error));
                    dismiss(fragment, working);
                    onError.accept(error);
                });
    }

    private static void dismiss(Fragment fragment, AlertDialog dialog) {
        Activity activity = fragment.getActivity();
        if (activity != null && !activity.isDestroyed()) {
            dialog.dismiss();
        }
    }

    /** The box for shows just followed. If it can't be shown (Zennor isn't on screen), their downloads just start. */
    public static void box(Context app, Fragment fragment, List<FeedPreferences> followed, @Nullable String topic) {
        if (followed.isEmpty()) {
            return;
        }
        if (fragment.isAdded() && !fragment.isStateSaved()) {
            TagSettingsDialog.newInstanceForNewShows(followed, topic, true, true)
                    .show(fragment.getChildFragmentManager(), TagSettingsDialog.TAG);
            return;
        }
        List<Long> feedIds = new ArrayList<>();
        for (FeedPreferences preferences : followed) {
            feedIds.add(preferences.getFeedID());
        }
        boolean allowMobile = UserPreferences.isAllowMobileEpisodeDownload();
        Schedulers.io().scheduleDirect(() -> startOnceRead(app, feedIds, allowMobile, false));
    }

    /**
     * Reading a feed saves the whole show, and may have started before the box saved its categories, so they're
     * saved again once it's done.
     */
    public static void keepCategories(List<FeedPreferences> followed) {
        List<Long> feedIds = new ArrayList<>();
        for (FeedPreferences preferences : followed) {
            feedIds.add(preferences.getFeedID());
        }
        Schedulers.io().scheduleDirect(() -> {
            waitForFeeds(feedIds);
            for (FeedPreferences preferences : followed) {
                DBWriter.setFeedPreferences(preferences);
            }
        });
    }

    private static List<FeedPreferences> followAll(Context app, List<Show> shows) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(AT_ONCE);
        try {
            List<Future<String>> addresses = new ArrayList<>();
            for (Show show : shows) {
                addresses.add(executor.submit(() -> address(show.url)));
            }
            List<Long> added = new ArrayList<>();
            Exception failure = null;
            boolean anyFollowed = false;
            for (int i = 0; i < shows.size(); i++) {
                try {
                    long feedId = followOne(app, shows.get(i), addresses.get(i).get());
                    shows.get(i).followed = true;
                    anyFollowed = true;
                    if (feedId != 0) {
                        added.add(feedId);
                    }
                } catch (ExecutionException e) {
                    Log.e(TAG, "Could not follow " + shows.get(i).title, e);
                    failure = e;
                }
            }
            if (!anyFollowed && failure != null) {
                throw failure;
            }
            List<FeedPreferences> followed = new ArrayList<>();
            for (long feedId : added) {
                Feed feed = DBReader.getFeed(feedId, false, 0, 0);
                if (feed != null) {
                    // Marking it followed turns refreshing on a moment later, and the box saves this copy.
                    feed.getPreferences().setKeepUpdated(true);
                    followed.add(feed.getPreferences());
                }
            }
            readFeeds(app, executor, added); // last: saving a long feed holds up the database
            return followed;
        } finally {
            executor.shutdown(); // what's been handed to it still runs
        }
    }

    private static String address(String url) {
        ItunesPodcastSearcher searcher = new ItunesPodcastSearcher();
        return searcher.urlNeedsLookup(url) ? searcher.lookupUrl(url).blockingGet() : url;
    }

    /** Returns the show's id, or 0 if it was followed already: then nothing about it changes. */
    private static long followOne(Context app, Show show, String url) throws ExecutionException, InterruptedException {
        Feed known = null;
        for (Feed feed : DBReader.getFeedList()) {
            if (url.equals(feed.getDownloadUrl())) {
                known = feed;
            }
        }
        if (known != null && known.getState() != Feed.STATE_NOT_SUBSCRIBED) {
            if (known.getState() != Feed.STATE_SUBSCRIBED) {
                DBWriter.setFeedState(app, known, Feed.STATE_SUBSCRIBED).get();
            }
            return 0;
        }
        if (known != null) {
            DBWriter.setFeedState(app, known, Feed.STATE_SUBSCRIBED).get();
        } else {
            Feed feed = new Feed(url, null, show.title);
            if (show.imageUrl != null && !show.imageUrl.isEmpty()) {
                feed.setImageUrl(show.imageUrl);
            }
            feed.setItems(new ArrayList<>());
            known = FeedDatabaseWriter.updateFeed(app, feed, false);
        }
        if (show.pick != null) {
            DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(app);
            repository.set(known.getId(), show.pick.settings(repository.getDefaults()));
            NewShows.chosen(app, known.getId());
        } else {
            NewShows.followed(app, known.getId());
        }
        return known.getId();
    }

    private static void readFeeds(Context app, ExecutorService executor, List<Long> feedIds) {
        for (long feedId : feedIds) {
            READING.put(feedId, executor.submit(() -> {
                long start = System.currentTimeMillis();
                try {
                    Feed feed = DBReader.getFeed(feedId, false, 0, Integer.MAX_VALUE);
                    if (feed != null) {
                        FeedUpdateWorker.refreshFeed(app, feed, true, false);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Could not read the feed of show " + feedId, e);
                }
                Log.d(TAG, "Show " + feedId + ": feed read in " + (System.currentTimeMillis() - start) + " ms");
            }));
        }
    }

    private static void waitForFeeds(List<Long> feedIds) {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(READ_FEEDS_SECONDS);
        for (long feedId : feedIds) {
            Future<?> feed = READING.get(feedId);
            if (feed == null) {
                continue;
            }
            try {
                feed.get(Math.max(0, until - System.nanoTime()), TimeUnit.NANOSECONDS);
            } catch (ExecutionException | TimeoutException | InterruptedException e) {
                Log.d(TAG, "The feed of show " + feedId + " is slow: going on without it");
            }
        }
    }

    /** What the shows need, read in the background once the box has closed. */
    private static final class Needs {
        boolean download;
        /** How many of them stream. */
        int streaming;
        boolean usualStreams;
        /** The only show followed, if its episodes are picked by hand, or 0. */
        long pickFrom;
    }

    /** The box has closed, with OK or Skip: ask about mobile data if need be, then start the first downloads. */
    public static void boxClosed(Activity activity, List<Long> feedIds) {
        Context app = activity.getApplicationContext();
        Single.fromCallable(() -> needs(app, feedIds))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(needs -> askThenStart(activity, feedIds, needs),
                        error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private static Needs needs(Context app, List<Long> feedIds) {
        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(app);
        Needs needs = new Needs();
        needs.usualStreams = repository.usualStreams();
        for (long feedId : feedIds) {
            NewShows.settle(app, feedId);
            DownloadMode mode = repository.get(feedId).getMode();
            needs.download |= mode.downloads();
            needs.streaming += mode.streams() ? 1 : 0;
            if (mode == DownloadMode.MANUAL && feedIds.size() == 1) {
                needs.pickFrom = feedId;
            }
        }
        return needs;
    }

    private static void askThenStart(Activity activity, List<Long> feedIds, Needs needs) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        // The usual choice's question first. Both are only needed if the box set one show to do the other.
        List<Boolean> questions = new ArrayList<>();
        for (boolean stream : new boolean[] {needs.usualStreams, !needs.usualStreams}) {
            if ((stream ? needs.streaming > 0 : needs.download) && EpisodeDataQuestion.shouldAsk(activity, stream)) {
                questions.add(stream);
            }
        }
        askNext(activity, feedIds, needs, questions, false, false);
    }

    private static void askNext(Activity activity, List<Long> feedIds, Needs needs, List<Boolean> questions,
                                boolean downloadThisTime, boolean streamThisTime) {
        if (questions.isEmpty()) {
            finish(activity, feedIds, needs.pickFrom,
                    downloadThisTime || UserPreferences.isAllowMobileEpisodeDownload(), streamThisTime);
            return;
        }
        boolean stream = questions.remove(0);
        EpisodeDataQuestion.ask(activity, stream, needs.streaming, answer -> askNext(activity, feedIds, needs,
                questions, downloadThisTime || (!stream && answer.usesMobileDataNow()),
                streamThisTime || (stream && answer.usesMobileDataNow() && !answer.ticksTune())));
    }

    private static void finish(Activity activity, List<Long> feedIds, long pickFrom, boolean allowMobile,
                               boolean streamThisTime) {
        Context app = activity.getApplicationContext();
        // Only a show whose episodes open next needs its feed on screen: say so if that takes a moment.
        AlertDialog working = pickFrom == 0 ? null : new MaterialAlertDialogBuilder(new ContextThemeWrapper(activity,
                ThemeSwitcher.getWorldTheme(activity, WorldSurface.PODCASTS)))
                .setMessage(activity.getResources().getQuantityString(R.plurals.follow_working, 1, 1))
                .setCancelable(false)
                .show();
        Completable.fromAction(() -> startOnceRead(app, feedIds, allowMobile, streamThisTime))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(() -> {
                    if (working != null && !activity.isDestroyed()) {
                        working.dismiss();
                        openIfPickedByHand(activity, pickFrom);
                    }
                }, error -> {
                    Log.e(TAG, Log.getStackTraceString(error));
                    if (working != null && !activity.isDestroyed()) {
                        working.dismiss();
                    }
                });
    }

    private static void startOnceRead(Context app, List<Long> feedIds, boolean allowMobile, boolean streamThisTime) {
        waitForFeeds(feedIds);
        if (streamThisTime) {
            StreamPermission.approveUntilWifi(app, mediaIds(feedIds));
        }
        start(app, feedIds, allowMobile);
        for (long feedId : feedIds) {
            READING.remove(feedId);
        }
    }

    private static Set<String> mediaIds(List<Long> feedIds) {
        Set<String> mediaIds = new HashSet<>();
        for (long feedId : feedIds) {
            Feed feed = DBReader.getFeed(feedId, false, 0, 0);
            if (feed == null) {
                continue;
            }
            for (FeedItem item : DBReader.getFeedItemList(feed, FeedItemFilter.unfiltered(),
                    SortOrder.DATE_NEW_OLD, 0, Integer.MAX_VALUE)) {
                if (item.getMedia() != null) {
                    mediaIds.add(String.valueOf(item.getMedia().getId()));
                }
            }
        }
        return mediaIds;
    }

    /** Nothing downloads by itself from this show, so its episodes open to pick one (unless it's open already). */
    private static void openIfPickedByHand(Activity activity, long feedId) {
        if (feedId == 0 || !(activity instanceof MainActivity)) {
            return;
        }
        MainActivity main = (MainActivity) activity;
        if (main.getSupportFragmentManager().isStateSaved()) {
            return;
        }
        Fragment shown = main.getSupportFragmentManager().findFragmentByTag(MainActivity.MAIN_FRAGMENT_TAG);
        if (!(shown instanceof FeedItemlistFragment)) {
            main.loadChildFragment(FeedItemlistFragment.newInstance(feedId));
        }
        EventBus.getDefault().post(new MessageEvent(activity.getString(R.string.find_pick_start)));
    }

    /**
     * The first episodes of shows just followed. Without a yes to mobile data they wait for Wi-Fi, and download as
     * soon as there is some, even if their category isn't refreshed each night.
     */
    private static void start(Context app, List<Long> feedIds, boolean allowMobile) {
        long[] ids = new long[feedIds.size()];
        for (int i = 0; i < ids.length; i++) {
            ids[i] = feedIds.get(i);
        }
        boolean now = allowMobile || EpisodeDataQuestion.onWifi(app);
        Log.d(TAG, "First downloads of " + ids.length + " shows: " + (now ? "now" : "on Wi-Fi") + ", mobile data "
                + allowMobile);
        OneTimeWorkRequest.Builder request = new OneTimeWorkRequest.Builder(FeedUpdateWorker.class)
                .setInputData(new Data.Builder()
                        .putLongArray(FeedUpdateManagerImpl.EXTRA_FOLLOWED_IDS, ids)
                        .putBoolean(FeedUpdateManagerImpl.EXTRA_EVEN_ON_MOBILE, true)
                        .putBoolean(FeedUpdateManagerImpl.EXTRA_MANUAL, true)
                        .putBoolean(FeedUpdateManagerImpl.EXTRA_ALLOW_MOBILE, allowMobile)
                        .build())
                .setConstraints(new Constraints.Builder()
                        .setRequiredNetworkType(now ? NetworkType.CONNECTED : NetworkType.UNMETERED).build());
        if (now) {
            // Not while waiting: Zennor shows "refreshing" for as long as a job with this tag exists.
            request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .addTag(FeedUpdateManagerImpl.WORK_TAG_FEED_UPDATE);
        }
        WorkManager.getInstance(app).enqueueUniqueWork(WORK_FOLLOWED + ids[0], ExistingWorkPolicy.REPLACE,
                request.build());
    }
}
