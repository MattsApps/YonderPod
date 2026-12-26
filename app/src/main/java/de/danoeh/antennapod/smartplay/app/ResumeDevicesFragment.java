package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Spinner;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.storage.preferences.ControlsPreferences;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;

/** Resume when Bluetooth reconnects: each device's choice. Opened from Playback (1.0.26; the list is 1.0.24's). */
public class ResumeDevicesFragment extends Fragment {
    private static final String[] RESUME_MODES = {ControlsPreferences.RESUME_OFF,
        ControlsPreferences.RESUME_DROPOUT, ControlsPreferences.RESUME_ALWAYS};

    private View root;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        root = ThemeSwitcher.sheetInflater(this, inflater)
                .inflate(R.layout.resume_devices_fragment, container, false);
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        if (getActivity() instanceof AppCompatActivity
                && ((AppCompatActivity) getActivity()).getSupportActionBar() != null) {
            ((AppCompatActivity) getActivity()).getSupportActionBar().setTitle(R.string.controls_reconnect_label);
        }
        showResumeDevices();
    }

    /** 1.0.24: each Bluetooth device Zennor has played through, and wired headphones, with its own choice. */
    private void showResumeDevices() {
        AudioManager audio = (AudioManager) requireContext().getSystemService(Context.AUDIO_SERVICE);
        if (audio != null) {
            for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                if (ControlsPreferences.isBluetooth(device.getType()) && device.getProductName() != null) {
                    ControlsPreferences.rememberDevice(device.getProductName().toString());
                }
            }
        }
        LinearLayout list = root.findViewById(R.id.controls_reconnect_list);
        list.removeAllViews();
        Set<String> known = new TreeSet<>(ControlsPreferences.getKnownDevices());
        root.findViewById(R.id.controls_reconnect_none).setVisibility(known.isEmpty() ? View.VISIBLE : View.GONE);
        for (String name : known) {
            addResumeRow(list, name, name);
        }
        addResumeRow(list, getString(R.string.controls_reconnect_wired), null);
    }

    private void addResumeRow(LinearLayout list, String label, @Nullable String bluetoothName) {
        List<String> options = new ArrayList<>();
        options.add(getString(R.string.controls_reconnect_off));
        options.add(getString(R.string.controls_reconnect_dropout));
        options.add(getString(R.string.controls_reconnect_always));
        Spinner spinner = SettingRows.add(requireContext(), list, label);
        spinner.setAdapter(SettingRows.adapter(requireContext(), options));
        spinner.setSelection(Arrays.asList(RESUME_MODES).indexOf(ControlsPreferences.getResumeMode(bluetoothName)));
        spinner.setOnItemSelectedListener(SettingRows.listener(position ->
                ControlsPreferences.setResumeMode(bluetoothName, RESUME_MODES[position])));
    }
}
