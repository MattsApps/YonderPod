package de.danoeh.antennapod.playback.service.internal;

import androidx.annotation.Nullable;

import de.danoeh.antennapod.net.common.NetworkUtils;

/**
 * 1.0.32: whether something may stream over the connection there is now. On mobile data that needs the setting in
 * Tune, or "Stream now" in Zennor's own question, which counts only for what it was asked about.
 */
public final class StreamPermission {
    @Nullable
    private static volatile String approvedId = null;

    private StreamPermission() {
    }

    public static void approve(String mediaId) {
        approvedId = mediaId;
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
        return mediaId.equals(approvedId)
                || (liveRadio ? NetworkUtils.isRadioAllowed() : NetworkUtils.isStreamingAllowed());
    }
}
