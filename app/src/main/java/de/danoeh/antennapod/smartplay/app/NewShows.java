package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.Nullable;

import de.danoeh.antennapod.smartplay.download.NewShowDownloads;
import de.danoeh.antennapod.smartplay.download.ShowDownloadSettings;

/**
 * 1.0.38: a show just followed whose feed says it's a serial starts on "From the beginning". Each new show waits here
 * until its feed has been read, by whichever gets there first: following it, its page or a refresh. Shows followed
 * before, and imported ones, never wait here, so they never change.
 */
public final class NewShows {
    private static final String TAG = "NewShows";
    private static final String PREFS = "ZennorNewShows";
    private static final String WAITING = "waiting-";
    private static final String SERIAL = "serial-";

    /** Told when a feed has changed how its show downloads: the box for new shows, while it's open. */
    @Nullable
    private static volatile Runnable onSerial;

    private NewShows() {
    }

    public static void setOnSerial(@Nullable Runnable listener) {
        onSerial = listener;
    }

    /** A show was just followed: its feed may choose how it downloads. */
    public static void followed(Context context, long feedId) {
        prefs(context).edit().putBoolean(WAITING + feedId, true).apply();
    }

    /** Its downloads have been chosen by someone (or by Matt's picks), which wins over the feed. */
    public static void chosen(Context context, long feedId) {
        prefs(context).edit().remove(WAITING + feedId).remove(SERIAL + feedId).apply();
    }

    /** A preview has read the feed, before anyone follows it. */
    public static void previewed(Context context, long feedId, boolean serial) {
        prefs(context).edit().putBoolean(SERIAL + feedId, serial).apply();
    }

    /** If the preview already read the feed, use that. Call it on a background thread. */
    public static void settle(Context context, long feedId) {
        SharedPreferences prefs = prefs(context);
        if (prefs.contains(SERIAL + feedId)) {
            learned(context, feedId, prefs.getBoolean(SERIAL + feedId, false));
        }
    }

    /** A feed has been read. Call it on a background thread. */
    public static synchronized void learned(Context context, long feedId, boolean serial) {
        if (!prefs(context).contains(WAITING + feedId)) {
            return;
        }
        chosen(context, feedId);
        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(context);
        ShowDownloadSettings own = NewShowDownloads.forFeed(serial, repository.getDefaults());
        repository.get(feedId); // a show it hasn't seen follows the usual settings from here
        if (own != null && repository.isFollowingUsual(feedId)) {
            Log.d(TAG, "Show " + feedId + " is a serial: from the beginning");
            repository.set(feedId, own);
            Runnable listener = onSerial;
            if (listener != null) {
                listener.run();
            }
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
