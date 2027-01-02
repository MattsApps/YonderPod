package de.danoeh.antennapod.net.download.service.feed;

import android.Manifest;
import android.app.Notification;
import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.work.ForegroundInfo;
import androidx.work.WorkManager;
import java.util.concurrent.TimeUnit;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import de.danoeh.antennapod.net.download.service.R;
import de.danoeh.antennapod.net.download.service.feed.local.LocalFeedUpdater;
import de.danoeh.antennapod.net.download.service.feed.remote.DefaultDownloaderFactory;
import de.danoeh.antennapod.net.download.service.feed.remote.Downloader;
import de.danoeh.antennapod.net.download.service.feed.remote.FeedParserTask;
import de.danoeh.antennapod.net.download.serviceinterface.AutoDownloadManager;
import de.danoeh.antennapod.net.download.serviceinterface.DownloadRequestCreator;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.FeedDatabaseWriter;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.net.common.NetworkUtils;
import de.danoeh.antennapod.model.download.DownloadError;
import de.danoeh.antennapod.model.download.DownloadResult;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.model.download.DownloadRequest;

import de.danoeh.antennapod.net.download.serviceinterface.DownloadRequestBuilder;
import de.danoeh.antennapod.parser.feed.FeedHandlerResult;
import de.danoeh.antennapod.storage.database.NonSubscribedFeedsCleaner;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.notifications.NotificationUtils;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import org.greenrobot.eventbus.EventBus;

public class FeedUpdateWorker extends Worker {
    private static final String TAG = "FeedUpdateWorker";
    private static final long JOB_SCHEDULE_TIME_VARIATION = TimeUnit.MINUTES.toMillis(15);
    private static final long SCHEDULED_SKIP_RECENT = TimeUnit.MINUTES.toMillis(10);

    private static Predicate<Feed> refreshesWithAll = feed -> true;
    /** 1.0.38: told each time a feed is read: the show's id, and whether its feed says it's a serial. */
    private static BiConsumer<Long, Boolean> serialListener = (feedId, serial) -> { };

    private boolean quiet;
    private final NewEpisodesNotification newEpisodesNotification;
    private final NotificationManagerCompat notificationManager;

    public FeedUpdateWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
        newEpisodesNotification = new NewEpisodesNotification();
        notificationManager = NotificationManagerCompat.from(context);
    }

    public static void setRefreshesWithAll(Predicate<Feed> filter) {
        refreshesWithAll = filter;
    }

    public static void setSerialListener(BiConsumer<Long, Boolean> listener) {
        serialListener = listener;
    }

    @Override
    @NonNull
    public Result doWork() {
        newEpisodesNotification.loadCountersBeforeRefresh();

        List<Feed> toUpdate;
        long feedId = getInputData().getLong(FeedUpdateManagerImpl.EXTRA_FEED_ID, -1);
        boolean allAreLocal = true;
        boolean force = false;
        boolean isAutomaticRefresh = !getInputData().getBoolean(FeedUpdateManagerImpl.EXTRA_MANUAL, false);
        boolean isAutomaticRefreshEnabled = !UserPreferences.isAutoUpdateDisabled();
        long[] scheduledFeedIds = getInputData().getLongArray(FeedUpdateManagerImpl.EXTRA_FEED_IDS);
        long[] followedFeedIds = getInputData().getLongArray(FeedUpdateManagerImpl.EXTRA_FOLLOWED_IDS);
        boolean noDownloads = getInputData().getBoolean(FeedUpdateManagerImpl.EXTRA_NO_DOWNLOADS, false);
        quiet = getInputData().getBoolean(FeedUpdateManagerImpl.EXTRA_QUIET, false);
        // 1.0.17: shows checked just before a scheduled run (opening a show's page checks it, downloading
        // nothing) aren't checked again, but still get their downloads in that run.
        List<Feed> checkedRecently = new ArrayList<>();
        if (scheduledFeedIds != null) {
            toUpdate = new ArrayList<>();
            for (Feed feed : DBReader.getFeedList()) {
                boolean inRun = false;
                for (long id : scheduledFeedIds) {
                    inRun |= id == feed.getId();
                }
                if (!inRun || !feed.getPreferences().getKeepUpdated() || !refreshesWithAll.test(feed)
                        || feed.getState() != Feed.STATE_SUBSCRIBED) {
                    continue;
                }
                if (feed.getLastRefreshAttempt() > System.currentTimeMillis() - SCHEDULED_SKIP_RECENT) {
                    checkedRecently.add(feed);
                    continue;
                }
                toUpdate.add(feed);
                if (!feed.isLocalFeed()) {
                    allAreLocal = false;
                }
            }
            Collections.shuffle(toUpdate);
        } else if (followedFeedIds != null) {
            toUpdate = new ArrayList<>();
            for (Feed feed : DBReader.getFeedList()) {
                boolean followed = false;
                for (long id : followedFeedIds) {
                    followed |= id == feed.getId();
                }
                if (!followed || feed.getState() != Feed.STATE_SUBSCRIBED) {
                    continue;
                }
                if (!feed.hasLastUpdateFailed()
                        && feed.getLastRefreshAttempt() > System.currentTimeMillis() - SCHEDULED_SKIP_RECENT) {
                    checkedRecently.add(feed);
                    continue;
                }
                toUpdate.add(feed);
                allAreLocal = false;
            }
        } else if (feedId == -1) { // Update all
            toUpdate = DBReader.getFeedList();
            Iterator<Feed> itr = toUpdate.iterator();
            while (itr.hasNext()) {
                Feed feed = itr.next();
                if (!feed.getPreferences().getKeepUpdated() || !refreshesWithAll.test(feed)
                        || feed.getState() != Feed.STATE_SUBSCRIBED) {
                    itr.remove();
                    continue;
                }
                if (isAutomaticRefresh && isAutomaticRefreshEnabled
                        && feed.getLastRefreshAttempt() > System.currentTimeMillis() - JOB_SCHEDULE_TIME_VARIATION
                            - TimeUnit.MINUTES.toMillis(UserPreferences.getUpdateInterval())) {
                    // Recently updated, no need to automatically check again
                    itr.remove();
                    continue;
                }
                if (!feed.isLocalFeed()) {
                    allAreLocal = false;
                }
            }
            Collections.shuffle(toUpdate); // If the worker gets cancelled early, every feed has a chance to be updated
        } else {
            Feed feed = DBReader.getFeed(feedId, false, 0, Integer.MAX_VALUE);
            if (feed == null) {
                return Result.success();
            }
            if (!feed.isLocalFeed()) {
                allAreLocal = false;
            }
            toUpdate = new ArrayList<>();
            toUpdate.add(feed); // Needs to be updatable, so no singletonList
            force = true;
        }

        if (!getInputData().getBoolean(FeedUpdateManagerImpl.EXTRA_EVEN_ON_MOBILE, false) && !allAreLocal) {
            if (!NetworkUtils.networkAvailable() || !NetworkUtils.isFeedRefreshAllowed()) {
                Log.d(TAG, "Blocking automatic update");
                return Result.retry();
            }
        }
        Set<Long> before = noDownloads && !quiet && feedId != -1 ? itemIds(feedId) : null;
        refreshFeeds(toUpdate,  force);

        NonSubscribedFeedsCleaner.deleteOldNonSubscribedFeeds(getApplicationContext());
        if (noDownloads) {
            if (before != null) {
                reportNew(feedId, before);
            }
            notificationManager.cancel(R.id.notification_updating_feeds);
            return Result.success();
        }
        long[] refreshedFeedIds = new long[toUpdate.size() + checkedRecently.size()];
        for (int i = 0; i < toUpdate.size(); i++) {
            refreshedFeedIds[i] = toUpdate.get(i).getId();
        }
        for (int i = 0; i < checkedRecently.size(); i++) {
            refreshedFeedIds[toUpdate.size() + i] = checkedRecently.get(i).getId();
        }
        boolean allowMobile = getInputData().getBoolean(FeedUpdateManagerImpl.EXTRA_ALLOW_MOBILE, false);
        if (followedFeedIds != null) {
            AutoDownloadManager.getInstance().autodownloadFollowed(getApplicationContext(), refreshedFeedIds,
                    allowMobile);
        } else {
            AutoDownloadManager.getInstance().autodownloadAfterRefresh(getApplicationContext(), refreshedFeedIds,
                    scheduledFeedIds != null, feedId == -1, allowMobile);
        }
        notificationManager.cancel(R.id.notification_updating_feeds);
        return Result.success();
    }

    private static Set<Long> itemIds(long feedId) {
        Set<Long> ids = new HashSet<>();
        Feed feed = DBReader.getFeed(feedId, false, 0, Integer.MAX_VALUE);
        if (feed != null) {
            for (FeedItem item : DBReader.getFeedItemList(feed, FeedItemFilter.unfiltered(),
                    SortOrder.DATE_NEW_OLD, 0, Integer.MAX_VALUE)) {
                ids.add(item.getId());
            }
        }
        return ids;
    }

    /** 1.0.17: "2 new episodes. you're on mobile data, so nothing was downloaded.", or "nothing new". */
    private void reportNew(long feedId, Set<Long> before) {
        Feed feed = DBReader.getFeed(feedId, false, 0, 0);
        if (feed == null || feed.hasLastUpdateFailed()) {
            return; // the show's page says the refresh failed
        }
        int count = 0;
        for (long id : itemIds(feedId)) {
            if (!before.contains(id)) {
                count++;
            }
        }
        Context context = getApplicationContext();
        String text = count == 0 ? context.getString(R.string.refresh_mobile_nothing_new)
                : context.getResources().getQuantityString(R.plurals.refresh_mobile_new, count, count);
        EventBus.getDefault().post(new MessageEvent(text));
    }

    @NonNull
    private Notification createNotification(@Nullable List<Feed> toUpdate) {
        Context context = getApplicationContext();
        String contentText = "";
        StringBuilder bigText = new StringBuilder();
        if (toUpdate != null) {
            contentText = context.getResources().getQuantityString(R.plurals.downloads_left,
                    toUpdate.size(), toUpdate.size());
            for (int i = 0; i < toUpdate.size(); i++) {
                bigText.append("• ").append(toUpdate.get(i).getTitle());
                if (i != toUpdate.size() - 1) {
                    bigText.append("\n");
                }
            }
        }
        return new NotificationCompat.Builder(context, NotificationUtils.CHANNEL_ID_REFRESHING)
                .setContentTitle(context.getString(R.string.download_notification_title_feeds))
                .setContentText(contentText)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(bigText))
                .setSmallIcon(R.drawable.ic_notification_sync)
                .setOngoing(true)
                .addAction(R.drawable.ic_notification_cancel, context.getString(R.string.cancel_label),
                        WorkManager.getInstance(context).createCancelPendingIntent(getId()))
                .build();
    }

    private void updateNotification(List<Feed> toUpdate) {
        if (quiet) {
            return; // 1.0.17: opening a show's page checks it without a notification
        }
        if (ContextCompat.checkSelfPermission(getApplicationContext(), Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) {
            notificationManager.notify(R.id.notification_updating_feeds, createNotification(toUpdate));
        }
    }

    @NonNull
    @Override
    public ListenableFuture<ForegroundInfo> getForegroundInfoAsync() {
        return Futures.immediateFuture(new ForegroundInfo(R.id.notification_updating_feeds, createNotification(null)));
    }

    private void refreshFeeds(List<Feed> toUpdate, boolean force) {
        List<Feed> notificationRemainingFeeds = new ArrayList<>(toUpdate);
        updateNotification(notificationRemainingFeeds);
        ExecutorService executor = Executors.newFixedThreadPool(4);
        for (Feed feed : toUpdate) {
            executor.submit(() -> {
                if (isStopped()) {
                    return;
                }
                try {
                    Feed savedFeed;
                    if (feed.isAppManaged()) {
                        savedFeed = null;
                    } else if (feed.isLocalFeed()) {
                        savedFeed = LocalFeedUpdater.updateFeed(feed, getApplicationContext(), null);
                    } else {
                        savedFeed = refreshFeed(feed, force);
                    }
                    if (savedFeed != null) {
                        newEpisodesNotification.showIfNeeded(getApplicationContext(), savedFeed);
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                    DBWriter.setFeedLastUpdateFailed(feed.getId(), true);
                    DownloadResult status = new DownloadResult(feed.getTitle(),
                            feed.getId(), Feed.FEEDFILETYPE_FEED, false,
                            DownloadError.ERROR_IO_ERROR, e.getMessage());
                    DBWriter.addDownloadStatus(status);
                }
                synchronized (notificationRemainingFeeds) {
                    notificationRemainingFeeds.remove(feed);
                    if (!notificationRemainingFeeds.isEmpty()) {
                        updateNotification(notificationRemainingFeeds);
                    }
                }
            });
        }
        executor.shutdown();
        try {
            executor.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            //~300 years have elapsed
        }
    }

    Feed refreshFeed(Feed feed, boolean force) throws Exception {
        return refreshFeed(getApplicationContext(), feed, force,
                getInputData().getBoolean(FeedUpdateManagerImpl.EXTRA_NEXT_PAGE, false));
    }

    /** Reads one show's feed and saves its episodes, downloading none. Call it on a background thread. */
    @Nullable
    public static Feed refreshFeed(Context context, Feed feed, boolean force, boolean nextPageWanted)
            throws Exception {
        boolean nextPage = nextPageWanted && feed.getNextPageLink() != null;
        if (nextPage) {
            feed.setPageNr(feed.getPageNr() + 1);
        }
        DownloadRequestBuilder builder = DownloadRequestCreator.create(feed);
        builder.setForce(force || feed.hasLastUpdateFailed());
        if (nextPage) {
            builder.setSource(feed.getNextPageLink());
        }
        DownloadRequest request = builder.build();

        Downloader downloader = new DefaultDownloaderFactory().create(request);
        if (downloader == null) {
            throw new Exception("Unable to create downloader");
        }

        downloader.call();

        if (!downloader.getResult().isSuccessful()) {
            if (downloader.cancelled || downloader.getResult().getReason() == DownloadError.ERROR_DOWNLOAD_CANCELLED) {
                return null;
            }
            DBWriter.setFeedLastUpdateFailed(request.getFeedfileId(), true);
            DBWriter.addDownloadStatus(downloader.getResult());
            return null;
        }

        FeedParserTask parserTask = new FeedParserTask(request);
        FeedHandlerResult feedHandlerResult = parserTask.call();
        if (!parserTask.isSuccessful()) {
            DBWriter.setFeedLastUpdateFailed(request.getFeedfileId(), true);
            DBWriter.addDownloadStatus(parserTask.getDownloadStatus());
            return null;
        }
        feedHandlerResult.feed.setLastRefreshAttempt(System.currentTimeMillis());
        if (!nextPage && request.getFeedfileId() != 0) {
            serialListener.accept(request.getFeedfileId(), feedHandlerResult.feed.isSerial());
        }
        Feed savedFeed = FeedDatabaseWriter.updateFeed(context, feedHandlerResult.feed, false);

        if (request.getFeedfileId() == 0) {
            return savedFeed; // No download logs for new subscriptions
        }
        // we create a 'successful' download log if the feed's last refresh failed
        List<DownloadResult> log = DBReader.getFeedDownloadLog(request.getFeedfileId(), 1);
        if (!log.isEmpty() && !log.get(0).isSuccessful()) {
            DBWriter.addDownloadStatus(parserTask.getDownloadStatus());
        }
        if (downloader.permanentRedirectUrl != null) {
            DBWriter.updateFeedDownloadURL(request.getSource(), downloader.permanentRedirectUrl);
        } else if (feedHandlerResult.redirectUrl != null
                && !feedHandlerResult.redirectUrl.equals(request.getSource())) {
            DBWriter.updateFeedDownloadURL(request.getSource(), feedHandlerResult.redirectUrl);
        }
        return savedFeed;
    }
}
