package de.danoeh.antennapod.actionbutton;

import android.content.Context;

import androidx.annotation.DrawableRes;
import androidx.annotation.StringRes;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import org.greenrobot.eventbus.EventBus;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.net.common.NetworkUtils;
import de.danoeh.antennapod.playback.service.PlaybackServiceStarter;

public class StreamActionButton extends ItemActionButton {

    public StreamActionButton(FeedItem item) {
        super(item);
    }

    @Override
    @StringRes
    public int getLabel() {
        return R.string.stream_label;
    }

    @Override
    @DrawableRes
    public int getDrawable() {
        return R.drawable.ic_stream;
    }

    @Override
    public void onClick(Context context) {
        final FeedMedia media = item.getMedia();
        if (media == null) {
            return;
        }
        if (!media.isDownloaded() && NetworkUtils.isOffline()) {
            // 1.0.25: every Stream button (show page, episode page, long press) says why instead of failing.
            EventBus.getDefault().post(new MessageEvent(context.getString(R.string.playlist_offline_not_downloaded)));
            return;
        }

        RadioRoute.beforePlay(item);
        FilesRoute.beforePlay(item);
        new PlaybackServiceStarter(context, media)
                .callEvenIfRunning(true)
                .start();
    }
}
