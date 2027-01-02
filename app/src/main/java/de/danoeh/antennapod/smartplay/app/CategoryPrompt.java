package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.SharedPreferences;

public final class CategoryPrompt {
    private static final String PREFS = "SmartPlayCategoryPrompt";
    private static final String KEY_FEED_ID = "feedId";
    private static final String KEY_IMPORTED = "imported";

    private CategoryPrompt() {
    }

    public static void request(Context context, long feedId) {
        prefs(context).edit().putLong(KEY_FEED_ID, feedId).putBoolean(KEY_IMPORTED, false).apply();
    }

    /** 1.0.38: an import (or a LibriVox book) keeps its settings and has already started, so the box only asks for a category. */
    public static void requestForImport(Context context, long feedId) {
        prefs(context).edit().putLong(KEY_FEED_ID, feedId).putBoolean(KEY_IMPORTED, true).apply();
    }

    public static boolean wasImported(Context context) {
        return prefs(context).getBoolean(KEY_IMPORTED, false);
    }

    public static boolean consume(Context context, long feedId) {
        SharedPreferences prefs = prefs(context);
        if (prefs.getLong(KEY_FEED_ID, -1) != feedId) {
            return false;
        }
        prefs.edit().remove(KEY_FEED_ID).apply();
        return true;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
