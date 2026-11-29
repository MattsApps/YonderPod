package de.danoeh.antennapod.playback.service;

import android.content.Context;
import androidx.media3.common.DeviceInfo;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.playback.Playable;
import de.danoeh.antennapod.playback.base.MediaItemAdapter;

public class PlaybackServiceStarter {
    private final Context context;
    private final Playable media;

    public PlaybackServiceStarter(Context context, Playable media) {
        this.context = context;
        this.media = media;
    }

    /**
     * Kept so callers don't change. Since 1.0.10 (the older player is gone) it has no effect: starting always
     * goes to the Media3 player, which plays the episode or resumes it if it's already loaded.
     */
    public PlaybackServiceStarter callEvenIfRunning(boolean callEvenIfRunning) {
        return this;
    }

    /**
     * Kept so callers don't change. Since 1.0.10 it has no effect: the Media3 player decides whether to stream.
     */
    public PlaybackServiceStarter shouldStreamThisTime(boolean shouldStreamThisTime) {
        return this;
    }

    public void start() {
        PlaybackController.bindToMedia3Service(context, controller -> {
            if (controller.getCurrentMediaItem() != null && media instanceof FeedMedia
                    && ("" + ((FeedMedia) media).getId()).equals(controller.getCurrentMediaItem().mediaId)) {
                controller.play();
                return;
            }
            if (!controller.isPlaying() && controller.getDeviceInfo().playbackType
                    == DeviceInfo.PLAYBACK_TYPE_REMOTE) {
                controller.play(); // Casting somehow does not play when not quickly starting the old episode
            }
            controller.setMediaItem(MediaItemAdapter.fromMediaIdStub(((FeedMedia) media).getId()));
            controller.prepare();
            controller.play();
        });
    }
}
