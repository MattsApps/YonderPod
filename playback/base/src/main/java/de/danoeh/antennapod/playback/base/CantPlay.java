package de.danoeh.antennapod.playback.base;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

/**
 * 1.0.32: what was last pressed can't play right now (mobile data not allowed, no signal, or Zennor gave up on
 * it). While this is set, the widgets and the notification say so, and play from there or from headphones moves on
 * to something on the phone. Kept on the phone, as Android may stop Zennor between the two presses.
 */
public final class CantPlay {
    public static final int NO = 0;
    public static final int TAP_FOR_NEXT = 1;
    public static final int NOTHING_ON_PHONE = 2;

    /** Left out of backups. */
    public static final String PREFS = "CantPlay";
    private static final String KEY_KIND = "kind";
    private static final String KEY_MEDIA = "mediaId";
    private static final String KEY_LIVE = "liveRadio";
    private static final String KEY_NETWORK = "network";

    private static volatile int kind = -1;
    @Nullable
    private static volatile Runnable listener;

    private CantPlay() {
    }

    /** Runs after every change, on the thread that made it. The player service only. */
    public static void setListener(@Nullable Runnable onChange) {
        listener = onChange;
    }

    /** network: a description of the connection at the time, to tell later whether it has changed. */
    public static void set(Context context, int newKind, long mediaId, boolean liveRadio, String network) {
        kind = newKind;
        prefs(context).edit().putInt(KEY_KIND, newKind).putLong(KEY_MEDIA, mediaId)
                .putBoolean(KEY_LIVE, liveRadio).putString(KEY_NETWORK, network).apply();
        changed();
    }

    /** Back to normal. True if there was something to clear. */
    public static boolean clear(Context context) {
        if (kind(context) == NO) {
            return false;
        }
        kind = NO;
        prefs(context).edit().clear().apply();
        changed();
        return true;
    }

    public static int kind(Context context) {
        if (kind < 0) {
            kind = prefs(context).getInt(KEY_KIND, NO);
        }
        return kind;
    }

    public static long mediaId(Context context) {
        return prefs(context).getLong(KEY_MEDIA, -1);
    }

    /** 1.0.33: it's a live station, so Radio's own mobile data tick decides. */
    public static boolean isLiveRadio(Context context) {
        return prefs(context).getBoolean(KEY_LIVE, false);
    }

    public static String network(Context context) {
        return prefs(context).getString(KEY_NETWORK, "");
    }

    private static void changed() {
        Runnable onChange = listener;
        if (onChange != null) {
            onChange.run();
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
