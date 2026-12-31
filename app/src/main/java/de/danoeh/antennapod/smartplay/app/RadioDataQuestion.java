package de.danoeh.antennapod.smartplay.app;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.ContextThemeWrapper;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.greenrobot.eventbus.EventBus;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.event.settings.MobileDataChangedEvent;
import de.danoeh.antennapod.net.common.NetworkUtils;
import de.danoeh.antennapod.playback.base.CantPlay;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.playback.service.internal.MediaLibrarySessionCallback;
import de.danoeh.antennapod.storage.preferences.RadioPreferences;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;
import de.danoeh.antennapod.ui.widget.CantPlayWorker;
import de.danoeh.antennapod.ui.widget.WidgetUpdaterWorker;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * 1.0.33: may radio use mobile data when there's no Wi-Fi? Asked once, at the first live listen or when the first
 * recorded show is saved, and one answer covers both. Only its two buttons, in Zennor, can answer it. Closed without
 * one, no mobile data is used and it's asked again next time.
 */
public final class RadioDataQuestion {
    private static final long NOTHING = -1;

    @Nullable
    private static AlertDialog showing;
    @Nullable
    private static Activity shownOn;
    /** The station that was pressed on mobile data and waits for the answer, or NOTHING if none is waiting. */
    private static long toPlay = NOTHING;

    private RadioDataQuestion() {
    }

    /** Live radio is playing, or was played from outside Zennor, and it hasn't been asked. */
    public static void showWaiting(Activity activity) {
        if (RadioPreferences.isDataWaiting() && !RadioPreferences.isDataAnswered()) {
            show(activity, NOTHING, null);
        }
    }

    /** In place of "Stream now?" for a station. Either answer then plays it, the second for this listen only. */
    public static void showBeforePlaying(Activity activity, long mediaId) {
        show(activity, mediaId, null);
    }

    /** A recorded show was saved. after runs once the question has gone, or at once if there's none to ask. */
    static void showAfterSaving(Context context, Runnable after) {
        Activity activity = activityOf(context);
        if (RadioPreferences.isDataAnswered() || activity == null || showing != null) {
            after.run();
            return;
        }
        show(activity, NOTHING, after);
    }

    private static void show(Activity activity, long mediaId, @Nullable Runnable after) {
        if (mediaId != NOTHING) {
            toPlay = mediaId;
        }
        if (showing != null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        RadioPreferences.setDataWaiting(false);
        Context app = activity.getApplicationContext();
        Context colours = new ContextThemeWrapper(activity,
                ThemeSwitcher.getWorldTheme(activity, WorldSurface.RADIO));
        shownOn = activity;
        showing = new MaterialAlertDialogBuilder(colours)
                .setTitle(R.string.radio_data_title)
                .setMessage(R.string.radio_data_message)
                .setPositiveButton(R.string.radio_data_yes, (dialog, which) -> answer(app, true))
                .setNegativeButton(R.string.radio_data_ask, (dialog, which) -> answer(app, false))
                .setOnDismissListener(dialog -> {
                    showing = null;
                    shownOn = null;
                    toPlay = NOTHING;
                    if (after != null && !activity.isFinishing() && !activity.isDestroyed()) {
                        after.run();
                    }
                })
                .show();
    }

    private static void answer(Context app, boolean yes) {
        RadioPreferences.setDataAnswered();
        if (yes) {
            UserPreferences.setAllowMobileRecording(true);
            UserPreferences.setAllowMobileRadio(true);
            settingsChanged(app);
        }
        if (toPlay != NOTHING) {
            streamNow(app, toPlay);
        }
    }

    /** The yes in Zennor's own questions: the only one there is to mobile data. */
    public static void streamNow(Context context, long mediaId) {
        PlaybackController.bindToMedia3Service(context, controller -> controller.sendCustomCommand(
                MediaLibrarySessionCallback.SESSION_COMMAND_STREAM_NOW,
                MediaLibrarySessionCallback.createBundle(mediaId)));
    }

    /** "Use mobile data for" changed, here or in Tune: it works straight away. */
    public static void settingsChanged(Context app) {
        RadioPreferences.isDataAnswered(); // both ticked by hand answers it, and that's remembered
        Schedulers.io().scheduleDirect(() -> Recordings.mobileDataChanged(app));
        EventBus.getDefault().post(new MobileDataChangedEvent());
        if (CantPlay.kind(app) != CantPlay.NO && CantPlay.isLiveRadio(app)
                && UserPreferences.isAllowMobileRadio() && !NetworkUtils.isOffline()) {
            CantPlay.clear(app);
            CantPlayWorker.cancel(app);
            WidgetUpdaterWorker.enqueueWork(app);
        }
    }

    /** The screen it's on is going: closed without an answer. */
    public static void close(Activity activity) {
        if (showing != null && shownOn == activity) {
            showing.dismiss();
        }
    }

    @Nullable
    private static Activity activityOf(Context context) {
        Context at = context;
        while (at instanceof ContextWrapper) {
            if (at instanceof Activity) {
                return (Activity) at;
            }
            at = ((ContextWrapper) at).getBaseContext();
        }
        return null;
    }
}
