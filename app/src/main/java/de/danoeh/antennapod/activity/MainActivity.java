package de.danoeh.antennapod.activity;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.RelativeLayout;
import androidx.activity.BackEventCompat;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StyleRes;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentContainerView;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import com.bumptech.glide.Glide;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.snackbar.Snackbar;
import de.danoeh.antennapod.ui.common.MessageBar;
import de.danoeh.antennapod.BuildConfig;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.event.EpisodeDownloadEvent;
import de.danoeh.antennapod.event.FeedUpdateRunningEvent;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.event.playback.NextUpQuestionEvent;
import de.danoeh.antennapod.event.playback.RadioDataQuestionEvent;
import de.danoeh.antennapod.smartplay.app.NextUpQuestions;
import de.danoeh.antennapod.event.StreamingConfirmationEvent;
import de.danoeh.antennapod.model.download.DownloadStatus;
import de.danoeh.antennapod.net.download.service.feed.FeedUpdateManagerImpl;
import de.danoeh.antennapod.net.download.serviceinterface.DownloadServiceInterface;
import de.danoeh.antennapod.net.download.serviceinterface.FeedUpdateManager;
import de.danoeh.antennapod.net.common.NetworkUtils;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.storage.databasemaintenanceservice.DatabaseMaintenanceWorker;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.storage.preferences.RadioPreferences;
import de.danoeh.antennapod.smartplay.app.BooksTendFragment;
import de.danoeh.antennapod.smartplay.app.FindPodcastsFragment;
import de.danoeh.antennapod.smartplay.app.FolderAccess;
import de.danoeh.antennapod.smartplay.app.FolderReconnect;
import de.danoeh.antennapod.smartplay.app.HomeShortcuts;
import de.danoeh.antennapod.smartplay.app.PodcastsTendFragment;
import de.danoeh.antennapod.smartplay.app.RadioDataQuestion;
import de.danoeh.antennapod.smartplay.app.RadioFragment;
import de.danoeh.antennapod.smartplay.app.SheetView;
import de.danoeh.antennapod.smartplay.app.Sheets;
import de.danoeh.antennapod.actionbutton.DownloadActionButton;
import de.danoeh.antennapod.smartplay.app.TendRows;
import de.danoeh.antennapod.smartplay.app.WorldSurface;
import de.danoeh.antennapod.smartplay.app.MovingFragment;
import de.danoeh.antennapod.smartplay.app.WorldsFragment;
import de.danoeh.antennapod.smartplay.app.WelcomeActivity;
import de.danoeh.antennapod.smartplay.worlds.WorldPages;
import de.danoeh.antennapod.smartplay.app.YonderBackupWorker;
import de.danoeh.antennapod.smartplay.app.CarModeAutoOpener;
import de.danoeh.antennapod.smartplay.app.OldExport;
import de.danoeh.antennapod.storage.preferences.ControlsPreferences;
import de.danoeh.antennapod.ui.appstartintent.MainActivityStarter;
import de.danoeh.antennapod.ui.appstartintent.MediaButtonStarter;
import de.danoeh.antennapod.ui.common.NavigationToolbarActivity;
import de.danoeh.antennapod.ui.common.Palette;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;
import de.danoeh.antennapod.ui.common.ThemeUtils;
import de.danoeh.antennapod.ui.screen.FavoritesFragment;
import de.danoeh.antennapod.ui.screen.PlaybackHistoryFragment;
import de.danoeh.antennapod.ui.screen.download.DownloadLogFragment;
import de.danoeh.antennapod.ui.screen.episode.ItemPagerFragment;
import de.danoeh.antennapod.ui.screen.feed.FeedItemlistFragment;
import de.danoeh.antennapod.ui.screen.playback.audio.AudioPlayerFragment;
import de.danoeh.antennapod.ui.screen.queue.QueueFragment;
import de.danoeh.antennapod.ui.statistics.StatisticsFragment;
import de.danoeh.antennapod.ui.common.BottomSheetBackPressedCallback;
import de.danoeh.antennapod.ui.common.LockableBottomSheetBehavior;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import de.danoeh.antennapod.smartplay.app.PlayingWorld;
import androidx.appcompat.view.ContextThemeWrapper;

/**
 * The activity that is shown when the user launches the app.
 */
public class MainActivity extends AppCompatActivity implements NavigationToolbarActivity {
    private final CarModeAutoOpener carModeAutoOpener = new CarModeAutoOpener(this);
    private final FolderReconnect folderReconnect = new FolderReconnect(this);
    /** 1.0.31: until the first intent is dealt with, Zennor has only just opened. */
    private boolean justOpened;

    private static final String TAG = "MainActivity";
    public static final String MAIN_FRAGMENT_TAG = "main";

    public static final String PREF_NAME = "MainActivityPrefs";
    public static final String PREF_IS_FIRST_LAUNCH = "prefMainActivityIsFirstLaunch";

    /** Opens one of the worlds (WorldSurface.RADIO, for example), as the recording notification does. */
    public static final String EXTRA_OPEN_WORLD = "open_world";
    /** 1.0.20: opens battery help (the "Couldn't record" notification). */
    public static final String EXTRA_BATTERY_HELP = "battery_help";
    /** 1.0.30: opened from the app icon: a fresh launch opens on the world of the last thing played. */
    public static final String EXTRA_FRESH_LAUNCH = "fresh_launch";
    public static final String KEY_GENERATED_VIEW_ID = "generated_view_id";
    private static final String KEY_WORLDS_HIDDEN = "worlds_hidden";
    private static final String KEY_SHEETS = "sheets";
    private static final String KEY_WORLD = "world";
    private static final String KEY_STATE_VERSION = "state_version";

    private LockableBottomSheetBehavior<FragmentContainerView> sheetBehavior;
    private BottomSheetBackPressedCallback bottomSheetBackPressedCallback;
    private OnBackPressedCallback openDefaultPageBackPressedCallback;
    private int lastTheme = 0;
    private Insets systemBarInsets = Insets.NONE;
    private FrameLayout worldsContainer;
    /** 1.0.32: the mobile data question, while it's showing. */
    @Nullable
    private AlertDialog streamQuestion;
    private View mainView;
    private FrameLayout sheetStack;
    private SheetView mainSheet;
    private final List<SheetView> childSheets = new ArrayList<>();
    private SheetView closingSheet;
    private boolean sheetsOpen;
    private int currentWorld = WorldSurface.PODCASTS;
    /** 1.0.21: the world whose sheet a child page was opened on (in the page's arguments). */
    public static final String KEY_SHEET_WORLD = TendRows.KEY_SHEET_WORLD;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        lastTheme = ThemeSwitcher.getNoTitleTheme(this);
        setTheme(lastTheme);
        if (savedInstanceState != null) {
            folderReconnect.restore(savedInstanceState);
        }
        if (savedInstanceState != null
                || (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
            getIntent().removeExtra(HomeShortcuts.EXTRA_SHORTCUT); // reopened, not tapped again: nothing plays
        }
        justOpened = savedInstanceState == null;
        if (savedInstanceState != null
                && savedInstanceState.getInt(KEY_STATE_VERSION, 0) != BuildConfig.VERSION_CODE) {
            // 1.0.23: screens saved by another version may be gone (the old Home screen), so start afresh.
            savedInstanceState = null;
        }
        if (savedInstanceState != null) {
            ensureGeneratedViewIdGreaterThan(savedInstanceState.getInt(KEY_GENERATED_VIEW_ID, 0));
        }
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.main);
        worldsContainer = new FrameLayout(this);
        worldsContainer.setId(R.id.worlds_container);
        worldsContainer.setClickable(true);
        ((ViewGroup) findViewById(android.R.id.content)).addView(worldsContainer, 0,
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mainView = findViewById(R.id.main_view);
        sheetStack = findViewById(R.id.sheet_stack);
        mainSheet = findViewById(R.id.main_sheet);
        mainSheet.setMoving(mainView);
        mainSheet.setListener(sheetListener);
        if (savedInstanceState != null) {
            currentWorld = savedInstanceState.getInt(KEY_WORLD, WorldSurface.PODCASTS);
            sheetsOpen = savedInstanceState.getBoolean(KEY_WORLDS_HIDDEN, false);
            int[] sheets = savedInstanceState.getIntArray(KEY_SHEETS);
            if (sheets != null) {
                for (int id : sheets) {
                    addSheet(SheetView.create(this, id), false);
                }
            }
        } else if (getIntent().getBooleanExtra(MainActivityStarter.EXTRA_OPEN_PLAYING_WORLD, false)) {
            currentWorld = PlayingWorld.last(this); // starts there, so the worlds don't jump once it's looked up
        } else if (getIntent().getBooleanExtra(EXTRA_FRESH_LAUNCH, false)) {
            currentWorld = PlayingWorld.toOpen(this);
        } else if (getIntent().hasExtra(HomeShortcuts.EXTRA_SHORTCUT)) {
            currentWorld = HomeShortcuts.worldOf(getIntent().getStringExtra(HomeShortcuts.EXTRA_SHORTCUT));
        }
        mainSheet.setPalette(sheetPalette());
        mainView.setVisibility(sheetsOpen ? View.VISIBLE : View.INVISIBLE);
        worldsContainer.setVisibility(sheetsOpen ? View.INVISIBLE : View.VISIBLE);
        getSupportFragmentManager().registerFragmentLifecycleCallbacks(sheetBinder, false);
        checkFirstLaunch();

        openDefaultPageBackPressedCallback = new OpenDefaultPageBackPressedCallback();

        // Consume navigation bar insets - we apply them in setPlayerVisible()
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main_view), (v, insets) -> {
            systemBarInsets = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            updateInsets();
            // 1.0.33: the keyboard is measured from the bottom of the screen, but pages end above the mini player and
            // the phone's buttons. Without this, that much showed as an empty strip above the keyboard.
            Insets keyboard = insets.getInsets(WindowInsetsCompat.Type.ime());
            return new WindowInsetsCompat.Builder(insets)
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.NONE)
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(keyboard.left, keyboard.top, keyboard.right,
                            Math.max(0, keyboard.bottom - belowPages())))
                    .build();
        });

        final FragmentManager fm = getSupportFragmentManager();
        fm.addOnBackStackChangedListener(this::updateMainBackCallbackEnabledState);
        if (fm.findFragmentByTag(MAIN_FRAGMENT_TAG) == null) {
            loadFragment(tendFor(currentWorld));
        }

        FragmentTransaction transaction = fm.beginTransaction();
        playerWorld = PlayingWorld.last(this);
        transaction.replace(R.id.audioplayerFragment, newPlayer(playerWorld), AudioPlayerFragment.TAG);
        transaction.replace(R.id.worlds_container, WorldsFragment.newInstance(currentWorld), WorldsFragment.TAG);
        transaction.commit();

        FragmentContainerView bottomSheet = findViewById(R.id.audioplayerFragment);
        sheetBehavior = (LockableBottomSheetBehavior<FragmentContainerView>) BottomSheetBehavior.from(bottomSheet);
        sheetBehavior.setHideable(false);
        sheetBehavior.addBottomSheetCallback(bottomSheetCallback);
        bottomSheetBackPressedCallback = new BottomSheetBackPressedCallback(false, sheetBehavior, bottomSheet);

        FeedUpdateManager.getInstance().restartUpdateAlarm(this, false);
        YonderBackupWorker.schedule(this, false);
        if (savedInstanceState == null) {
            WelcomeActivity.maybeShow(this);
        }
        DatabaseMaintenanceWorker.enqueueIfNeeded(this);

        WorkManager.getInstance(this)
                .getWorkInfosByTagLiveData(FeedUpdateManagerImpl.WORK_TAG_FEED_UPDATE)
                .observe(this, workInfos -> {
                    boolean isRefreshingFeeds = false;
                    for (WorkInfo workInfo : workInfos) {
                        if (workInfo.getState() == WorkInfo.State.RUNNING) {
                            isRefreshingFeeds = true;
                        } else if (workInfo.getState() == WorkInfo.State.ENQUEUED) {
                            isRefreshingFeeds = true;
                        }
                    }
                    EventBus.getDefault().postSticky(new FeedUpdateRunningEvent(isRefreshingFeeds));
                });
        WorkManager.getInstance(this)
                .getWorkInfosByTagLiveData(DownloadServiceInterface.WORK_TAG)
                .observe(this, workInfos -> {
                    Map<String, DownloadStatus> updatedEpisodes = new HashMap<>();
                    for (WorkInfo workInfo : workInfos) {
                        String downloadUrl = null;
                        for (String tag : workInfo.getTags()) {
                            if (tag.startsWith(DownloadServiceInterface.WORK_TAG_EPISODE_URL)) {
                                downloadUrl = tag.substring(DownloadServiceInterface.WORK_TAG_EPISODE_URL.length());
                            }
                        }
                        if (downloadUrl == null) {
                            continue;
                        }
                        int status;
                        if (workInfo.getState() == WorkInfo.State.RUNNING) {
                            status = DownloadStatus.STATE_RUNNING;
                        } else if (workInfo.getState() == WorkInfo.State.ENQUEUED
                                || workInfo.getState() == WorkInfo.State.BLOCKED) {
                            status = DownloadStatus.STATE_QUEUED;
                        } else {
                            status = DownloadStatus.STATE_COMPLETED;
                        }
                        int progress = workInfo.getProgress().getInt(DownloadServiceInterface.WORK_DATA_PROGRESS, -1);
                        if (progress == -1 && status != DownloadStatus.STATE_COMPLETED) {
                            status = DownloadStatus.STATE_QUEUED;
                            progress = 0;
                        }
                        if (updatedEpisodes.containsKey(downloadUrl) && status == DownloadStatus.STATE_COMPLETED) {
                            continue; // In case of a duplicate, prefer running/queued over completed
                        }
                        updatedEpisodes.put(downloadUrl, new DownloadStatus(status, progress));
                    }
                    DownloadServiceInterface.get().setCurrentDownloads(updatedEpisodes);
                    EventBus.getDefault().postSticky(new EpisodeDownloadEvent(updatedEpisodes));
                });
    }

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateInsets();
    }

    /**
     * View.generateViewId stores the current ID in a static variable.
     * When the process is killed, the variable gets reset.
     * This makes sure that we do not get ID collisions
     * and therefore errors when trying to restore state from another view.
     */
    @SuppressWarnings("StatementWithEmptyBody")
    private void ensureGeneratedViewIdGreaterThan(int minimum) {
        while (View.generateViewId() <= minimum) {
            // Generate new IDs
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_GENERATED_VIEW_ID, View.generateViewId());
        outState.putBoolean(KEY_WORLDS_HIDDEN, worldsHidden());
        outState.putInt(KEY_WORLD, currentWorld);
        folderReconnect.save(outState);
        outState.putInt(KEY_STATE_VERSION, BuildConfig.VERSION_CODE);
        int[] sheets = new int[childSheets.size()];
        for (int i = 0; i < sheets.length; i++) {
            sheets[i] = childSheets.get(i).contentId();
        }
        outState.putIntArray(KEY_SHEETS, sheets);
    }

    private final BottomSheetBehavior.BottomSheetCallback bottomSheetCallback = new AntennaPodBottomSheetCallback();

    private class AntennaPodBottomSheetCallback extends BottomSheetBehavior.BottomSheetCallback {
        @Override
        public void onStateChanged(@NonNull View view, int state) {
            if (state == BottomSheetBehavior.STATE_COLLAPSED) {
                onSlide(view, 0.0f);
                bottomSheetBackPressedCallback.setEnabled(false);
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else if (state == BottomSheetBehavior.STATE_EXPANDED) {
                onSlide(view, 1.0f);
                bottomSheetBackPressedCallback.setEnabled(true);
                if (ControlsPreferences.keepScreenOn()) {
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
            } else if (state == BottomSheetBehavior.STATE_HIDDEN) {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                PlaybackController.bindToMedia3Service(MainActivity.this, controller -> {
                    controller.clearMediaItems();
                    controller.stop();
                });
                PlaybackPreferences.writeNoMediaPlaying();
                setPlayerVisible(false);
                bottomSheetBackPressedCallback.setEnabled(false);
            }
        }

        @Override
        public void onSlide(@NonNull View view, float slideOffset) {
            AudioPlayerFragment audioPlayer = (AudioPlayerFragment) getSupportFragmentManager()
                    .findFragmentByTag(AudioPlayerFragment.TAG);
            if (audioPlayer == null) {
                return;
            }

            if (slideOffset == 0.0f) { //STATE_COLLAPSED
                audioPlayer.scrollToPage(AudioPlayerFragment.POS_COVER);
            }

            audioPlayer.fadePlayerToToolbar(slideOffset);
        }
    }

    @Override
    public void setupToolbarToggle(@NonNull MaterialToolbar toolbar, boolean displayUpArrow) {
        if (!displayUpArrow) {
            toolbar.setNavigationIcon(null);
        } else {
            toolbar.setNavigationIcon(ThemeUtils.getDrawableFromAttr(this, R.attr.homeAsUpIndicator));
            toolbar.setNavigationOnClickListener(v -> getSupportFragmentManager().popBackStack());
        }
    }

    private void checkFirstLaunch() {
        SharedPreferences prefs = getSharedPreferences(PREF_NAME, MODE_PRIVATE);
        if (prefs.getBoolean(PREF_IS_FIRST_LAUNCH, true)) {
            FeedUpdateManager.getInstance().restartUpdateAlarm(this, true);

            SharedPreferences.Editor edit = prefs.edit();
            edit.putBoolean(PREF_IS_FIRST_LAUNCH, false);
            edit.apply();
        }
    }

    public LockableBottomSheetBehavior<FragmentContainerView> getBottomSheet() {
        return sheetBehavior;
    }

    private void updateInsets() {
        setPlayerVisible(findViewById(R.id.audioplayerFragment).getVisibility() == View.VISIBLE);
    }

    /** 1.0.21: the world whose colours the player and mini player are drawn in (the world of what's playing). */
    private int playerWorld = WorldSurface.PODCASTS;

    private AudioPlayerFragment newPlayer(int world) {
        AudioPlayerFragment player = new AudioPlayerFragment();
        Bundle args = new Bundle();
        args.putInt(ThemeSwitcher.KEY_SHEET_WORLD, world);
        player.setArguments(args);
        paintPlayer(world);
        return player;
    }

    /** The player's sheet and the strip under the mini player, in the world's colours. */
    private void paintPlayer(int world) {
        Context colours = new ContextThemeWrapper(this, ThemeSwitcher.getWorldTheme(this, world));
        View sheet = findViewById(R.id.audioplayerFragment);
        if (sheet != null) {
            sheet.setBackgroundColor(ThemeUtils.getColorFromAttr(colours, android.R.attr.colorBackground));
        }
        paintStrip();
    }

    /** Behind the phone's buttons: the mini player's colour, or the page's when the mini player isn't showing. */
    private void paintStrip() {
        View strip = findViewById(R.id.bottom_padding);
        View player = findViewById(R.id.audioplayerFragment);
        if (strip == null || player == null) {
            return;
        }
        strip.setBackgroundColor(player.getVisibility() == View.VISIBLE
                ? Palette.forWorld(this, playerWorld).raised : sheetPalette().background);
    }

    /**
     * 1.0.21: what's playing belongs to another world than the player was drawn for: the player and mini player
     * are drawn again in that world's colours (a podcast in Podcasts', radio in Radio's, files in Files').
     */
    public void onPlayingWorld(int world) {
        if (world == playerWorld || isFinishing() || getSupportFragmentManager().isStateSaved()) {
            return;
        }
        playerWorld = world;
        PlayingWorld.remember(this, world);
        getSupportFragmentManager().beginTransaction()
                .replace(R.id.audioplayerFragment, newPlayer(world), AudioPlayerFragment.TAG)
                .commit();
    }

    /** How far above the bottom of the screen pages end: the phone's buttons, and the mini player if it's showing. */
    private int belowPages() {
        boolean player = findViewById(R.id.audioplayerFragment).getVisibility() == View.VISIBLE;
        return systemBarInsets.bottom
                + (player ? (int) getResources().getDimension(R.dimen.external_player_height) : 0);
    }

    public void setPlayerVisible(boolean visible) {
        if (visible != (findViewById(R.id.audioplayerFragment).getVisibility() == View.VISIBLE)) {
            ViewCompat.requestApplyInsets(findViewById(R.id.main_view));
        }
        getBottomSheet().setLocked(!visible);
        findViewById(R.id.audioplayerFragment).setVisibility(visible ? View.VISIBLE : View.GONE);
        paintStrip();
        if (visible) {
            bottomSheetCallback.onStateChanged(null, getBottomSheet().getState()); // Update toolbar visibility
        } else {
            getBottomSheet().setState(BottomSheetBehavior.STATE_COLLAPSED);
        }
        View bottomPaddingView = findViewById(R.id.bottom_padding);
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) bottomPaddingView.getLayoutParams();
        params.height = systemBarInsets.bottom;
        bottomPaddingView.setLayoutParams(params);

        int externalPlayerHeight = (int) getResources().getDimension(R.dimen.external_player_height);
        View sheets = findViewById(R.id.sheet_stack);
        params = (ViewGroup.MarginLayoutParams) sheets.getLayoutParams();
        params.setMargins(systemBarInsets.left, 0, systemBarInsets.right, (visible ? externalPlayerHeight : 0));
        sheets.setLayoutParams(params);
        sheetBehavior.setPeekHeight(externalPlayerHeight);
        sheetBehavior.setHideable(true);
        sheetBehavior.setGestureInsetBottomIgnored(true);

        FragmentContainerView playerView = findViewById(R.id.playerFragment);
        ViewGroup.MarginLayoutParams playerParams = (ViewGroup.MarginLayoutParams) playerView.getLayoutParams();
        playerParams.setMargins(systemBarInsets.left, 0, systemBarInsets.right, 0);
        playerView.setLayoutParams(playerParams);
        RelativeLayout playerContent = findViewById(R.id.playerContent);
        playerContent.setPadding(systemBarInsets.left, systemBarInsets.top, systemBarInsets.right, 0);
    }

    /** Zennor's screen for a tag from a shortcut or notification, or null for one of AntennaPod's old screens. */
    @Nullable
    private Fragment createFragmentInstance(String tag, Bundle args) {
        Log.d(TAG, "loadFragment(tag: " + tag + ", args: " + args + ")");
        Fragment fragment;
        switch (tag) {
            case QueueFragment.TAG:
                fragment = new QueueFragment();
                break;
            case PlaybackHistoryFragment.TAG:
                fragment = new PlaybackHistoryFragment();
                break;
            case FavoritesFragment.TAG:
                fragment = new FavoritesFragment();
                break;
            case StatisticsFragment.TAG:
                fragment = new StatisticsFragment();
                break;
            case RadioFragment.TAG:
                fragment = new RadioFragment();
                break;
            default:
                return null;
        }
        if (args != null) {
            fragment.setArguments(args);
        }
        return fragment;
    }

    public void loadFeedFragmentById(long feedId, Bundle args) {
        Fragment fragment = FeedItemlistFragment.newInstance(feedId);
        if (args != null) {
            fragment.setArguments(args);
        }
        loadFragment(fragment);
    }

    public void loadFragment(Fragment fragment) {
        TendRows.statusBar(this, sheetPalette());
        FragmentManager fragmentManager = getSupportFragmentManager();
        // Clear all synchronously to avoid conflicting with predictive back gesture cancellation
        fragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        FragmentTransaction t = fragmentManager.beginTransaction();
        t.replace(R.id.main_content_view, fragment, MAIN_FRAGMENT_TAG);
        // TODO: we have to allow state loss here
        // since this function can get called from an AsyncTask which
        // could be finishing after our app has already committed state
        // and is about to get shutdown.  What we *should* do is
        // not commit anything in an AsyncTask, but that's a bigger
        // change than we want now.
        t.commitNowAllowingStateLoss();
        updateMainBackCallbackEnabledState();
    }

    public void loadChildFragment(Fragment fragment) {
        Objects.requireNonNull(fragment);
        TendRows.statusBar(this, sheetPalette());
        // 1.0.21: the page knows which world's sheet it opens on, so a show page opened in Radio can use Radio's
        // colours (kept in its arguments, so it survives the page being recreated).
        if (!fragment.isAdded() && !fragment.isStateSaved()) {
            Bundle args = fragment.getArguments() != null ? fragment.getArguments() : new Bundle();
            args.putInt(KEY_SHEET_WORLD, currentWorld);
            fragment.setArguments(args);
        }
        SheetView sheet = SheetView.create(this, View.generateViewId());
        addSheet(sheet, true);
        getSupportFragmentManager().beginTransaction()
                .hide(getSupportFragmentManager().findFragmentByTag(MAIN_FRAGMENT_TAG))
                .add(sheet.contentId(), fragment, MAIN_FRAGMENT_TAG)
                .addToBackStack(null)
                .commit();
        updateMainBackCallbackEnabledState();
    }

    private Palette sheetPalette() {
        return Palette.forWorld(this, currentWorld);
    }

    private void addSheet(SheetView sheet, boolean animate) {
        sheetStack.addView(sheet, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        childSheets.add(sheet);
        sheet.setPalette(sheetPalette());
        sheet.setListener(sheetListener);
        sheet.setHomeMoving(mainView);
        sheet.setElevation(8 * getResources().getDisplayMetrics().density);
        sheet.content().setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {
                if (sheet.content().getChildCount() == 0) {
                    removeSheet(sheet);
                }
            }
        });
        ViewCompat.requestApplyInsets(sheet);
        if (animate) {
            sheet.slideIn(null);
        }
    }

    private void removeSheet(SheetView sheet) {
        if (!childSheets.remove(sheet)) {
            return;
        }
        if (closingSheet == sheet) {
            closingSheet = null;
        }
        if (sheet.isShowing() && sheetsOpen) {
            sheet.slideOut(() -> sheetStack.removeView(sheet));
        } else {
            sheetStack.removeView(sheet);
        }
    }

    @Nullable
    private SheetView sheetFor(int containerId) {
        if (containerId == R.id.main_content_view) {
            return mainSheet;
        }
        for (SheetView sheet : childSheets) {
            if (sheet.contentId() == containerId) {
                return sheet;
            }
        }
        return null;
    }

    private SheetView topSheet() {
        return childSheets.isEmpty() ? mainSheet : childSheets.get(childSheets.size() - 1);
    }

    private void revealBelow(SheetView sheet, boolean show) {
        if (sheet == mainSheet) {
            worldsContainer.setVisibility(show || !sheetsOpen ? View.VISIBLE : View.INVISIBLE);
            return;
        }
        int index = childSheets.indexOf(sheet);
        SheetView below = index > 0 ? childSheets.get(index - 1) : mainSheet;
        Fragment fragment = getSupportFragmentManager().findFragmentById(below.contentId());
        if (fragment != null && fragment.getView() != null) {
            fragment.getView().setVisibility(show || !fragment.isHidden() ? View.VISIBLE : View.GONE);
        }
    }

    private final FragmentManager.FragmentLifecycleCallbacks sheetBinder =
            new FragmentManager.FragmentLifecycleCallbacks() {
        @Override
        public void onFragmentViewCreated(@NonNull FragmentManager fm, @NonNull Fragment fragment,
                                          @NonNull View view, @Nullable Bundle state) {
            SheetView sheet = sheetFor(fragment.getId());
            if (sheet != null) {
                sheet.bind(view);
            }
        }

        @Override
        public void onFragmentViewDestroyed(@NonNull FragmentManager fm, @NonNull Fragment fragment) {
            SheetView sheet = sheetFor(fragment.getId());
            if (sheet != null) {
                sheet.unbind(fragment.getView());
            }
        }
    };

    private final SheetView.Listener sheetListener = new SheetView.Listener() {
        @Override
        public void onDragStart(SheetView sheet, boolean home) {
            revealBelow(home ? mainSheet : sheet, true);
        }

        @Override
        public void onDragCancelled(SheetView sheet, boolean home) {
            revealBelow(home ? mainSheet : sheet, false);
        }

        @Override
        public void onHomeRequested(SheetView sheet) {
            goHome(true);
        }

        @Override
        public void onCloseRequested(SheetView sheet) {
            closingSheet = sheet;
            getOnBackPressedDispatcher().onBackPressed();
            if (closingSheet == sheet) {
                closingSheet = null;
                sheet.springBack();
            }
        }
    };

    private void restartActivity() {
        finish();
        startActivity(new Intent(this, MainActivity.class));
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        @StyleRes int requiredTheme = ThemeSwitcher.getNoTitleTheme(this);
        if (requiredTheme != lastTheme) {
            restartActivity();
        }
    }

    @Override
    protected void onRestoreInstanceState(@NonNull Bundle savedInstanceState) {
        if (savedInstanceState.getInt(KEY_STATE_VERSION, 0) != BuildConfig.VERSION_CODE) {
            return;
        }
        super.onRestoreInstanceState(savedInstanceState);

        if (getBottomSheet().getState() == BottomSheetBehavior.STATE_EXPANDED) {
            bottomSheetCallback.onSlide(null, 1.0f);
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        EventBus.getDefault().register(this);
        getOnBackPressedDispatcher().addCallback(this, openDefaultPageBackPressedCallback);
        getOnBackPressedDispatcher().addCallback(this, bottomSheetBackPressedCallback);
    }

    @Override
    protected void onPause() {
        super.onPause();
        carModeAutoOpener.stop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        carModeAutoOpener.start();
        handleNavIntent();

        if (lastTheme != ThemeSwitcher.getNoTitleTheme(this)) {
            restartActivity();
        }
        NextUpQuestions.showPending(this);
        // 1.0.32: a stream stopped because only mobile data was left, while Zennor wasn't on screen.
        StreamingConfirmationEvent waiting = EventBus.getDefault().getStickyEvent(StreamingConfirmationEvent.class);
        if (waiting != null && !(waiting.liveRadio ? NetworkUtils.isRadioAllowed()
                : NetworkUtils.isStreamingAllowed())) {
            onStreamingConfirmation(waiting);
        } else if (waiting != null) {
            EventBus.getDefault().removeStickyEvent(waiting); // back on Wi-Fi since
        }
        RadioDataQuestion.showWaiting(this);
        FolderAccess.showAfterRestore(this);
        OldExport.showOnce(this, shownWorld());
    }

    /** 1.0.31: opens the picker at a folder Zennor needs permission to read again. */
    public void reconnectFolder(Feed feed) {
        folderReconnect.start(feed);
    }

    /** 1.0.33: live radio started with Zennor on screen: the question goes over it, and the sound carries on. */
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onRadioDataQuestion(RadioDataQuestionEvent event) {
        RadioDataQuestion.showWaiting(this);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onNextUpQuestion(NextUpQuestionEvent event) {
        NextUpQuestions.showPending(this);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        lastTheme = ThemeSwitcher.getNoTitleTheme(this); // Don't recreate activity when a result is pending
    }

    @Override
    protected void onStop() {
        super.onStop();
        EventBus.getDefault().unregister(this);
    }

    @Override
    protected void onDestroy() {
        if (streamQuestion != null) {
            streamQuestion.dismiss();
        }
        RadioDataQuestion.close(this);
        OldExport.close(this);
        super.onDestroy();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        Glide.get(this).trimMemory(level);
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        Glide.get(this).clearMemory();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            if (getSupportFragmentManager().getBackStackEntryCount() > 0) {
                getSupportFragmentManager().popBackStack();
            }
            return true;
        } else {
            return super.onOptionsItemSelected(item);
        }
    }

    private void updateMainBackCallbackEnabledState() {
        openDefaultPageBackPressedCallback.setEnabled(worldsHidden());
    }

    public boolean worldsHidden() {
        return sheetsOpen;
    }

    public void openWorld(int world) {
        loadTend(world);
        hideWorlds();
    }

    /** Puts a world's own page on the main sheet, without showing the sheet. */
    private void loadTend(int world) {
        setWorld(world);
        loadFragment(tendFor(world));
    }

    private void setWorld(int world) {
        currentWorld = world;
        Palette palette = sheetPalette();
        mainSheet.setPalette(palette);
        for (SheetView sheet : childSheets) {
            sheet.setPalette(palette);
        }
        paintStrip();
    }

    private static Fragment tendFor(int world) {
        if (world == WorldSurface.RADIO) {
            return new RadioFragment();
        }
        return world == WorldSurface.BOOKS ? new BooksTendFragment() : new PodcastsTendFragment();
    }

    /** A main page that has nothing under it was closed (its show was deleted): the world page takes its place. */
    public void openCurrentWorld() {
        openWorld(currentWorld);
    }

    /**
     * 1.0.23: a tap on the widget or the playback notification opens the world of what's loaded. Looked up here,
     * as playerWorld is only as fresh as the last time the player was drawn.
     */
    private void openPlayingWorld() {
        goHome(false);
        sheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        Context app = getApplicationContext();
        Disposable ignored = Maybe.fromCallable(() -> {
            FeedMedia media = DBReader.getFeedMedia(PlaybackPreferences.getCurrentlyPlayingFeedMediaId());
            return media != null ? PlayingWorld.of(app, media) : null;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(world -> {
                    Fragment worlds = getSupportFragmentManager().findFragmentByTag(WorldsFragment.TAG);
                    if (!isFinishing() && !isDestroyed() && worlds instanceof WorldsFragment) {
                        ((WorldsFragment) worlds).jumpToWorld(world);
                    }
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    /** 1.0.31: shows a world, with no page or player over it. */
    public void showWorld(int world) {
        goHome(false);
        sheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        jumpToWorld(world);
    }

    private void jumpToWorld(int world) {
        Fragment worlds = getSupportFragmentManager().findFragmentByTag(WorldsFragment.TAG);
        if (worlds instanceof WorldsFragment) {
            ((WorldsFragment) worlds).jumpToWorld(world);
        }
    }

    /** 1.0.31: opens a show's page, on its world's own page. Plays nothing. */
    public void openShow(int world, long feedId) {
        sheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        jumpToWorld(world);
        openWorld(world);
        loadChildFragment(FeedItemlistFragment.newInstance(feedId));
    }

    /** 1.0.36: opens a page of Tune's, in the colours of the world that's showing. */
    public void openPage(Fragment page) {
        sheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        if (!worldsHidden()) {
            openWorld(shownWorld());
        }
        loadChildFragment(page);
    }

    /** 1.0.23: opening the player from the worlds leaves the playing world's page under it. */
    private void hideWorldsUnderPlayer() {
        if (!worldsHidden() && currentWorld != playerWorld) {
            loadTend(playerWorld);
        }
        hideWorlds();
    }

    public void openPlayer() {
        hideWorldsUnderPlayer();
        sheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        bottomSheetCallback.onSlide(null, 1.0f);
    }

    public void openPlaylist() {
        Fragment worlds = getSupportFragmentManager().findFragmentByTag(WorldsFragment.TAG);
        if (!worldsHidden() && worlds instanceof WorldsFragment
                && WorldPages.isWorld(((WorldsFragment) worlds).currentPage())) {
            setWorld(((WorldsFragment) worlds).currentPage()); // in the colours of the world it's opened from
        }
        loadFragment(new QueueFragment());
        hideWorlds();
    }

    public void hideWorlds() {
        if (worldsHidden()) {
            return;
        }
        sheetsOpen = true;
        TendRows.statusBar(this, sheetPalette());
        worldsContainer.setVisibility(View.VISIBLE);
        mainView.setVisibility(View.VISIBLE);
        mainSheet.slideIn(() -> {
            if (sheetsOpen) {
                worldsContainer.setVisibility(View.INVISIBLE);
            }
        });
        updateMainBackCallbackEnabledState();
    }

    public void refreshWorlds() {
        Fragment worlds = getSupportFragmentManager().findFragmentByTag(WorldsFragment.TAG);
        if (worlds instanceof WorldsFragment && ((WorldsFragment) worlds).isOutOfDate()
                && !getSupportFragmentManager().isStateSaved()) {
            int page = ((WorldsFragment) worlds).currentPage();
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.worlds_container, WorldsFragment.newInstance(page), WorldsFragment.TAG)
                    .commitNow();
        }
    }

    /**
     * 1.0.17: the grab bar goes straight home to the worlds from any depth: the whole stack slides away together
     * (from wherever a pull left it) and every sheet on it is closed.
     */
    public void goHome(boolean animate) {
        closingSheet = null;
        if (!worldsHidden()) {
            mainView.animate().cancel();
            mainView.setTranslationY(0);
            return;
        }
        showWorlds(animate, () -> {
            FragmentManager fm = getSupportFragmentManager();
            if (!fm.isStateSaved() && fm.getBackStackEntryCount() > 0) {
                fm.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
            }
        });
    }

    @Subscribe(sticky = true, threadMode = ThreadMode.MAIN)
    public void onHomeRequested(Sheets.HomeEvent event) {
        EventBus.getDefault().removeStickyEvent(event);
        if (SystemClock.elapsedRealtime() - event.at < 10_000) {
            goHome(false);
        }
    }

    public void showWorlds() {
        showWorlds(true, null);
    }

    private void showWorlds(boolean animate, @Nullable Runnable after) {
        refreshWorlds();
        Fragment worlds = getSupportFragmentManager().findFragmentByTag(WorldsFragment.TAG);
        if (worlds instanceof WorldsFragment) {
            ((WorldsFragment) worlds).refreshStatusBar();
        }
        sheetsOpen = false;
        worldsContainer.setVisibility(View.VISIBLE);
        Runnable hidden = () -> {
            if (!sheetsOpen) {
                mainView.setVisibility(View.INVISIBLE);
                mainView.setTranslationY(0);
                if (after != null) {
                    after.run();
                }
            }
        };
        if (animate) {
            mainSheet.slideOut(hidden);
        } else {
            mainView.animate().cancel();
            hidden.run();
        }
        updateMainBackCallbackEnabledState();
    }

    class OpenDefaultPageBackPressedCallback extends OnBackPressedCallback {
        OpenDefaultPageBackPressedCallback() {
            super(false);
        }

        @Override
        public void handleOnBackStarted(@NonNull BackEventCompat backEvent) {
            revealBelow(topSheet(), true);
        }

        @Override
        public void handleOnBackProgressed(@NonNull BackEventCompat backEvent) {
            topSheet().follow(backEvent.getProgress());
        }

        @Override
        public void handleOnBackCancelled() {
            topSheet().springBack();
        }

        @Override
        public void handleOnBackPressed() {
            SheetView top = closingSheet != null ? closingSheet : topSheet();
            closingSheet = null;
            if (top != mainSheet && getSupportFragmentManager().getBackStackEntryCount() > 0) {
                revealBelow(top, true);
                top.slideOut(() -> {
                    if (!getSupportFragmentManager().isStateSaved()) {
                        getSupportFragmentManager().popBackStack();
                    }
                });
            } else if (worldsHidden()) {
                showWorlds();
            } else {
                finish();
            }
        }
    }

    private Context worldColours(int world) {
        return new ContextThemeWrapper(this, ThemeSwitcher.getWorldTheme(this, world));
    }

    /** 1.0.27: the world on screen: the one swiped to, or the one whose pages are open. */
    private int shownWorld() {
        Fragment worlds = getSupportFragmentManager().findFragmentByTag(WorldsFragment.TAG);
        if (!worldsHidden() && worlds instanceof WorldsFragment) {
            int page = ((WorldsFragment) worlds).currentPage();
            return ThemeSwitcher.isWorld(page) ? page : currentWorld;
        }
        return currentWorld;
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onEventMainThread(MessageEvent event) {
        Log.d(TAG, "onEvent(" + event + ")");
        Snackbar snackbar;
        if (getBottomSheet().getState() == BottomSheetBehavior.STATE_EXPANDED) {
            snackbar = MessageBar.make(worldColours(playerWorld), findViewById(android.R.id.content),
                    event.message, Snackbar.LENGTH_LONG);
        } else if (!worldsHidden()) {
            // 1.0.32: on a world, the pages' own layer is hidden, and a message shown there was never seen.
            snackbar = MessageBar.make(worldColours(shownWorld()), findViewById(android.R.id.content),
                    event.message, Snackbar.LENGTH_LONG);
        } else {
            snackbar = MessageBar.make(worldColours(shownWorld()), findViewById(R.id.main_content_view),
                    event.message, Snackbar.LENGTH_LONG);
            if (findViewById(R.id.audioplayerFragment).getVisibility() == View.VISIBLE) {
                snackbar.setAnchorView(findViewById(R.id.audioplayerFragment));
            }
        }
        if (event.onGone != null) {
            snackbar.addCallback(new Snackbar.Callback() {
                @Override
                public void onDismissed(Snackbar bar, int dismissEvent) {
                    if (dismissEvent != DISMISS_EVENT_ACTION) {
                        event.onGone.run();
                    }
                }
            });
        }
        snackbar.show();

        if (event.action != null) {
            snackbar.setAction(event.actionText, v -> event.action.accept(this));
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onStreamingConfirmation(StreamingConfirmationEvent event) {
        EventBus.getDefault().removeStickyEvent(StreamingConfirmationEvent.class);
        if (event.liveRadio && !RadioPreferences.isDataAnswered()) {
            // 1.0.33: the one question about radio comes instead, so nobody gets two.
            RadioDataQuestion.showBeforePlaying(this, event.mediaId);
            return;
        }
        // 1.0.17: one ask for this tap, with the size, in Yonder's words: "stream now" or "not now".
        String message = getString(R.string.mobile_stream_question, DownloadActionButton.sizeText(this, event.size));
        if (NetworkUtils.isNetworkRestricted() && NetworkUtils.isVpnOverWifi()) {
            message += "\n\n" + getString(R.string.confirm_mobile_download_dialog_message_vpn);
        }
        if (streamQuestion != null) {
            streamQuestion.dismiss();
        }
        AlertDialog question = new MaterialAlertDialogBuilder(this)
                .setMessage(message)
                .setPositiveButton(R.string.mobile_stream_now, (dialog, which) ->
                        RadioDataQuestion.streamNow(this, event.mediaId))
                .setNegativeButton(R.string.mobile_not_now, null)
                .show();
        streamQuestion = question;
        closeOnWifi(question);
    }

    /** 1.0.32: back on Wi-Fi there's nothing left to ask, so the question goes. Nothing starts by itself. */
    private void closeOnWifi(AlertDialog question) {
        ConnectivityManager connectivity = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        ConnectivityManager.NetworkCallback watch = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onCapabilitiesChanged(@NonNull Network network, @NonNull NetworkCapabilities now) {
                if (now.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        && now.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                        && !now.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                    runOnUiThread(question::dismiss);
                }
            }
        };
        try {
            connectivity.registerDefaultNetworkCallback(watch);
        } catch (RuntimeException e) {
            Log.e(TAG, "Can't watch for Wi-Fi", e);
            return;
        }
        question.setOnDismissListener(dialog -> {
            connectivity.unregisterNetworkCallback(watch);
            if (streamQuestion == question) {
                streamQuestion = null;
            }
        });
    }

    private void handleNavIntent() {
        Log.d(TAG, "handleNavIntent()");
        Intent intent = getIntent();
        if (intent.hasExtra(HomeShortcuts.EXTRA_SHORTCUT)) {
            HomeShortcuts.open(this, intent.getStringExtra(HomeShortcuts.EXTRA_SHORTCUT), justOpened);
        } else if (Intent.ACTION_MAIN.equals(intent.getAction())
                && intent.hasExtra(MainActivityStarter.EXTRA_FEED_ID)) {
            HomeShortcuts.openOld(this, intent.getLongExtra(MainActivityStarter.EXTRA_FEED_ID, 0), justOpened);
            intent.removeExtra(MainActivityStarter.EXTRA_FEED_ID);
        }
        justOpened = false;
        if (intent.hasExtra(MainActivityStarter.EXTRA_EPISODE_ID) || intent.hasExtra(MainActivityStarter.EXTRA_FEED_ID)
                || intent.hasExtra(MainActivityStarter.EXTRA_FRAGMENT_TAG) || intent.getData() != null
                || intent.getBooleanExtra(MainActivityStarter.EXTRA_OPEN_DOWNLOAD_LOGS, false)) {
            hideWorlds();
        }
        if (intent.hasExtra(MainActivityStarter.EXTRA_EPISODE_ID)) {
            long episodeId = intent.getLongExtra(MainActivityStarter.EXTRA_EPISODE_ID, 0);
            if (episodeId <= 0) {
                return;
            }
            loadChildFragment(ItemPagerFragment.newInstance(episodeId));
            sheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        } else if (intent.hasExtra(MainActivityStarter.EXTRA_FEED_ID)) {
            long feedId = intent.getLongExtra(MainActivityStarter.EXTRA_FEED_ID, 0);
            Bundle args = intent.getBundleExtra(MainActivityStarter.EXTRA_FRAGMENT_ARGS);
            if (feedId > 0) {
                if (intent.getBooleanExtra(MainActivityStarter.EXTRA_CLEAR_BACK_STACK, true)) {
                    loadFeedFragmentById(feedId, args);
                } else {
                    loadChildFragment(FeedItemlistFragment.newInstance(feedId));
                }
            }
            sheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        } else if (intent.hasExtra(MainActivityStarter.EXTRA_FRAGMENT_TAG)) {
            String tag = intent.getStringExtra(MainActivityStarter.EXTRA_FRAGMENT_TAG);
            Bundle args = intent.getBundleExtra(MainActivityStarter.EXTRA_FRAGMENT_ARGS);
            boolean clearBackStack = intent.getBooleanExtra(MainActivityStarter.EXTRA_CLEAR_BACK_STACK, true);
            Fragment screen = tag == null ? null : createFragmentInstance(tag, clearBackStack ? null : args);
            if (screen == null) {
                // 1.0.23: the new-episodes notification, and shortcuts pinned to AntennaPod's old screens
                openWorld(WorldSurface.PODCASTS);
            } else if (clearBackStack) {
                loadFragment(screen);
            } else {
                loadChildFragment(screen);
            }
            sheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
        } else if (intent.getBooleanExtra(MainActivityStarter.EXTRA_OPEN_PLAYING_WORLD, false)) {
            openPlayingWorld();
        }

        if (intent.getBooleanExtra(MainActivityStarter.EXTRA_OPEN_DOWNLOAD_LOGS, false)) {
            new DownloadLogFragment().show(getSupportFragmentManager(), DownloadLogFragment.TAG);
        }
        if (intent.hasExtra(EXTRA_OPEN_WORLD)) {
            openWorld(intent.getIntExtra(EXTRA_OPEN_WORLD, WorldSurface.RADIO));
        }
        if (intent.getBooleanExtra(EXTRA_BATTERY_HELP, false)) {
            openWorld(WorldSurface.RADIO);
            de.danoeh.antennapod.smartplay.app.BatteryHelp.show(this);
        }
        if (intent.getBooleanExtra(WelcomeActivity.EXTRA_OPEN_MOVING, false)) {
            hideWorlds();
            loadChildFragment(new MovingFragment());
        }
        if (intent.getBooleanExtra(WelcomeActivity.EXTRA_OPEN_TOPICS, false)) {
            openWorld(WorldSurface.PODCASTS);
            loadChildFragment(FindPodcastsFragment.openOnTopics());
        }
        // to avoid handling the intent twice when the configuration changes
        setIntent(new Intent(MainActivity.this, MainActivity.class));
        updateMainBackCallbackEnabledState();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleNavIntent();
    }

    //Hardware keyboard support
    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        View currentFocus = getCurrentFocus();
        if (currentFocus instanceof EditText) {
            return super.onKeyUp(keyCode, event);
        }

        AudioManager audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        Integer customKeyCode = null;
        EventBus.getDefault().post(event);

        switch (keyCode) {
            case KeyEvent.KEYCODE_P:
                customKeyCode = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
                break;
            case KeyEvent.KEYCODE_J: //Fallthrough
            case KeyEvent.KEYCODE_A:
            case KeyEvent.KEYCODE_COMMA:
                customKeyCode = KeyEvent.KEYCODE_MEDIA_REWIND;
                break;
            case KeyEvent.KEYCODE_K: //Fallthrough
            case KeyEvent.KEYCODE_D:
            case KeyEvent.KEYCODE_PERIOD:
                customKeyCode = KeyEvent.KEYCODE_MEDIA_FAST_FORWARD;
                break;
            case KeyEvent.KEYCODE_PLUS: //Fallthrough
            case KeyEvent.KEYCODE_W:
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
                return true;
            case KeyEvent.KEYCODE_MINUS: //Fallthrough
            case KeyEvent.KEYCODE_S:
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                return true;
            case KeyEvent.KEYCODE_M:
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
                return true;
            default:
                break;
        }

        if (customKeyCode != null) {
            sendBroadcast(MediaButtonStarter.createIntent(this, customKeyCode));
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }
}
