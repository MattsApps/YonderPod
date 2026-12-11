package de.danoeh.antennapod.ui.swipeactions;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleObserver;
import androidx.lifecycle.OnLifecycleEvent;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.ui.screen.download.CompletedDownloadsFragment;
import de.danoeh.antennapod.ui.screen.FavoritesFragment;
import de.danoeh.antennapod.ui.screen.PlaybackHistoryFragment;
import de.danoeh.antennapod.ui.screen.feed.FeedItemlistFragment;
import de.danoeh.antennapod.ui.screen.queue.QueueFragment;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.ui.common.ThemeUtils;
import de.danoeh.antennapod.ui.episodeslist.EpisodeItemViewHolder;
import it.xabaras.android.recyclerview.swipedecorator.RecyclerViewSwipeDecorator;

public class SwipeActions extends ItemTouchHelper.SimpleCallback implements LifecycleObserver {
    public static final String PREF_NAME = "SwipeActionsPrefs";
    public static final String KEY_PREFIX_SWIPEACTIONS = "PrefSwipeActions";
    public static final String KEY_PREFIX_NO_ACTION = "PrefNoSwipeAction";

    /**
     * 1.0.18: Yonder's actions. Share (it's on the long press), move to top and bottom (the drag handle
     * reorders) and AntennaPod's add to queue are gone; a saved choice naming one falls back to the defaults.
     */
    private static final List<SwipeAction> swipeActions = Collections.unmodifiableList(
            Arrays.asList(new PlayNextSwipeAction(), new PlayNowSwipeAction(),
                    new StartDownloadSwipeAction(), new DeleteSwipeAction(),
                    new RemoveFromQueueSwipeAction(), new TogglePlaybackStateSwipeAction(),
                    new MarkFavoriteSwipeAction(), new RemoveFromFavoritesSwipeAction(),
                    new RemoveFromHistorySwipeAction()));

    private static final FeedItemFilter NO_FILTER = new FeedItemFilter();

    private final Fragment fragment;
    private final String tag;
    private FeedItemFilter filter = null;

    Actions actions;
    boolean swipeOutEnabled = true;
    int swipedOutTo = 0;
    private final ItemTouchHelper itemTouchHelper = new ItemTouchHelper(this);

    public SwipeActions(int dragDirs, Fragment fragment, String tag) {
        super(dragDirs, ItemTouchHelper.RIGHT | ItemTouchHelper.LEFT);
        this.fragment = fragment;
        this.tag = tag;
        reloadPreference();
        fragment.getLifecycle().addObserver(this);
    }

    public SwipeActions(Fragment fragment, String tag) {
        this(0, fragment, tag);
    }

    public static SwipeAction getAction(String key) {
        for (SwipeAction action : swipeActions) {
            if (action.getId().equals(key)) {
                return action;
            }
        }
        return null;
    }

    @OnLifecycleEvent(Lifecycle.Event.ON_START)
    public void reloadPreference() {
        // 1.0.18: every list has defaults, so a swipe never opens a settings box.
        actions = getPrefsWithDefaults(fragment.requireContext(), tag);
    }

    public void setFilter(FeedItemFilter filter) {
        this.filter = filter;
    }

    private FeedItemFilter filter() {
        return filter != null ? filter : NO_FILTER;
    }

    public SwipeActions attachTo(RecyclerView recyclerView) {
        itemTouchHelper.attachToRecyclerView(recyclerView);
        return this;
    }

    public void detach() {
        itemTouchHelper.attachToRecyclerView(null);
    }

    private static Actions getPrefs(Context context, String tag, String defaultActions) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        String prefsString = prefs.getString(KEY_PREFIX_SWIPEACTIONS + tag, defaultActions);
        Actions actions = new Actions(prefsString);
        if (!actions.hasActions() && !defaultActions.isEmpty()) {
            // A saved action that no longer exists (Remove from inbox, gone in 1.0.4; share, move to top or
            // bottom and add to queue, gone in 1.0.18): use the defaults
            actions = new Actions(defaultActions);
        }
        return actions;
    }

    /**
     * 1.0.18 defaults: smart play list and show pages, right play next and left delete; history, right
     * download and left mark played/unplayed; favourites, right play now and left remove from favourites.
     * A choice someone saved still wins.
     */
    public static Actions getPrefsWithDefaults(Context context, String tag) {
        String defaultActions;
        switch (tag) {
            case QueueFragment.TAG:
            case FeedItemlistFragment.TAG:
                defaultActions = SwipeAction.PLAY_NEXT + "," + SwipeAction.DELETE;
                break;
            case PlaybackHistoryFragment.TAG:
                defaultActions = SwipeAction.START_DOWNLOAD + "," + SwipeAction.TOGGLE_PLAYED;
                break;
            case FavoritesFragment.TAG:
                defaultActions = SwipeAction.PLAY_NOW + "," + SwipeAction.REMOVE_FROM_FAVORITES;
                break;
            case CompletedDownloadsFragment.TAG:
                defaultActions = SwipeAction.DELETE + "," + SwipeAction.DELETE;
                break;
            default:
                defaultActions = SwipeAction.MARK_FAV + "," + SwipeAction.START_DOWNLOAD;
                break;
        }

        return getPrefs(context, tag, defaultActions);
    }

    public static boolean isSwipeActionEnabled(Context context, String tag) {
        SharedPreferences prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        return prefs.getBoolean(KEY_PREFIX_NO_ACTION + tag, true);
    }

    private boolean isSwipeActionEnabled() {
        return isSwipeActionEnabled(fragment.requireContext(), tag);
    }

    @Override
    public boolean onMove(@NonNull RecyclerView recyclerView,
                          @NonNull RecyclerView.ViewHolder viewHolder,
                          @NonNull RecyclerView.ViewHolder target) {
        return false;
    }

    @Override
    public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int swipeDir) {
        FeedItem item = ((EpisodeItemViewHolder) viewHolder).getFeedItem();
        if (!actions.hasActions() || item == null) {
            return;
        }
        (swipeDir == ItemTouchHelper.RIGHT ? actions.right : actions.left)
                .performAction(item, fragment, filter(), tag);
    }

    @Override
    public void onChildDraw(@NonNull Canvas c, @NonNull RecyclerView recyclerView,
                            @NonNull RecyclerView.ViewHolder viewHolder,
                            float dx, float dy, int actionState, boolean isCurrentlyActive) {
        FeedItem item = ((EpisodeItemViewHolder) viewHolder).getFeedItem();
        if (!actions.hasActions() || item == null) {
            super.onChildDraw(c, recyclerView, viewHolder, dx, dy, actionState, isCurrentlyActive);
            return;
        }
        SwipeAction right = actions.right;
        SwipeAction left = actions.left;

        //check if it will be removed
        boolean rightWillRemove = right.willRemove(filter(), item, tag);
        boolean leftWillRemove = left.willRemove(filter(), item, tag);
        boolean wontLeave = (dx > 0 && !rightWillRemove) || (dx < 0 && !leftWillRemove);

        //Limit swipe if it's not removed
        int maxMovement = recyclerView.getWidth() * 2 / 5;
        float sign = dx > 0 ? 1 : -1;
        float limitMovement = Math.min(maxMovement, sign * dx);
        float displacementPercentage = limitMovement / maxMovement;
        boolean swipeThresholdReached = displacementPercentage >= 0.85;

        if (actionState == ItemTouchHelper.ACTION_STATE_SWIPE && wontLeave) {
            swipeOutEnabled = false;
            // Move slower when getting near the maxMovement
            dx = sign * maxMovement * 0.7f * (float) Math.sin((Math.PI / 2) * displacementPercentage);

            if (isCurrentlyActive) {
                int dir = dx > 0 ? ItemTouchHelper.RIGHT : ItemTouchHelper.LEFT;
                swipedOutTo = swipeThresholdReached ? dir : 0;
            }
        } else {
            swipeOutEnabled = true;
        }

        // 1.0.18: the reveal's word, icon and colour match what this row's swipe will do. 1.0.21: in the list's
        // own colours (Radio's on a page opened in Radio).
        Context context = recyclerView.getContext();
        int themeColor = ThemeUtils.getColorFromAttr(context, android.R.attr.colorBackground);
        int actionColor = ThemeUtils.getColorFromAttr(context,
                dx > 0 ? right.getRevealColor(item, tag) : left.getRevealColor(item, tag));
        int tint = ColorUtils.blendARGB(themeColor, actionColor,
                (!wontLeave || swipeThresholdReached) ? 1.0f : 0.7f);
        RecyclerViewSwipeDecorator.Builder builder = new RecyclerViewSwipeDecorator.Builder(
                c, recyclerView, viewHolder, dx, dy, actionState, isCurrentlyActive)
                .addSwipeRightActionIcon(right.getRevealIcon(item, tag))
                .addSwipeLeftActionIcon(left.getRevealIcon(item, tag))
                .addSwipeRightLabel(right.getRevealTitle(context, item, tag))
                .addSwipeLeftLabel(left.getRevealTitle(context, item, tag))
                .setSwipeRightLabelColor(tint)
                .setSwipeLeftLabelColor(tint)
                .addSwipeRightBackgroundColor(ThemeUtils.getColorFromAttr(context, R.attr.background_elevated))
                .addSwipeLeftBackgroundColor(ThemeUtils.getColorFromAttr(context, R.attr.background_elevated))
                .setActionIconTint(tint);
        builder.create().decorate();

        super.onChildDraw(c, recyclerView, viewHolder, dx, dy, actionState, isCurrentlyActive);
    }

    @Override
    public float getSwipeEscapeVelocity(float defaultValue) {
        return swipeOutEnabled ? defaultValue * 1.5f : Float.MAX_VALUE;
    }

    @Override
    public float getSwipeVelocityThreshold(float defaultValue) {
        return swipeOutEnabled ? defaultValue * 0.6f : 0;
    }

    @Override
    public float getSwipeThreshold(@NonNull RecyclerView.ViewHolder viewHolder) {
        return swipeOutEnabled ? super.getSwipeThreshold(viewHolder) : 1.0f;
    }

    @Override
    public void clearView(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
        super.clearView(recyclerView, viewHolder);

        if (swipedOutTo != 0) {
            onSwiped(viewHolder, swipedOutTo);
            swipedOutTo = 0;
        }
    }

    @Override
    public int getMovementFlags(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
        if (!isSwipeActionEnabled()) {
            return makeMovementFlags(getDragDirs(recyclerView, viewHolder), 0);
        } else {
            return super.getMovementFlags(recyclerView, viewHolder);
        }
    }

    public void startDrag(EpisodeItemViewHolder holder) {
        itemTouchHelper.startDrag(holder);
    }

    public static class Actions {
        public SwipeAction right = null;
        public SwipeAction left = null;

        public Actions(String prefs) {
            String[] actions = prefs.split(",");
            if (actions.length == 2) {
                right = getAction(actions[0]);
                left = getAction(actions[1]);
            }
        }

        public boolean hasActions() {
            return right != null && left != null;
        }
    }
}
