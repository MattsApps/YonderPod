package de.danoeh.antennapod.net.download.serviceinterface;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import de.danoeh.antennapod.model.feed.Feed;

public abstract class FeedUpdateManager {
    private static FeedUpdateManager instance;

    public static FeedUpdateManager getInstance() {
        return instance;
    }

    public static void setInstance(FeedUpdateManager instance) {
        FeedUpdateManager.instance = instance;
    }

    public abstract void restartUpdateAlarm(Context context, boolean replace);

    public abstract void runOnce(Context context);

    public abstract void runOnce(Context context, Feed feed);

    public abstract void runOnce(Context context, Feed feed, boolean nextPage);

    public abstract void runOnceOrAsk(@NonNull Context context);

    public abstract void runOnceOrAsk(@NonNull Context context, @Nullable Feed feed);

    /**
     * 1.0.17: checks one show and downloads nothing. Quietly (opening the show's page): no notification, no
     * message, and it never replaces a refresh already running. Otherwise (a refresh asked for on mobile data
     * while refreshing on mobile data is off) a short message says how many new episodes it found.
     */
    public abstract void runWithoutDownloads(@NonNull Context context, @NonNull Feed feed, boolean quietly);
}
