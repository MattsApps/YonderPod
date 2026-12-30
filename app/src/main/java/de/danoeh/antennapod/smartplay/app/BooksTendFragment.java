package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.TextViewCompat;
import androidx.documentfile.provider.DocumentFile;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.event.FeedListUpdateEvent;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.net.download.serviceinterface.FeedUpdateManager;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.database.FeedDatabaseWriter;
import de.danoeh.antennapod.ui.screen.feed.FeedItemlistFragment;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public class BooksTendFragment extends Fragment {
    private static final String TAG = "BooksTend";

    private final CompositeDisposable disposables = new CompositeDisposable();
    private View root;

    private final ActivityResultLauncher<Uri> addFolder =
            registerForActivityResult(new PickFolder(), this::addFolderResult);

    private static final class BookRow {
        Feed feed;
        String progress;
    }

    private static final class State {
        final List<BookRow> books = new ArrayList<>();
        final List<Feed> folders = new ArrayList<>();
        Feed addedFiles;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        root = TendRows.worldInflater(this, inflater, WorldSurface.BOOKS)
                .inflate(R.layout.tend_fragment, container, false);
        TendRows.setUp(this, root, R.string.world_books, R.string.tend_find_book,
                () -> TendRows.open(this, LibriVoxSearchFragment.newInstance(null)));
        ((TextView) root.findViewById(R.id.tendListLabel)).setText(R.string.tend_folders);
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        TendRows.statusBarForWorld(this, WorldSurface.BOOKS);
        load();
    }

    @Override
    public void onStart() {
        super.onStart();
        EventBus.getDefault().register(this);
    }

    @Override
    public void onStop() {
        super.onStop();
        EventBus.getDefault().unregister(this);
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!hidden) {
            TendRows.statusBarForWorld(this, WorldSurface.BOOKS);
            load();
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onFeedListChanged(FeedListUpdateEvent event) {
        load();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        disposables.clear();
    }

    private void load() {
        Context app = requireContext().getApplicationContext();
        disposables.add(Single.fromCallable(() -> {
            State state = new State();
            Set<Long> books = Books.bookIds(app);
            Map<Long, Long> lastPlayed = Books.lastPlayedPerBook(app, books);
            List<Feed> bookFeeds = new ArrayList<>();
            for (Feed feed : DBReader.getFeedList()) {
                if (feed.getState() != Feed.STATE_SUBSCRIBED) {
                    continue;
                }
                if (books.contains(feed.getId())) {
                    bookFeeds.add(feed);
                } else if (LocalFolders.isAddedFiles(feed)) {
                    Feed full = DBReader.getFeed(feed.getId(), false, 0, 1);
                    if (full != null && full.getItems() != null && !full.getItems().isEmpty()) {
                        state.addedFiles = feed;
                    }
                } else if (feed.isLocalFeed() && !Recordings.isRecordingsFeed(feed)) {
                    state.folders.add(feed);
                }
            }
            Collections.sort(bookFeeds, (a, b) -> Long.compare(value(lastPlayed, b), value(lastPlayed, a)));
            for (Feed feed : bookFeeds) {
                BookRow row = new BookRow();
                row.feed = feed;
                Books.Progress progress = Books.progress(app, feed);
                row.progress = progress.isFinished() || Books.isFinished(app, feed.getId())
                        ? app.getString(R.string.tend_book_finished)
                        : app.getString(R.string.tend_book_progress, Math.max(1, progress.chapter), progress.chapters);
                state.books.add(row);
            }
            return state;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(this::show, error -> Log.e(TAG, Log.getStackTraceString(error))));
    }

    private static long value(Map<Long, Long> map, Feed feed) {
        Long value = map.get(feed.getId());
        return value != null ? value : 0;
    }

    private void show(State state) {
        if (root == null) {
            return;
        }
        LinearLayout list = root.findViewById(R.id.tendList);
        list.removeAllViews();
        TextView add = new TextView(root.getContext());
        TextViewCompat.setTextAppearance(add, R.style.Widget_WildInk_Link);
        add.setBackgroundResource(R.drawable.wildink_block);
        add.setMinHeight(dp(48));
        add.setGravity(Gravity.CENTER_VERTICAL);
        add.setPadding(dp(18), 0, dp(18), 0);
        add.setText(R.string.tend_add_folder);
        add.setOnClickListener(v -> addFolder.launch(null));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(12);
        params.bottomMargin = dp(4);
        list.addView(add, params);
        for (Feed folder : state.folders) {
            View row = TendRows.row(this, list, folder.getTitle(), null, folder.getImageUrl(), "", "",
                    v -> TendRows.open(this, FeedItemlistFragment.newInstance(folder.getId())));
            row.setOnLongClickListener(v -> {
                offerActions(v, folder, false);
                return true;
            });
            list.addView(row);
        }
        if (state.addedFiles != null) {
            Feed added = state.addedFiles;
            View row = TendRows.row(this, list, added.getTitle(), null, added.getImageUrl(), "", "",
                    v -> TendRows.open(this, FeedItemlistFragment.newInstance(added.getId())));
            row.setOnLongClickListener(v -> {
                PopupMenu menu = new PopupMenu(requireContext(), v);
                menu.getMenu().add(R.string.added_files_remove_all);
                menu.setOnMenuItemClickListener(item -> {
                    AddedFiles.confirmRemoveAll(requireContext(), added, this::load);
                    return true;
                });
                menu.show();
                return true;
            });
            list.addView(row);
        }
        LinearLayout extra = root.findViewById(R.id.tendExtra);
        extra.removeAllViews();
        TextView label = new TextView(root.getContext());
        TextViewCompat.setTextAppearance(label, R.style.TextAppearance_WildInk_Label);
        label.setText(R.string.tend_books);
        label.setPadding(0, dp(28), 0, dp(4));
        extra.addView(label);
        for (BookRow book : state.books) {
            View row = TendRows.row(this, extra, book.feed.getDisplayTitle(), book.progress, book.feed.getImageUrl(),
                    "", "", v -> TendRows.open(this, FeedItemlistFragment.newInstance(book.feed.getId())));
            row.setOnLongClickListener(v -> {
                offerActions(v, book.feed, true);
                return true;
            });
            extra.addView(row);
        }
        if (state.books.isEmpty()) {
            TextView empty = new TextView(root.getContext());
            TextViewCompat.setTextAppearance(empty, R.style.TextAppearance_WildInk_Detail);
            empty.setText(R.string.tend_no_books);
            empty.setPadding(0, dp(12), 0, 0);
            extra.addView(empty);
        }
    }

    /**
     * A book's or folder's long press: Refresh first, as a show's long press has it (thread 18, Matt: everything that
     * can be refreshed offers it the same way), then Delete book or Remove folder. Refresh is ShowActions' own.
     */
    private void offerActions(View anchor, Feed feed, boolean book) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        if (!book) {
            menu.getMenu().add(0, 4, 0, FilesOrder.playsAsBook(requireContext(), feed.getId())
                    ? R.string.folder_continue : R.string.folder_play_all);
        }
        menu.getMenu().add(0, 1, 0, R.string.show_menu_refresh);
        menu.getMenu().add(0, 2, 1, book ? R.string.tend_delete_book : R.string.tend_remove_folder);
        if (!book) {
            // 1.0.22: a folder can follow the book rules; it stays here and nothing else about it changes.
            menu.getMenu().add(0, 3, 2, R.string.folder_play_as_book).setCheckable(true)
                    .setChecked(FilesOrder.playsAsBook(requireContext(), feed.getId()));
        }
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) {
                ShowActions.refresh(requireContext(), feed);
            } else if (item.getItemId() == 4 && FolderAccess.isLost(requireContext(), feed)) {
                FolderAccess.ask(requireContext(), feed);
            } else if (item.getItemId() == 4) {
                Context app = requireContext().getApplicationContext();
                Schedulers.io().scheduleDirect(() -> FilesOrder.playAll(app, feed));
            } else if (item.getItemId() == 3) {
                FilesOrder.setPlaysAsBook(requireContext(), feed.getId(),
                        !FilesOrder.playsAsBook(requireContext(), feed.getId()));
            } else {
                confirmDelete(feed, book);
            }
            return true;
        });
        menu.show();
    }

    private void confirmDelete(Feed feed, boolean book) {
        Context app = requireContext().getApplicationContext();
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(book ? R.string.tend_delete_book_question : R.string.tend_remove_folder_question,
                        feed.getDisplayTitle()))
                .setMessage(book ? R.string.tend_delete_book_message : R.string.tend_remove_folder_message)
                .setPositiveButton(book ? R.string.yonder_button_delete_book : R.string.yonder_button_remove_folder,
                        (dialog, which) ->
                        disposables.add(Completable.fromAction(() -> {
                            Books.removeFromSmartPlays(app, feed.getId());
                            DBWriter.deleteFeed(app, feed.getId()).get();
                            HomeShortcuts.showDeleted(app, feed);
                        })
                                .subscribeOn(Schedulers.io())
                                .observeOn(AndroidSchedulers.mainThread())
                                .subscribe(this::load, error -> Log.e(TAG, Log.getStackTraceString(error)))))
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .show();
    }

    private void addFolderResult(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        disposables.add(addFolder(requireContext().getApplicationContext(), uri)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(saved -> load(), error -> Log.e(TAG, Log.getStackTraceString(error))));
    }

    static Single<Feed> addFolder(Context app, Uri uri) {
        return Single.fromCallable(() -> {
            app.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            DocumentFile documentFile = DocumentFile.fromTreeUri(app, uri);
            String title = documentFile != null ? documentFile.getName() : null;
            if (title == null) {
                title = app.getString(R.string.local_folder);
            }
            Feed folder = new Feed(Feed.PREFIX_LOCAL_FOLDER + uri.toString(), null, title);
            folder.setItems(Collections.emptyList());
            folder.setSortOrder(SortOrder.EPISODE_FILENAME_A_Z);
            Feed saved = FeedDatabaseWriter.updateFeed(app, folder, false);
            FeedUpdateManager.getInstance().runOnce(app, saved);
            return saved;
        });
    }

    static final class PickFolder extends ActivityResultContracts.OpenDocumentTree {
        @NonNull
        @Override
        public Intent createIntent(@NonNull Context context, @Nullable Uri input) {
            return super.createIntent(context, input)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        }
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }
}
