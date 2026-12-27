package de.danoeh.antennapod.ui.episodeslist;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;

import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.net.common.NetworkUtils;

/**
 * 1.0.27: offline, every episode that isn't downloaded fades, in every list (it was playlist rows only). A list
 * starts one of these while it's on screen, to redraw when the phone goes offline or comes back.
 *
 * <p>Android tells us a network was lost a moment before it stops being the active one, so the rows are looked at
 * again a little later rather than straight away (found in testing 1.0.25: they didn't fade in aeroplane mode).
 */
public final class OfflineRows extends ConnectivityManager.NetworkCallback {
    private static final String TAG = "OfflineRows";
    private static final long NETWORK_SETTLE_MILLIS = 1500;
    /** Fainter than a played episode (0.5), so the two can be told apart. */
    static final float OFFLINE_ALPHA = 0.25f;

    private final Runnable redraw;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable check = this::redrawIfChanged;
    /** Only redrawn when offline or online actually changes (capabilities change often, signal included). */
    private boolean shownOffline;

    public OfflineRows(Runnable redraw) {
        this.redraw = redraw;
    }

    /** Not downloaded, so playing it needs the internet (folders, books on the phone and recordings don't). */
    public static boolean needsInternet(FeedItem item) {
        FeedMedia media = item.getMedia();
        return media != null && !media.isDownloaded() && !media.isLiveRadio()
                && (item.getFeed() == null || !item.getFeed().isLocalFeed());
    }

    static boolean isFaded(FeedItem item) {
        return needsInternet(item) && NetworkUtils.isOffline();
    }

    public void start(Context context) {
        shownOffline = NetworkUtils.isOffline();
        watch(context, true);
    }

    public void stop(Context context) {
        watch(context, false);
        handler.removeCallbacks(check);
    }

    private void watch(Context context, boolean watch) {
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) {
            return;
        }
        try {
            if (watch) {
                manager.registerDefaultNetworkCallback(this);
            } else {
                manager.unregisterNetworkCallback(this);
            }
        } catch (RuntimeException e) {
            Log.d(TAG, "Network watch: " + e.getMessage());
        }
    }

    @Override
    public void onAvailable(@NonNull Network network) {
        checkSoon();
    }

    @Override
    public void onLost(@NonNull Network network) {
        checkSoon();
    }

    @Override
    public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities capabilities) {
        checkSoon(); // the internet confirmed (or lost) after connecting
    }

    private void checkSoon() {
        handler.removeCallbacks(check);
        handler.postDelayed(check, NETWORK_SETTLE_MILLIS);
    }

    private void redrawIfChanged() {
        boolean offline = NetworkUtils.isOffline();
        Log.d(TAG, "Network changed: offline " + offline + ", shown " + shownOffline + " ("
                + NetworkUtils.describeNetwork() + ")");
        if (shownOffline != offline) {
            shownOffline = offline;
            redraw.run();
        }
    }
}
