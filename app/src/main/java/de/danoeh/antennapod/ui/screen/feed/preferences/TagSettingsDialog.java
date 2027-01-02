package de.danoeh.antennapod.ui.screen.feed.preferences;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.fragment.app.DialogFragment;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.databinding.EditTagsDialogBinding;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedCounter;
import de.danoeh.antennapod.model.feed.FeedOrder;
import de.danoeh.antennapod.model.feed.FeedPreferences;
import de.danoeh.antennapod.smartplay.app.DownloadSettingsDialog;
import de.danoeh.antennapod.smartplay.app.DownloadSettingsRepository;
import de.danoeh.antennapod.smartplay.app.FollowFlow;
import de.danoeh.antennapod.smartplay.app.NewShows;
import de.danoeh.antennapod.smartplay.app.UpdateScheduler;
import de.danoeh.antennapod.smartplay.download.DownloadMode;
import de.danoeh.antennapod.smartplay.download.NewShowDownloads;
import de.danoeh.antennapod.smartplay.download.ShowDownloadSettings;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.database.NavDrawerData;
import de.danoeh.antennapod.ui.common.Keyboard;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.schedulers.Schedulers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;
import android.view.LayoutInflater;

public class TagSettingsDialog extends DialogFragment {
    public static final String TAG = "TagSettingsDialog";
    private static final String ARG_FEED_PREFERENCES = "feed_preferences";
    private static final String ARG_NEW_SHOWS = "new_shows";
    private static final String ARG_TOPIC = "topic";
    private static final String ARG_STARTS_DOWNLOADS = "starts_downloads";
    private static final String ARG_CAN_SKIP = "can_skip";
    private List<String> displayedTags;
    private EditTagsDialogBinding viewBinding;
    /** Every category: the existing ones, plus any typed here. */
    private List<String> allTags;
    /** Where keepFieldInSight last put the new category, so it only moves when something has changed. */
    private int fieldSeenAt = -1;

    /**
     * 1.0.38: the box for shows just followed: one category for all of them, and how each one downloads.
     *
     * @param topic           fills in the new category, easy to type over. Null leaves it empty.
     * @param startsDownloads their first episodes wait for the box to close. False for an import, which has started.
     * @param canSkip         false needs at least one category, with no Skip (for the welcome tour).
     */
    public static TagSettingsDialog newInstanceForNewShows(List<FeedPreferences> preferencesList,
                                                           @Nullable String topic, boolean startsDownloads,
                                                           boolean canSkip) {
        TagSettingsDialog fragment = newInstance(preferencesList);
        fragment.getArguments().putBoolean(ARG_NEW_SHOWS, true);
        fragment.getArguments().putString(ARG_TOPIC, topic);
        fragment.getArguments().putBoolean(ARG_STARTS_DOWNLOADS, startsDownloads);
        fragment.getArguments().putBoolean(ARG_CAN_SKIP, canSkip);
        return fragment;
    }

    public static TagSettingsDialog newInstance(List<FeedPreferences> preferencesList) {
        TagSettingsDialog fragment = new TagSettingsDialog();
        Bundle args = new Bundle();
        args.putSerializable(ARG_FEED_PREFERENCES, new ArrayList<>(preferencesList));
        fragment.setArguments(args);
        return fragment;
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        ArrayList<FeedPreferences> feedPreferencesList =
                (ArrayList<FeedPreferences>) getArguments().getSerializable(ARG_FEED_PREFERENCES);
        Set<String> commonTags = new HashSet<>(feedPreferencesList.get(0).getTags());

        for (FeedPreferences preference : feedPreferencesList) {
            commonTags.retainAll(preference.getTags());
        }
        displayedTags = new ArrayList<>(commonTags);
        displayedTags.remove(FeedPreferences.TAG_ROOT);
        allTags = new ArrayList<>(displayedTags);

        viewBinding = EditTagsDialogBinding.inflate(LayoutInflater.from(ThemeSwitcher.sheetContext(this)));
        viewBinding.rootFolderCheckbox.setChecked(commonTags.contains(FeedPreferences.TAG_ROOT));
        viewBinding.rootFolderCheckbox.setVisibility(View.GONE);

        viewBinding.newTagTextInput.setEndIconOnClickListener(v -> addTypedTag(true));
        viewBinding.newTagEditText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                addTypedTag(false);
                return true;
            }
            return false;
        });

        showCategories();
        loadTags();
        keepListAboveKeyboard();
        viewBinding.boxScroll.getViewTreeObserver().addOnGlobalLayoutListener(this::keepFieldInSight);

        if (feedPreferencesList.size() > 1) {
            viewBinding.commonTagsInfo.setVisibility(View.VISIBLE);
        }

        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(ThemeSwitcher.sheetContext(this));
        dialog.setView(viewBinding.getRoot());
        boolean newShows = getArguments().getBoolean(ARG_NEW_SHOWS, false);
        boolean canSkip = getArguments().getBoolean(ARG_CAN_SKIP, true);
        if (newShows) {
            viewBinding.commonTagsInfo.setVisibility(View.GONE);
            viewBinding.newShowsText.setVisibility(View.VISIBLE);
            viewBinding.boxScroll.getViewTreeObserver().addOnGlobalLayoutListener(this::showMoreBelow);
            viewBinding.boxScroll.getViewTreeObserver().addOnScrollChangedListener(this::showMoreBelow);
            viewBinding.boxMoreBelow.setOnClickListener(v -> viewBinding.boxScroll.smoothScrollTo(0,
                    viewBinding.boxScroll.getChildAt(0).getHeight()));
            viewBinding.newTagEditText.setSelectAllOnFocus(true);
            viewBinding.newTagEditText.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence text, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence text, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable text) {
                    updateOk();
                }
            });
        }
        dialog.setTitle(!newShows ? R.string.feed_tags_label : feedPreferencesList.size() == 1
                ? R.string.follow_box_title_one : R.string.follow_box_title_many);
        dialog.setPositiveButton(R.string.yonder_button_ok, (d, input) -> {
            String typed = viewBinding.newTagEditText.getText() != null
                    ? viewBinding.newTagEditText.getText().toString().trim() : "";
            if (!TextUtils.isEmpty(typed)) {
                choose(typed);
            }
            updatePreferencesTags(feedPreferencesList, commonTags);
            if (newShows) {
                FollowFlow.keepCategories(feedPreferencesList);
            }
        });
        if (canSkip) {
            dialog.setNegativeButton(newShows ? R.string.smartplay_skip : R.string.cancel_label, null);
        }
        setCancelable(canSkip);
        Dialog created = dialog.create();
        // 1.0.7: tapping outside (often to get rid of the keyboard) mustn't throw the choice away.
        created.setCanceledOnTouchOutside(false);
        return created;
    }

    @Override
    public void onStop() {
        super.onStop();
        NewShows.setOnSerial(null);
    }

    @Override
    public void onDismiss(@NonNull DialogInterface dialog) {
        super.onDismiss(dialog);
        if (getActivity() != null && getArguments().getBoolean(ARG_STARTS_DOWNLOADS, false)) {
            FollowFlow.boxClosed(getActivity(), feedIds());
        }
    }

    private List<Long> feedIds() {
        List<Long> feedIds = new ArrayList<>();
        for (FeedPreferences preferences
                : (ArrayList<FeedPreferences>) getArguments().getSerializable(ARG_FEED_PREFERENCES)) {
            feedIds.add(preferences.getFeedID());
        }
        return feedIds;
    }

    private boolean isKeyboardUp() {
        Rect visible = new Rect();
        viewBinding.boxScroll.getWindowVisibleDisplayFrame(visible);
        int screen = viewBinding.boxScroll.getResources().getDisplayMetrics().heightPixels;
        return screen - visible.bottom > screen * 0.15f;
    }

    /**
     * 1.0.38: with large text, little of the box is left above the keyboard. Whenever that space or the new
     * category's place in it changes, scroll to it. In between, scrolling by hand is left alone.
     */
    private void keepFieldInSight() {
        if (viewBinding == null) {
            return;
        }
        if (!viewBinding.newTagEditText.hasFocus() || !isKeyboardUp()) {
            fieldSeenAt = -1;
            return;
        }
        Rect field = new Rect(0, 0, viewBinding.newTagTextInput.getWidth(), viewBinding.newTagTextInput.getHeight());
        viewBinding.boxScroll.offsetDescendantRectToMyCoords(viewBinding.newTagTextInput, field);
        int height = viewBinding.boxScroll.getHeight();
        int place = field.bottom - height;
        if (place == fieldSeenAt) {
            return;
        }
        fieldSeenAt = place;
        int now = viewBinding.boxScroll.getScrollY();
        if (now > field.top || now < place) {
            viewBinding.boxScroll.scrollTo(0, Math.max(0, Math.min(place, field.top)));
        }
    }

    private void showMoreBelow() {
        if (viewBinding == null) {
            return;
        }
        int wanted = viewBinding.boxScroll.canScrollVertically(1) && !isKeyboardUp() ? View.VISIBLE : View.GONE;
        if (viewBinding.boxMoreBelow.getVisibility() != wanted) {
            viewBinding.boxMoreBelow.setVisibility(wanted);
        }
    }

    /** Without a Skip, OK waits for a category: one chosen, or a name typed. */
    private void updateOk() {
        AlertDialog dialog = (AlertDialog) getDialog();
        if (dialog == null || viewBinding == null || getArguments().getBoolean(ARG_CAN_SKIP, true)
                || dialog.getButton(DialogInterface.BUTTON_POSITIVE) == null) {
            return;
        }
        Editable typed = viewBinding.newTagEditText.getText();
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(!displayedTags.isEmpty()
                || (typed != null && !typed.toString().trim().isEmpty()));
    }

    @Override
    public void onStart() {
        super.onStart();
        updateOk();
        if (getArguments().getBoolean(ARG_NEW_SHOWS, false)) {
            // The feeds are read behind the box: a serial's line changes when its feed says so.
            NewShows.setOnSerial(() -> AndroidSchedulers.mainThread().scheduleDirect(() -> {
                if (isAdded() && viewBinding != null) {
                    loadDownloads();
                }
            }));
            loadDownloads();
        }
        Window window = getDialog() != null ? getDialog().getWindow() : null;
        if (window != null) {
            // 1.0.7: no keyboard when the dialog opens (picking an existing category is the usual case); when
            // the new-category box is tapped, the dialog shrinks above the keyboard instead of being covered.
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    /** One row per category, in name order; a chosen one in the highlight colour with a tick. */
    private void showCategories() {
        if (viewBinding == null || !isAdded()) {
            return;
        }
        Context context = requireContext();
        Collections.sort(allTags, String.CASE_INSENSITIVE_ORDER);
        LinearLayout list = viewBinding.categoriesList;
        list.removeAllViews();
        int primary = MaterialColors.getColor(list, android.R.attr.textColorPrimary);
        int highlight = MaterialColors.getColor(list, R.attr.colorPrimary);
        float density = getResources().getDisplayMetrics().density;
        TypedValue ripple = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        for (String tag : allTags) {
            boolean chosen = displayedTags.contains(tag);
            TextView row = new TextView(context);
            row.setText(tag);
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            row.setTextColor(chosen ? highlight : primary);
            row.setMinHeight((int) (48 * density));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding((int) (4 * density), 0, (int) (4 * density), 0);
            row.setBackgroundResource(ripple.resourceId);
            if (chosen) {
                Drawable tick = AppCompatResources.getDrawable(context, R.drawable.ic_check);
                if (tick != null) {
                    tick = DrawableCompat.wrap(tick.mutate());
                    DrawableCompat.setTint(tick, highlight);
                }
                row.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, tick, null);
            }
            row.setOnClickListener(v -> {
                if (displayedTags.contains(tag)) {
                    displayedTags.remove(tag);
                } else {
                    displayedTags.add(tag);
                }
                showCategories();
            });
            list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        viewBinding.categoriesScroll.setVisibility(allTags.isEmpty() ? View.GONE : View.VISIBLE);
        updateOk();
    }

    /**
     * The list takes at most 40% of the screen space left visible (measured each layout, so it shrinks when
     * the keyboard comes up) and scrolls inside that, keeping the box and the download line in view.
     */
    private void keepListAboveKeyboard() {
        View root = viewBinding.getRoot();
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            if (viewBinding == null) {
                return;
            }
            Rect visible = new Rect();
            root.getWindowVisibleDisplayFrame(visible);
            int most = (int) (visible.height() * 0.4f);
            int wanted = viewBinding.categoriesList.getHeight() > most ? most : ViewGroup.LayoutParams.WRAP_CONTENT;
            ViewGroup.LayoutParams params = viewBinding.categoriesScroll.getLayoutParams();
            if (params.height != wanted) {
                params.height = wanted;
                viewBinding.categoriesScroll.setLayoutParams(params);
            }
        });
    }

    /** The plus or the keyboard's done: adds and chooses what's typed. */
    private void addTypedTag(boolean fromPlus) {
        String name = viewBinding.newTagEditText.getText() != null
                ? viewBinding.newTagEditText.getText().toString().trim() : "";
        if (TextUtils.isEmpty(name) || FeedPreferences.TAG_UNTAGGED.equals(name)) {
            if (fromPlus) {
                viewBinding.newTagEditText.requestFocus();
                Keyboard.show(getContext(), viewBinding.newTagEditText);
            }
            return;
        }
        choose(name);
        viewBinding.newTagEditText.setText("");
        showCategories();
    }

    /** Chooses a category by name; a name matching an existing one (any capitals) chooses that one. */
    private void choose(String name) {
        if (FeedPreferences.TAG_UNTAGGED.equals(name)) {
            return;
        }
        for (String existing : allTags) {
            if (existing.equalsIgnoreCase(name)) {
                name = existing;
                break;
            }
        }
        if (!allTags.contains(name)) {
            allTags.add(name);
        }
        if (!displayedTags.contains(name)) {
            displayedTags.add(name);
        }
    }

    /** A new show's name, and how it downloads now. */
    private static final class NewShow {
        final long feedId;
        final String title;
        final DownloadMode mode;

        NewShow(long feedId, String title, DownloadMode mode) {
            this.feedId = feedId;
            this.title = title;
            this.mode = mode;
        }
    }

    private void loadDownloads() {
        Context app = requireContext().getApplicationContext();
        List<Long> feedIds = feedIds();
        Observable.fromCallable(() -> {
            DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(app);
            List<NewShow> shows = new ArrayList<>();
            for (long feedId : feedIds) {
                NewShows.settle(app, feedId);
                Feed feed = DBReader.getFeed(feedId, false, 0, 0);
                if (feed != null) {
                    shows.add(new NewShow(feedId, feed.getTitle(), repository.get(feedId).getMode()));
                }
            }
            return shows;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(this::showDownloads, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private void showDownloads(List<NewShow> shows) {
        if (viewBinding == null || !isAdded()) {
            return;
        }
        viewBinding.newShowsList.removeAllViews();
        viewBinding.newShowsNote.setVisibility(shows.isEmpty() ? View.GONE : View.VISIBLE);
        for (NewShow show : shows) {
            View row = LayoutInflater.from(viewBinding.newShowsList.getContext())
                    .inflate(R.layout.follow_show_row, viewBinding.newShowsList, false);
            ((TextView) row.findViewById(R.id.newShowTitle)).setText(show.title);
            ((TextView) row.findViewById(R.id.newShowDownloads)).setText(getString(R.string.follow_box_choice,
                    DownloadSettingsDialog.modeLabel(requireContext(), show.mode)));
            row.findViewById(R.id.newShowDownloads).setOnClickListener(v -> chooseDownloads(v, show.feedId));
            row.findViewById(R.id.newShowMore).setOnClickListener(v -> moreOptions(show.feedId));
            viewBinding.newShowsList.addView(row);
        }
    }

    /** The show's whole download settings. */
    private void moreOptions(long feedId) {
        Context app = requireContext().getApplicationContext();
        DownloadSettingsDialog.show(ThemeSwitcher.sheetContext(this), feedId, () -> {
            NewShows.chosen(app, feedId);
            if (isAdded()) {
                loadDownloads();
            }
        });
    }

    /** The two usual choices, in a small menu. */
    private void chooseDownloads(View row, long feedId) {
        Context context = ThemeSwitcher.sheetContext(this);
        Context app = context.getApplicationContext();
        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(app);
        boolean stream = repository.usualStreams();
        PopupMenu menu = new PopupMenu(context, row);
        menu.getMenu().add(0, 1, 0, DownloadSettingsDialog.modeLabel(context,
                stream ? DownloadMode.STREAM_LATEST : DownloadMode.LATEST));
        menu.getMenu().add(0, 2, 1, DownloadSettingsDialog.modeLabel(context,
                stream ? DownloadMode.STREAM_IN_ORDER : DownloadMode.IN_ORDER));
        menu.setOnMenuItemClickListener(item -> {
            boolean beginning = item.getItemId() == 2;
            Completable.fromAction(() -> {
                ShowDownloadSettings usual = repository.getDefaults();
                if (beginning) {
                    repository.set(feedId, NewShowDownloads.fromTheBeginning(usual));
                } else if (usual.getMode() == DownloadMode.LATEST || usual.getMode() == DownloadMode.STREAM_LATEST) {
                    repository.setFollowsUsual(feedId);
                } else {
                    repository.set(feedId, NewShowDownloads.justTheNewest(usual, 0));
                }
                NewShows.chosen(app, feedId);
            })
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(() -> {
                        if (isAdded()) {
                            loadDownloads();
                        }
                    }, error -> Log.e(TAG, Log.getStackTraceString(error)));
            return true;
        });
        menu.show();
    }

    /** The topic the shows came from: an existing category of that name is chosen, otherwise it's filled in. */
    private void suggestTopic() {
        String topic = getArguments().getString(ARG_TOPIC);
        if (topic == null || viewBinding == null) {
            return;
        }
        for (String tag : allTags) {
            if (tag.equalsIgnoreCase(topic)) {
                choose(tag);
                return;
            }
        }
        if (TextUtils.isEmpty(viewBinding.newTagEditText.getText())) {
            viewBinding.newTagEditText.setText(topic);
        }
    }

    private void loadTags() {
        Observable.fromCallable(
                () -> {
                    NavDrawerData data = DBReader.getNavDrawerData(null, FeedOrder.ALPHABETICAL, FeedCounter.SHOW_NONE,
                            Feed.STATE_SUBSCRIBED);
                    List<String> folders = new ArrayList<>();
                    for (NavDrawerData.TagItem item : data.tags) {
                        if (!FeedPreferences.TAG_ROOT.equals(item.getTitle())
                                && !FeedPreferences.TAG_UNTAGGED.equals(item.getTitle())) {
                            folders.add(item.getTitle());
                        }
                    }
                    return folders;
                })
                .subscribeOn(Schedulers.computation())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                        result -> {
                            for (String tag : result) {
                                if (!allTags.contains(tag)) {
                                    allTags.add(tag);
                                }
                            }
                            suggestTopic();
                            showCategories();
                        }, error -> {
                            Log.e(TAG, Log.getStackTraceString(error));
                        });
    }

    private void updatePreferencesTags(List<FeedPreferences> feedPreferencesList, Set<String> commonTags) {
        if (viewBinding.rootFolderCheckbox.isChecked()) {
            displayedTags.add(FeedPreferences.TAG_ROOT);
        }
        List<Future<?>> writes = new ArrayList<>();
        for (FeedPreferences preferences : feedPreferencesList) {
            preferences.getTags().removeAll(commonTags);
            preferences.getTags().addAll(displayedTags);
            writes.add(DBWriter.setFeedPreferences(preferences));
        }
        UpdateScheduler.forgetUnusedCategoriesAfter(requireContext(), writes);
    }
}
