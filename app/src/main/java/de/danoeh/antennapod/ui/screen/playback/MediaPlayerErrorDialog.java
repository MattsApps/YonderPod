package de.danoeh.antennapod.ui.screen.playback;

import android.app.Activity;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.event.PlayerErrorEvent;
import de.danoeh.antennapod.net.common.NetworkUtils;
import de.danoeh.antennapod.smartplay.app.FolderAccess;

public class MediaPlayerErrorDialog {
    public static void show(Activity activity, PlayerErrorEvent event) {
        FolderAccess.explain(activity, event, () -> showError(activity, event));
    }

    private static void showError(Activity activity, PlayerErrorEvent event) {
        final MaterialAlertDialogBuilder errorDialog = new MaterialAlertDialogBuilder(activity);
        errorDialog.setTitle(R.string.error_label);

        if (NetworkUtils.isOffline()) {
            // 1.0.25: a stream that failed because the phone is offline (downloads play offline, so it's a stream).
            errorDialog.setMessage(activity.getString(R.string.playlist_offline_not_downloaded));
        } else {
            String genericMessage = activity.getString(R.string.playback_error_generic);
            SpannableString errorMessage = new SpannableString(genericMessage + "\n\n" + event.getMessage());
            errorMessage.setSpan(new ForegroundColorSpan(0x88888888),
                    genericMessage.length(), errorMessage.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            errorDialog.setMessage(errorMessage);
        }
        errorDialog.setPositiveButton(R.string.yonder_button_ok, (dialog, which) -> {
            if (activity instanceof MainActivity) {
                ((MainActivity) activity).getBottomSheet().setState(BottomSheetBehavior.STATE_COLLAPSED);
            }
        });
        errorDialog.create().show();
    }
}
