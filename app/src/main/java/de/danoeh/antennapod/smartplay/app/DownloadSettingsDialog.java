package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import org.greenrobot.eventbus.EventBus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.event.FeedItemEvent;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.smartplay.download.DownloadMode;
import de.danoeh.antennapod.smartplay.download.ShowDownloadSettings;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;

public final class DownloadSettingsDialog {
    private static final String TAG = "DownloadSettingsDialog";
    public static final long DEFAULTS = -1;
    private static final long BULK = -2;
    /** 1.0.25: Download or Stream is chosen first; the mode list then shows only that choice's modes. */
    private static final DownloadMode[] DOWNLOAD_MODES = {
        DownloadMode.MANUAL, DownloadMode.LATEST, DownloadMode.IN_ORDER, DownloadMode.BACKWARDS,
        DownloadMode.IGNORE
    };
    private static final DownloadMode[] STREAM_MODES = {
        DownloadMode.STREAM_LATEST, DownloadMode.STREAM_IN_ORDER
    };

    private DownloadSettingsDialog() {
    }

    /** What the box opens with: the settings that apply now, and whether the show follows the usual ones. */
    private static final class Loaded {
        final ShowDownloadSettings settings;
        final boolean followsUsual;
        final boolean usualStreams;
        /** False for books, folders and recordings: no "Same as usual" switch. */
        final boolean canFollowUsual;

        Loaded(ShowDownloadSettings settings, boolean followsUsual, boolean usualStreams, boolean canFollowUsual) {
            this.settings = settings;
            this.followsUsual = followsUsual;
            this.usualStreams = usualStreams;
            this.canFollowUsual = canFollowUsual;
        }
    }

    private static Loaded load(DownloadSettingsRepository repository, long feedId) {
        if (feedId == DEFAULTS || feedId == BULK) {
            return new Loaded(repository.getDefaults(), false, repository.usualStreams(), false);
        }
        ShowDownloadSettings settings = repository.get(feedId);
        return new Loaded(settings, repository.isFollowingUsual(feedId), repository.usualStreams(),
                repository.canFollowUsual(feedId));
    }

    public static void show(Context context, long feedId, Runnable onSaved) {
        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(context);
        Single.fromCallable(() -> load(repository, feedId))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(loaded -> showEditor(context, feedId, loaded, onSaved, null),
                        error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    /** 1.0.27: shows just followed together: the usual box for one show, saved to all of them. */
    public static void showForNewShows(Context context, List<Long> feedIds, Runnable onSaved) {
        long first = feedIds.get(0);
        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(context);
        Single.fromCallable(() -> load(repository, first))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(loaded -> showEditor(context, first, loaded, onSaved, feedIds.size() > 1 ? feedIds : null),
                        error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    public static void showBulk(Context context, List<Long> feedIds) {
        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(context);
        Single.fromCallable(() -> load(repository, BULK))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(loaded -> showEditor(context, BULK, loaded, null, feedIds),
                        error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    public static void loadSummary(Context context, long feedId, SummaryCallback callback) {
        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(context);
        Single.fromCallable(() -> load(repository, feedId))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(loaded -> {
                    String text = summary(context, loaded.settings);
                    if (loaded.followsUsual) {
                        // 1.0.25: "Same as usual: download latest 1 episode…"
                        text = context.getString(R.string.download_summary_same_as_usual,
                                text.substring(0, 1).toLowerCase(Locale.getDefault()) + text.substring(1));
                    }
                    callback.onSummary(text);
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    public interface SummaryCallback {
        void onSummary(String summary);
    }

    public static String summary(Context context, ShowDownloadSettings settings) {
        String episodes = context.getResources().getQuantityString(R.plurals.download_summary_episodes,
                settings.getEpisodeCount(), settings.getEpisodeCount());
        String text;
        switch (settings.getMode()) {
            case LATEST:
                text = context.getString(R.string.download_summary_latest, episodes);
                break;
            case IN_ORDER:
                text = context.getString(R.string.download_summary_in_order, episodes);
                break;
            case BACKWARDS:
                text = context.getString(R.string.download_summary_backwards, episodes);
                break;
            case STREAM_LATEST:
                text = context.getString(R.string.download_summary_stream_latest, episodes);
                break;
            case STREAM_IN_ORDER:
                text = context.getString(R.string.download_summary_stream_in_order, episodes);
                break;
            case IGNORE:
                text = context.getString(R.string.download_mode_ignore);
                break;
            case MANUAL:
            default:
                text = context.getString(R.string.download_mode_manual);
                break;
        }
        if (settings.getKeepAtMost() > 0) {
            text = context.getString(R.string.download_summary_keep, text, settings.getKeepAtMost());
        }
        if (settings.getDeleteOlderThanDays() > 0) {
            text = context.getString(R.string.download_summary_age, text, context.getResources()
                    .getQuantityString(R.plurals.download_age_days, settings.getDeleteOlderThanDays(),
                            settings.getDeleteOlderThanDays()));
        }
        if (!settings.isAllowDeletions()) {
            text = context.getString(R.string.download_summary_no_deletions, text);
        }
        return text;
    }

    private static void showEditor(Context context, long feedId, Loaded loaded, Runnable onSaved,
                                   List<Long> bulkFeedIds) {
        ShowDownloadSettings settings = loaded.settings;
        boolean oneShow = feedId != DEFAULTS && feedId != BULK;
        View view = LayoutInflater.from(context).inflate(R.layout.download_settings_dialog, null);
        MaterialSwitch sameAsUsual = view.findViewById(R.id.download_same_as_usual);
        View sameAsUsualSummary = view.findViewById(R.id.download_same_as_usual_summary);
        View own = view.findViewById(R.id.download_own_settings);
        RadioGroup choice = view.findViewById(R.id.download_choice);
        Spinner mode = view.findViewById(R.id.download_mode);
        TextView description = view.findViewById(R.id.download_mode_description);
        TextView countLabel = view.findViewById(R.id.download_count_label);
        EditText count = view.findViewById(R.id.download_count);
        EditText keep = view.findViewById(R.id.download_keep);
        EditText age = view.findViewById(R.id.download_age);
        MaterialSwitch allowDeletions = view.findViewById(R.id.download_allow_deletions);
        Spinner listOrder = view.findViewById(R.id.download_list_order);
        int listOrderShown = UserPreferences.getPrefGlobalSortedOrder() == SortOrder.DATE_OLD_NEW ? 1 : 0;
        if (feedId == DEFAULTS) {
            List<String> orders = new ArrayList<>();
            orders.add(context.getString(R.string.download_list_newest));
            orders.add(context.getString(R.string.download_list_oldest));
            ArrayAdapter<String> orderAdapter = new ArrayAdapter<>(context,
                    android.R.layout.simple_spinner_item, orders);
            orderAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            listOrder.setAdapter(orderAdapter);
            listOrder.setSelection(listOrderShown);
            listOrder.setVisibility(View.VISIBLE);
            view.findViewById(R.id.download_list_order_label).setVisibility(View.VISIBLE);
        }

        // 1.0.25: one show opens on "Same as usual (download)" or "(stream)"; switched off, its own settings.
        if (oneShow && loaded.canFollowUsual) {
            sameAsUsual.setVisibility(View.VISIBLE);
            sameAsUsualSummary.setVisibility(View.VISIBLE);
            sameAsUsual.setText(loaded.usualStreams ? R.string.download_same_as_usual_stream
                    : R.string.download_same_as_usual_download);
            sameAsUsual.setChecked(loaded.followsUsual);
            own.setVisibility(loaded.followsUsual ? View.GONE : View.VISIBLE);
            sameAsUsual.setOnCheckedChangeListener((button, checked) ->
                    own.setVisibility(checked ? View.GONE : View.VISIBLE));
        }

        // Download or Stream first (the welcome's words), then the modes for that choice.
        DownloadMode[][] shownModes = {settings.getMode().streams() ? STREAM_MODES : DOWNLOAD_MODES};
        AdapterView.OnItemSelectedListener onMode = new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View selected, int position, long id) {
                DownloadMode chosen = shownModes[0][position];
                String text = modeDescription(context, chosen);
                description.setText(text);
                description.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
                boolean usesCount = chosen.downloads() || chosen.streams();
                countLabel.setVisibility(usesCount ? View.VISIBLE : View.GONE);
                count.setVisibility(usesCount ? View.VISIBLE : View.GONE);
                countLabel.setText(chosen.streams() ? R.string.download_stream_count_label
                        : R.string.download_count_label);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        };
        mode.setOnItemSelectedListener(onMode);
        fillModes(context, mode, shownModes[0], settings.getMode());
        choice.check(settings.getMode().streams() ? R.id.download_choice_stream : R.id.download_choice_download);
        choice.setOnCheckedChangeListener((group, checkedId) -> {
            DownloadMode current = shownModes[0][Math.max(0, mode.getSelectedItemPosition())];
            boolean stream = checkedId == R.id.download_choice_stream;
            shownModes[0] = stream ? STREAM_MODES : DOWNLOAD_MODES;
            fillModes(context, mode, shownModes[0], stream ? current.toStream() : current.toDownload());
        });

        count.setText(String.valueOf(settings.getEpisodeCount()));
        keep.setText(settings.getKeepAtMost() > 0 ? String.valueOf(settings.getKeepAtMost()) : "");
        age.setText(settings.getDeleteOlderThanDays() > 0 ? String.valueOf(settings.getDeleteOlderThanDays()) : "");
        allowDeletions.setChecked(settings.isAllowDeletions());

        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(context);
        View showActions = view.findViewById(R.id.download_show_actions);
        showActions.setVisibility(oneShow && bulkFeedIds == null ? View.VISIBLE : View.GONE);
        // Books, folders and recordings never follow the usual settings, so no link to them either.
        view.findViewById(R.id.download_defaults_link).setVisibility(
                oneShow && !loaded.canFollowUsual ? View.GONE : View.VISIBLE);
        if (feedId == BULK) {
            allowDeletions.setVisibility(View.GONE);
            view.findViewById(R.id.download_allow_deletions_summary).setVisibility(View.GONE);
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(feedId == DEFAULTS ? R.string.download_defaults_title
                        : feedId == BULK ? R.string.download_bulk_title : R.string.download_settings_title)
                .setView(view)
                .setPositiveButton(R.string.yonder_button_save, (d, which) -> {
                    DownloadMode chosenMode = shownModes[0][Math.max(0, mode.getSelectedItemPosition())];
                    ShowDownloadSettings updated = new ShowDownloadSettings(chosenMode,
                            parse(count, 1), parse(keep, ShowDownloadSettings.NO_LIMIT),
                            parse(age, ShowDownloadSettings.NO_LIMIT), allowDeletions.isChecked());
                    if (feedId == BULK) {
                        confirmBulk(context, bulkFeedIds, updated);
                        return;
                    }
                    if (feedId == DEFAULTS && listOrder.getSelectedItemPosition() != listOrderShown) {
                        UserPreferences.setPrefGlobalSortedOrder(listOrder.getSelectedItemPosition() == 1
                                ? SortOrder.DATE_OLD_NEW : SortOrder.DATE_NEW_OLD);
                    }
                    boolean follow = oneShow && loaded.canFollowUsual && sameAsUsual.isChecked();
                    boolean streamedBefore = settings.getMode().streams();
                    Context app = context.getApplicationContext();
                    List<Long> shows = bulkFeedIds != null ? bulkFeedIds : Collections.singletonList(feedId);
                    Completable.fromAction(() -> {
                        boolean streamsNow;
                        if (feedId == DEFAULTS) {
                            repository.setDefaults(updated);
                            streamsNow = updated.getMode().streams();
                        } else if (follow) {
                            for (long show : shows) {
                                repository.setFollowsUsual(show);
                            }
                            streamsNow = repository.usualStreams();
                        } else {
                            for (long show : shows) {
                                repository.set(show, updated);
                            }
                            streamsNow = updated.getMode().streams();
                        }
                        if (!streamedBefore && streamsNow) {
                            // 1.0.25: downloads stay and play as downloads; a bubble offers to delete them.
                            DownloadSwitch.offerDelete(app, feedId == DEFAULTS ? null : feedId);
                        }
                    })
                            .subscribeOn(Schedulers.io())
                            .observeOn(AndroidSchedulers.mainThread())
                            .subscribe(() -> {
                                // 1.0.25: lists already open redraw their Download or Stream buttons.
                                EventBus.getDefault().post(new FeedItemEvent(Collections.emptyList(), true));
                                if (onSaved != null) {
                                    onSaved.run();
                                }
                            }, error -> Log.e(TAG, Log.getStackTraceString(error)));
                })
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .create();

        view.findViewById(R.id.download_mark_all).setOnClickListener(v ->
                runAndToast(context, () -> repository.markAllAsDownloaded(feedId), R.string.download_mark_all_done));
        view.findViewById(R.id.download_clear_history).setOnClickListener(v ->
                runAndToast(context, () -> repository.clearDownloadHistory(feedId),
                        R.string.download_clear_history_done));
        view.findViewById(R.id.download_defaults_link).setOnClickListener(v ->
                show(context, DEFAULTS, null));
        dialog.show();
    }

    private static void fillModes(Context context, Spinner spinner, DownloadMode[] modes, DownloadMode selected) {
        List<String> labels = new ArrayList<>();
        int position = 0;
        for (int i = 0; i < modes.length; i++) {
            labels.add(modeLabel(context, modes[i]));
            if (modes[i] == selected) {
                position = i;
            }
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(context, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(position);
    }

    private static void confirmBulk(Context context, List<Long> feedIds, ShowDownloadSettings chosen) {
        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(context);
        Single.fromCallable(() -> {
            List<Long> changed = new ArrayList<>();
            for (long feedId : feedIds) {
                ShowDownloadSettings current = repository.get(feedId);
                if (current.getMode() != chosen.getMode() || current.getEpisodeCount() != chosen.getEpisodeCount()
                        || current.getKeepAtMost() != chosen.getKeepAtMost()
                        || current.getDeleteOlderThanDays() != chosen.getDeleteOlderThanDays()) {
                    changed.add(feedId);
                }
            }
            return changed;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(changed -> {
                    if (changed.isEmpty()) {
                        Toast.makeText(context, R.string.download_bulk_none, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    new MaterialAlertDialogBuilder(context)
                            .setTitle(R.string.download_bulk_title)
                            .setMessage(context.getResources().getQuantityString(R.plurals.download_bulk_confirm,
                                    feedIds.size(), changed.size(), feedIds.size()))
                            .setPositiveButton(R.string.yonder_button_apply, (d, which) ->
                                    applyBulk(context, changed, chosen))
                            .setNegativeButton(R.string.yonder_button_cancel, null)
                            .show();
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private static void applyBulk(Context context, List<Long> feedIds, ShowDownloadSettings chosen) {
        DownloadSettingsRepository repository = DownloadSettingsRepository.getInstance(context);
        Completable.fromAction(() -> {
            for (long feedId : feedIds) {
                ShowDownloadSettings current = repository.get(feedId);
                repository.set(feedId, new ShowDownloadSettings(chosen.getMode(), chosen.getEpisodeCount(),
                        chosen.getKeepAtMost(), chosen.getDeleteOlderThanDays(), current.isAllowDeletions()));
            }
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(() -> {
                    String message = context.getResources().getQuantityString(
                            R.plurals.download_bulk_done, feedIds.size(), feedIds.size());
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private static void runAndToast(Context context, Runnable action, int message) {
        Completable.fromAction(action::run)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(() -> Toast.makeText(context, message, Toast.LENGTH_SHORT).show(),
                        error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private static int parse(EditText field, int fallback) {
        String text = field.getText().toString().trim();
        if (text.isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    static String modeLabel(Context context, DownloadMode mode) {
        switch (mode) {
            case LATEST:
                return context.getString(R.string.download_mode_latest);
            case STREAM_LATEST:
                return context.getString(R.string.download_mode_stream_latest);
            case IN_ORDER:
                return context.getString(R.string.download_mode_in_order);
            case STREAM_IN_ORDER:
                return context.getString(R.string.download_mode_stream_in_order);
            case BACKWARDS:
                return context.getString(R.string.download_mode_backwards);
            case IGNORE:
                return context.getString(R.string.download_mode_ignore);
            case MANUAL:
            default:
                return context.getString(R.string.download_mode_manual);
        }
    }

    private static String modeDescription(Context context, DownloadMode mode) {
        switch (mode) {
            case IN_ORDER:
                return context.getString(R.string.download_mode_in_order_description);
            case BACKWARDS:
                return context.getString(R.string.download_mode_backwards_description);
            case STREAM_LATEST:
            case STREAM_IN_ORDER:
                return context.getString(R.string.download_mode_stream_description);
            default:
                return "";
        }
    }
}
