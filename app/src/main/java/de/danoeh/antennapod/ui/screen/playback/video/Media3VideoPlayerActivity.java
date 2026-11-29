package de.danoeh.antennapod.ui.screen.playback.video;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.appcompat.widget.Toolbar;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import androidx.media3.common.Player;
import androidx.media3.common.util.Util;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.databinding.Media3VideoPlayerActivityBinding;
import de.danoeh.antennapod.event.FeedItemEvent;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.service.Media3PlaybackService;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.playback.service.internal.MediaLibrarySessionCallback;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.ui.appstartintent.MainActivityStarter;
import de.danoeh.antennapod.ui.common.IntentUtils;
import de.danoeh.antennapod.ui.episodeslist.FeedItemMenuHandler;
import de.danoeh.antennapod.ui.screen.chapter.ChaptersFragment;
import de.danoeh.antennapod.smartplay.app.SleepTimerGridDialog;
import de.danoeh.antennapod.ui.screen.playback.TranscriptDialogFragment;
import de.danoeh.antennapod.ui.screen.playback.VariableSpeedDialog;
import de.danoeh.antennapod.ui.screen.playback.PlaybackControlsDialog;
import de.danoeh.antennapod.ui.screen.playback.VolumeBoostDialog;
import de.danoeh.antennapod.ui.share.ShareDialog;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import java.util.Collections;
import java.util.concurrent.ExecutionException;
import org.apache.commons.lang3.StringUtils;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

/**
 * The video screen (1.0.11). It shows the picture of whatever is playing; the sound plays on whether it's open or
 * not. It follows the phone's rotation, opens in Yonder's own task and has no picture-in-picture for now. Pulling
 * it down closes it and the audio keeps playing. While it's open the player selects the picture track, turns
 * skip silence off and never stops for being idle (told by SESSION_COMMAND_VIDEO_SCREEN).
 */
public class Media3VideoPlayerActivity extends AppCompatActivity implements Toolbar.OnMenuItemClickListener {
    private static final String TAG = "M3VideoPlayerActivity";
    /** Pulled down past this share of the screen height, it closes on release. */
    private static final float CLOSE_SHARE = 0.2f;
    /** Or flung down at least this fast (dp per second). */
    private static final float CLOSE_FLING_DP = 1000f;

    private Media3VideoPlayerActivityBinding viewBinding;
    private MediaController mediaController;
    private ListenableFuture<MediaController> controllerFuture;
    private FeedMedia currentMedia;
    private Disposable mediaLoadDisposable;

    private float downX;
    private float downY;
    private boolean pulling;
    private boolean closing;
    private VelocityTracker velocity;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        supportRequestWindowFeature(Window.FEATURE_ACTION_BAR_OVERLAY);
        setTheme(R.style.Theme_AntennaPod_Dark_VideoScreen);
        getSupportActionBar().hide();
        super.onCreate(savedInstanceState);
        viewBinding = Media3VideoPlayerActivityBinding.inflate(getLayoutInflater());
        setContentView(viewBinding.getRoot());

        viewBinding.playerView.setUseController(false);
        setupControlsView();
        setupFullScreenMode();
        keepControlsClearOfCutout();
        openSheetsFully();
    }

    /**
     * 1.0.11: the sheets opened from here (sleep, share, speed) open fully over the picture, as volume boost's
     * dialog does, rather than peeking up from the bottom (in landscape only their titles showed).
     */
    private void openSheetsFully() {
        getSupportFragmentManager().registerFragmentLifecycleCallbacks(
                new FragmentManager.FragmentLifecycleCallbacks() {
                    @Override
                    public void onFragmentStarted(@NonNull FragmentManager fm, @NonNull Fragment fragment) {
                        if (!(fragment instanceof BottomSheetDialogFragment)) {
                            return;
                        }
                        if (((DialogFragment) fragment).getDialog() instanceof BottomSheetDialog) {
                            BottomSheetBehavior<?> behavior =
                                    ((BottomSheetDialog) ((DialogFragment) fragment).getDialog()).getBehavior();
                            behavior.setSkipCollapsed(true);
                            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                        }
                    }
                }, false);
    }

    /**
     * 1.0.11: the controls keep clear of the camera cutout in any rotation (the picture itself may use the whole
     * screen). The system bars are hidden, so only the cutout pushes them in.
     */
    private void keepControlsClearOfCutout() {
        ViewCompat.setOnApplyWindowInsetsListener(viewBinding.controlsView, (view, insets) -> {
            Insets cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout());
            view.setPadding(cutout.left, cutout.top, cutout.right, cutout.bottom);
            return insets;
        });
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        setupFullScreenMode(); // 1.0.11: rotating can bring the system bars back
        ViewCompat.requestApplyInsets(viewBinding.controlsView);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            setupFullScreenMode();
        }
    }

    private void setupControlsView() {
        Toolbar toolbar = viewBinding.controlsView.getToolbar();
        toolbar.inflateMenu(R.menu.mediaplayer);
        toolbar.getMenu().findItem(R.id.car_mode_item).setVisible(false);
        toolbar.setOnMenuItemClickListener(this);
        toolbar.setNavigationOnClickListener(v -> close());
        toolbar.getMenu().findItem(R.id.player_switch_to_audio_only).setVisible(true);
        // 1.0.11: speed (with the show's skip silence inside) as a button on the bar, as on the main player.
        MenuItem speed = toolbar.getMenu().findItem(R.id.playback_speed);
        speed.setVisible(true);
        speed.setIcon(R.drawable.ic_playback_speed);
        speed.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        toolbar.getMenu().findItem(R.id.player_show_chapters).setVisible(true);
        toolbar.getMenu().findItem(R.id.audio_controls).setVisible(true);

        viewBinding.controlsView.setListener(new VideoPlayerControlsView.ControlsListener() {
            @Override
            public void onPlayPause() {
                PlaybackController.bindToMedia3Service(Media3VideoPlayerActivity.this, controller -> {
                    if (controller.isPlaying()) {
                        controller.pause();
                    } else {
                        controller.play();
                    }
                });
            }

            @Override
            public void onRewind() {
                PlaybackController.bindToMedia3Service(Media3VideoPlayerActivity.this, MediaController::seekBack);
            }

            @Override
            public void onFastForward() {
                PlaybackController.bindToMedia3Service(Media3VideoPlayerActivity.this, MediaController::seekForward);
            }

            @Override
            public void onSeek(int positionMs) {
                PlaybackController.bindToMedia3Service(Media3VideoPlayerActivity.this,
                        controller -> controller.seekTo(positionMs));
            }
        });

        viewBinding.getRoot().setOnTouchListener((v, event) -> {
            if (!handlePull(event)) {
                viewBinding.controlsView.handleTouchEvent(event, false);
            }
            return true;
        });
    }

    /**
     * Pull down to close (1.0.11): a downward, mostly vertical drag moves the screen with the finger, showing
     * Yonder underneath; let go far enough down (or flick down) and it closes, otherwise it springs back. Returns
     * true while the touch belongs to the pull, so taps and double taps still reach the controls.
     */
    private boolean handlePull(MotionEvent event) {
        if (closing) {
            return true;
        }
        View screen = viewBinding.getRoot();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getRawX();
                downY = event.getRawY();
                pulling = false;
                if (velocity != null) {
                    velocity.recycle();
                }
                velocity = VelocityTracker.obtain();
                velocity.addMovement(event);
                return false;
            case MotionEvent.ACTION_MOVE: {
                if (velocity != null) {
                    velocity.addMovement(event);
                }
                float dy = event.getRawY() - downY;
                float dx = event.getRawX() - downX;
                if (!pulling) {
                    int slop = ViewConfiguration.get(this).getScaledTouchSlop();
                    if (dy > slop * 2 && dy > Math.abs(dx) * 1.5f) {
                        pulling = true;
                        viewBinding.controlsView.hideControls(false);
                    } else {
                        return false;
                    }
                }
                float pulled = Math.max(0, dy);
                screen.setTranslationY(pulled);
                screen.setAlpha(1f - Math.min(0.5f, pulled / Math.max(1, screen.getHeight())));
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!pulling) {
                    return false;
                }
                pulling = false;
                float flingDown = 0;
                if (velocity != null) {
                    velocity.addMovement(event);
                    velocity.computeCurrentVelocity(1000);
                    flingDown = velocity.getYVelocity() / getResources().getDisplayMetrics().density;
                    velocity.recycle();
                    velocity = null;
                }
                boolean far = screen.getTranslationY() > screen.getHeight() * CLOSE_SHARE;
                if (event.getActionMasked() == MotionEvent.ACTION_UP && (far || flingDown > CLOSE_FLING_DP)) {
                    slideAwayAndClose();
                } else {
                    screen.animate().translationY(0).alpha(1f).setDuration(200).setListener(null).start();
                }
                return true;
            }
            default:
                return pulling;
        }
    }

    private void slideAwayAndClose() {
        closing = true;
        View screen = viewBinding.getRoot();
        screen.animate().translationY(screen.getHeight()).alpha(0f).setDuration(200)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        close();
                    }
                }).start();
    }

    /** Closes the video screen; the audio keeps playing. Back to Yonder, which is normally underneath. */
    private void close() {
        if (isTaskRoot()) {
            startActivity(new Intent(this, MainActivity.class));
        }
        finish();
        overridePendingTransition(0, 0);
    }

    /**
     * Full screen in every rotation (1.0.11, replacing AntennaPod's landscape-only flags, which left the controls
     * half off the screen in landscape): the picture lays out edge to edge, the status and navigation bars are
     * hidden and come back for a moment with a swipe from the edge.
     */
    private void setupFullScreenMode() {
        Window window = getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams attributes = window.getAttributes();
            if (attributes.layoutInDisplayCutoutMode
                    != WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) {
                attributes.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                window.setAttributes(attributes);
            }
        }
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(WindowInsetsCompat.Type.systemBars());
    }

    @Override
    protected void onStart() {
        super.onStart();
        EventBus.getDefault().register(this);
        SessionToken sessionToken = new SessionToken(this,
                new ComponentName(this, Media3PlaybackService.class));
        controllerFuture = new MediaController.Builder(this, sessionToken).buildAsync();
        controllerFuture.addListener(() -> {
            try {
                mediaController = controllerFuture.get();
                // Tell the player the picture is wanted: it selects the video track again (a moment of black
                // until the next keyframe), turns skip silence off and won't stop for being idle.
                mediaController.sendCustomCommand(MediaLibrarySessionCallback.SESSION_COMMAND_VIDEO_SCREEN,
                        MediaLibrarySessionCallback.createBundle(true));
                viewBinding.playerView.setPlayer(mediaController);
                setupMedia3Listeners();
            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Error getting media controller", e);
            }
        }, MoreExecutors.directExecutor());
    }

    @Override
    protected void onStop() {
        super.onStop();
        EventBus.getDefault().unregister(this);
        if (mediaLoadDisposable != null) {
            mediaLoadDisposable.dispose();
        }
        viewBinding.playerView.setPlayer(null);
        if (mediaController != null) {
            // The player also treats this controller going away as the screen closing.
            mediaController.sendCustomCommand(MediaLibrarySessionCallback.SESSION_COMMAND_VIDEO_SCREEN,
                    MediaLibrarySessionCallback.createBundle(false));
            mediaController.release();
            mediaController = null;
        }
        if (controllerFuture != null) {
            MediaController.releaseFuture(controllerFuture);
            controllerFuture = null;
        }
        viewBinding.controlsView.cancelAutoHide();
    }

    @Override
    protected void onResume() {
        super.onResume();
        viewBinding.playerView.setUseController(false);
        if (!closing) {
            viewBinding.getRoot().setTranslationY(0);
            viewBinding.getRoot().setAlpha(1f);
        }
    }

    private void setupMedia3Listeners() {
        if (mediaController == null) {
            return;
        }
        mediaController.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                viewBinding.controlsView.setPlayButtonShowsPlay(Util.shouldShowPlayButton(mediaController));
                if (isPlaying) {
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                } else {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
                loadMediaInfo();
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                viewBinding.controlsView.setPlayButtonShowsPlay(Util.shouldShowPlayButton(mediaController));
                if (playbackState == Player.STATE_BUFFERING) {
                    viewBinding.controlsView.setProgressBarVisibility(View.VISIBLE);
                } else {
                    viewBinding.controlsView.setProgressBarVisibility(View.INVISIBLE);
                }
            }
        });
        viewBinding.controlsView.setPlayButtonShowsPlay(Util.shouldShowPlayButton(mediaController));
        loadMediaInfo();
    }

    private void loadMediaInfo() {
        if (mediaLoadDisposable != null) {
            mediaLoadDisposable.dispose();
        }
        mediaLoadDisposable = Maybe.fromCallable(() -> DBReader.getFeedMedia(
                        PlaybackPreferences.getCurrentlyPlayingFeedMediaId()))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(media -> {
                    currentMedia = media;
                    FeedItemMenuHandler.onPrepareMenu(viewBinding.controlsView.getToolbar().getMenu(),
                             Collections.singletonList(currentMedia.getItem()));
                });
    }

    @Override
    public boolean onMenuItemClick(MenuItem item) {
        if (item.getItemId() == R.id.player_switch_to_audio_only) {
            close();
            return true;
        } else if (item.getItemId() == R.id.player_show_chapters) {
            new ChaptersFragment().show(getSupportFragmentManager(), ChaptersFragment.TAG);
            return true;
        } else if (item.getItemId() == R.id.transcript_item) {
            new TranscriptDialogFragment().show(getSupportFragmentManager(), TranscriptDialogFragment.TAG);
            return true;
        } else if (item.getItemId() == R.id.disable_sleeptimer_item
                || item.getItemId() == R.id.set_sleeptimer_item) {
            new SleepTimerGridDialog().show(getSupportFragmentManager(), "SleepTimerDialog");
            return true;
        } else if (item.getItemId() == R.id.audio_controls) {
            PlaybackControlsDialog dialog = PlaybackControlsDialog.newInstance();
            dialog.show(getSupportFragmentManager(), "playback_controls");
            return true;
        } else if (item.getItemId() == R.id.playback_speed) {
            VariableSpeedDialog.withoutSkipSilence().show(getSupportFragmentManager(), null);
            return true;
        } else if (item.getItemId() == R.id.volume_boost_item) {
            // 1.0.11: the speaker button (volume boost) works here too, as on the main player.
            if (currentMedia != null) {
                VolumeBoostDialog.show(this, currentMedia);
            }
            return true;
        }

        if (currentMedia == null) {
            return false;
        }

        if (item.getItemId() == R.id.add_to_favorites_item) {
            DBWriter.addFavoriteItems(Collections.singletonList(currentMedia.getItem()));
        } else if (item.getItemId() == R.id.remove_from_favorites_item) {
            DBWriter.removeFavoriteItems(Collections.singletonList(currentMedia.getItem()));
        } else if (item.getItemId() == R.id.open_feed_item) {
            new MainActivityStarter(this).withOpenFeed(currentMedia.getItem().getFeedId())
                    .withClearTop().start();
        } else if (item.getItemId() == R.id.visit_website_item) {
            IntentUtils.openInBrowser(this, getWebsiteLinkWithFallback(currentMedia));
        } else if (item.getItemId() == R.id.share_item) {
            ShareDialog.newInstance(currentMedia.getItem()).show(getSupportFragmentManager(), "ShareDialog");
        } else {
            return false;
        }
        return true;
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void itemChanged(FeedItemEvent event) {
        if (currentMedia != null && FeedItemEvent.indexOfItemWithId(event.items, currentMedia.getItemId()) != -1) {
            loadMediaInfo();
        }
    }

    private static String getWebsiteLinkWithFallback(FeedMedia media) {
        if (media == null) {
            return null;
        } else if (StringUtils.isNotBlank(media.getWebsiteLink())) {
            return media.getWebsiteLink();
        } else  {
            return media.getItem().getFeed().getLink();
        }
    }
}
