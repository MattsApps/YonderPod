package de.danoeh.antennapod.smartplay.app;

import android.app.Activity;
import android.os.Build;

public final class Sheets {
    private Sheets() {
    }

    /**
     * 1.0.17: posted (sticky) by a sheet in another screen (advanced settings) when its grab bar is pulled or
     * tapped: MainActivity closes every sheet and shows the worlds, so the settings screen slides away onto them.
     */
    public static final class HomeEvent {
        public final long at = android.os.SystemClock.elapsedRealtime();
    }

    public static void skipWindowAnimation(Activity activity) {
        if (Build.VERSION.SDK_INT >= 34) {
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0);
            activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0);
        } else {
            legacySkip(activity);
        }
    }

    public static void finishQuietly(Activity activity) {
        activity.finish();
        if (Build.VERSION.SDK_INT < 34) {
            legacySkip(activity);
        }
    }

    @SuppressWarnings("deprecation")
    private static void legacySkip(Activity activity) {
        activity.overridePendingTransition(0, 0);
    }
}
