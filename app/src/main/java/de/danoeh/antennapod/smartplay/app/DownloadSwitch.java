package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import org.greenrobot.eventbus.EventBus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.smartplay.download.ShowDownloadSettings;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;

/**
 * 1.0.25: switching from download to stream (the usual settings, or one show) keeps what's already downloaded,
 * which still plays as downloads. A bubble offers "Delete downloaded episodes?"; ignoring it deletes nothing.
 * Never deleted: the episode that's loaded, favourites, and shows whose deletions are switched off.
 */
public final class DownloadSwitch {
    private static final String TAG = "DownloadSwitch";

    private DownloadSwitch() {
    }

    /** feedId: one show, or null for every show that follows the usual settings. Call off the main thread. */
    public static void offerDelete(Context context, @Nullable Long feedId) {
        Context app = context.getApplicationContext();
        List<FeedItem> downloaded = downloadedIn(app, feedId);
        if (downloaded.isEmpty()) {
            return;
        }
        EventBus.getDefault().post(new MessageEvent(app.getString(R.string.download_switch_delete_question),
                ignored -> new Thread(() -> delete(app, downloaded), "DownloadSwitchDelete").start(),
                app.getString(R.string.download_switch_delete_button)));
    }

    private static List<FeedItem> downloadedIn(Context context, @Nullable Long feedId) {
        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(context);
        Map<Long, ShowDownloadSettings> all = repository.getAll();
        List<FeedItem> result = new ArrayList<>();
        long loaded = PlaybackPreferences.getCurrentlyPlayingFeedMediaId();
        for (Feed feed : DBReader.getFeedList()) {
            if (feed.isLocalFeed() || feed.getState() != Feed.STATE_SUBSCRIBED) {
                continue;
            }
            boolean wanted = feedId != null ? feed.getId() == feedId : repository.isFollowingUsual(feed.getId());
            ShowDownloadSettings settings = all.get(feed.getId());
            if (!wanted || settings == null || !settings.isAllowDeletions() || !settings.getMode().streams()) {
                continue;
            }
            for (FeedItem item : DBReader.getFeedItemList(feed, FeedItemFilter.unfiltered(),
                    SortOrder.DATE_NEW_OLD, 0, Integer.MAX_VALUE)) {
                FeedMedia media = item.getMedia();
                if (media != null && media.isDownloaded() && media.getId() != loaded
                        && !item.isTagged(FeedItem.TAG_FAVORITE)) {
                    result.add(item);
                }
            }
        }
        return result;
    }

    private static void delete(Context context, List<FeedItem> items) {
        for (FeedItem item : items) {
            try {
                DBWriter.deleteFeedMediaOfItem(context, item.getMedia()).get();
            } catch (Exception e) {
                Log.e(TAG, "Could not delete " + item.getTitle(), e);
            }
        }
        Log.d(TAG, "Deleted " + items.size() + " downloaded episodes after switching to stream");
    }
}
