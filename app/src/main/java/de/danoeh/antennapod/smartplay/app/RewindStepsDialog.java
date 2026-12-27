package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.storage.preferences.ControlsPreferences;

/** Rewind on resume's three steps (after this long, go back this far), in a box so Playback stays short (1.0.26). */
public final class RewindStepsDialog {
    private static final int[] THRESHOLD_MINUTES = {1, 2, 5, 15, 30, 60, 180, 360, 720, 1440, 2880, 10080};
    private static final int[] REWIND_SECONDS = {0, 2, 3, 5, 10, 15, 20, 30, 45, 60};

    private RewindStepsDialog() {
    }

    public static void show(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout tiers = new LinearLayout(context);
        tiers.setOrientation(LinearLayout.VERTICAL);
        tiers.setPadding((int) (24 * density), (int) (8 * density), (int) (24 * density), 0);
        List<String> thresholds = new ArrayList<>();
        for (int minutes : THRESHOLD_MINUTES) {
            thresholds.add(durationLabel(context, minutes));
        }
        List<String> amounts = new ArrayList<>();
        for (int seconds : REWIND_SECONDS) {
            amounts.add(context.getString(R.string.controls_seconds, seconds));
        }
        for (int tier = 0; tier < ControlsPreferences.TIERS; tier++) {
            int tierIndex = tier;
            Spinner threshold = new Spinner(context);
            threshold.setAdapter(SettingRows.adapter(context, thresholds));
            threshold.setSelection(indexOf(THRESHOLD_MINUTES, ControlsPreferences.getRewindThresholdMinutes(tier)));
            threshold.setOnItemSelectedListener(SettingRows.listener(position ->
                    ControlsPreferences.setRewindThresholdMinutes(tierIndex, THRESHOLD_MINUTES[position])));
            View after = line(context, R.string.controls_rewind_after, threshold);
            after.setPadding(0, tier == 0 ? 0 : (int) (16 * density), 0, 0);
            tiers.addView(after);
            Spinner amount = new Spinner(context);
            amount.setAdapter(SettingRows.adapter(context, amounts));
            amount.setSelection(indexOf(REWIND_SECONDS, ControlsPreferences.getRewindSeconds(tier)));
            amount.setOnItemSelectedListener(SettingRows.listener(position ->
                    ControlsPreferences.setRewindSeconds(tierIndex, REWIND_SECONDS[position])));
            tiers.addView(line(context, R.string.controls_rewind_back, amount));
        }
        ScrollView scroller = new ScrollView(context);
        scroller.addView(tiers);
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.controls_rewind_steps)
                .setView(scroller)
                .setPositiveButton(R.string.yonder_button_done, null)
                .show();
    }

    /** 1.0.27: one choice to a line. Two side by side left no room to read either with larger text. */
    private static View line(Context context, int label, Spinner choice) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout line = new LinearLayout(context);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = new TextView(context);
        name.setText(label);
        name.setMinWidth((int) (84 * density));
        line.addView(name);
        choice.setMinimumHeight((int) (48 * density));
        line.addView(choice, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return line;
    }

    private static String durationLabel(Context context, int minutes) {
        if (minutes >= 1440 && minutes % 1440 == 0) {
            return context.getResources().getQuantityString(R.plurals.controls_days, minutes / 1440, minutes / 1440);
        } else if (minutes >= 60 && minutes % 60 == 0) {
            return context.getResources().getQuantityString(R.plurals.controls_hours, minutes / 60, minutes / 60);
        }
        return context.getString(R.string.controls_minutes, minutes);
    }

    private static int indexOf(int[] values, int value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == value) {
                return i;
            }
        }
        return 0;
    }
}
