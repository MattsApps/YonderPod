package de.danoeh.antennapod.ui.swipeactions;

import android.content.Context;

import androidx.annotation.AttrRes;
import androidx.annotation.DrawableRes;
import androidx.fragment.app.Fragment;

import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;

public interface SwipeAction {

    String PLAY_NEXT = "PLAY_NEXT";
    String PLAY_NOW = "PLAY_NOW";
    String START_DOWNLOAD = "START_DOWNLOAD";
    String MARK_FAV = "MARK_FAV";
    String REMOVE_FROM_FAVORITES = "REMOVE_FROM_FAVORITES";
    String TOGGLE_PLAYED = "MARK_PLAYED";
    String REMOVE_FROM_QUEUE = "REMOVE_FROM_QUEUE";
    String DELETE = "DELETE";
    String REMOVE_FROM_HISTORY = "REMOVE_FROM_HISTORY";

    String getId();

    /** The action's name in the picker. */
    String getTitle(Context context);

    @DrawableRes
    int getActionIcon();

    @AttrRes
    int getActionColor();

    void performAction(FeedItem item, Fragment fragment, FeedItemFilter filter);

    boolean willRemove(FeedItemFilter filter, FeedItem item);

    /**
     * 1.0.18: the word shown as this row is swiped, in this list (a fragment TAG). It always matches what
     * the swipe will do.
     */
    default String getRevealTitle(Context context, FeedItem item, String list) {
        return getTitle(context);
    }

    @DrawableRes
    default int getRevealIcon(FeedItem item, String list) {
        return getActionIcon();
    }

    @AttrRes
    default int getRevealColor(FeedItem item, String list) {
        return getActionColor();
    }

    default void performAction(FeedItem item, Fragment fragment, FeedItemFilter filter, String list) {
        performAction(item, fragment, filter);
    }

    default boolean willRemove(FeedItemFilter filter, FeedItem item, String list) {
        return willRemove(filter, item);
    }
}
