package de.danoeh.antennapod.playback.service.internal;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import de.danoeh.antennapod.net.common.NetworkUtils;

/**
 * 1.0.32: whether something may stream over the connection there is now. On mobile data that needs the setting in
 * Tune, or "Stream now" in Zennor's own question, which counts only for what it was asked about.
 */
public final class StreamPermission {
    @Nullable
    private static volatile String approvedId = null;

    /** 1.0.38: episodes of the shows followed with "Just this time", until the next Wi-Fi or Zennor is closed. */
    private static volatile Set<String> followedIds = Collections.emptySet();
    @Nullable
    private static ConnectivityManager.NetworkCallback wifiCallback;

    private StreamPermission() {
    }

    public static void approve(String mediaId) {
        approvedId = mediaId;
    }

    public static synchronized void approveUntilWifi(Context context, Set<String> mediaIds) {
        Set<String> all = new HashSet<>(followedIds);
        all.addAll(mediaIds);
        followedIds = all;
        ConnectivityManager manager = (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        if (wifiCallback != null || manager == null) {
            return;
        }
        wifiCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                onWifi(manager);
            }
        };
        manager.registerNetworkCallback(new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifiCallback);
    }

    private static synchronized void onWifi(ConnectivityManager manager) {
        followedIds = Collections.emptySet();
        if (wifiCallback != null) {
            manager.unregisterNetworkCallback(wifiCallback);
            wifiCallback = null;
        }
    }

    /** Whether an episode may stream now because its show was followed with "Just this time". */
    public static boolean isJustFollowed(String mediaId) {
        return followedIds.contains(mediaId);
    }

    /** A yes is for one listen: play was pressed again after a pause or a stop. */
    public static void newListen() {
        approvedId = null;
    }

    /** Something is loaded: a yes for anything else is over. */
    public static void loaded(String mediaId) {
        if (!mediaId.equals(approvedId)) {
            approvedId = null;
        }
    }

    public static boolean mayStream(String mediaId, boolean liveRadio) {
        return mediaId.equals(approvedId) || followedIds.contains(mediaId)
                || (liveRadio ? NetworkUtils.isRadioAllowed() : NetworkUtils.isStreamingAllowed());
    }
}
