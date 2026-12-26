package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.widget.Toast;

import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedPreferences;
import de.danoeh.antennapod.smartplay.CategoryEdits;
import de.danoeh.antennapod.smartplay.SmartPlayDefinition;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.ui.common.databinding.EditTextDialogBinding;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * 1.0.26: Rename and Delete category, on the long press of a category in Podcasts Tend. A category's name is kept on
 * each show, as the key of its refresh setting, and in Smart Plays (a rule, a rule's "Except", "Never include" and
 * the editor's unsaved drafts); both carry through all of them. Neither ever deletes a show.
 */
final class CategoryActions {
    private static final String TAG = "CategoryActions";

    private CategoryActions() {
    }

    /** Zennor recognises books by this category, so it can't be renamed, deleted or taken as a new name. */
    static boolean isReserved(String category) {
        return Books.CATEGORY.equalsIgnoreCase(category) || "Audiobook".equalsIgnoreCase(category)
                || FeedPreferences.TAG_ROOT.equals(category) || FeedPreferences.TAG_UNTAGGED.equals(category);
    }

    static void rename(Fragment fragment, String category, Runnable done) {
        Context context = fragment.requireContext();
        EditTextDialogBinding binding = EditTextDialogBinding.inflate(LayoutInflater.from(context));
        binding.textInput.setSingleLine(true);
        binding.textInput.setText(category);
        binding.textInput.setSelection(category.length());
        new MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.category_rename_title, category))
                .setView(binding.getRoot())
                .setPositiveButton(R.string.yonder_button_save, (dialog, which) -> {
                    String name = binding.textInput.getText() != null
                            ? binding.textInput.getText().toString().trim() : "";
                    if (name.isEmpty() || name.equals(category)) {
                        return;
                    }
                    if (isReserved(name)) {
                        Toast.makeText(context, R.string.category_name_reserved, Toast.LENGTH_LONG).show();
                        return;
                    }
                    checkName(fragment, category, name, done);
                })
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .show();
    }

    /** A name already in use (any capitals) isn't taken: two categories never share a name (Matt, 23 Dec). */
    private static void checkName(Fragment fragment, String category, String name, Runnable done) {
        Context app = fragment.requireContext().getApplicationContext();
        Disposable ignored = Single.fromCallable(() -> {
            for (String existing : UpdateScheduler.getCategories()) {
                if (existing.equalsIgnoreCase(name) && !existing.equalsIgnoreCase(category)) {
                    return existing;
                }
            }
            return "";
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(existing -> {
                    if (!fragment.isAdded()) {
                        return;
                    }
                    if (!existing.isEmpty()) {
                        Toast.makeText(app, app.getString(R.string.category_name_taken, existing),
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    run(fragment, () -> renameEverywhere(app, category, name), done);
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    static void delete(Fragment fragment, String category, Runnable done) {
        Context context = fragment.requireContext();
        Context app = context.getApplicationContext();
        Disposable ignored = Single.fromCallable(() -> warnings(app, category))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(message -> {
                    if (!fragment.isAdded()) {
                        return;
                    }
                    new MaterialAlertDialogBuilder(fragment.requireContext())
                            .setTitle(app.getString(R.string.category_delete_title, category))
                            .setMessage(message)
                            .setPositiveButton(R.string.yonder_button_delete, (dialog, which) ->
                                    run(fragment, () -> deleteEverywhere(app, category), done))
                            .setNegativeButton(R.string.yonder_button_cancel, null)
                            .show();
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private static String warnings(Context context, String category) {
        List<String> lines = new ArrayList<>();
        List<SmartPlayStore.StoredSmartPlay> all = SmartPlayStore.getInstance(context).getAll();
        int left = AutoSmartPlays.visible(context, all).size();
        for (SmartPlayStore.StoredSmartPlay stored : all) {
            SmartPlayDefinition definition = stored.getDefinition();
            String name = definition.getName();
            int rules = CategoryEdits.rulesUsing(definition, category);
            if (rules > 0 && CategoryEdits.isEmpty(CategoryEdits.delete(definition, category))) {
                lines.add(context.getString(R.string.category_delete_smart_play, category, name));
                left--;
                if (left == 0) {
                    lines.add(context.getString(R.string.category_delete_last_smart_play));
                }
                continue;
            }
            if (rules > 0) {
                lines.add(context.getResources().getQuantityString(R.plurals.category_delete_rules, rules,
                        category, name));
            }
            if (CategoryEdits.leavesOut(definition, category)) {
                lines.add(context.getString(R.string.category_delete_never, category, name));
            }
        }
        lines.add(context.getString(R.string.category_delete_refresh));
        return TextUtils.join("\n\n", lines);
    }

    private interface Change {
        void run() throws Exception;
    }

    private static void run(Fragment fragment, Change change, Runnable done) {
        Context app = fragment.requireContext().getApplicationContext();
        Disposable ignored = Completable.fromAction(change::run)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(done::run, error -> {
                    Log.e(TAG, Log.getStackTraceString(error));
                    Toast.makeText(app, R.string.category_change_failed, Toast.LENGTH_LONG).show();
                    done.run();
                });
    }

    private static void renameEverywhere(Context context, String from, String to) throws Exception {
        SmartPlayStore store = SmartPlayStore.getInstance(context);
        for (SmartPlayStore.StoredSmartPlay stored : store.getAll()) {
            if (CategoryEdits.mentions(stored.getDefinition(), from)) {
                store.update(stored.getId(), CategoryEdits.rename(stored.getDefinition(), from, to));
            }
        }
        editDrafts(context, draft -> CategoryEdits.rename(draft, from, to));
        int shows = editShows(from, to);
        UpdateScheduler.renameCategory(context, from, to);
        SmartPlayQueueManager.getInstance().onSmartPlaysChanged();
        Log.d(TAG, "Renamed a category, " + shows + " show(s)");
    }

    private static void deleteEverywhere(Context context, String category) throws Exception {
        SmartPlayStore store = SmartPlayStore.getInstance(context);
        SmartPlayQueueManager manager = SmartPlayQueueManager.getInstance();
        long active = manager.getActiveId();
        List<Long> gone = new ArrayList<>();
        boolean rebuild = false;
        for (SmartPlayStore.StoredSmartPlay stored : store.getAll()) {
            SmartPlayDefinition definition = stored.getDefinition();
            if (!CategoryEdits.mentions(definition, category)) {
                continue;
            }
            boolean lostRules = CategoryEdits.rulesUsing(definition, category) > 0;
            SmartPlayDefinition left = CategoryEdits.delete(definition, category);
            if (lostRules && CategoryEdits.isEmpty(left)) {
                gone.add(stored.getId());
                store.delete(stored.getId());
                SmartPlayHours.set(context, stored.getId(), null);
            } else {
                store.update(stored.getId(), left);
                rebuild |= lostRules && stored.getId() == active;
            }
        }
        editDrafts(context, draft -> CategoryEdits.delete(draft, category));
        int shows = editShows(category, null);
        UpdateScheduler.forgetUnusedCategories(context);
        UpdateScheduler.reschedule(context);
        for (long id : gone) {
            manager.onSmartPlayDeleted(id);
        }
        if (gone.contains(active)) {
            // The highlight goes to a Smart Play people can see, never a book's hidden one.
            manager.highlight(manager.podcastsId());
        } else {
            manager.onSmartPlaysChanged();
            if (rebuild && !manager.isPaused()) {
                manager.rebuildNow();
            }
        }
        if (!gone.isEmpty()) {
            SmartPlayHours.reschedule(context);
        }
        Log.d(TAG, "Deleted a category, " + shows + " show(s) left it, " + gone.size() + " Smart Play(s) went");
    }

    /** Every show in the category moves to another (or, null, just leaves it). Returns how many. */
    private static int editShows(String from, String to) throws Exception {
        int count = 0;
        for (Feed feed : DBReader.getFeedList()) {
            FeedPreferences preferences = feed.getPreferences();
            if (preferences == null) {
                continue;
            }
            Set<String> leaving = new HashSet<>();
            for (String tag : preferences.getTags()) {
                if (tag.equalsIgnoreCase(from)) {
                    leaving.add(tag);
                }
            }
            if (leaving.isEmpty()) {
                continue;
            }
            preferences.getTags().removeAll(leaving);
            if (to != null) {
                preferences.getTags().add(to);
            }
            DBWriter.setFeedPreferences(preferences).get();
            count++;
        }
        return count;
    }

    private interface DraftEdit {
        SmartPlayDefinition apply(SmartPlayDefinition draft);
    }

    /** Unsaved changes the Smart Play editor keeps, so an old name doesn't come back with them. */
    private static void editDrafts(Context context, DraftEdit edit) {
        SharedPreferences drafts = context.getSharedPreferences(SmartPlayEditorFragment.DRAFT_PREFS,
                Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = drafts.edit();
        for (String key : drafts.getAll().keySet()) {
            if (key.endsWith("_json")) {
                String json = drafts.getString(key, null);
                if (json != null) {
                    editor.putString(key, SmartPlayJson.toJson(edit.apply(SmartPlayJson.fromJson("draft", json))));
                }
            }
        }
        editor.apply();
    }
}
