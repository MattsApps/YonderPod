package de.danoeh.antennapod.ui.swipeactions;

import android.content.Context;

import androidx.fragment.app.Fragment;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.net.download.serviceinterface.DownloadServiceInterface;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.episodeslist.EpisodeDelete;
import de.danoeh.antennapod.ui.episodeslist.FeedItemMenuHandler;
import de.danoeh.antennapod.ui.screen.queue.QueueFragment;

/**
 * 1.0.18: delete. A downloaded episode goes through EpisodeDelete (out of the playlist and marked played
 * when the setting is on, with undo). One that isn't downloaded can't be deleted, so in a smart play list
 * the swipe says "remove from playlist" (out of it and marked played) and elsewhere "mark played". The
 * reveal's word and icon always match what that row's swipe will do.
 */
public class DeleteSwipeAction implements SwipeAction {

    @Override
    public String getId() {
        return DELETE;
    }

    @Override
    public int getActionIcon() {
        return R.drawable.ic_delete;
    }

    @Override
    public int getActionColor() {
        return R.attr.icon_red;
    }

    @Override
    public String getTitle(Context context) {
        return context.getString(R.string.delete_label);
    }

    private static boolean downloaded(FeedItem item) {
        return item.getMedia() != null && item.getMedia().isDownloaded();
    }

    private static boolean playlist(String list) {
        return QueueFragment.TAG.equals(list);
    }

    @Override
    public String getRevealTitle(Context context, FeedItem item, String list) {
        if (downloaded(item)) {
            return getTitle(context);
        }
        return context.getString(playlist(list) ? R.string.swipe_remove_from_playlist : R.string.swipe_mark_played);
    }

    @Override
    public int getRevealIcon(FeedItem item, String list) {
        if (downloaded(item)) {
            return getActionIcon();
        }
        return playlist(list) ? R.drawable.ic_playlist_remove : R.drawable.ic_mark_played;
    }

    @Override
    public int getRevealColor(FeedItem item, String list) {
        if (downloaded(item)) {
            return getActionColor();
        }
        return playlist(list) ? R.attr.colorAccent : R.attr.icon_gray;
    }

    @Override
    public void performAction(FeedItem item, Fragment fragment, FeedItemFilter filter) {
        performAction(item, fragment, filter, "");
    }

    @Override
    public void performAction(FeedItem item, Fragment fragment, FeedItemFilter filter, String list) {
        FeedMedia media = item.getMedia();
        if (media != null && !media.isDownloaded()
                && DownloadServiceInterface.get().isDownloadingEpisode(media.getDownloadUrl())) {
            // 1.0.25: swiped away while still downloading, so the download stops too.
            DownloadServiceInterface.get().cancel(fragment.requireContext(), media);
        }
        if (downloaded(item)) {
            EpisodeDelete.delete(fragment.requireActivity(), item);
        } else if (playlist(list)) {
            EpisodeDelete.removeFromPlaylist(fragment.requireContext(), item);
        } else if (!item.isPlayed()) {
            FeedItemMenuHandler.markReadWithUndo(fragment, item, FeedItem.PLAYED, true);
        }
    }

    @Override
    public boolean willRemove(FeedItemFilter filter, FeedItem item) {
        return willRemove(filter, item, "");
    }

    @Override
    public boolean willRemove(FeedItemFilter filter, FeedItem item, String list) {
        if (downloaded(item)) {
            return playlist(list) ? UserPreferences.shouldDeleteRemoveFromQueue() : filter.showDownloaded;
        }
        if (playlist(list)) {
            return true;
        }
        return !item.isPlayed() && (filter.showUnplayed || filter.showNew);
    }
}
