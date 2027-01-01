package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.playback.service.PlaybackServiceStarter;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.NextUpPreferences;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public class BooksSurface extends WorldSurface {
    private static final String TAG = "BooksSurface";

    @Nullable
    private Disposable loading;

    private static final class State {
        Feed book;
        Books.Progress progress;
        long totalMillis;
        FeedItem after;
        int afterNumber;
        boolean hasOwnAudio;
        boolean folder;
        FeedItem single;
        /** 1.0.33: it's at a track other than the next unplayed one, so play carries on with that track. */
        boolean again;
    }

    private final ActivityResultLauncher<Uri> addFolder =
            registerForActivityResult(new BooksTendFragment.PickFolder(), this::addFolderResult);

    @Override
    protected int world() {
        return BOOKS;
    }

    @Override
    protected int layout() {
        return R.layout.world_books;
    }

    @Override
    protected void load() {
        Context app = requireContext().getApplicationContext();
        boolean first = isFirstLoad();
        if (loading != null) {
            disposables.remove(loading);
        }
        loading = Observable.<Runnable>create(emitter -> {
            State state = new State();
            // 1.0.33: what's loaded is the last thing played, whatever the times saved so far say. They're written a
            // moment after it starts, so the circle used to stay on the folder before.
            FeedMedia loaded = DBReader.getFeedMedia(PlaybackPreferences.getCurrentlyPlayingFeedMediaId());
            long loadedId = loaded != null && loaded.getItem() != null ? loaded.getId() : -1;
            long loadedFeed = loadedId > 0 ? loaded.getItem().getFeedId() : -1;
            Set<Long> books = Books.bookIds(app);
            Set<Long> folders = new HashSet<>();
            List<Feed> feeds = DBReader.getFeedList();
            for (Feed feed : feeds) {
                if (feed.getState() == Feed.STATE_SUBSCRIBED && feed.isLocalFeed()
                        && !books.contains(feed.getId()) && !Recordings.isRecordingsFeed(feed)
                        && !LocalFolders.isAddedFiles(feed)) {
                    state.hasOwnAudio = true;
                    folders.add(feed.getId());
                }
            }
            Set<Long> candidates = new HashSet<>(books);
            candidates.addAll(folders);
            Map<Long, Long> lastPlayed = Books.lastPlayedPerBook(app, candidates);
            long best = -1;
            for (Feed feed : feeds) {
                boolean folder = folders.contains(feed.getId());
                Long played = lastPlayed.get(feed.getId());
                boolean isLoaded = feed.getId() == loadedFeed;
                long value = isLoaded ? Long.MAX_VALUE : played != null ? played : 0;
                if (state.book != null && value <= best) {
                    continue; // 1.0.30: checked first, so only a folder that would be shown is read again
                }
                if (folder ? Books.progressNow(app, feed, isLoaded ? loadedId : -1).next == null
                        : !books.contains(feed.getId())
                        || (Books.isFinished(app, feed.getId()) && !isLoaded)) {
                    continue;
                }
                state.book = feed;
                state.folder = folder;
                best = value;
            }
            for (Feed feed : feeds) {
                if (feed.getState() != Feed.STATE_SUBSCRIBED || !LocalFolders.isAddedFiles(feed)) {
                    continue;
                }
                for (FeedItem item : DBReader.getFeedItemList(feed, FeedItemFilter.unfiltered(),
                        SortOrder.DATE_NEW_OLD, 0, Integer.MAX_VALUE)) {
                    FeedMedia media = item.getMedia();
                    if (media != null && media.getId() == loadedId) {
                        state.single = item;
                        best = Long.MAX_VALUE;
                    } else if (media != null && !item.isPlayed() && media.getLastPlayedTimeStatistics() > best) {
                        state.single = item;
                        best = media.getLastPlayedTimeStatistics();
                    }
                }
            }
            Log.d(TAG, "Shows " + (state.single != null ? state.single.getTitle()
                    : state.book != null ? state.book.getTitle() : "nothing") + " (loaded " + loadedId + ")");
            if (state.single != null) {
                state.book = null;
                emitter.onNext(() -> show(state, true));
                emitter.onComplete();
                return;
            }
            if (state.book != null) {
                state.progress = Books.progressNow(app, state.book,
                        state.book.getId() == loadedFeed ? loadedId : -1);
                FeedItem usual = Books.progress(app, state.book).next;
                state.again = state.progress.next != null
                        && (usual == null || usual.getId() != state.progress.next.getId());
                if (first) {
                    // 1.0.30: the circle first; how much is left and the "then" line follow.
                    emitter.onNext(() -> show(state, false));
                }
                List<FeedItem> chapters = Books.chaptersInOrder(app, state.book);
                for (int i = 0; i < chapters.size(); i++) {
                    FeedMedia media = chapters.get(i).getMedia();
                    if (media != null) {
                        state.totalMillis += media.getDuration();
                    }
                }
                if (state.progress.next != null) {
                    state.after = FilesOrder.nextIn(chapters, state.progress.next.getId(),
                            !state.folder || FilesOrder.playsAsBook(app, state.book.getId()));
                    state.afterNumber = chapters.indexOf(state.after) + 1;
                }
            }
            emitter.onNext(() -> show(state, true));
            emitter.onComplete();
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(Runnable::run, error -> {
                    Log.e(TAG, Log.getStackTraceString(error));
                    loadFailed();
                });
        disposables.add(loading);
    }

    private void show(State state, boolean complete) {
        if (root == null || (!complete && !isFirstLoad())) {
            return;
        }
        showParts(state, complete);
        if (complete) {
            loaded();
        }
    }

    /** 1.0.31: a play that failed for want of permission, with no screen to say so, is explained here. */
    @Override
    public void onResume() {
        super.onResume();
        FolderAccess.askIfWaiting(requireActivity());
    }

    private void showParts(State state, boolean complete) {
        TextView author = root.findViewById(R.id.worldShow);
        TextView title = root.findViewById(R.id.worldTitle);
        TextView hint = root.findViewById(R.id.worldHint);
        View chapterBox = root.findViewById(R.id.worldChapterBox);
        View progressRow = root.findViewById(R.id.worldProgressRow);
        if (state.single != null) {
            showSingle(state.single, author, title, hint, chapterBox, progressRow);
            return;
        }
        if (state.book == null) {
            author.setVisibility(View.GONE);
            title.setText(R.string.world_books_empty);
            hint.setText(state.hasOwnAudio ? R.string.world_books_folders_hint : R.string.world_books_empty_hint);
            hint.setVisibility(View.VISIBLE);
            chapterBox.setVisibility(View.INVISIBLE);
            progressRow.setVisibility(View.INVISIBLE);
            hideNext();
            offer(null);
            showPlaying(false);
            View.OnClickListener main = state.hasOwnAudio ? v -> openTend() : v -> addFolder.launch(null);
            circleReady(() -> main.onClick(root));
            title.setOnClickListener(main);
            hint.setOnClickListener(main);
            return;
        }
        Feed book = state.book;
        Books.Progress progress = state.progress;
        String bookAuthor = book.getAuthor();
        author.setText(bookAuthor);
        author.setVisibility(bookAuthor == null || bookAuthor.isEmpty() ? View.GONE : View.VISIBLE);
        title.setText(book.getTitle() != null ? book.getDisplayTitle() : "");
        hint.setVisibility(View.GONE);
        chapterBox.setVisibility(View.VISIBLE);
        progressRow.setVisibility(complete ? View.VISIBLE : View.INVISIBLE);
        ((TextView) root.findViewById(R.id.worldChapterLabel))
                .setText(state.folder ? R.string.world_track : R.string.world_chapter);
        ((TextView) root.findViewById(R.id.worldChapter)).setText(String.valueOf(Math.max(1, progress.chapter)));
        ((TextView) root.findViewById(R.id.worldChapters))
                .setText(getString(R.string.world_chapter_of, progress.chapters));
        // Until everything has loaded, the total and the chapter after are still being worked out.
        long totalMillis = complete ? state.totalMillis : 0;
        FeedItem after = complete ? state.after : null;
        float done = totalMillis > 0 ? (float) (totalMillis - progress.millisLeft) / totalMillis : 0;
        WildInkBar bar = root.findViewById(R.id.worldProgress);
        bar.setTickStyle(false);
        bar.setProgress(done);
        ((TextView) root.findViewById(R.id.worldPercent))
                .setText(getString(state.folder ? R.string.world_folder_percent : R.string.world_book_percent,
                        Math.round(done * 100)));
        ((TextView) root.findViewById(R.id.worldTime))
                .setText(getString(R.string.world_left, duration(progress.millisLeft)));
        if (after != null && after.getMedia() != null) {
            showNext(getString(state.folder ? R.string.world_then_track : R.string.world_then_chapter,
                    state.afterNumber,
                    duration(after.getMedia().getDuration())),
                    getString(state.folder ? R.string.world_play_next_track : R.string.world_play_next_chapter,
                            state.afterNumber),
                    () -> playNext(after));
        } else {
            hideNext();
        }
        FeedMedia media = progress.next != null ? progress.next.getMedia() : null;
        offer(media);
        showPlaying(isPlaying(media));
        Context app = requireContext().getApplicationContext();
        circleReady(() -> {
            if (isPlaying(media)) {
                pause();
            } else {
                if (media != null) {
                    showStarting();
                }
                if (state.again) {
                    NextUpPreferences.startWorld(media.getId(), NextUpPreferences.WORLD_FILES);
                    new PlaybackServiceStarter(app, media).callEvenIfRunning(true).start();
                    return;
                }
                disposables.add(Completable.fromAction(() -> Books.listen(app, book))
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(() -> { }, error -> {
                            Log.e(TAG, Log.getStackTraceString(error));
                            clearStarting();
                        }));
            }
        });
        View.OnClickListener open = v -> {
            if (isCurrent(media)) {
                openPlayer();
            }
        };
        title.setOnClickListener(open);
        author.setOnClickListener(open);
    }

    private void playNext(FeedItem item) {
        Context app = requireContext().getApplicationContext();
        showStarting();
        disposables.add(Completable.fromAction(() -> FilesOrder.playNext(app, item))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(() -> { }, error -> {
                    Log.e(TAG, Log.getStackTraceString(error));
                    clearStarting();
                }));
    }

    private void showSingle(FeedItem item, TextView author, TextView title, TextView hint,
                            View chapterBox, View progressRow) {
        FeedMedia media = item.getMedia();
        author.setVisibility(View.GONE);
        title.setText(item.getTitle() != null ? item.getTitle() : "");
        hint.setVisibility(View.GONE);
        chapterBox.setVisibility(View.INVISIBLE);
        progressRow.setVisibility(View.VISIBLE);
        hideNext();
        int duration = media.getDuration();
        int position = Math.min(media.getPosition(), duration);
        float done = duration > 0 ? (float) position / duration : 0;
        WildInkBar bar = root.findViewById(R.id.worldProgress);
        bar.setTickStyle(false);
        bar.setProgress(done);
        ((TextView) root.findViewById(R.id.worldPercent))
                .setText(getString(R.string.world_file_percent, Math.round(done * 100)));
        ((TextView) root.findViewById(R.id.worldTime))
                .setText(getString(R.string.world_left, duration(Math.max(0, duration - position))));
        offer(media);
        showPlaying(isPlaying(media));
        circleReady(() -> {
            if (isPlaying(media)) {
                pause();
            } else {
                showStarting();
                NextUpPreferences.startWorld(media.getId(), NextUpPreferences.WORLD_ADDED_FILES);
                new PlaybackServiceStarter(requireContext().getApplicationContext(), media)
                        .callEvenIfRunning(true)
                        .start();
            }
        });
        title.setOnClickListener(v -> {
            if (isCurrent(media)) {
                openPlayer();
            }
        });
    }

    private void addFolderResult(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        disposables.add(BooksTendFragment.addFolder(requireContext().getApplicationContext(), uri)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(saved -> {
                    load();
                    openTend();
                }, error -> Log.e(TAG, Log.getStackTraceString(error))));
    }
}
