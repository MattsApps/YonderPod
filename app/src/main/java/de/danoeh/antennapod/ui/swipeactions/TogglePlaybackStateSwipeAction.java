package de.danoeh.antennapod.ui.swipeactions;

import android.content.Context;

import androidx.fragment.app.Fragment;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.ui.episodeslist.FeedItemMenuHandler;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;

/** Mark played / mark unplayed: one toggle; the row's word shows what it will do (1.0.18). */
public class TogglePlaybackStateSwipeAction implements SwipeAction {

    @Override
    public String getId() {
        return TOGGLE_PLAYED;
    }

    @Override
    public int getActionIcon() {
        return R.drawable.ic_mark_played;
    }

    @Override
    public int getActionColor() {
        return R.attr.icon_gray;
    }

    @Override
    public String getTitle(Context context) {
        return context.getString(R.string.swipe_mark_played_or_unplayed);
    }

    @Override
    public String getRevealTitle(Context context, FeedItem item, String list) {
        return context.getString(item.isPlayed() ? R.string.swipe_mark_unplayed : R.string.swipe_mark_played);
    }

    @Override
    public int getRevealIcon(FeedItem item, String list) {
        return item.isPlayed() ? R.drawable.ic_mark_unplayed : R.drawable.ic_mark_played;
    }

    @Override
    public void performAction(FeedItem item, Fragment fragment, FeedItemFilter filter) {
        int newState = item.isPlayed() ? FeedItem.UNPLAYED : FeedItem.PLAYED;
        FeedItemMenuHandler.markReadWithUndo(fragment, item, newState, willRemove(filter, item));
    }

    @Override
    public boolean willRemove(FeedItemFilter filter, FeedItem item) {
        if (item.getPlayState() == FeedItem.NEW) {
            return filter.showPlayed || filter.showNew;
        } else {
            return filter.showUnplayed || filter.showPlayed || filter.showNew;
        }
    }
}
