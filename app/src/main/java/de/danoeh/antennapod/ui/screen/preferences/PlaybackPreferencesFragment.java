package de.danoeh.antennapod.ui.screen.preferences;

import android.app.Activity;
import android.content.res.Resources;
import android.os.Build;
import android.os.Bundle;
import androidx.annotation.NonNull;
import androidx.collection.ArrayMap;
import androidx.core.util.Consumer;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.SwitchPreferenceCompat;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.smartplay.app.ResumeDevicesFragment;
import de.danoeh.antennapod.smartplay.app.RewindStepsDialog;
import de.danoeh.antennapod.smartplay.app.SleepSettingsFragment;
import de.danoeh.antennapod.storage.preferences.ControlsPreferences;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.preferences.screen.AnimatedPreferenceFragment;
import de.danoeh.antennapod.ui.screen.feed.preferences.SkipPreferenceDialog;
import de.danoeh.antennapod.event.settings.SoundDefaultsChangedEvent;
import de.danoeh.antennapod.model.feed.VolumeAdaptionSetting;
import de.danoeh.antennapod.ui.screen.feed.preferences.FeedSettingsPreferenceFragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import org.greenrobot.eventbus.EventBus;

import java.util.Map;

public class PlaybackPreferencesFragment extends AnimatedPreferenceFragment {
    private static final String PREF_VOLUME_BOOST_USUAL = "prefVolumeBoostUsualLauncher";
    private static final VolumeAdaptionSetting[] USUAL_VOLUMES = {VolumeAdaptionSetting.OFF,
        VolumeAdaptionSetting.LIGHT_BOOST, VolumeAdaptionSetting.MEDIUM_BOOST, VolumeAdaptionSetting.HEAVY_BOOST};
    private static final int[] INTERRUPTION_SECONDS = {0, 1, 2, 3, 5, 10};
    private static final String PREF_PLAYBACK_REWIND_DELTA_LAUNCHER = "prefPlaybackRewindDeltaLauncher";
    private static final String PREF_PLAYBACK_FAST_FORWARD_DELTA_LAUNCHER = "prefPlaybackFastForwardDeltaLauncher";

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        addPreferencesFromResource(R.xml.preferences_playback);

        setupPlaybackScreen();
        setupControls();
        buildSmartMarkAsPlayedPreference();
        findPreference("prefYonderSleep").setOnPreferenceClickListener(preference -> {
            getParentFragmentManager().beginTransaction()
                    .replace(getId(), new SleepSettingsFragment())
                    .addToBackStack(getString(R.string.sleep_settings_title))
                    .commit();
            return true;
        });
        findPreference("prefHardwareButtonsCategory").setVisible(false);
        findPreference(UserPreferences.PREF_UNPAUSE_ON_HEADSET_RECONNECT).setVisible(false);
        findPreference("prefResumeDevicesLauncher").setOnPreferenceClickListener(preference -> {
            getParentFragmentManager().beginTransaction()
                    .replace(getId(), new ResumeDevicesFragment())
                    .addToBackStack(getString(R.string.controls_reconnect_label))
                    .commit();
            return true;
        });
        findPreference("prefEnqueueDownloaded").setVisible(false);
        findPreference("prefSkipKeepsEpisode").setVisible(false);
        findPreference(UserPreferences.PREF_ENQUEUE_LOCATION).setVisible(false);
    }

    @Override
    public void onStart() {
        super.onStart();
        ((PreferenceActivity) getActivity()).getSupportActionBar().setTitle(R.string.playback_pref);
    }

    private void setupPlaybackScreen() {
        final Activity activity = getActivity();

        setupVolumeBoost();
        findPreference(PREF_PLAYBACK_REWIND_DELTA_LAUNCHER).setOnPreferenceClickListener(preference -> {
            SkipPreferenceDialog.showSkipPreference(activity, SkipPreferenceDialog.SkipDirection.SKIP_REWIND, null);
            return true;
        });
        findPreference(PREF_PLAYBACK_FAST_FORWARD_DELTA_LAUNCHER).setOnPreferenceClickListener(preference -> {
            SkipPreferenceDialog.showSkipPreference(activity, SkipPreferenceDialog.SkipDirection.SKIP_FORWARD, null);
            return true;
        });
        if (Build.VERSION.SDK_INT >= 31) {
            findPreference(UserPreferences.PREF_UNPAUSE_ON_HEADSET_RECONNECT).setVisible(false);
        }

        buildEnqueueLocationPreference();
    }

    /** 1.0.26: rewind, fade in, screen on and interruptions, kept in ControlsPreferences (were Buttons and rewind). */
    private void setupControls() {
        setupSwitch("prefRewindOnResume", ControlsPreferences.isRewindEnabled(), ControlsPreferences::setRewindEnabled);
        setupSwitch("prefFadeIn", ControlsPreferences.fadeIn(), ControlsPreferences::setFadeIn);
        setupSwitch("prefKeepScreenOn", ControlsPreferences.keepScreenOn(), ControlsPreferences::setKeepScreenOn);
        setupSwitch("prefStopWhenSwipedAway", ControlsPreferences.stopWhenSwipedAway(),
                ControlsPreferences::setStopWhenSwipedAway);
        findPreference("prefRewindStepsLauncher").setOnPreferenceClickListener(preference -> {
            RewindStepsDialog.show(requireContext());
            return true;
        });
        String[] sounds = {getString(R.string.controls_notifications_pause),
                getString(R.string.controls_notifications_duck)};
        Preference otherSounds = findPreference("prefOtherSoundsLauncher");
        otherSounds.setSummary(sounds[ControlsPreferences.duckNotifications() ? 1 : 0]);
        otherSounds.setOnPreferenceClickListener(preference -> {
            choose(preference, sounds, ControlsPreferences.duckNotifications() ? 1 : 0, which -> {
                ControlsPreferences.setDuckNotifications(which == 1);
                preference.setSummary(sounds[which]);
            });
            return true;
        });
        String[] seconds = new String[INTERRUPTION_SECONDS.length];
        for (int i = 0; i < seconds.length; i++) {
            seconds[i] = getString(R.string.controls_seconds, INTERRUPTION_SECONDS[i]);
        }
        Preference back = findPreference("prefInterruptionBackLauncher");
        back.setSummary(getString(R.string.controls_interruption_back_sum, seconds[interruptionIndex()]));
        back.setOnPreferenceClickListener(preference -> {
            choose(preference, seconds, interruptionIndex(), which -> {
                ControlsPreferences.setInterruptionBackSeconds(INTERRUPTION_SECONDS[which]);
                preference.setSummary(getString(R.string.controls_interruption_back_sum, seconds[which]));
            });
            return true;
        });
    }

    private static int interruptionIndex() {
        for (int i = 0; i < INTERRUPTION_SECONDS.length; i++) {
            if (INTERRUPTION_SECONDS[i] == ControlsPreferences.getInterruptionBackSeconds()) {
                return i;
            }
        }
        return 0;
    }

    private void setupSwitch(String key, boolean value, Consumer<Boolean> setter) {
        SwitchPreferenceCompat preference = findPreference(key);
        preference.setChecked(value);
        preference.setOnPreferenceChangeListener((changed, checked) -> {
            setter.accept((Boolean) checked);
            return true;
        });
    }

    private void choose(Preference preference, String[] options, int selected, Consumer<Integer> chosen) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(preference.getTitle())
                .setSingleChoiceItems(options, selected, (dialog, which) -> {
                    chosen.accept(which);
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel_label, null)
                .show();
    }

    /**
     * The usual volume boost, for shows and stations left on usual (moved here from Tune › Buttons and rewind ›
     * advanced by coding thread 18). Hidden on phones without boost support.
     */
    private void setupVolumeBoost() {
        Preference boost = findPreference(PREF_VOLUME_BOOST_USUAL);
        if (!VolumeAdaptionSetting.isBoostSupported()) {
            boost.setVisible(false);
            return;
        }
        showVolumeBoost(boost);
        boost.setOnPreferenceClickListener(preference -> {
            CharSequence[] names = new CharSequence[USUAL_VOLUMES.length];
            int selected = 0;
            for (int i = 0; i < USUAL_VOLUMES.length; i++) {
                names[i] = FeedSettingsPreferenceFragment.volumeName(requireContext(), USUAL_VOLUMES[i]);
                if (USUAL_VOLUMES[i] == UserPreferences.getVolumeBoostUsual()) {
                    selected = i;
                }
            }
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.controls_volume_boost)
                    .setSingleChoiceItems(names, selected, (dialog, which) -> {
                        if (USUAL_VOLUMES[which] != UserPreferences.getVolumeBoostUsual()) {
                            UserPreferences.setVolumeBoostUsual(USUAL_VOLUMES[which]);
                            EventBus.getDefault().post(new SoundDefaultsChangedEvent());
                        }
                        showVolumeBoost(boost);
                        dialog.dismiss();
                    })
                    .setNegativeButton(R.string.cancel_label, null)
                    .show();
            return true;
        });
    }

    private void showVolumeBoost(Preference boost) {
        boost.setSummary(getString(R.string.volume_boost_usual_summary,
                FeedSettingsPreferenceFragment.volumeName(requireContext(), UserPreferences.getVolumeBoostUsual())));
    }

    private void buildEnqueueLocationPreference() {
        final Resources res = requireActivity().getResources();
        final Map<String, String> options = new ArrayMap<>();
        {
            String[] keys = res.getStringArray(R.array.enqueue_location_values);
            String[] values = res.getStringArray(R.array.enqueue_location_options);
            for (int i = 0; i < keys.length; i++) {
                options.put(keys[i], values[i]);
            }
        }

        ListPreference pref = requirePreference(UserPreferences.PREF_ENQUEUE_LOCATION);
        pref.setSummary(res.getString(R.string.pref_enqueue_location_sum, options.get(pref.getValue())));

        pref.setOnPreferenceChangeListener((preference, newValue) -> {
            if (!(newValue instanceof String)) {
                return false;
            }
            String newValStr = (String) newValue;
            pref.setSummary(res.getString(R.string.pref_enqueue_location_sum, options.get(newValStr)));
            return true;
        });
    }

    @NonNull
    private <T extends Preference> T requirePreference(@NonNull CharSequence key) {
        // Possibly put it to a common method in abstract base class
        T result = findPreference(key);
        if (result == null) {
            throw new IllegalArgumentException("Preference with key '" + key + "' is not found");

        }
        return result;
    }

    private void buildSmartMarkAsPlayedPreference() {
        final Resources res = getActivity().getResources();

        ListPreference pref = findPreference(UserPreferences.PREF_SMART_MARK_AS_PLAYED_SECS);
        String[] values = res.getStringArray(R.array.smart_mark_as_played_values);
        String[] entries = new String[values.length];
        for (int x = 0; x < values.length; x++) {
            if (x == 0) {
                entries[x] = res.getString(R.string.pref_smart_mark_as_played_disabled);
            } else {
                int v = Integer.parseInt(values[x]);
                if (v < 60) {
                    entries[x] = res.getQuantityString(R.plurals.time_seconds_quantified, v, v);
                } else {
                    v /= 60;
                    entries[x] = res.getQuantityString(R.plurals.time_minutes_quantified, v, v);
                }
            }
        }
        pref.setEntries(entries);
    }
}
