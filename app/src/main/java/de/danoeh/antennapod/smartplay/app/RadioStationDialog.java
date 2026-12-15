package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.smartplay.radio.RewindWindow;
import de.danoeh.antennapod.storage.preferences.RadioPreferences;
import de.danoeh.antennapod.ui.common.Converter;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Completable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public final class RadioStationDialog {
    private static final String TAG = "RadioStationDialog";

    private RadioStationDialog() {
    }

    public static void show(Context context, FeedItem station, Runnable onSaved) {
        View view = LayoutInflater.from(context).inflate(R.layout.radio_station_dialog, null);
        EditText name = view.findViewById(R.id.station_name);
        EditText shortName = view.findViewById(R.id.station_short_name);
        EditText logo = view.findViewById(R.id.station_logo);
        EditText stream = view.findViewById(R.id.station_stream);
        RadioGroup quality = view.findViewById(R.id.station_quality);
        TextView details = view.findViewById(R.id.station_details);
        TextView rewind = view.findViewById(R.id.station_rewind);
        TextView rewindLabel = view.findViewById(R.id.station_rewind_label);
        RadioPreferences.Station saved = RadioPreferences.get(station.getId());
        name.setText(station.getTitle());
        String currentShort = Radio.shortName(context, station);
        shortName.setText(currentShort.equals(station.getTitle()) ? "" : currentShort);
        logo.setText(station.getImageUrl());
        switch (saved.quality) {
            case LOW:
                quality.check(R.id.station_quality_low);
                break;
            case HIGH:
                quality.check(R.id.station_quality_high);
                break;
            case STANDARD:
            default:
                quality.check(R.id.station_quality_standard);
                break;
        }
        String detailText = RadioFragment.details(context, saved);
        details.setText(detailText);
        details.setVisibility(detailText.isEmpty() ? View.GONE : View.VISIBLE);
        rewind.setText(R.string.radio_rewind_checking);
        String streamUrl = station.getMedia() != null ? station.getMedia().getDownloadUrl() : null;
        stream.setText(streamUrl);
        Disposable check = streamUrl == null ? null : Single.fromCallable(() -> rewindReport(context, streamUrl))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(report -> showReport(context, report, rewindLabel, rewind),
                        error -> rewind.setText(R.string.radio_rewind_unknown));
        Context app = context.getApplicationContext();
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.radio_edit)
                .setView(view)
                .setPositiveButton(R.string.yonder_button_save, (dialog, which) -> {
                    String newName = name.getText().toString().trim();
                    String newLogo = logo.getText().toString().trim();
                    String newStream = stream.getText().toString().trim();
                    Radio.setShortName(app, station.getId(), shortName.getText().toString());
                    RadioPreferences.Quality chosen;
                    int checked = quality.getCheckedRadioButtonId();
                    if (checked == R.id.station_quality_low) {
                        chosen = RadioPreferences.Quality.LOW;
                    } else if (checked == R.id.station_quality_high) {
                        chosen = RadioPreferences.Quality.HIGH;
                    } else {
                        chosen = RadioPreferences.Quality.STANDARD;
                    }
                    Completable.fromAction(() -> Radio.update(station,
                                    newName.isEmpty() ? station.getTitle() : newName, newLogo, chosen, newStream))
                            .subscribeOn(Schedulers.io())
                            .observeOn(AndroidSchedulers.mainThread())
                            .subscribe(onSaved::run, error -> Log.e(TAG, Log.getStackTraceString(error)));
                })
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .setOnDismissListener(dialog -> {
                    if (check != null) {
                        check.dispose();
                    }
                })
                .show();
    }

    /** What the station settings say about rewinding: a label (1.0.15), and the address details under it. */
    static final class RewindReport {
        /** "best for recording", "live recording: keep yonder's battery unrestricted", or null. */
        @Nullable
        final String label;
        final boolean liveOnly;
        /** The address details (1.0.14's wording), or null when the label says it all. */
        @Nullable
        final String detail;

        RewindReport(@Nullable String label, boolean liveOnly, @Nullable String detail) {
            this.label = label;
            this.liveOnly = liveOnly;
            this.detail = detail;
        }
    }

    static RewindReport rewindReport(Context context, String url) {
        RewindWindow own = checkQuietly(url);
        // Includes the rewindable version of the stream inside a master playlist (1.0.14).
        List<String> versions = Recorder.rewindCandidates(url, Integer.MAX_VALUE);
        versions.remove(url);
        RewindWindow other = versions.isEmpty() ? null : checkQuietly(versions.get(0));
        boolean rewinds = isKind(own, RewindWindow.Kind.REWIND) || isKind(other, RewindWindow.Kind.REWIND);
        boolean liveOnly = !rewinds && (isKind(own, RewindWindow.Kind.LIVE_ONLY)
                || isKind(other, RewindWindow.Kind.LIVE_ONLY));
        String detail;
        if (versions.isEmpty()) {
            // 1.0.15: the live-only line is replaced by the label; the rest stay as details.
            detail = liveOnly ? null : own != null ? rewindText(context, own)
                    : context.getString(R.string.radio_rewind_unknown);
        } else {
            detail = context.getString(R.string.radio_rewind_both, rewindShort(context, own),
                    rewindShort(context, other));
        }
        String label = rewinds ? context.getString(R.string.radio_best_for_recording)
                : liveOnly ? context.getString(R.string.radio_live_recording_battery) : null;
        return new RewindReport(label, liveOnly, detail);
    }

    private static boolean isKind(@Nullable RewindWindow window, RewindWindow.Kind kind) {
        return window != null && window.getKind() == kind;
    }

    private static void showReport(Context context, RewindReport report, TextView label, TextView detail) {
        showLabel(context, report, label, View.GONE);
        detail.setVisibility(report.detail != null ? View.VISIBLE : View.GONE);
        detail.setText(report.detail);
    }

    /** The recording line, here and on the station's page (1.0.23). */
    static void showLabel(Context context, RewindReport report, TextView label, int visibilityWithoutOne) {
        label.setVisibility(report.label != null ? View.VISIBLE : visibilityWithoutOne);
        label.setText(report.label);
        // 1.0.16: battery help (its button opens Yonder's own settings page, never the one-tap request).
        label.setOnClickListener(report.liveOnly ? v -> BatteryHelp.show(context) : null);
        label.setClickable(report.liveOnly);
    }

    private static RewindWindow checkQuietly(String url) {
        try {
            return StreamCheck.check(url).rewind;
        } catch (Exception e) {
            return null;
        }
    }

    static String rewindShort(Context context, RewindWindow window) {
        if (window == null) {
            return context.getString(R.string.radio_rewind_short_unknown);
        }
        switch (window.getKind()) {
            case REWIND:
                return context.getString(R.string.radio_rewind_short_window, Converter.getDurationStringLocalized(
                        context.getResources(), window.getSeconds() * 1000, false));
            case LIVE_ONLY:
                return context.getString(R.string.radio_rewind_short_none);
            case NOT_LIVE:
                return context.getString(R.string.radio_rewind_short_not_live);
            case UNKNOWN:
            default:
                return context.getString(R.string.radio_rewind_short_unknown);
        }
    }

    static String rewindText(Context context, RewindWindow window) {
        switch (window.getKind()) {
            case REWIND:
                return context.getString(R.string.radio_rewind_window, Converter.getDurationStringLocalized(
                        context.getResources(), window.getSeconds() * 1000, false));
            case LIVE_ONLY:
                return context.getString(R.string.radio_rewind_none);
            case NOT_LIVE:
                return context.getString(R.string.radio_rewind_not_live);
            case UNKNOWN:
            default:
                return context.getString(R.string.radio_rewind_unknown);
        }
    }
}
