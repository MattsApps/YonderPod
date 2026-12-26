package de.danoeh.antennapod.smartplay.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.storage.preferences.ButtonAction;
import de.danoeh.antennapod.storage.preferences.ButtonPress;
import de.danoeh.antennapod.storage.preferences.ControlsPreferences;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;

/** 1.0.26: Tune › Devices: headset and car buttons, and car mode opening by itself (was half of Buttons and rewind). */
public class DevicesSettingsFragment extends Fragment {
    private View root;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        inflater = ThemeSwitcher.sheetInflater(this, inflater); // 1.0.21: in the colours of the world it's opened in
        root = inflater.inflate(R.layout.devices_settings_fragment, container, false);
        setupButtons(inflater);
        root.findViewById(R.id.controls_test_buttons).setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                TendRows.open(this, new ButtonTesterFragment());
                return;
            }
            getParentFragmentManager().beginTransaction()
                    .replace(getId(), new ButtonTesterFragment())
                    .addToBackStack(getString(R.string.button_tester_title))
                    .commit();
        });
        setupCarMode();
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        if (getActivity() instanceof AppCompatActivity
                && ((AppCompatActivity) getActivity()).getSupportActionBar() != null) {
            ((AppCompatActivity) getActivity()).getSupportActionBar().setTitle(R.string.tune_devices);
        }
    }

    private void setupButtons(LayoutInflater inflater) {
        LinearLayout list = root.findViewById(R.id.controls_buttons);
        List<String> actions = new ArrayList<>();
        for (ButtonAction action : ButtonAction.values()) {
            actions.add(actionLabel(action));
        }
        for (ButtonPress press : ButtonPress.values()) {
            Spinner spinner = SettingRows.add(requireContext(), list, pressLabel(press));
            spinner.setAdapter(SettingRows.adapter(requireContext(), actions));
            spinner.setSelection(ControlsPreferences.getButtonAction(press).ordinal());
            spinner.setOnItemSelectedListener(SettingRows.listener(position ->
                    ControlsPreferences.setButtonAction(press, ButtonAction.values()[position])));
        }
    }

    private final ActivityResultLauncher<String> bluetoothPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                    granted -> chooseCarModeDevices());

    private void setupCarMode() {
        MaterialSwitch auto = root.findViewById(R.id.controls_car_mode_auto);
        View details = root.findViewById(R.id.controls_car_mode_details);
        auto.setChecked(ControlsPreferences.carModeAuto());
        details.setVisibility(auto.isChecked() ? View.VISIBLE : View.GONE);
        auto.setOnCheckedChangeListener((button, checked) -> {
            ControlsPreferences.setCarModeAuto(checked);
            details.setVisibility(checked ? View.VISIBLE : View.GONE);
        });
        showCarModeDevices();
        root.findViewById(R.id.controls_car_mode_choose).setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 31 && ContextCompat.checkSelfPermission(requireContext(),
                    Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT);
            } else {
                chooseCarModeDevices();
            }
        });
    }

    private void showCarModeDevices() {
        Set<String> chosen = new TreeSet<>(ControlsPreferences.getCarModeDevices());
        ((TextView) root.findViewById(R.id.controls_car_mode_devices)).setText(
                TextUtils.join(getString(R.string.list_separator), chosen));
    }

    @SuppressLint("MissingPermission")
    private void chooseCarModeDevices() {
        Set<String> names = new TreeSet<>(ControlsPreferences.getKnownDevices());
        try {
            BluetoothManager manager = (BluetoothManager) requireContext()
                    .getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = manager != null ? manager.getAdapter() : null;
            if (adapter != null) {
                for (BluetoothDevice device : adapter.getBondedDevices()) {
                    if (device.getName() != null) {
                        names.add(device.getName());
                    }
                }
            }
        } catch (SecurityException e) {
            Log.d("DevicesSettings", "No Bluetooth permission");
        }
        names.addAll(ControlsPreferences.getCarModeDevices());
        if (names.isEmpty()) {
            Toast.makeText(requireContext(), R.string.car_mode_no_devices, Toast.LENGTH_LONG).show();
            return;
        }
        String[] items = names.toArray(new String[0]);
        Set<String> chosen = ControlsPreferences.getCarModeDevices();
        boolean[] checked = new boolean[items.length];
        for (int i = 0; i < items.length; i++) {
            checked[i] = chosen.contains(items[i]);
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.car_mode_choose_devices)
                .setMultiChoiceItems(items, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton(R.string.yonder_button_save, (dialog, which) -> {
                    Set<String> selected = new TreeSet<>();
                    for (int i = 0; i < items.length; i++) {
                        if (checked[i]) {
                            selected.add(items[i]);
                        }
                    }
                    ControlsPreferences.setCarModeDevices(selected);
                    showCarModeDevices();
                })
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .show();
    }

    private String pressLabel(ButtonPress press) {
        switch (press) {
            case DOUBLE:
                return getString(R.string.controls_press_double);
            case TRIPLE:
                return getString(R.string.controls_press_triple);
            case LONG:
                return getString(R.string.controls_press_long);
            case NEXT:
                return getString(R.string.controls_press_next);
            case PREVIOUS:
                return getString(R.string.controls_press_previous);
            case SINGLE:
            default:
                return getString(R.string.controls_press_single);
        }
    }

    private String actionLabel(ButtonAction action) {
        switch (action) {
            case SKIP_FORWARD:
                return getString(R.string.controls_action_skip_forward);
            case SKIP_BACK:
                return getString(R.string.controls_action_skip_back);
            case NEXT_EPISODE:
                return getString(R.string.controls_action_next);
            case PREVIOUS_EPISODE:
                return getString(R.string.controls_action_previous);
            case REBUILD_SMART_PLAY:
                return getString(R.string.controls_action_rebuild);
            case PLAY_PAUSE:
            default:
                return getString(R.string.controls_action_play_pause);
        }
    }
}
