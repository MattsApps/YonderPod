package de.danoeh.antennapod.smartplay.app;

import android.app.TimePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.content.res.AppCompatResources;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.smartplay.radio.ShowOverlap;
import de.danoeh.antennapod.smartplay.radio.ShowTimes;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.RadioPreferences;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public final class RecordShowDialog {
    private static final String TAG = "RecordShowDialog";

    private RecordShowDialog() {
    }

    public static void create(Context context, FeedItem station) {
        RecordingStore.Show show = new RecordingStore.Show();
        List<String> zones = zonesFor(RadioPreferences.get(station.getId()).countryCode);
        show.zoneId = zones.contains(TimeZone.getDefault().getID()) || zones.isEmpty()
                ? TimeZone.getDefault().getID() : zones.get(0);
        for (int day = Calendar.MONDAY; day <= Calendar.FRIDAY; day++) {
            show.weekdays |= ShowTimes.dayBit(day);
        }
        // Start at the next whole hour, for an hour, so the pickers open near now rather than at 6 pm.
        Calendar now = Calendar.getInstance();
        show.startMinute = ((now.get(Calendar.HOUR_OF_DAY) + 1) % 24) * 60;
        show.endMinute = (show.startMinute + 60) % (24 * 60);
        show.name = Recordings.defaultName(context, station.getTitle(), show);
        show(context, station, show, zones, true);
    }

    public static void edit(Context context, RecordingStore.Show show) {
        Context app = context.getApplicationContext();
        Single.fromCallable(() -> {
            FeedItem station = DBReader.getFeedItem(show.stationItemId);
            if (station == null) {
                throw new IllegalStateException("Station missing");
            }
            return station;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(station -> {
                    List<String> zones = zonesFor(RadioPreferences.get(station.getId()).countryCode);
                    if (!zones.contains(show.zoneId)) {
                        zones.add(0, show.zoneId);
                    }
                    show(context, station, show, zones, false);
                }, error -> Toast.makeText(app, R.string.recording_station_missing, Toast.LENGTH_LONG).show());
    }

    private static void fitDays(ChipGroup days) {
        int width = (days.getWidth() - days.getPaddingStart() - days.getPaddingEnd()
                - 3 * days.getChipSpacingHorizontal()) / 4;
        if (width <= 0) {
            return;
        }
        for (int i = 0; i < days.getChildCount(); i++) {
            View chip = days.getChildAt(i);
            ViewGroup.LayoutParams params = chip.getLayoutParams();
            if (params.width != width) {
                params.width = width;
                chip.setLayoutParams(params);
            }
        }
    }

    private static void show(Context context, FeedItem station, RecordingStore.Show show, List<String> zones,
                             boolean isNew) {
        String oldName = show.name;
        int oldEndMinute = show.endMinute;
        String oldZoneId = show.zoneId;
        View view = LayoutInflater.from(context).inflate(R.layout.record_show_dialog, null);
        EditText name = view.findViewById(R.id.record_name);
        Spinner zone = view.findViewById(R.id.record_zone);
        ChipGroup days = view.findViewById(R.id.record_days);
        Button start = view.findViewById(R.id.record_start);
        Button end = view.findViewById(R.id.record_end);
        MaterialSwitch mobile = view.findViewById(R.id.record_mobile);
        TextView mobileSize = view.findViewById(R.id.record_mobile_size);
        LinearLayout playsIn = view.findViewById(R.id.record_plays_in);

        name.setText(show.name);
        String[] autoName = {Recordings.defaultName(context, station.getTitle(), show)};
        Runnable updateName = () -> {
            String fresh = Recordings.defaultName(context, station.getTitle(), show);
            if (name.getText().toString().trim().equals(autoName[0])) {
                name.setText(fresh);
            }
            autoName[0] = fresh;
        };
        List<String> zoneLabels = new ArrayList<>();
        for (String id : zones) {
            zoneLabels.add(zoneLabel(context, id));
        }
        ArrayAdapter<String> zoneAdapter = new ArrayAdapter<>(context, android.R.layout.simple_spinner_item,
                zoneLabels);
        zoneAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        zone.setAdapter(zoneAdapter);
        zone.setSelection(Math.max(0, zones.indexOf(show.zoneId)));

        for (int day : ScheduleText.DAYS_FROM_MONDAY) {
            Chip chip = new Chip(context);
            chip.setCheckable(true);
            chip.setChipStrokeWidth(0);
            chip.setChipBackgroundColor(AppCompatResources.getColorStateList(context,
                    R.color.wildink_day_chip_background));
            chip.setTextColor(AppCompatResources.getColorStateList(context, R.color.wildink_day_chip_text));
            chip.setText(ScheduleText.shortDay(day));
            chip.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            chip.setChipStartPadding(0);
            chip.setChipEndPadding(0);
            chip.setTextStartPadding(0);
            chip.setTextEndPadding(0);
            int bit = ShowTimes.dayBit(day);
            chip.setChecked((show.weekdays & bit) != 0);
            chip.setOnCheckedChangeListener((button, checked) -> {
                show.weekdays = checked ? show.weekdays | bit : show.weekdays & ~bit;
                updateName.run();
            });
            days.addView(chip);
        }
        days.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                v.post(() -> fitDays(days)));

        Runnable updateTimes = () -> {
            start.setText(context.getString(R.string.record_starts,
                    ScheduleText.time(context, show.startMinute / 60, show.startMinute % 60)));
            end.setText(context.getString(R.string.record_ends,
                    ScheduleText.time(context, show.endMinute / 60, show.endMinute % 60)));
            mobileSize.setText(context.getString(R.string.record_mobile_size, dataSize(context,
                    RadioPreferences.get(station.getId()).bitrate,
                    lengthMinutes(show.startMinute, show.endMinute))));
            updateName.run();
        };
        updateTimes.run();
        start.setOnClickListener(v -> TimePickerLook.show(new TimePickerDialog(context, (picker, hour, minute) -> {
            show.startMinute = hour * 60 + minute;
            updateTimes.run();
        }, show.startMinute / 60, show.startMinute % 60, DateFormat.is24HourFormat(context))));
        end.setOnClickListener(v -> TimePickerLook.show(new TimePickerDialog(context, (picker, hour, minute) -> {
            show.endMinute = hour * 60 + minute;
            updateTimes.run();
        }, show.endMinute / 60, show.endMinute % 60, DateFormat.is24HourFormat(context))));

        // 1.0.32: when it's allowed for every show in Tune, there's nothing to choose here.
        boolean mobileForAll = UserPreferences.isAllowMobileRecording();
        mobile.setChecked(show.mayUseMobile());
        mobile.setEnabled(!mobileForAll);
        view.findViewById(R.id.record_mobile_in_tune).setVisibility(mobileForAll ? View.VISIBLE : View.GONE);
        List<SmartPlayStore.StoredSmartPlay> others = new ArrayList<>();
        List<CheckBox> otherBoxes = new ArrayList<>();
        boolean[] loaded = {false};
        Disposable ignored = Single.fromCallable(() -> loadChoices(context.getApplicationContext(), show, isNew))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(choices -> {
                    for (SmartPlayStore.StoredSmartPlay other : choices.others) {
                        CheckBox box = new CheckBox(context);
                        box.setText(other.getDefinition().getName());
                        box.setChecked(choices.chosen.contains(other.getId()));
                        // Named in that smart play's own rules: it always plays there (1.0.14).
                        box.setEnabled(!choices.named.contains(other.getId()));
                        playsIn.addView(box);
                        others.add(other);
                        otherBoxes.add(box);
                    }
                    loaded[0] = true;
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));

        Context app = context.getApplicationContext();
        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(isNew ? context.getString(R.string.record_title, station.getTitle())
                        : context.getString(R.string.record_edit))
                .setView(view)
                .setPositiveButton(R.string.yonder_button_save, null)
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .create();
        Runnable save = () -> {
            dialog.dismiss();
            String newName = name.getText().toString().trim();
            show.name = newName.isEmpty() ? Recordings.defaultName(context, station.getTitle(), show) : newName;
            show.zoneId = zones.get(Math.max(0, zone.getSelectedItemPosition()));
            if (!mobileForAll) {
                show.allowMobile = mobile.isChecked();
            }
            Set<Long> otherIds = new LinkedHashSet<>();
            for (int i = 0; i < otherBoxes.size(); i++) {
                if (otherBoxes.get(i).isChecked()) {
                    otherIds.add(others.get(i).getId());
                }
            }
            boolean choose = loaded[0] || isNew;
            Toast.makeText(app, R.string.radio_checking, Toast.LENGTH_SHORT).show();
            Single.fromCallable(() -> {
                if (isNew) {
                    Recordings.create(app, station, show);
                } else {
                    Recordings.change(app, show, oldName, oldEndMinute, oldZoneId);
                    Recordings.sweep(app);
                }
                if (choose) {
                    Recordings.setPlaysIn(app, show, otherIds);
                }
                return show;
            })
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(saved -> afterSave(context, saved),
                            error -> Log.e(TAG, Log.getStackTraceString(error)));
        };
        dialog.setOnShowListener(shown -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            // Problems keep the dialog open so the times can be fixed.
            if (show.weekdays == 0 || show.startMinute == show.endMinute) {
                Toast.makeText(app, R.string.record_needs_times, Toast.LENGTH_LONG).show();
                return;
            }
            String zoneId = zones.get(Math.max(0, zone.getSelectedItemPosition()));
            if (!fitAroundOtherShows(context, station, show, zoneId)) {
                return;
            }
            updateTimes.run();
            int length = lengthMinutes(show.startMinute, show.endMinute);
            if (length <= LONG_MINUTES) {
                save.run();
                return;
            }
            String from = ScheduleText.time(context, show.startMinute / 60, show.startMinute % 60);
            String to = ScheduleText.time(context, show.endMinute / 60, show.endMinute % 60);
            String duration = length % 60 == 0
                    ? context.getString(R.string.record_long_hours, length / 60)
                    : context.getString(R.string.record_long_hours_minutes, length / 60, length % 60);
            new MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.record_long_title)
                    .setMessage(context.getString(show.endMinute < show.startMinute
                            ? R.string.record_long_message_overnight : R.string.record_long_message,
                            from, to, duration))
                    .setPositiveButton(R.string.yonder_button_save, (confirm, which) -> save.run())
                    .setNegativeButton(R.string.record_change_times, null)
                    .show();
        }));
        dialog.show();
    }

    /**
     * Same-station shows may overlap by up to five minutes at each end. More than that, and the show being
     * added or changed gives way to the shows already set up (which are never changed): it starts where the
     * other ends or ends where it starts, and says so. Returns false if it can't fit at all.
     */
    private static boolean fitAroundOtherShows(Context context, FeedItem station, RecordingStore.Show show,
                                               String zoneId) {
        List<RecordingStore.Show> others = new ArrayList<>();
        List<ShowTimes.Spec> specs = new ArrayList<>();
        for (RecordingStore.Show other : Recordings.showsFor(context, station.getId())) {
            if (other.id != show.id) {
                others.add(other);
                specs.add(other.spec());
            }
        }
        if (others.isEmpty()) {
            return true;
        }
        ShowOverlap.Result fit = ShowOverlap.fit(new ShowTimes.Spec(zoneId, show.weekdays, show.startMinute,
                show.endMinute), specs, System.currentTimeMillis());
        if (fit.blockedBy >= 0) {
            Toast.makeText(context, context.getString(R.string.record_overlap_blocked,
                    others.get(fit.blockedBy).name), Toast.LENGTH_LONG).show();
            return false;
        }
        if (fit.changed()) {
            List<String> names = new ArrayList<>();
            for (int index : fit.fittedAround) {
                names.add(others.get(index).name);
            }
            show.startMinute = fit.startMinute;
            show.endMinute = fit.endMinute;
            Toast.makeText(context, context.getString(R.string.record_overlap_adjusted,
                    android.text.TextUtils.join(context.getString(R.string.record_overlap_and), names)),
                    Toast.LENGTH_LONG).show();
        }
        return true;
    }

    /** Shows longer than this ask before saving. There's no hard limit. */
    static final int LONG_MINUTES = 6 * 60;

    /** A station list's quality outside these isn't believed. */
    private static final int LOWEST_BITRATE = 16;
    private static final int HIGHEST_BITRATE = 2000;

    /** Length of a show in minutes, allowing for overnight (an end before the start runs into the next day). */
    static int lengthMinutes(int startMinute, int endMinute) {
        return ((endMinute - startMinute) % (24 * 60) + 24 * 60) % (24 * 60);
    }

    /**
     * 1.0.33: roughly what a show of this length uses, from the station's quality (kilobits a second) or, if that's
     * not known, about 60 MB an hour.
     */
    private static String dataSize(Context context, int bitrate, int minutes) {
        boolean known = bitrate >= LOWEST_BITRATE && bitrate <= HIGHEST_BITRATE;
        double megabytes = known ? bitrate * 60.0 * minutes / 8000 : minutes;
        if (megabytes >= 995) {
            return context.getString(R.string.record_mobile_gigabytes, megabytes / 1000);
        }
        long rounded = megabytes >= 20 ? Math.round(megabytes / 5) * 5 : Math.max(1, Math.round(megabytes));
        return context.getString(R.string.record_mobile_megabytes, rounded);
    }

    /**
     * "stop today's recording". The station page's long press uses this; the notification's stop button
     * calls the same Recordings.stopToday.
     */
    public static void stopToday(Context context, RecordingStore.Show show) {
        Context app = context.getApplicationContext();
        inBackground(() -> Recordings.stopToday(app, show.id), null);
    }

    /**
     * "stop recording this show", or "start recording this show again" if it's stopped. The long press and
     * the show's ⋮ menu both use this.
     */
    public static void stopOrStartShow(Context context, RecordingStore.Show show, Runnable after) {
        Context app = context.getApplicationContext();
        inBackground(() -> {
            if (show.stopped) {
                Recordings.startShow(app, show);
            } else {
                Recordings.stopShow(app, show);
            }
        }, after);
    }

    private static void inBackground(Runnable work, Runnable after) {
        Single.fromCallable(() -> {
            work.run();
            return true;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(done -> {
                    if (after != null) {
                        after.run();
                    }
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    /**
     * "delete this show": asks first, then deletes its schedule and every recording at once, including the
     * partial file of a running recording. The long press and the show's ⋮ menu both use this.
     */
    public static void confirmRemove(Context context, RecordingStore.Show show, Runnable afterRemoved) {
        Context app = context.getApplicationContext();
        new MaterialAlertDialogBuilder(context)
                .setTitle(context.getString(R.string.record_remove_question, show.name))
                .setMessage(R.string.record_remove_message)
                .setPositiveButton(R.string.yonder_button_delete, (dialog, which) ->
                        Single.fromCallable(() -> {
                            Recordings.remove(app, show);
                            return true;
                        })
                                .subscribeOn(Schedulers.io())
                                .observeOn(AndroidSchedulers.mainThread())
                                .subscribe(done -> {
                                    if (afterRemoved != null) {
                                        afterRemoved.run();
                                    }
                                }, error -> Log.e(TAG, Log.getStackTraceString(error))))
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .show();
    }

    private static final class Choices {
        final List<SmartPlayStore.StoredSmartPlay> others = new ArrayList<>();
        final Set<Long> chosen = new HashSet<>();
        final Set<Long> named = new HashSet<>();
    }

    private static Choices loadChoices(Context context, RecordingStore.Show show, boolean isNew) {
        Choices choices = new Choices();
        if (!isNew) {
            choices.chosen.addAll(Recordings.playsInAll(context, show));
            choices.named.addAll(Recordings.namedIn(context, show.feedId));
        }
        choices.others.addAll(AutoSmartPlays.visible(context, SmartPlayStore.getInstance(context).getAll()));
        return choices;
    }

    private static void afterSave(Context context, RecordingStore.Show show) {
        // 1.0.33: the first show saved may bring the question about radio and mobile data; the rest come after it.
        RadioDataQuestion.showAfterSaving(context, () -> explainRecording(context, show));
    }

    private static void explainRecording(Context context, RecordingStore.Show show) {
        // 1.0.16: the first live recording explains the battery once (only if it's restricted); the alarm
        // question, if needed, comes after it closes.
        if (!BatteryHelp.maybeExplainFirstLive(context, show, () -> askExactAlarm(context, show))) {
            askExactAlarm(context, show);
        }
    }

    private static void askExactAlarm(Context context, RecordingStore.Show show) {
        if (Recordings.usesLive(show) && !Recordings.canScheduleExact(context) && Build.VERSION.SDK_INT >= 31) {
            new MaterialAlertDialogBuilder(context)
                    .setTitle(R.string.record_alarm_title)
                    .setMessage(R.string.record_alarm_message)
                    .setPositiveButton(R.string.record_alarm_allow, (dialog, which) -> {
                        Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:" + context.getPackageName()));
                        try {
                            context.startActivity(intent);
                        } catch (Exception e) {
                            Log.e(TAG, "Could not open alarm settings", e);
                        }
                    })
                    .setNegativeButton(R.string.record_alarm_later, null)
                    .show();
        }
    }

    static List<String> zonesFor(String countryCode) {
        List<String> result = new ArrayList<>();
        if (countryCode != null && !countryCode.isEmpty()) {
            result.addAll(android.icu.util.TimeZone.getAvailableIDs(
                    android.icu.util.TimeZone.SystemTimeZoneType.CANONICAL_LOCATION,
                    countryCode.toUpperCase(Locale.ROOT), null));
        }
        if (result.isEmpty()) {
            for (String id : TimeZone.getAvailableIDs()) {
                if (id.contains("/") && !id.startsWith("Etc/") && !id.startsWith("SystemV/")) {
                    result.add(id);
                }
            }
            Collections.sort(result);
        }
        return result;
    }

    static String zoneLabel(Context context, String id) {
        String city = id.substring(id.lastIndexOf('/') + 1).replace('_', ' ');
        return context.getString(R.string.name_with_detail, city,
                TimeZone.getTimeZone(id).getDisplayName(false, TimeZone.SHORT));
    }
}
