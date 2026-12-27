package de.danoeh.antennapod.ui.screen.preferences;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import androidx.activity.BackEventCompat;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.PreferenceFragmentCompat;
import com.bytehamster.lib.preferencesearch.SearchPreferenceResult;
import com.bytehamster.lib.preferencesearch.SearchPreferenceResultListener;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import de.danoeh.antennapod.ui.common.MessageBar;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.smartplay.app.ButtonTesterFragment;
import de.danoeh.antennapod.smartplay.app.ResumeDevicesFragment;
import de.danoeh.antennapod.smartplay.app.SettingHighlight;
import de.danoeh.antennapod.smartplay.app.SheetView;
import de.danoeh.antennapod.smartplay.app.Sheets;
import de.danoeh.antennapod.smartplay.app.SleepSettingsFragment;
import de.danoeh.antennapod.smartplay.app.UpdateScheduleFragment;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.ui.common.Keyboard;
import de.danoeh.antennapod.ui.common.ToolbarActivity;
import de.danoeh.antennapod.ui.preferences.databinding.SettingsActivityBinding;
import de.danoeh.antennapod.ui.preferences.screen.AutoDownloadPreferencesFragment;
import de.danoeh.antennapod.ui.preferences.screen.AutomaticDeletionPreferencesFragment;
import de.danoeh.antennapod.ui.preferences.screen.NotificationPreferencesFragment;
import de.danoeh.antennapod.ui.preferences.screen.about.AboutFragment;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;
import de.danoeh.antennapod.ui.common.Palette;

/**
 * PreferenceActivity for API 11+. In order to change the behavior of the preference UI, see
 * PreferenceController.
 */
public class PreferenceActivity extends ToolbarActivity implements SearchPreferenceResultListener {
    private static final String FRAGMENT_TAG = "tag_preferences";
    public static final String OPEN_AUTO_DOWNLOAD_SETTINGS = "OpenAutoDownloadSettings";
    public static final String OPEN_PLAYBACK_SETTINGS = "OpenPlaybackSettings";
    public static final String OPEN_SLEEP_SETTINGS = "OpenSleepSettings";
    public static final String OPEN_AUTO_DOWNLOAD_SCREEN = "OpenAutoDownloadScreen";
    public static final String OPEN_DOWNLOADS_SCREEN = "OpenDownloadsScreen";
    public static final String OPEN_PLAYBACK_SCREEN = "OpenPlaybackScreen";
    public static final String OPEN_IMPORT_EXPORT = "OpenImportExport";
    public static final String OPEN_ABOUT = "OpenAbout";
    public static final String OPEN_SCREEN = "OpenScreen";
    public static final String HIGHLIGHT_KEY = "HighlightKey";
    private SettingsActivityBinding binding;
    private SheetView sheet;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
        }

        binding = SettingsActivityBinding.inflate(getLayoutInflater());
        sheet = SheetView.create(this, View.generateViewId());
        // 1.0.21: opened from a world's Tune, the sheet is in that world's colours too (the page is, by its theme).
        int world = getIntent().getIntExtra(ThemeSwitcher.KEY_SHEET_WORLD, -1);
        if (ThemeSwitcher.isWorld(world)) {
            sheet.setPalette(Palette.forWorld(this, world));
        }
        sheet.content().addView(binding.getRoot());
        setContentView(sheet);
        if (ab != null) {
            ab.hide();
        }
        setUpSheet();
        getSupportFragmentManager().registerFragmentLifecycleCallbacks(
                new FragmentManager.FragmentLifecycleCallbacks() {
                    @Override
                    public void onFragmentStarted(@NonNull FragmentManager fm, @NonNull Fragment fragment) {
                        showTitle(fragment);
                    }
                }, false);

        if (getSupportFragmentManager().findFragmentByTag(FRAGMENT_TAG) == null) {
            Fragment first = firstScreen(getIntent());
            getSupportFragmentManager().beginTransaction()
                    .replace(binding.settingsContainer.getId(), first, FRAGMENT_TAG)
                    .commit();
            SettingHighlight.preference(first, getIntent().getStringExtra(HIGHLIGHT_KEY));
        }
        Intent intent = getIntent();
        if (intent.getBooleanExtra(OPEN_AUTO_DOWNLOAD_SETTINGS, false)) {
            openScreen(R.xml.preferences_autodownload);
        }
        if (intent.getBooleanExtra(OPEN_PLAYBACK_SETTINGS, false)) {
            openScreen(R.xml.preferences_playback);
        }
        if (intent.getBooleanExtra(OPEN_SLEEP_SETTINGS, false) && savedInstanceState == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(binding.settingsContainer.getId(), new SleepSettingsFragment())
                    .addToBackStack(getString(R.string.sleep_settings_title))
                    .commit();
        }
    }

    private void setUpSheet() {
        Sheets.skipWindowAnimation(this);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        View frame = (View) sheet.getParent().getParent();
        frame.setFitsSystemWindows(false);
        frame.setPadding(0, 0, 0, 0);
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            v.setPadding(0, 0, 0, insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(frame);
        sheet.bind(binding.getRoot());
        sheet.setTranslationY(getResources().getDisplayMetrics().heightPixels);
        sheet.post(() -> sheet.slideIn(null));
        OnBackPressedCallback back = new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackProgressed(@NonNull BackEventCompat backEvent) {
                sheet.follow(backEvent.getProgress());
            }

            @Override
            public void handleOnBackCancelled() {
                sheet.springBack();
            }

            @Override
            public void handleOnBackPressed() {
                closeTop();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, back);
        sheet.setListener(new SheetView.Listener() {
            @Override
            public void onDragStart(SheetView view, boolean home) {
            }

            @Override
            public void onDragCancelled(SheetView view, boolean home) {
            }

            @Override
            public void onCloseRequested(SheetView view) {
                getOnBackPressedDispatcher().onBackPressed();
            }

            @Override
            public void onHomeRequested(SheetView view) {
                // 1.0.17: the grab bar goes home: the screens underneath close to the worlds, and this one
                // slides away onto them.
                Keyboard.hide(PreferenceActivity.this);
                EventBus.getDefault().postSticky(new Sheets.HomeEvent());
                sheet.slideOut(() -> Sheets.finishQuietly(PreferenceActivity.this));
            }
        });
    }

    private void closeTop() {
        Keyboard.hide(this);
        if (getSupportFragmentManager().getBackStackEntryCount() > 0) {
            sheet.springBack();
            getSupportFragmentManager().popBackStack();
        } else {
            sheet.slideOut(() -> Sheets.finishQuietly(this));
        }
    }

    private void showTitle(Fragment fragment) {
        if (fragment instanceof DialogFragment) {
            return;
        }
        boolean ownTitle = fragment instanceof SleepSettingsFragment || fragment instanceof ResumeDevicesFragment
                || fragment instanceof UpdateScheduleFragment || fragment instanceof ButtonTesterFragment;
        binding.settingsTitle.setVisibility(ownTitle ? View.GONE : View.VISIBLE);
        ActionBar ab = getSupportActionBar();
        if (!ownTitle && ab != null) {
            binding.settingsTitle.setText(ab.getTitle());
        }
    }

    private Fragment firstScreen(Intent intent) {
        PreferenceFragmentCompat chosen = getPreferenceScreen(intent.getIntExtra(OPEN_SCREEN, 0));
        if (chosen != null) {
            return chosen;
        }
        if (intent.getBooleanExtra(OPEN_AUTO_DOWNLOAD_SCREEN, false)) {
            return getPreferenceScreen(R.xml.preferences_autodownload);
        } else if (intent.getBooleanExtra(OPEN_DOWNLOADS_SCREEN, false)) {
            return getPreferenceScreen(R.xml.preferences_downloads);
        } else if (intent.getBooleanExtra(OPEN_PLAYBACK_SCREEN, false)) {
            return getPreferenceScreen(R.xml.preferences_playback);
        } else if (intent.getBooleanExtra(OPEN_IMPORT_EXPORT, false)) {
            return getPreferenceScreen(R.xml.preferences_import_export);
        } else if (intent.getBooleanExtra(OPEN_ABOUT, false)) {
            return new AboutFragment();
        }
        return new MainPreferencesFragment();
    }

    private PreferenceFragmentCompat getPreferenceScreen(int screen) {
        PreferenceFragmentCompat prefFragment = null;

        if (screen == R.xml.preferences_user_interface) {
            prefFragment = new UserInterfacePreferencesFragment();
        } else if (screen == R.xml.preferences_downloads) {
            prefFragment = new DownloadsPreferencesFragment();
        } else if (screen == R.xml.preferences_import_export) {
            prefFragment = new ImportExportPreferencesFragment();
        } else if (screen == R.xml.preferences_autodownload) {
            prefFragment = new AutoDownloadPreferencesFragment();
        } else if (screen == R.xml.preferences_playback) {
            prefFragment = new PlaybackPreferencesFragment();
        } else if (screen == R.xml.preferences_notifications) {
            prefFragment = new NotificationPreferencesFragment();
        } else if (screen == R.xml.preferences_swipe) {
            prefFragment = new SwipePreferencesFragment();
        } else if (screen == R.xml.preferences_auto_deletion) {
            prefFragment = new AutomaticDeletionPreferencesFragment();
        } else if (screen == R.xml.preferences_parental_control) {
            prefFragment = new ParentalControlPreferencesFragment();
        }
        return prefFragment;
    }

    public static int getTitleOfPage(int preferences) {
        if (preferences == R.xml.preferences_downloads) {
            return R.string.downloads_pref;
        } else if (preferences == R.xml.preferences_autodownload) {
            return R.string.pref_automatic_download_title;
        } else if (preferences == R.xml.preferences_playback) {
            return R.string.playback_pref;
        } else if (preferences == R.xml.preferences_import_export) {
            return R.string.import_export_pref;
        } else if (preferences == R.xml.preferences_user_interface) {
            return R.string.user_interface_label;
        } else if (preferences == R.xml.preferences_notifications) {
            return R.string.notification_pref_fragment;
        } else if (preferences == R.xml.feed_settings) {
            return R.string.feed_settings_label;
        } else if (preferences == R.xml.preferences_swipe) {
            return R.string.swipeactions_label;
        } else if (preferences == R.xml.preferences_auto_deletion) {
            return R.string.pref_auto_delete_title;
        } else if (preferences == R.xml.preferences_parental_control) {
            return R.string.pref_parental_control_title;
        }
        return R.string.settings_label;
    }

    public PreferenceFragmentCompat openScreen(int screen) {
        PreferenceFragmentCompat fragment = getPreferenceScreen(screen);
        if (screen == R.xml.preferences_notifications && Build.VERSION.SDK_INT >= 26) {
            Intent intent = new Intent();
            intent.setAction(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(intent);
        } else {
            getSupportFragmentManager().beginTransaction()
                    .replace(binding.settingsContainer.getId(), fragment)
                    .addToBackStack(getString(getTitleOfPage(screen))).commit();
        }


        return fragment;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            closeTop();
            return true;
        }
        return false;
    }

    @Override
    public void onSearchResultClicked(SearchPreferenceResult result) {
        int screen = result.getResourceFile();
        if (screen == R.xml.feed_settings) {
            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
            builder.setTitle(R.string.feed_settings_label);
            builder.setMessage(R.string.pref_feed_settings_dialog_msg);
            builder.setPositiveButton(R.string.yonder_button_ok, null);
            builder.show();
        } else if (screen == R.xml.preferences_notifications) {
            openScreen(screen);
        } else {
            PreferenceFragmentCompat fragment = openScreen(result.getResourceFile());
            result.highlight(fragment);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        EventBus.getDefault().register(this);
    }

    @Override
    protected void onStop() {
        super.onStop();
        EventBus.getDefault().unregister(this);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onEventMainThread(MessageEvent event) {
        Log.d(FRAGMENT_TAG, "onEvent(" + event + ")");
        Snackbar s = MessageBar.make(binding.getRoot(), event.message, Snackbar.LENGTH_LONG);
        if (event.action != null) {
            s.setAction(event.actionText, v -> event.action.accept(this));
        }
        s.show();
    }
}
