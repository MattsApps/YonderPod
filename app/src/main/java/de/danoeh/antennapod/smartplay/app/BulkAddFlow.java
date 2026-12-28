package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedPreferences;
import de.danoeh.antennapod.net.download.serviceinterface.FeedUpdateManager;
import de.danoeh.antennapod.smartplay.moving.ShowLinks;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.database.FeedDatabaseWriter;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;
import de.danoeh.antennapod.ui.screen.feed.preferences.TagSettingsDialog;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;

public final class BulkAddFlow {
    private BulkAddFlow() {
    }

    public static void find(Fragment fragment, String text, Runnable onSubscribed) {
        List<String> lines = ShowLinks.lines(text);
        if (lines.isEmpty()) {
            ImportFlow.toast(fragment, fragment.getString(R.string.moving_bulk_empty));
            return;
        }
        AlertDialog working = new MaterialAlertDialogBuilder(ThemeSwitcher.sheetContext(fragment))
                .setMessage(fragment.getResources().getQuantityString(R.plurals.moving_bulk_finding, lines.size(),
                        lines.size()))
                .setCancelable(false)
                .show();
        Single.fromCallable(() -> {
            List<ShowResolver.Match> matches = new ArrayList<>();
            for (String line : lines) {
                matches.add(ShowResolver.resolve(line));
            }
            return matches;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(matches -> {
                    working.dismiss();
                    if (fragment.isAdded()) {
                        confirm(fragment, matches, onSubscribed);
                    }
                }, error -> {
                    working.dismiss();
                    ImportFlow.toast(fragment, fragment.getString(R.string.import_failed, error.getMessage()));
                });
    }

    private static void confirm(Fragment fragment, List<ShowResolver.Match> matches, Runnable onSubscribed) {
        Context context = ThemeSwitcher.sheetContext(fragment); // 1.0.29: the colours of the world it's opened in
        List<ShowResolver.Match> found = new ArrayList<>();
        List<String> spotifyOnly = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        boolean episodeLink = false;
        for (ShowResolver.Match match : matches) {
            if (match.found()) {
                found.add(match);
            } else if (match.spotifyOnly) {
                spotifyOnly.add(match.title);
            } else if (match.episodeOnly) {
                episodeLink = true;
            } else {
                missing.add(match.input);
            }
        }
        String notes = notes(context, spotifyOnly, missing, episodeLink);
        if (found.isEmpty()) {
            new MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.moving_bulk_none)
                    .setMessage(notes)
                    .setPositiveButton(R.string.yonder_button_ok, null)
                    .show();
            return;
        }
        String[] labels = new String[found.size()];
        boolean[] checked = new boolean[found.size()];
        for (int i = 0; i < found.size(); i++) {
            ShowResolver.Match match = found.get(i);
            String label = match.author.isEmpty() ? match.title
                    : context.getString(R.string.moving_bulk_by, match.title, match.author);
            labels[i] = match.closest ? context.getString(R.string.moving_bulk_closest, label, match.input) : label;
            checked[i] = true;
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.moving_bulk_confirm)
                .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(R.string.moving_bulk_subscribe, (dialog, which) -> {
                    List<ShowResolver.Match> chosen = new ArrayList<>();
                    for (int i = 0; i < found.size(); i++) {
                        if (checked[i]) {
                            chosen.add(found.get(i));
                        }
                    }
                    subscribe(fragment, chosen, notes, onSubscribed);
                })
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .show();
    }

    private static String notes(Context context, List<String> spotifyOnly, List<String> missing,
                                boolean episodeLink) {
        List<String> parts = new ArrayList<>();
        if (!spotifyOnly.isEmpty()) {
            parts.add(context.getString(R.string.moving_bulk_spotify_only,
                    TextUtils.join(context.getString(R.string.list_separator), spotifyOnly)));
        }
        if (episodeLink) {
            parts.add(context.getString(R.string.moving_spotify_episode));
        }
        if (!missing.isEmpty()) {
            parts.add(context.getString(R.string.moving_bulk_missing,
                    TextUtils.join(context.getString(R.string.list_separator), missing)));
        }
        return TextUtils.join("\n\n", parts);
    }

    private static void subscribe(Fragment fragment, List<ShowResolver.Match> chosen, String notes,
                                  Runnable onSubscribed) {
        Context app = fragment.requireContext().getApplicationContext();
        Single.fromCallable(() -> {
            ArrayList<FeedPreferences> followed = new ArrayList<>();
            for (ShowResolver.Match match : chosen) {
                FeedPreferences preferences = follow(app, match);
                if (preferences != null) {
                    followed.add(preferences);
                }
            }
            FeedUpdateManager.getInstance().runOnce(app);
            return followed;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(followed -> {
                    onSubscribed.run();
                    if (!fragment.isAdded()) {
                        return;
                    }
                    String done = fragment.getResources().getQuantityString(R.plurals.moving_bulk_done,
                            chosen.size(), chosen.size());
                    if (notes.isEmpty() && !followed.isEmpty()) {
                        ImportFlow.toast(fragment, done);
                        askCategory(fragment, followed);
                        return;
                    }
                    new MaterialAlertDialogBuilder(ThemeSwitcher.sheetContext(fragment))
                            .setTitle(done)
                            .setMessage(notes.isEmpty() ? null : notes)
                            .setPositiveButton(R.string.yonder_button_ok, null)
                            .setOnDismissListener(dialog -> askCategory(fragment, followed))
                            .show();
                }, error -> ImportFlow.toast(fragment,
                        fragment.getString(R.string.import_failed, error.getMessage())));
    }

    /** Follows one show. Null if it was followed already: its categories and downloads are left alone. */
    @Nullable
    private static FeedPreferences follow(Context app, ShowResolver.Match match) throws Exception {
        Feed known = null;
        for (Feed feed : DBReader.getFeedList()) {
            if (match.feedUrl.equals(feed.getDownloadUrl())) {
                known = feed;
            }
        }
        if (known != null && known.getState() == Feed.STATE_SUBSCRIBED) {
            return null;
        }
        if (known != null) {
            DBWriter.setFeedState(app, known, Feed.STATE_SUBSCRIBED).get();
        } else {
            Feed feed = new Feed(match.feedUrl, null, match.title);
            feed.setItems(Collections.emptyList());
            known = FeedDatabaseWriter.updateFeed(app, feed, false);
        }
        Feed saved = DBReader.getFeed(known.getId(), false, 0, 0);
        if (saved == null) {
            return null;
        }
        saved.getPreferences().setKeepUpdated(true);
        return saved.getPreferences();
    }

    /** 1.0.27: one category and download box for the whole batch. */
    private static void askCategory(Fragment fragment, List<FeedPreferences> followed) {
        if (!followed.isEmpty() && fragment.isAdded() && !fragment.isStateSaved()) {
            TagSettingsDialog.newInstanceForNewSubscription(followed)
                    .show(fragment.getChildFragmentManager(), TagSettingsDialog.TAG);
        }
    }
}
