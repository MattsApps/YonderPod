package de.danoeh.antennapod.actionbutton;

import android.content.Context;
import android.text.format.Formatter;
import android.view.View;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.StringRes;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.net.download.serviceinterface.DownloadServiceInterface;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.net.common.NetworkUtils;
import org.greenrobot.eventbus.EventBus;

public class DownloadActionButton extends ItemActionButton {

    public DownloadActionButton(FeedItem item) {
        super(item);
    }

    @Override
    @StringRes
    public int getLabel() {
        return R.string.download_label;
    }

    @Override
    @DrawableRes
    public int getDrawable() {
        return R.drawable.ic_download;
    }

    @Override
    public int getVisibility() {
        return item.getFeed().isLocalFeed() ? View.INVISIBLE : View.VISIBLE;
    }

    /** 1.0.27: the button and the swipe say why nothing would download; long press, Download still queues it. */
    @Override
    public void onClick(Context context) {
        if (item.getMedia() != null && !shouldNotDownload(item.getMedia()) && NetworkUtils.isOffline()) {
            EventBus.getDefault().post(new MessageEvent(context.getString(R.string.playlist_offline_not_downloaded)));
            return;
        }
        download(context);
    }

    /**
     * 1.0.17: on mobile data with mobile downloads off, asks once for this tap, with the size: "download now"
     * downloads at once; "wait for wifi" queues it to download on Wi-Fi. No "don't ask for 5 minutes" any more.
     */
    public void download(Context context) {
        final FeedMedia media = item.getMedia();
        if (media == null || shouldNotDownload(media)) {
            return;
        }

        // 1.0.27: with no connection at all, Android calls it metered, so this asked about mobile data. Just queue it.
        if (NetworkUtils.isOffline() || NetworkUtils.isEpisodeDownloadAllowed()) {
            DownloadServiceInterface.get().downloadNow(context, item, false);
            return;
        }
        String message = context.getString(R.string.mobile_download_question, sizeText(context, media.getSize()));
        if (NetworkUtils.isNetworkRestricted() && NetworkUtils.isVpnOverWifi()) {
            message += "\n\n" + context.getString(R.string.confirm_mobile_download_dialog_message_vpn);
        }
        new MaterialAlertDialogBuilder(context)
                .setMessage(message)
                .setPositiveButton(R.string.mobile_download_now,
                        (d, w) -> DownloadServiceInterface.get().downloadNow(context, item, true))
                .setNegativeButton(R.string.mobile_wait_for_wifi,
                        (d, w) -> DownloadServiceInterface.get().downloadNow(context, item, false))
                .show();
    }

    /** " (about 48 MB)", or "" when the size isn't known. */
    public static String sizeText(Context context, long bytes) {
        if (bytes <= 0) {
            return "";
        }
        return context.getString(R.string.mobile_size, Formatter.formatShortFileSize(context, bytes));
    }

    private boolean shouldNotDownload(@NonNull FeedMedia media) {
        boolean isDownloading = DownloadServiceInterface.get().isDownloadingEpisode(media.getDownloadUrl());
        return isDownloading || media.isDownloaded();
    }
}
