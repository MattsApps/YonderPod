package de.danoeh.antennapod.smartplay.app;

import android.content.Context;

import androidx.annotation.Nullable;

import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.playback.Playable;
import de.danoeh.antennapod.storage.preferences.UserPreferences;

/**
 * 1.0.21: the world of what's playing, for the player, the mini player and the widget, which take that world's
 * colours (a podcast in Podcasts', a radio recording or live radio in Radio's, a book or added file in Files').
 * The same rule as everywhere else (WorldOf): a recording played from a podcast smart play counts as a podcast,
 * from anywhere in Radio it counts as Radio. May read the database: call it off the main thread.
 */
public final class PlayingWorld {
    private static final String PREFS = "PlayingWorld";
    private static final String KEY_WORLD = "world";

    private PlayingWorld() {
    }

    public static int of(Context context, @Nullable Playable media) {
        if (!(media instanceof FeedMedia)) {
            return WorldSurface.PODCASTS;
        }
        int world = WorldOf.of((FeedMedia) media, WorldOf.filesBooks(context));
        return world == WorldOf.NONE ? WorldSurface.PODCASTS : world;
    }

    /**
     * The world of the last thing played, so the player opens in the right colours before the media has loaded.
     * 1.0.30: also kept up to date by the player itself, whatever started it (SmartPlayQueueManager).
     */
    public static int last(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_WORLD, WorldSurface.PODCASTS);
    }

    /** 1.0.30: the world a fresh launch opens on: the last thing played's, or the first one showing if it's hidden. */
    public static int toOpen(Context context) {
        int last = last(context);
        if (UserPreferences.isWorldShown(last)) {
            return last;
        }
        return UserPreferences.isWorldShown(WorldSurface.BOOKS) ? WorldSurface.BOOKS : WorldSurface.PODCASTS;
    }

    public static void remember(Context context, int world) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_WORLD, world).apply();
    }
}
