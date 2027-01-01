package de.danoeh.antennapod.smartplay.app;

import android.app.Activity;
import android.content.Context;
import android.util.Log;
import android.view.ContextThemeWrapper;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.work.WorkManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;

/**
 * 1.0.36: AntennaPod's automatic database export went with its page. Whoever had it on is told once, and offered
 * Zennor's automatic backup, which is never switched on for them. Its saved folder marks who still has to be told.
 */
public final class OldExport {
    private static final String TAG = "OldExport";
    private static final String WORK = "de.danoeh.antennapod.AutomaticDbExport";

    @Nullable
    private static AlertDialog showing;
    @Nullable
    private static Activity shownOn;

    private OldExport() {
    }

    /** On the first start after updating, whether or not Zennor is opened. */
    public static void stop(Context context) {
        try {
            WorkManager.getInstance(context).cancelUniqueWork(WORK);
        } catch (Exception e) {
            Log.e(TAG, "Could not cancel the old automatic export", e);
        }
    }

    public static void showOnce(MainActivity activity, int world) {
        if (UserPreferences.getAutomaticExportFolder() == null || showing != null
                || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        boolean backupsOn = !BackupSettings.OFF.equals(BackupSettings.frequency(activity))
                && BackupSettings.folderUsable(activity);
        Context colours = new ContextThemeWrapper(activity, ThemeSwitcher.getWorldTheme(activity, world));
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(colours)
                .setTitle(R.string.old_export_title)
                .setMessage(backupsOn ? R.string.old_export_message_on : R.string.old_export_message)
                .setOnCancelListener(dialog -> told())
                .setOnDismissListener(dialog -> {
                    showing = null;
                    shownOn = null;
                });
        if (backupsOn) {
            builder.setPositiveButton(R.string.yonder_button_ok, (dialog, which) -> told());
        } else {
            builder.setPositiveButton(R.string.old_export_show, (dialog, which) -> {
                told();
                BackupFragment backup = new BackupFragment();
                SettingHighlight.text(backup, activity.getString(R.string.backup_automatic));
                activity.openPage(backup);
            });
            builder.setNegativeButton(R.string.old_export_later, (dialog, which) -> told());
        }
        shownOn = activity;
        showing = builder.show();
    }

    private static void told() {
        UserPreferences.setAutomaticExportFolder(null);
    }

    /** The screen it's on is going, and it hasn't been answered: it shows again next time. */
    public static void close(Activity activity) {
        if (showing != null && shownOn == activity) {
            showing.dismiss();
        }
    }

    /** Matt's own phone: as if the old automatic export had been on. */
    static void test(MainActivity activity, int world) {
        UserPreferences.setAutomaticExportFolder("test");
        showOnce(activity, world);
    }
}
