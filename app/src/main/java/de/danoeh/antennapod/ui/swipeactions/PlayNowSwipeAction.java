package de.danoeh.antennapod.ui.swipeactions;

import android.content.Context;

import androidx.fragment.app.Fragment;

import org.greenrobot.eventbus.EventBus;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.actionbutton.PlayActionButton;
import de.danoeh.antennapod.actionbutton.PlayLocalActionButton;
import de.danoeh.antennapod.actionbutton.StreamActionButton;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.playback.service.PlaybackStatus;

/**
 * 1.0.18: play now, a detour like playing from a show page (joins no smart play; the interrupted episode
 * resumes after it). Plays the download if there is one, otherwise streams it (the 1.0.17 mobile data ask
 * still applies). It doesn't also download: streaming and downloading at once would fetch the audio twice.
 */
public class PlayNowSwipeAction implements SwipeAction {

    @Override
    public String getId() {
        return PLAY_NOW;
    }

    @Override
    public int getActionIcon() {
        return R.drawable.ic_play_24dp;
    }

    @Override
    public int getActionColor() {
        return R.attr.colorAccent;
    }

    @Override
    public String getTitle(Context context) {
        return context.getString(R.string.swipe_play_now);
    }

    @Override
    public void performAction(FeedItem item, Fragment fragment, FeedItemFilter filter) {
        if (item.getMedia() == null) {
            EventBus.getDefault().post(new MessageEvent(fragment.getString(R.string.no_media_label)));
            return;
        }
        if (PlaybackStatus.isCurrentlyPlaying(item.getMedia())) {
            return;
        }
        Context context = fragment.requireContext();
        if (item.getFeed() != null && item.getFeed().isLocalFeed()) {
            new PlayLocalActionButton(item).onClick(context);
        } else if (item.getMedia().isDownloaded()) {
            new PlayActionButton(item).onClick(context);
        } else {
            new StreamActionButton(item).onClick(context);
        }
    }

    @Override
    public boolean willRemove(FeedItemFilter filter, FeedItem item) {
        return false;
    }
}
