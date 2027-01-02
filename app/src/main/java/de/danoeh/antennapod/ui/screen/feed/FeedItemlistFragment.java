package de.danoeh.antennapod.ui.screen.feed;

import android.content.Context;
import android.widget.Toast;
import android.content.res.Configuration;
import android.graphics.LightingColorFilter;
import android.os.Bundle;
import android.util.Log;
import android.view.ContextMenu;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.AdapterView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.util.Pair;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.recyclerview.widget.RecyclerView;
import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.google.android.material.appbar.MaterialToolbar;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.smartplay.app.BookDialogs;
import de.danoeh.antennapod.smartplay.app.BookPanel;
import de.danoeh.antennapod.smartplay.app.FilesOrder;
import de.danoeh.antennapod.smartplay.app.FolderAccess;
import de.danoeh.antennapod.smartplay.app.HomeShortcuts;
import de.danoeh.antennapod.smartplay.app.LocalFolders;
import de.danoeh.antennapod.smartplay.app.PlayInDialog;
import de.danoeh.antennapod.smartplay.app.Radio;
import de.danoeh.antennapod.smartplay.app.RadioSearchFragment;
import de.danoeh.antennapod.smartplay.app.RadioSurface;
import de.danoeh.antennapod.smartplay.app.RecordShowDialog;
import de.danoeh.antennapod.smartplay.app.RecordingGaps;
import de.danoeh.antennapod.smartplay.app.RecordingStore;
import de.danoeh.antennapod.smartplay.app.Recordings;
import de.danoeh.antennapod.smartplay.app.ShowActions;
import de.danoeh.antennapod.smartplay.app.TendRows;
import de.danoeh.antennapod.smartplay.app.CategoryChips;
import de.danoeh.antennapod.smartplay.app.CategoryPrompt;
import de.danoeh.antennapod.smartplay.app.NewShows;
import de.danoeh.antennapod.ui.screen.feed.preferences.TagSettingsDialog;
import de.danoeh.antennapod.smartplay.app.SmartPlayCoverage;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.databinding.FeedItemListFragmentBinding;
import de.danoeh.antennapod.event.EpisodeDownloadEvent;
import de.danoeh.antennapod.event.FeedEvent;
import de.danoeh.antennapod.event.FeedItemEvent;
import de.danoeh.antennapod.event.FeedListUpdateEvent;
import de.danoeh.antennapod.event.FeedUpdateRunningEvent;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.event.PlayerStatusEvent;
import de.danoeh.antennapod.event.QueueEvent;
import de.danoeh.antennapod.event.playback.PlaybackPositionEvent;
import de.danoeh.antennapod.model.download.DownloadResult;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.smartplay.app.ScheduleText;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.net.download.serviceinterface.FeedUpdateManager;
import de.danoeh.antennapod.net.download.service.feed.FeedUpdateManagerImpl;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.ui.CoverLoader;
import de.danoeh.antennapod.ui.FeedItemFilterDialog;
import de.danoeh.antennapod.ui.MenuItemUtils;
import de.danoeh.antennapod.ui.appstartintent.MainActivityStarter;
import de.danoeh.antennapod.ui.cleaner.HtmlToPlainText;
import de.danoeh.antennapod.ui.common.ClipboardUtils;
import de.danoeh.antennapod.ui.common.IntentUtils;
import de.danoeh.antennapod.ui.common.OnCollapseChangeListener;
import de.danoeh.antennapod.ui.episodeslist.EpisodeItemListAdapter;
import de.danoeh.antennapod.ui.episodeslist.EpisodeItemViewHolder;
import de.danoeh.antennapod.ui.episodeslist.EpisodeMultiSelectActionHandler;
import de.danoeh.antennapod.ui.episodeslist.FeedItemMenuHandler;
import de.danoeh.antennapod.ui.episodeslist.MoreContentListFooterUtil;
import de.danoeh.antennapod.ui.episodeslist.OfflineRows;
import de.danoeh.antennapod.ui.glide.FastBlurTransformation;
import de.danoeh.antennapod.ui.screen.SearchFragment;
import de.danoeh.antennapod.ui.screen.download.DownloadLogDetailsDialog;
import de.danoeh.antennapod.ui.screen.download.DownloadLogFragment;
import de.danoeh.antennapod.ui.screen.episode.ItemPagerFragment;
import de.danoeh.antennapod.ui.screen.feed.preferences.FeedSettingsFragment;
import de.danoeh.antennapod.ui.screen.subscriptions.FeedMenuHandler;
import de.danoeh.antennapod.ui.swipeactions.SwipeActions;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import org.apache.commons.lang3.StringUtils;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;

/**
 * Displays a list of FeedItems.
 */
public class FeedItemlistFragment extends Fragment implements AdapterView.OnItemClickListener,
        MaterialToolbar.OnMenuItemClickListener, EpisodeItemListAdapter.OnSelectModeListener {
    public static final String TAG = "ItemlistFragment";
    private static final String ARGUMENT_FEED_ID = "argument.de.danoeh.antennapod.feed_id";
    private static final String KEY_UP_ARROW = "up_arrow";
    protected static final int EPISODES_PER_PAGE = 150;
    protected int page = 1;
    protected boolean isLoadingMore = false;
    protected boolean hasMoreItems = false;

    private FeedItemListAdapter adapter;
    private SwipeActions swipeActions;
    private MoreContentListFooterUtil nextPageLoader;
    private boolean displayUpArrow;
    private boolean localFolderRefreshed = false;
    private boolean staleChecked = false;
    private boolean isBook = false;
    private volatile String recordingInfo = "";
    private volatile boolean recordingStopped = false;
    private volatile String[] recordingCutShort = null;
    /** 1.0.15: the live show line, the station's name for "other streams", and the show's id. */
    private volatile String recordingLiveLine = null;
    private volatile boolean recordingAlarmsOff = false;
    private volatile String recordingStationName = null;
    private volatile long recordingShowId = -1;
    private long feedID;
    private Feed feed;
    private Disposable disposable;
    private FeedItemListFragmentBinding viewBinding;
    private Pair<Integer, Integer> scrollPosition = null;

    /**
     * Creates new ItemlistFragment which shows the Feeditems of a specific
     * feed. Sets 'showFeedtitle' to false
     *
     * @param feedId The id of the feed to show
     * @return the newly created instance of an ItemlistFragment
     */
    public static FeedItemlistFragment newInstance(long feedId) {
        FeedItemlistFragment i = new FeedItemlistFragment();
        Bundle b = new Bundle();
        b.putLong(ARGUMENT_FEED_ID, feedId);
        i.setArguments(b);
        return i;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Bundle args = getArguments();
        Objects.requireNonNull(args);
        feedID = args.getLong(ARGUMENT_FEED_ID);
    }

    /**
     * 1.0.16: the page opens with the cover just under the top bar. 1.0.17: "the top bar" is the sheet's own strip
     * (the grab bar, search and ⋯). The page's own toolbar is normally hidden (its icons moved into the strip), so
     * the cover goes 8 dp below the top of the page itself, wherever the header's margin first put it.
     * Checked on every layout while the page is scrolled to the top (insets can arrive after the first layout);
     * it settles after one change.
     */
    private void closeGapUnderToolbar() {
        View header = viewBinding.header.headerContainer;
        header.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            private int changes;
            private int described;

            @Override
            public void onGlobalLayout() {
                if (viewBinding == null) {
                    header.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                    return;
                }
                View cover = viewBinding.header.coverHolder;
                View top = viewBinding.appBar;
                if (described < 1 && cover.getHeight() > 0) {
                    described++;
                    Log.d(TAG, "Header gap check: " + where("page", viewBinding.getRoot())
                            + where("appBar", top) + " appBar.top " + top.getTop()
                            + where("toolbar", viewBinding.toolbar) + " toolbar.visible "
                            + (viewBinding.toolbar.getVisibility() == View.VISIBLE)
                            + where("header", header) + " margin "
                            + ((ViewGroup.MarginLayoutParams) header.getLayoutParams()).topMargin
                            + " padding " + header.getPaddingTop() + where("cover", cover)
                            + " density " + getResources().getDisplayMetrics().density);
                }
                if (cover.getHeight() == 0 || !header.isAttachedToWindow() || top.getTop() != 0 || changes >= 4) {
                    return;
                }
                int[] topAt = new int[2];
                int[] coverAt = new int[2];
                top.getLocationInWindow(topAt);
                cover.getLocationInWindow(coverAt);
                // If the page's toolbar is showing (it eats touches), the cover stays below it, as in 1.0.16.
                View bar = viewBinding.toolbar;
                boolean barShown = bar.getVisibility() == View.VISIBLE && bar.getHeight() > 0;
                if (barShown) {
                    int[] barAt = new int[2];
                    bar.getLocationInWindow(barAt);
                    topAt[1] = barAt[1] + bar.getHeight();
                }
                float density = getResources().getDisplayMetrics().density;
                int gap = coverAt[1] - topAt[1];
                int wanted = (int) (8 * density);
                if (Math.abs(gap - wanted) <= density) {
                    return;
                }
                changes++;
                ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) header.getLayoutParams();
                int before = params.topMargin;
                params.topMargin = before - (gap - wanted);
                header.setLayoutParams(params);
                Log.d(TAG, "Header gap " + gap + " px (" + (barShown ? "toolbar bottom" : "page top") + " at "
                        + topAt[1] + "; cover at " + coverAt[1] + "), top margin " + before + " -> "
                        + params.topMargin);
            }
        });
    }

    private static String where(String name, View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return "; " + name + " at " + at[1] + " h " + view.getHeight() + " pad " + view.getPaddingTop();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        // 1.0.21: every part of a world uses that world's colours (a recorded show's page in Radio, a folder's
        // page in Files), header, rows and all, not always the app's (Podcasts').
        inflater = TendRows.sheetInflater(this, inflater);
        viewBinding = FeedItemListFragmentBinding.inflate(inflater);
        viewBinding.toolbar.inflateMenu(R.menu.feedlist);
        viewBinding.toolbar.setOnMenuItemClickListener(this);
        viewBinding.toolbar.setOnLongClickListener(v -> {
            viewBinding.recyclerView.scrollToPosition(5);
            viewBinding.recyclerView.post(() -> viewBinding.recyclerView.smoothScrollToPosition(0));
            viewBinding.appBar.setExpanded(true);
            return false;
        });
        displayUpArrow = getParentFragmentManager().getBackStackEntryCount() != 0;
        if (savedInstanceState != null) {
            displayUpArrow = savedInstanceState.getBoolean(KEY_UP_ARROW);
        }
        if (getActivity() instanceof MainActivity) {
            // 1.0.17: the sheet's strip already makes room for the status bar; without this the page left that
            // room a second time (34 dp on Matt's phone) above the cover.
            viewBinding.getRoot().setFitsSystemWindows(false);
            ((MainActivity) getActivity()).setupToolbarToggle(viewBinding.toolbar, displayUpArrow);
        } else {
            viewBinding.toolbar.setNavigationIcon(R.drawable.ic_close);
            viewBinding.toolbar.setNavigationOnClickListener(view -> getActivity().finish());
        }
        updateToolbar();
        setupLoadMoreScrollListener();
        setupHeaderView();
        closeGapUnderToolbar();

        adapter = new FeedItemListAdapter(getActivity());
        adapter.setOnSelectModeListener(this);
        viewBinding.recyclerView.setAdapter(adapter);
        swipeActions = new SwipeActions(this, TAG).attachTo(viewBinding.recyclerView);
        viewBinding.progressBar.setVisibility(View.VISIBLE);

        ToolbarIconTintManager iconTintManager =
                new ToolbarIconTintManager(viewBinding.toolbar, viewBinding.collapsingToolbar);
        viewBinding.appBar.addOnOffsetChangedListener(iconTintManager);
        viewBinding.appBar.addOnOffsetChangedListener(new OnCollapseChangeListener(viewBinding.collapsingToolbar) {
            @Override
            public void onCollapseChanged(boolean isCollapsed) {
                if (feed == null) {
                    return;
                }
                viewBinding.toolbar.setTitle(isCollapsed ? feed.getTitle() : "");
            }
        });

        nextPageLoader = new MoreContentListFooterUtil(viewBinding.moreContent.moreContentListFooter);
        nextPageLoader.setClickListener(() -> {
            if (feed != null) {
                FeedUpdateManager.getInstance().runOnce(getContext(), feed, true);
            }
        });
        viewBinding.recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView view, int deltaX, int deltaY) {
                super.onScrolled(view, deltaX, deltaY);
                updateRecyclerPadding();
            }
        });

        EventBus.getDefault().register(this);

        // 1.0.17: no pull-to-refresh. Pulling down at the top of a page goes up a level.
        viewBinding.swipeRefresh.setEnabled(false);

        loadItems();

        viewBinding.floatingSelectMenu.inflate(R.menu.episodes_apply_action_speeddial);
        viewBinding.floatingSelectMenu.setOnMenuItemClickListener(menuItem -> {
            if (adapter.getSelectedCount() == 0) {
                EventBus.getDefault().post(new MessageEvent(getString(R.string.no_items_selected_message)));
                return false;
            }
            EpisodeMultiSelectActionHandler handler
                    = new EpisodeMultiSelectActionHandler(getActivity(), menuItem.getItemId());
            Completable.fromAction(() -> handleActionForAllSelectedItems(handler))
                    .subscribeOn(Schedulers.computation())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(() -> adapter.endSelectMode(),
                            error -> Log.e(TAG, Log.getStackTraceString(error)));
            return true;
        });
        return viewBinding.getRoot();
    }

    private void handleActionForAllSelectedItems(EpisodeMultiSelectActionHandler handler) {
        handler.handleAction(adapter.getSelectedItems());
        if (adapter.shouldSelectLazyLoadedItems()) {
            int applyPage = page + 1;
            List<FeedItem> nextPage;
            do {
                nextPage = loadMoreData(applyPage);
                handler.handleAction(nextPage);
                applyPage++;
            } while (nextPage.size() == EPISODES_PER_PAGE);
        }
    }

    private List<FeedItem> loadMoreData(int page) {
        Feed feed = DBReader.getFeed(feedID, true, (page - 1) * EPISODES_PER_PAGE, EPISODES_PER_PAGE);
        return feed != null ? feed.getItems() : Collections.emptyList();
    }

    private void updateRecyclerPadding() {
        boolean hasMorePages = feed != null && feed.isPaged() && feed.getNextPageLink() != null;
        boolean pageLoaderVisible = viewBinding.recyclerView.isScrolledToBottom() && hasMorePages;
        nextPageLoader.getRoot().setVisibility(pageLoaderVisible ? View.VISIBLE : View.GONE);
        int paddingBottom = 0;
        if (adapter.inActionMode()) {
            paddingBottom = (int) getResources().getDimension(R.dimen.floating_select_menu_height);
        } else if (pageLoaderVisible) {
            paddingBottom = nextPageLoader.getRoot().getMeasuredHeight();
        }
        viewBinding.recyclerView.setPadding(viewBinding.recyclerView.getPaddingLeft(), 0,
                viewBinding.recyclerView.getPaddingRight(), paddingBottom);
    }

    @Override
    public void onPause() {
        super.onPause();
        scrollPosition = viewBinding.recyclerView.getScrollPosition();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();

        EventBus.getDefault().unregister(this);
        if (disposable != null) {
            disposable.dispose();
        }
        adapter.endSelectMode();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putBoolean(KEY_UP_ARROW, displayUpArrow);
        super.onSaveInstanceState(outState);
    }

    private void updateToolbar() {
        if (!isAdded()) {
            return; // 1.0.38: what it was waiting for came back after the page closed (following from a preview)
        }
        if (feed == null) {
            return;
        }
        viewBinding.toolbar.getMenu().findItem(R.id.visit_website_item).setVisible(feed.getLink() != null);
        viewBinding.toolbar.getMenu().findItem(R.id.refresh_complete_item).setVisible(feed.isPaged());
        if (StringUtils.isBlank(feed.getLink())) {
            viewBinding.toolbar.getMenu().findItem(R.id.visit_website_item).setVisible(false);
        }
        if (feed.getState() == Feed.STATE_NOT_SUBSCRIBED) {
            viewBinding.toolbar.getMenu().findItem(R.id.sort_items).setVisible(false);
            viewBinding.toolbar.getMenu().findItem(R.id.action_search).setVisible(false);
        } else if (feed.getState() == Feed.STATE_ARCHIVED) {
            viewBinding.toolbar.getMenu().findItem(R.id.sort_items).setVisible(false);
        }
        FeedMenuHandler.onPrepareMenu(viewBinding.toolbar.getMenu(), Collections.singletonList(feed));
        boolean recordings = Recordings.isRecordingsFeed(feed);
        boolean subscribed = feed.getState() == Feed.STATE_SUBSCRIBED && !LocalFolders.isAddedFiles(feed)
                && !recordings;
        viewBinding.toolbar.getMenu().findItem(R.id.record_edit).setVisible(recordings);
        viewBinding.toolbar.getMenu().findItem(R.id.record_stop).setVisible(recordings)
                .setTitle(recordingStopped ? R.string.record_start_show : R.string.record_stop_show);
        viewBinding.toolbar.getMenu().findItem(R.id.record_play_in).setVisible(recordings);
        // A show's list (0.9.34): the same four items as the long press in Podcasts Tend (ShowActions).
        boolean showList = ShowActions.applies(feed);
        viewBinding.toolbar.getMenu().findItem(R.id.show_refresh).setVisible(showList);
        viewBinding.toolbar.getMenu().findItem(R.id.show_download_settings).setVisible(showList);
        viewBinding.toolbar.getMenu().findItem(R.id.show_category).setVisible(showList);
        viewBinding.toolbar.getMenu().findItem(R.id.show_home_screen)
                .setVisible(HomeShortcuts.canAdd(requireContext(), feed));
        viewBinding.toolbar.getMenu().findItem(R.id.show_delete).setVisible(showList || recordings)
                .setTitle(recordings ? R.string.record_delete_show : R.string.show_menu_delete);
        // 1.0.22: a folder offers "Play as a book" instead (it stays in Your audio); one already marked a book
        // keeps "This is a book" so it can be unmarked.
        boolean folder = subscribed && FilesOrder.isFolder(feed) && !isBook;
        viewBinding.toolbar.getMenu().findItem(R.id.book_mark).setVisible(subscribed && !folder).setChecked(isBook);
        viewBinding.toolbar.getMenu().findItem(R.id.folder_play_as_book).setVisible(folder)
                .setChecked(folder && FilesOrder.playsAsBook(requireContext(), feed.getId()));
        viewBinding.toolbar.getMenu().findItem(R.id.book_mark_finished).setVisible(subscribed && isBook);
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int horizontalSpacing = (int) getResources().getDimension(R.dimen.additional_horizontal_spacing);
        viewBinding.header.headerContainer.setPadding(
                horizontalSpacing, viewBinding.header.headerContainer.getPaddingTop(),
                horizontalSpacing, viewBinding.header.headerContainer.getPaddingBottom());
    }

    @Override
    public boolean onMenuItemClick(MenuItem item) {
        if (feed == null) {
            EventBus.getDefault().post(getString(R.string.please_wait_for_data));
            return true;
        }
        if (item.getItemId() == R.id.visit_website_item) {
            IntentUtils.openInBrowser(getContext(), feed.getLink());
            return true;
        } else if (item.getItemId() == R.id.refresh_complete_item) {
            new Thread(() -> {
                feed.setNextPageLink(feed.getDownloadUrl());
                feed.setPageNr(0);
                try {
                    DBWriter.resetPagedFeedPage(feed).get();
                    FeedUpdateManager.getInstance().runOnce(getContext(), feed);
                } catch (ExecutionException | InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }).start();
            return true;
        } else if (item.getItemId() == R.id.sort_items) {
            SingleFeedSortDialog.newInstance(feed).show(getChildFragmentManager(), "SortDialog");
            return true;
        } else if (item.getItemId() == R.id.show_delete && Recordings.isRecordingsFeed(feed)) {
            // A recorded show is deleted through Yonder's own path, the same as the station page's long press.
            handleRecordingMenu(R.id.show_delete);
            return true;
        } else if (ShowActions.isShowAction(item.getItemId())) {
            return ShowActions.handle(this, item.getItemId(), feed, showListener);
        } else if (item.getItemId() == R.id.record_edit || item.getItemId() == R.id.record_stop
                || item.getItemId() == R.id.record_play_in) {
            handleRecordingMenu(item.getItemId());
            return true;
        } else if (item.getItemId() == R.id.book_mark) {
            BookPanel.setBook(getContext(), feed, !isBook, this::updateUi);
            return true;
        } else if (item.getItemId() == R.id.folder_play_as_book) {
            FilesOrder.setPlaysAsBook(requireContext(), feed.getId(),
                    !FilesOrder.playsAsBook(requireContext(), feed.getId()));
            updateToolbar();
            return true;
        } else if (item.getItemId() == R.id.book_mark_finished) {
            BookDialogs.confirmFinished(getContext(), feed, this::updateUi);
            return true;
        } else if (item.getItemId() == R.id.action_search) {
            ((MainActivity) getActivity()).loadChildFragment(SearchFragment.newInstance(feed.getId(), feed.getTitle()));
            return true;
        }

        return FeedMenuHandler.onMenuItemClicked(this, item.getItemId(), feed);
    }

    private void handleRecordingMenu(int itemId) {
        final Context appContext = requireContext().getApplicationContext();
        final long shownFeedId = feed.getId();
        Observable.fromCallable(() -> {
            RecordingStore.Show show = RecordingStore.getInstance(appContext).showForFeed(shownFeedId);
            return show != null ? show : new RecordingStore.Show();
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(show -> {
                    if (show.id == 0 || !isAdded()) {
                        Toast.makeText(appContext, R.string.recording_stopped, Toast.LENGTH_LONG).show();
                    } else if (itemId == R.id.record_edit) {
                        RecordShowDialog.edit(requireContext(), show);
                    } else if (itemId == R.id.show_delete) {
                        RecordShowDialog.confirmRemove(requireContext(), show, () -> {
                            if (isAdded() && getActivity() != null
                                    && getActivity().getSupportFragmentManager().getBackStackEntryCount() > 0) {
                                getActivity().getSupportFragmentManager().popBackStack();
                            }
                        });
                    } else if (itemId == R.id.record_play_in) {
                        PlayInDialog.show(requireContext(), show.feedId, show.name);
                    } else {
                        // The same as the station page's long press.
                        RecordShowDialog.stopOrStartShow(requireContext(), show, null);
                    }
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private final ShowActions.Listener showListener = new ShowActions.Listener() {
        @Override
        public void onChanged() {
            // Download settings: nothing on this page shows them. Categories update through FeedListUpdateEvent.
        }

        @Override
        public void onRefreshing() {
        }

        @Override
        public void onDeleting() {
            // Close this page before the show goes, as AntennaPod's sheet did.
            if (!isAdded() || getActivity() == null) {
                return;
            }
            if (getActivity().getSupportFragmentManager().getBackStackEntryCount() > 0) {
                getActivity().getSupportFragmentManager().popBackStack();
            } else {
                ((MainActivity) getActivity()).openCurrentWorld();
            }
        }
    };

    @Override
    public boolean onContextItemSelected(@NonNull MenuItem item) {
        FeedItem selectedItem = adapter.getLongPressedItem();
        if (selectedItem == null) {
            Log.i(TAG, "Selected item at current position was null, ignoring selection");
            return super.onContextItemSelected(item);
        }
        if (adapter.onContextItemSelected(item)) {
            return true;
        }
        return FeedItemMenuHandler.onMenuItemClicked(this, item.getItemId(), selectedItem);
    }

    private void setupLoadMoreScrollListener() {
        viewBinding.recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView view, int deltaX, int deltaY) {
                super.onScrolled(view, deltaX, deltaY);
                if (!isLoadingMore && hasMoreItems && viewBinding.recyclerView.isScrolledToBottom()) {
                    /* The end of the list has been reached. Load more data. */
                    page++;
                    loadMoreItems();
                    isLoadingMore = true;
                }
            }
        });
    }

    @Override
    public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
        MainActivity activity = (MainActivity) getActivity();
        activity.loadChildFragment(ItemPagerFragment.newInstance(feed.getItems(), feed.getItems().get(position)));
    }

    private final OfflineRows offlineRows = new OfflineRows(() -> {
        if (adapter != null && isAdded()) {
            adapter.notifyDataSetChanged();
        }
    });

    @Override
    public void onStart() {
        super.onStart();
        offlineRows.start(requireContext());
    }

    @Override
    public void onStop() {
        super.onStop();
        offlineRows.stop(requireContext());
    }

    @Override
    public void onResume() {
        super.onResume();
        if (viewBinding != null && feed != null) {
            askCategory();
        }
        // 1.0.20: back from Android's alarm settings, the "alarms are off" line catches up.
        if (viewBinding != null && feed != null && Recordings.isRecordingsFeed(feed)) {
            refreshSmartPlayInfo();
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRadioChanged(Radio.ChangedEvent event) {
        if (viewBinding != null && feed != null && Recordings.isRecordingsFeed(feed)) {
            refreshSmartPlayInfo();
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onEvent(FeedEvent event) {
        Log.d(TAG, "onEvent() called with: " + "event = [" + event + "]");
        if (event.feedId == feedID) {
            loadItems();
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onEventMainThread(FeedItemEvent event) {
        Log.d(TAG, "onEventMainThread() called with: " + "event = [" + event + "]");
        if (event.unreadStatusChanged && event.items.isEmpty()) {
            updateUi();
            return;
        }
        if (feed == null || feed.getItems() == null) {
            return;
        }
        for (int i = 0, size = event.items.size(); i < size; i++) {
            FeedItem item = event.items.get(i);
            int pos = FeedItemEvent.indexOfItemWithId(feed.getItems(), item.getId());
            if (pos >= 0) {
                if (item.getFeed() == null) {
                    item.setFeed(feed.getItems().get(pos).getFeed());
                }
                feed.getItems().remove(pos);
                feed.getItems().add(pos, item);
                adapter.notifyItemChangedCompat(pos);
            } else if (item.getFeedId() == feedID) {
                // Filtered-out item of this feed was touched, reload all
                updateUi();
                return;
            }
        }
    }

    @Subscribe(sticky = true, threadMode = ThreadMode.MAIN)
    public void onEventMainThread(EpisodeDownloadEvent event) {
        if (feed == null) {
            return;
        }
        for (String downloadUrl : event.getUrls()) {
            int pos = EpisodeDownloadEvent.indexOfItemWithDownloadUrl(feed.getItems(), downloadUrl);
            if (pos >= 0) {
                adapter.notifyItemChangedCompat(pos);
            }
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onEventMainThread(PlaybackPositionEvent event) {
        for (int i = 0; i < adapter.getItemCount(); i++) {
            EpisodeItemViewHolder holder = (EpisodeItemViewHolder)
                    viewBinding.recyclerView.findViewHolderForAdapterPosition(i);
            if (holder != null && holder.isPlayingItem()) {
                holder.notifyPlaybackPositionUpdated(event);
                break;
            }
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onQueueChanged(QueueEvent event) {
        updateUi();
    }

    @Override
    public void onStartSelectMode() {
        viewBinding.floatingSelectMenu.setVisibility(View.VISIBLE);
        swipeActions.detach();
        updateRecyclerPadding();
        updateToolbar();
    }

    @Override
    public void onEndSelectMode() {
        viewBinding.floatingSelectMenu.setVisibility(View.GONE);
        updateRecyclerPadding();
        swipeActions.attachTo(viewBinding.recyclerView);
    }

    private void updateUi() {
        loadItems();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPlayerStatusChanged(PlayerStatusEvent event) {
        updateUi();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onFeedListChanged(FeedListUpdateEvent event) {
        if (feed != null && event.contains(feed)) {
            updateUi();
        }
    }

    @Subscribe(sticky = true, threadMode = ThreadMode.MAIN)
    public void onEventMainThread(FeedUpdateRunningEvent event) {
        nextPageLoader.setLoadingState(event.isFeedUpdateRunning);
        if (!event.isFeedUpdateRunning) {
            nextPageLoader.getRoot().setVisibility(View.GONE);
        }
        viewBinding.swipeRefresh.setRefreshing(false);
        boolean ended = refreshRunning && !event.isFeedUpdateRunning;
        refreshRunning = event.isFeedUpdateRunning;
        showRefreshing();
        if (ended) {
            loadItems(); // the new "refreshed" time
        }
    }

    private boolean refreshRunning;
    private boolean quietRunning;

    /**
     * 1.0.17: a followed podcast's page has a refresh line under the title: the turning hourglass and
     * "refreshing…" while it's checked (opening the page, or a refresh asked for), then "refreshed 5:45 pm"
     * ("refreshed Sun 9:10 pm", "refreshed 30 Nov" when older). Not on Yonder's own shows or folders.
     */
    private void showRefreshing() {
        if (viewBinding == null) {
            return;
        }
        boolean followed = feed != null && !feed.isAppManaged() && !feed.isLocalFeed()
                && feed.getState() == Feed.STATE_SUBSCRIBED;
        boolean running = refreshRunning || quietRunning;
        String text = !followed ? "" : running ? getString(R.string.tend_updating)
                : feed.getLastRefreshAttempt() > 0
                ? getString(R.string.show_refreshed, refreshedWhen(feed.getLastRefreshAttempt())) : "";
        viewBinding.header.refreshingRow.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        viewBinding.header.refreshingIcon.setVisibility(running ? View.VISIBLE : View.GONE);
        viewBinding.header.refreshingText.setText(text);
    }

    private String refreshedWhen(long millis) {
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(millis);
        Calendar today = Calendar.getInstance();
        if (then.get(Calendar.YEAR) == today.get(Calendar.YEAR)
                && then.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)) {
            return ScheduleText.time(requireContext(), millis);
        }
        if (System.currentTimeMillis() - millis < 6L * 24 * 60 * 60 * 1000) {
            return ScheduleText.shortDay(then.get(Calendar.DAY_OF_WEEK)) + " "
                    + ScheduleText.time(requireContext(), millis);
        }
        return new SimpleDateFormat("d MMM", Locale.getDefault()).format(new Date(millis));
    }

    private void watchQuietRefresh() {
        WorkManager.getInstance(requireContext())
                .getWorkInfosForUniqueWorkLiveData(FeedUpdateManagerImpl.quietWorkName(feed.getId()))
                .observe(getViewLifecycleOwner(), infos -> {
                    boolean running = false;
                    for (WorkInfo info : infos) {
                        running |= !info.getState().isFinished();
                    }
                    boolean ended = quietRunning && !running;
                    quietRunning = running;
                    showRefreshing();
                    if (ended) {
                        loadItems(); // new episodes and the new "refreshed" time
                    }
                });
    }

    private boolean compactHeader;

    /**
     * 1.0.17: a recorded show's page fits its header and at least the first recording on a small phone
     * (360 x 640 dp): an 88 dp cover (was 124), the title at most 2 lines and the times 1 line beside it, and
     * tighter spacing between the lines under it. The block has no fixed height on any show page (see the layout).
     */
    private void compactRecordingHeader() {
        if (compactHeader) {
            return;
        }
        compactHeader = true;
        float density = getResources().getDisplayMetrics().density;
        View cover = viewBinding.header.coverHolder;
        ViewGroup.LayoutParams coverParams = cover.getLayoutParams();
        coverParams.width = (int) (88 * density);
        coverParams.height = (int) (88 * density);
        cover.setLayoutParams(coverParams);
        View spacer = viewBinding.header.buttonContainer.getChildAt(0);
        ViewGroup.LayoutParams spacerParams = spacer.getLayoutParams();
        spacerParams.width = (int) (112 * density);
        spacer.setLayoutParams(spacerParams);
        viewBinding.header.txtvTitle.setMaxLines(2);
        viewBinding.header.txtvAuthor.setMaxLines(1);
        tighten(viewBinding.header.recordingLiveLine, 4, 0, density);
        tighten(viewBinding.header.smartplayIncludedIn, 2, 2, density);
        tighten(viewBinding.header.recordingInfo, 2, 2, density);
    }

    private static void tighten(View view, int topDp, int bottomDp, float density) {
        view.setPadding(view.getPaddingLeft(), (int) (topDp * density), view.getPaddingRight(),
                (int) (bottomDp * density));
    }

    private void refreshHeaderView() {
        if (viewBinding == null || feed == null) {
            Log.e(TAG, "Unable to refresh header view");
            return;
        }
        loadFeedImage();
        if (Recordings.isRecordingsFeed(feed)) {
            compactRecordingHeader();
        }
        showRefreshing();
        boolean locked = FolderAccess.isLost(requireContext(), feed);
        viewBinding.header.folderNeedsPermission.setVisibility(locked ? View.VISIBLE : View.GONE);
        viewBinding.header.folderReconnect.setVisibility(locked ? View.VISIBLE : View.GONE);
        if (feed.hasLastUpdateFailed() && !locked) {
            viewBinding.header.txtvFailure.setVisibility(View.VISIBLE);
        } else {
            viewBinding.header.txtvFailure.setVisibility(View.GONE);
        }
        // Yonder's own shows (recordings, added files, radio) turn updates off on purpose.
        if (!feed.isAppManaged() && ((!feed.getPreferences().getKeepUpdated()
                && feed.getState() != Feed.STATE_NOT_SUBSCRIBED) || feed.getState() == Feed.STATE_ARCHIVED)) {
            viewBinding.header.txtvUpdatesDisabled.setText(R.string.updates_disabled_label);
            viewBinding.header.txtvUpdatesDisabled.setVisibility(View.VISIBLE);
        } else {
            viewBinding.header.txtvUpdatesDisabled.setVisibility(View.GONE);
        }
        viewBinding.header.txtvTitle.setText(feed.getTitle());
        viewBinding.header.txtvAuthor.setText(feed.getAuthor());
        refreshSmartPlayInfo();
        viewBinding.header.descriptionContainer.setVisibility(View.GONE);
        if (feed.getState() == Feed.STATE_NOT_SUBSCRIBED) {
            viewBinding.header.descriptionContainer.setVisibility(View.VISIBLE);
            viewBinding.header.headerDescriptionLabel.setText(HtmlToPlainText.getPlainText(feed.getDescription()));
            viewBinding.header.subscribeNagLabel.setVisibility(
                    feed.hasInteractedWithEpisode() ? View.VISIBLE : View.GONE);
        } else if (feed.getItemFilter() != null) {
            FeedItemFilter filter = feed.getItemFilter();
            if (filter.getValues().length > 0) {
                viewBinding.header.txtvInformation.setText(R.string.filtered_label);
                viewBinding.header.txtvInformation.setOnClickListener(l ->
                        FeedItemFilterDialog.newInstance(feed).show(getChildFragmentManager(), null));
                viewBinding.header.txtvInformation.setVisibility(View.VISIBLE);
            } else {
                viewBinding.header.txtvInformation.setVisibility(View.GONE);
            }
        } else {
            viewBinding.header.txtvInformation.setVisibility(View.GONE);
        }
        boolean isNotSubscribed = feed.getState() == Feed.STATE_NOT_SUBSCRIBED;
        boolean isArchived = feed.getState() == Feed.STATE_ARCHIVED;
        boolean showSettingsButtons = !isNotSubscribed && !isArchived;
        viewBinding.header.butShowInfo.setVisibility(!isNotSubscribed ? View.VISIBLE : View.GONE);
        viewBinding.header.butFilter.setVisibility(showSettingsButtons ? View.VISIBLE : View.GONE);
        viewBinding.header.butShowSettings.setVisibility(showSettingsButtons ? View.VISIBLE : View.GONE);
        viewBinding.header.butSubscribe.setVisibility(isNotSubscribed ? View.VISIBLE : View.GONE);
        viewBinding.header.butRestore.setVisibility(isArchived ? View.VISIBLE : View.GONE);

        if (isNotSubscribed && feed.getLastRefreshAttempt() < System.currentTimeMillis() - 1000L * 3600 * 24) {
            FeedUpdateManager.getInstance().runOnce(getContext(), feed, true);
        }
    }

    /**
     * The category and download box for a show just followed from its preview page. 1.0.27: only Zennor's main
     * screen asks. The preview (opened by a shared link) is closing by then, and it used the question up before
     * the show's own page could ask, so the show landed in Uncategorised.
     */
    private void askCategory() {
        if (!(getActivity() instanceof MainActivity) || !isAdded() || isStateSaved()
                || feed.getState() != Feed.STATE_SUBSCRIBED
                || !CategoryPrompt.consume(requireContext(), feed.getId())) {
            return;
        }
        // Following turns refreshing on a moment after the show is marked followed. This copy may have been read in
        // between, and the box saves it back.
        feed.getPreferences().setKeepUpdated(true);
        TagSettingsDialog.newInstanceForNewShows(Collections.singletonList(feed.getPreferences()), null,
                !CategoryPrompt.wasImported(requireContext()), true)
                .show(getChildFragmentManager(), TagSettingsDialog.TAG);
    }

    private void refreshSmartPlayInfo() {
        if (feed.getState() != Feed.STATE_SUBSCRIBED) {
            viewBinding.header.smartplayCategoryChips.setVisibility(View.GONE);
            viewBinding.header.smartplayIncludedIn.setVisibility(View.GONE);
            viewBinding.header.bookPanel.setVisibility(View.GONE);
            isBook = false;
            return;
        }
        BookPanel.bind(requireContext(), viewBinding.header, feed, book -> {
            isBook = book;
            if (viewBinding != null) {
                updateToolbar();
            }
        });
        CategoryChips.fill(viewBinding.header.smartplayCategoryChips, CategoryChips.categoriesOf(feed));
        askCategory();
        final Feed shownFeed = feed;
        final Context appContext = requireContext().getApplicationContext();
        Observable.fromCallable(() -> SmartPlayCoverage.describe(appContext, shownFeed))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(text -> {
                    if (viewBinding != null) {
                        viewBinding.header.smartplayIncludedIn.setText(text);
                        viewBinding.header.smartplayIncludedIn.setVisibility(View.VISIBLE);
                    }
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
        Observable.fromCallable(() -> {
            RecordingStore.Show show = Recordings.isRecordingsFeed(shownFeed)
                    ? RecordingStore.getInstance(appContext).showForFeed(shownFeed.getId()) : null;
            List<RecordingStore.Pending> waiting = show != null
                    ? Recordings.waitingFor(appContext, show.id) : new ArrayList<>();
            recordingInfo = Recordings.isRecordingsFeed(shownFeed) ? Recordings.pageInfo(appContext, show) : "";
            recordingStopped = show != null && show.stopped;
            recordingCutShort = Recordings.cutShortRow(appContext, show);
            recordingLiveLine = Recordings.liveLine(appContext, show);
            recordingAlarmsOff = Recordings.alarmsOff(appContext, show);
            FeedItem station = show != null ? DBReader.getFeedItem(show.stationItemId) : null;
            recordingStationName = station != null ? station.getTitle() : null;
            recordingShowId = show != null ? show.id : -1;
            return waiting.isEmpty() ? -1L : waiting.get(0).id;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(pendingId -> {
                    if (viewBinding != null) {
                        updateToolbar();
                        String liveLine = recordingLiveLine;
                        viewBinding.header.recordingLiveLine.setText(liveLine);
                        viewBinding.header.recordingLiveLine.setVisibility(liveLine != null ? View.VISIBLE
                                : View.GONE);
                        String stationName = recordingStationName;
                        long showId = recordingShowId;
                        boolean other = liveLine != null && stationName != null && showId >= 0;
                        viewBinding.header.recordingOtherStreams.setVisibility(other ? View.VISIBLE : View.GONE);
                        viewBinding.header.recordingOtherStreams.setOnClickListener(other
                                ? v -> TendRows.open(this, RadioSearchFragment.toMoveShow(stationName, showId))
                                : null);
                        viewBinding.header.recordingAlarmsOff.setVisibility(recordingAlarmsOff ? View.VISIBLE
                                : View.GONE);
                        viewBinding.header.recordingAlarmsOff.setOnClickListener(recordingAlarmsOff
                                ? v -> Recordings.openExactAlarmSettings(requireContext()) : null);
                        viewBinding.header.recordingInfo.setText(recordingInfo);
                        viewBinding.header.recordingInfo.setVisibility(recordingInfo.isEmpty() ? View.GONE
                                : View.VISIBLE);
                        // A cut-short part whose rest is recording now: listed at once, not playable yet.
                        String[] cutShort = recordingCutShort;
                        viewBinding.header.recordingCutShort.setVisibility(cutShort != null ? View.VISIBLE
                                : View.GONE);
                        if (cutShort != null) {
                            viewBinding.header.recordingCutShortTitle.setText(cutShort[0]);
                            viewBinding.header.recordingCutShortLine.setText(cutShort[1]);
                        }
                        viewBinding.header.recordingListenNow.setVisibility(pendingId >= 0 ? View.VISIBLE : View.GONE);
                        viewBinding.header.recordingListenNow.setOnClickListener(v -> {
                            v.setVisibility(View.GONE);
                            RadioSurface.listenNow(appContext, pendingId);
                        });
                    }
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private void setupHeaderView() {
        // https://github.com/bumptech/glide/issues/529
        viewBinding.imgvBackground.setColorFilter(new LightingColorFilter(0xff666666, 0x000000));
        viewBinding.header.butShowInfo.setOnClickListener(v -> showFeedInfo());
        viewBinding.header.imgvCover.setOnClickListener(v -> showFeedInfo());
        viewBinding.header.headerDescriptionLabel.setOnClickListener(v -> showFeedInfo());
        viewBinding.header.butSubscribe.setOnClickListener(view -> {
            if (feed == null) {
                return;
            }
            CategoryPrompt.request(getContext(), feed.getId());
            NewShows.followed(getContext(), feed.getId());
            DBWriter.setFeedState(getContext(), feed, Feed.STATE_SUBSCRIBED);
            MainActivityStarter mainActivityStarter = new MainActivityStarter(getContext());
            mainActivityStarter.withOpenFeed(feed.getId());
            getActivity().finish();
            startActivity(mainActivityStarter.getIntent());
        });
        viewBinding.header.butRestore.setOnClickListener(v -> {
            if (feed == null) {
                return;
            }
            DBWriter.setFeedState(getContext(), feed, Feed.STATE_SUBSCRIBED);
        });
        viewBinding.header.butShowSettings.setOnClickListener(v -> {
            if (feed == null) {
                return;
            }
            ((MainActivity) getActivity()).loadChildFragment(FeedSettingsFragment.newInstance(feed));
        });
        viewBinding.header.butFilter.setOnClickListener(v -> {
            if (feed == null) {
                return;
            }
            FeedItemFilterDialog.newInstance(feed).show(getChildFragmentManager(), null);
        });
        viewBinding.header.txtvFailure.setOnClickListener(v -> showErrorDetails());
        viewBinding.header.folderReconnect.setOnClickListener(v -> {
            if (feed != null && getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).reconnectFolder(feed);
            }
        });
        viewBinding.header.txtvAuthor.setOnLongClickListener(view -> {
            ClipboardUtils.copyText(viewBinding.header.txtvAuthor);
            return true;
        });
        viewBinding.header.txtvTitle.setOnLongClickListener(view -> {
            ClipboardUtils.copyText(viewBinding.header.txtvTitle);
            return true;
        });
    }

    private void showErrorDetails() {
        Maybe.fromCallable(
                () -> {
                    List<DownloadResult> feedDownloadLog = DBReader.getFeedDownloadLog(feedID, 1);
                    if (feedDownloadLog.isEmpty() || feedDownloadLog.get(0).isSuccessful()) {
                        return null;
                    }
                    return feedDownloadLog.get(0);
                })
                .subscribeOn(Schedulers.computation())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                    downloadStatus -> DownloadLogDetailsDialog.newInstance(downloadStatus, false)
                            .show(getChildFragmentManager(), DownloadLogDetailsDialog.TAG),
                    error -> error.printStackTrace(),
                    () -> new DownloadLogFragment().show(getChildFragmentManager(), DownloadLogFragment.TAG));
    }

    private void showFeedInfo() {
        if (feed == null) {
            return;
        }
        FeedInfoFragment fragment = FeedInfoFragment.newInstance(feed);
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).loadChildFragment(fragment);
        } else {
            getActivity().getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.fragmentContainer, fragment, "Info")
                    .addToBackStack("Info")
                    .commitAllowingStateLoss();
        }
    }

    private void loadFeedImage() {
        Glide.with(this)
                .load(feed.getImageUrl())
                .apply(new RequestOptions()
                    .placeholder(R.color.image_readability_tint)
                    .error(R.color.image_readability_tint)
                    .transform(new FastBlurTransformation())
                    .dontAnimate())
                .into(viewBinding.imgvBackground);

        Glide.with(this)
                .load(feed.getImageUrl())
                .apply(new RequestOptions()
                    .placeholder(R.color.light_gray)
                    .error(R.color.light_gray)
                    .fitCenter()
                    .dontAnimate())
                .into(viewBinding.header.imgvCover);
    }

    private void loadItems() {
        if (disposable != null) {
            disposable.dispose();
        }
        final Context appContext = getContext() != null ? getContext().getApplicationContext() : null;
        disposable = Observable.fromCallable(
                () -> {
                    RecordingGaps.warm(appContext); // 1.0.16: recordings' statuses, read once, off the main thread
                    feed = DBReader.getFeed(feedID, true, 0, page * EPISODES_PER_PAGE);
                    int count = DBReader.getFeedEpisodeCount(feed.getId(), feed.getItemFilter());
                    return new Pair<>(feed, count);
                })
                .subscribeOn(Schedulers.computation())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                    result -> {
                        hasMoreItems = !(page == 1 && feed.getItems().size() < EPISODES_PER_PAGE);
                        swipeActions.setFilter(feed.getItemFilter());
                        refreshHeaderView();
                        viewBinding.progressBar.setVisibility(View.GONE);
                        adapter.setDummyViews(0);
                        adapter.updateItems(feed.getItems());
                        adapter.setTotalNumberOfItems(result.second);
                        updateToolbar();
                        viewBinding.recyclerView.restoreScrollPosition(scrollPosition);
                        scrollPosition = null;
                        if (!localFolderRefreshed && feed.isLocalFeed() && !LocalFolders.isAddedFiles(feed)) {
                            localFolderRefreshed = true;
                            if (!FolderAccess.isLost(requireContext(), feed)) {
                                FeedUpdateManager.getInstance().runOnce(getContext(), feed);
                            }
                        }
                        if (!staleChecked) {
                            staleChecked = true; // 1.0.17: once per opening, checked quietly, never downloads
                            ShowActions.refreshIfStale(requireContext(), feed);
                            watchQuietRefresh();
                        }
                    }, error -> {
                        feed = null;
                        refreshHeaderView();
                        adapter.setDummyViews(0);
                        adapter.updateItems(Collections.emptyList());
                        updateToolbar();
                        Log.e(TAG, Log.getStackTraceString(error));
                    });
    }

    private void loadMoreItems() {
        if (disposable != null) {
            disposable.dispose();
        }
        isLoadingMore = true;
        adapter.setDummyViews(1);
        adapter.notifyItemInserted(adapter.getItemCount() - 1);
        disposable = Observable.fromCallable(() -> loadMoreData(page))
                .subscribeOn(Schedulers.computation())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                        items -> {
                            if (items.size() < EPISODES_PER_PAGE) {
                                hasMoreItems = false;
                            }
                            feed.getItems().addAll(items);
                            adapter.setDummyViews(0);
                            adapter.updateItems(feed.getItems());
                            if (adapter.shouldSelectLazyLoadedItems()) {
                                adapter.setSelected(feed.getItems().size() - items.size(),
                                        feed.getItems().size(), true);
                            }
                        }, error -> {
                            adapter.setDummyViews(0);
                            adapter.updateItems(Collections.emptyList());
                            Log.e(TAG, Log.getStackTraceString(error));
                        }, () -> {
                            // Make sure to not always load 2 pages at once
                            viewBinding.recyclerView.post(() -> isLoadingMore = false);
                        });
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onKeyUp(KeyEvent event) {
        if (!isAdded() || !isVisible() || !isMenuVisible()) {
            return;
        }
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_T:
                viewBinding.recyclerView.smoothScrollToPosition(0);
                break;
            case KeyEvent.KEYCODE_B:
                viewBinding.recyclerView.smoothScrollToPosition(adapter.getItemCount() - 1);
                break;
            default:
                break;
        }
    }

    private class FeedItemListAdapter extends EpisodeItemListAdapter {
        public FeedItemListAdapter(FragmentActivity mainActivity) {
            super(mainActivity);
        }

        @Override
        protected void beforeBindViewHolder(EpisodeItemViewHolder holder, int pos) {
            holder.coverHolder.setVisibility(View.GONE); // Load it ourselves
        }

        @Override
        protected void afterBindViewHolder(EpisodeItemViewHolder holder, int pos) {
            holder.coverHolder.setVisibility(View.VISIBLE);
            new CoverLoader()
                    .withUri(holder.getFeedItem().getImageLocation()) // Ignore "Show episode cover" setting
                    .withFallbackUri(holder.getFeedItem().getFeed().getImageUrl())
                    .withPlaceholderView(holder.placeholder)
                    .withCoverView(holder.cover)
                    .load();
            if (feed.getState() != Feed.STATE_SUBSCRIBED) {
                holder.secondaryActionButton.setVisibility(View.GONE);
            }
        }

        @Override
        public void onCreateContextMenu(ContextMenu menu, View v, ContextMenu.ContextMenuInfo menuInfo) {
            super.onCreateContextMenu(menu, v, menuInfo);
            if (!inActionMode() && feed.getState() != Feed.STATE_NOT_SUBSCRIBED) {
                menu.findItem(R.id.multi_select).setVisible(true);
            }
            MenuItemUtils.setOnClickListeners(menu, FeedItemlistFragment.this::onContextItemSelected);
        }

        @Override
        protected void onSelectedItemsUpdated() {
            super.onSelectedItemsUpdated();
            FeedItemMenuHandler.onPrepareMenu(viewBinding.floatingSelectMenu.getMenu(), getSelectedItems());
            viewBinding.floatingSelectMenu.updateItemVisibility();
        }
    }
}
