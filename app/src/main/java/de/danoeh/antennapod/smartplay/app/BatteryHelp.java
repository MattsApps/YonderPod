package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import de.danoeh.antennapod.R;

/**
 * 1.0.16: battery help for live recordings (ideas chats 31 and 32). Two parts:
 * <ul>
 * <li>{@link #maybeExplainFirstLive}: the first time someone sets up a live recording while Yonder's battery
 * is restricted, a plain message with "open battery settings" (Yonder's own settings page) and "not now".
 * Shown once ever, never on a schedule, and not at all if the battery is already unrestricted.</li>
 * <li>{@link #show}: the help itself, rough steps for each phone maker, the phone's own maker first. Every
 * battery link in Yonder (the cause line on a recording, the station's "live recording: keep yonder's battery
 * unrestricted" line, Help) opens this rather than the settings page directly.</li>
 * </ul>
 * Never uses the one-tap ignore-optimisation request (or its permission).
 */
public final class BatteryHelp {
    private static final String PREFS = "YonderBatteryHelp";
    private static final String KEY_FIRST_LIVE_SHOWN = "firstLiveShown";

    private static final int SAMSUNG = 0;
    private static final int OPPO = 1;
    private static final int XIAOMI = 2;
    private static final int PIXEL = 3;
    private static final int OTHERS = 4;

    private BatteryHelp() {
    }

    /** True when Android won't stop Yonder to save battery: not optimised and not background-restricted. */
    public static boolean isUnrestricted(Context context) {
        return !UpdateScheduler.isBatteryOptimised(context) && !RecordingGaps.backgroundRestricted(context);
    }

    /**
     * After a show is saved: if it records live, this is the first time, and the battery is restricted,
     * explain once. Returns true if the message was shown (onDone runs when it closes); otherwise false and
     * onDone isn't called.
     */
    public static boolean maybeExplainFirstLive(Context context, RecordingStore.Show show,
                                                @Nullable Runnable onDone) {
        if (!Recordings.usesLive(show) || isUnrestricted(context)) {
            return false;
        }
        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(KEY_FIRST_LIVE_SHOWN, false)) {
            return false;
        }
        prefs.edit().putBoolean(KEY_FIRST_LIVE_SHOWN, true).apply();
        new MaterialAlertDialogBuilder(context)
                .setMessage(R.string.battery_first_live_message)
                .setPositiveButton(R.string.battery_open_settings,
                        (dialog, which) -> UpdateScheduleFragment.fixBatteryOptimisation(context))
                .setNegativeButton(R.string.battery_not_now, null)
                .setOnDismissListener(dialog -> {
                    if (onDone != null) {
                        onDone.run();
                    }
                })
                .show();
        return true;
    }

    /** The battery help: what to set and roughly where, for each phone maker. */
    public static void show(Context context) {
        if (context == null) {
            return;
        }
        // 1.0.20: what counts is Android's own battery exemption list. Samsung's Unrestricted doesn't put Zennor on
        // it, so when Zennor isn't there, say so first and offer Android's list.
        boolean offAndroidList = UpdateScheduler.isBatteryOptimised(context);
        StringBuilder text = new StringBuilder();
        if (offAndroidList) {
            text.append(context.getString(R.string.battery_help_android_list)).append("\n\n");
        }
        text.append(context.getString(isUnrestricted(context)
                ? R.string.battery_help_already : R.string.battery_help_intro));
        int own = ownMaker();
        List<Integer> order = new ArrayList<>();
        order.add(own);
        for (int maker = SAMSUNG; maker <= OTHERS; maker++) {
            if (maker != own) {
                order.add(maker);
            }
        }
        for (int maker : order) {
            String steps = context.getString(steps(maker));
            if (maker == own && own != OTHERS) {
                steps = context.getString(R.string.battery_help_your_phone, steps);
            }
            text.append("\n\n").append(steps);
        }
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.battery_help_title)
                .setMessage(text.toString())
                .setPositiveButton(R.string.battery_open_settings,
                        (dialog, which) -> UpdateScheduleFragment.fixBatteryOptimisation(context))
                .setNegativeButton(R.string.yonder_button_ok, null);
        if (offAndroidList) {
            builder.setNeutralButton(R.string.battery_open_android_list, (dialog, which) -> openAndroidList(context));
        }
        builder.show();
    }

    /**
     * 1.0.20: Android's battery optimisation list (where Zennor can be set to "Don't optimise"). Never the one-tap
     * ignore-optimisation request.
     */
    static void openAndroidList(Context context) {
        try {
            Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            if (!(context instanceof android.app.Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(intent);
        } catch (Exception e) {
            UpdateScheduleFragment.fixBatteryOptimisation(context);
        }
    }

    private static int steps(int maker) {
        switch (maker) {
            case SAMSUNG:
                return R.string.battery_help_samsung;
            case OPPO:
                return R.string.battery_help_oppo;
            case XIAOMI:
                return R.string.battery_help_xiaomi;
            case PIXEL:
                return R.string.battery_help_pixel;
            default:
                return R.string.battery_help_others;
        }
    }

    private static int ownMaker() {
        String maker = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(Locale.ROOT);
        if (maker.contains("samsung")) {
            return SAMSUNG;
        } else if (maker.contains("oppo") || maker.contains("oneplus") || maker.contains("realme")) {
            return OPPO;
        } else if (maker.contains("xiaomi") || maker.contains("redmi") || maker.contains("poco")) {
            return XIAOMI;
        } else if (maker.contains("google")) {
            return PIXEL;
        }
        return OTHERS;
    }
}
