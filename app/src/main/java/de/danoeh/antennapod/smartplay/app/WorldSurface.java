package de.danoeh.antennapod.smartplay.app;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.LayoutRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.event.FeedUpdateRunningEvent;
import de.danoeh.antennapod.event.PlayerErrorEvent;
import de.danoeh.antennapod.event.PlayerStatusEvent;
import de.danoeh.antennapod.event.QueueEvent;
import de.danoeh.antennapod.event.StreamingConfirmationEvent;
import de.danoeh.antennapod.event.playback.PlaybackPositionEvent;
import de.danoeh.antennapod.event.playback.PlaybackStartedEvent;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.base.ColdStart;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.playback.service.Media3PlaybackService;
import de.danoeh.antennapod.smartplay.worlds.WorldPages;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public abstract class WorldSurface extends Fragment {
    public static final int BOOKS = 0;
    public static final int PODCASTS = 1;
    public static final int RADIO = 2;

    protected final CompositeDisposable disposables = new CompositeDisposable();
    /** 1.0.11: the stop circle's check in flight; a newer one replaces it (two status changes can race). */
    @Nullable
    private io.reactivex.rxjava3.disposables.Disposable otherCheck;
    protected View root;

    private static final String[] NAMES = {"Files", "Podcasts", "Radio"};
    /** 1.0.30: the longest the circle's hourglass shows (the same as the widget's). */
    private static final long STARTING_MAX_MS = 10_000;
    private static final long TURN_MS = 1600;

    /** 1.0.30: what a tap on the play circle does. Null until this world has loaded what the circle needs. */
    @Nullable
    private Runnable circleTap;
    /** A tap from before this world had loaded, done once it has. Never saved: Zennor never starts by itself. */
    private boolean tapWaiting;
    /** The circle shows the turning hourglass, and more taps are ignored. */
    private boolean starting;
    /** While running a waiting tap: whether that tap started something (rather than pausing, or opening a page). */
    private boolean tapStarted;
    private boolean soundOn;
    private boolean soundKnown;
    private boolean playingShown;
    /** This world's load waits until the world on screen has loaded. */
    private boolean loadHeld;
    private boolean loadFailed;
    @Nullable
    private ObjectAnimator turning;
    private final Handler startingHandler = new Handler(Looper.getMainLooper());
    private final Runnable startingTimeout = this::giveUpStarting;

    protected abstract int world();

    @LayoutRes
    protected abstract int layout();

    protected abstract void load();

    protected void onPosition(PlaybackPositionEvent event) {
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        root = TendRows.worldInflater(this, inflater, world()).inflate(layout(), container, false);
        int[] fullNames = {R.string.world_books, R.string.world_podcasts, R.string.world_radio};
        ((TextView) root.findViewById(R.id.worldName)).setText(fullNames[world()]);
        neighbours(this, root, AppShelves.pages(requireContext()), world());
        TipMark.bind(this, root);
        PlayCircleFit.bind(root);
        LivePauseFit.bind(root);
        OtherStopFit.bind(root);
        VideoCircleFit.bind(root);
        circleTap = null;
        root.findViewById(R.id.worldPlay).setOnClickListener(v -> circleTapped());
        root.findViewById(R.id.worldOtherStop).setOnClickListener(v -> stopOther());
        root.findViewById(R.id.worldHandle).setOnClickListener(v -> openTend());
        for (int id : new int[] {R.id.worldFrom, R.id.worldNext}) {
            View link = root.findViewById(id);
            if (link != null) {
                link.setOnClickListener(v -> {
                    if (getActivity() instanceof MainActivity) {
                        ((MainActivity) getActivity()).openPlaylist();
                    }
                });
            }
        }
        return root;
    }

    static void neighbours(Fragment fragment, View root, WorldPages pages, int page) {
        neighbour(fragment, root.findViewById(R.id.worldLeft), pages.leftOf(page), R.string.world_neighbour_left);
        neighbour(fragment, root.findViewById(R.id.worldRight), pages.rightOf(page),
                R.string.world_neighbour_right);
    }

    private static void neighbour(Fragment fragment, TextView label, int target, int format) {
        if (target == WorldPages.NONE) {
            label.setText("");
            label.setClickable(false);
            label.setBackground(null);
            return;
        }
        int[] shortNames = {R.string.world_short_books, R.string.world_short_podcasts, R.string.world_short_radio};
        String name = fragment.getString(WorldPages.isWorld(target) ? shortNames[target] : R.string.world_short_apps);
        label.setText(fragment.getString(format, name));
        label.setContentDescription(name);
        label.setOnClickListener(v -> {
            if (fragment.getParentFragment() instanceof WorldsFragment) {
                ((WorldsFragment) fragment.getParentFragment()).showPage(target);
            }
        });
    }

    @Override
    public void onStart() {
        super.onStart();
        EventBus.getDefault().register(this);
        if (starting && !tapWaiting && Media3PlaybackService.isSounding) {
            soundOn = true;
            soundKnown = true;
        }
        refresh();
        checkOtherPlaying();
        TipMark.bind(this, root);
    }

    /** Called when Zennor is left, and when another world is swiped to (only the world on screen is resumed). */
    @Override
    public void onPause() {
        super.onPause();
        cancelWaitingTap();
    }

    @Override
    public void onStop() {
        super.onStop();
        EventBus.getDefault().unregister(this);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        disposables.clear();
        tapWaiting = false;
        clearStarting();
        circleTap = null;
        loadHeld = false;
    }

    @Nullable
    private WorldsFragment worlds() {
        return getParentFragment() instanceof WorldsFragment ? (WorldsFragment) getParentFragment() : null;
    }

    private boolean isOnScreen() {
        return worlds() != null && worlds().currentPage() == world();
    }

    /** 1.0.30: loads this world, or waits if the world on screen hasn't loaded yet. */
    private void refresh() {
        if (worlds() != null && !worlds().mayLoad(world())) {
            loadHeld = true;
            return;
        }
        loadHeld = false;
        load();
    }

    void loadIfHeld() {
        if (loadHeld && getView() != null) {
            loadHeld = false;
            load();
        }
    }

    /** True until the circle knows what to do: only then is a world shown in two steps, the circle's part first. */
    protected boolean isFirstLoad() {
        return circleTap == null;
    }

    /** Everything this world shows has loaded: the worlds off screen may load now. */
    protected void loaded() {
        if (worlds() != null && isOnScreen()) {
            worlds().letOthersLoad();
        }
    }

    protected void loadFailed() {
        loadFailed = true;
        tapWaiting = false;
        clearStarting();
        loaded();
    }

    /**
     * 1.0.30: the circle can be tapped as soon as it's drawn. Before this world has loaded, the tap is remembered
     * and the hourglass shows at once; circleReady then does exactly what a normal tap would.
     */
    private void circleTapped() {
        if (starting) {
            return;
        }
        ColdStart.play("play circle tapped (" + NAMES[world()] + (circleTap != null ? ")" : ", still loading)"));
        if (circleTap != null) {
            circleTap.run();
            return;
        }
        tapWaiting = true;
        showStarting();
        if (loadHeld || loadFailed) {
            loadHeld = false;
            loadFailed = false;
            load();
        }
    }

    /** What a tap on the circle does from now on (called after showPlaying each time this world is shown). */
    protected void circleReady(Runnable tap) {
        boolean first = circleTap == null;
        circleTap = tap;
        loadFailed = false;
        if (first && isOnScreen()) {
            ColdStart.play("play circle ready (" + NAMES[world()] + ")");
        }
        if (tapWaiting) {
            tapWaiting = false;
            tapStarted = false;
            tap.run();
            if (!tapStarted) {
                clearStarting();
            }
        }
    }

    void cancelWaitingTap() {
        if (tapWaiting) {
            tapWaiting = false;
            clearStarting();
        }
    }

    /** Another world was swiped to while the hourglass still showed: nothing starts, loaded or not. */
    void cancelStart() {
        if (tapWaiting) {
            cancelWaitingTap();
        } else if (starting && !soundOn && getContext() != null) {
            clearStarting();
            Media3PlaybackService.cancelStart(requireContext().getApplicationContext());
        }
    }

    /** The hourglass, from a tap that starts something until its sound starts. Always ends within 10 seconds. */
    protected void showStarting() {
        tapStarted = true;
        if (starting) {
            return;
        }
        starting = true;
        Media3PlaybackService.allowStart();
        soundOn = false;
        soundKnown = false;
        // On the same grid as the play symbol and turned about its own centre, so it stays centred in the circle.
        ImageView icon = root.findViewById(R.id.worldPlayIcon);
        icon.setImageResource(R.drawable.widget_hourglass);
        turning = ObjectAnimator.ofFloat(icon, View.ROTATION, 0f, 360f);
        turning.setDuration(TURN_MS);
        turning.setInterpolator(new LinearInterpolator());
        turning.setRepeatCount(ValueAnimator.INFINITE);
        turning.start();
        startingHandler.removeCallbacks(startingTimeout);
        startingHandler.postDelayed(startingTimeout, STARTING_MAX_MS);
    }

    protected void clearStarting() {
        startingHandler.removeCallbacks(startingTimeout);
        if (!starting) {
            return;
        }
        starting = false;
        if (turning != null) {
            turning.cancel();
            turning = null;
        }
        root.findViewById(R.id.worldPlayIcon).setRotation(0);
        drawPlayIcon();
    }

    /**
     * Nothing has sounded within 10 seconds. As on the widget, a play that's still trying is stopped, so the circle
     * shows play and the next tap starts afresh.
     */
    private void giveUpStarting() {
        boolean onlyLoading = tapWaiting;
        tapWaiting = false;
        clearStarting();
        if (onlyLoading || getContext() == null || !Media3PlaybackService.isRunning
                || Media3PlaybackService.isSounding) {
            return;
        }
        PlaybackController.bindToMedia3Service(requireContext().getApplicationContext(), controller -> {
            if (!controller.isPlaying()) {
                Media3PlaybackService.stopTrying(controller);
            }
        });
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPlaybackStarted(PlaybackStartedEvent event) {
        if (starting && !tapWaiting) {
            soundOn = true;
            soundKnown = event.media != null;
            load(); // showPlaying then puts pause in place of the hourglass
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPlayerError(PlayerErrorEvent event) {
        if (!tapWaiting) {
            clearStarting();
        }
    }

    /** The mobile data question is being asked instead. */
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onStreamingQuestion(StreamingConfirmationEvent event) {
        if (!tapWaiting) {
            clearStarting();
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPlayerStatusChanged(PlayerStatusEvent event) {
        refresh();
        checkOtherPlaying();
    }

    /**
     * The small stop circle (1.0.2) shows only while something from another world plays: never in the world
     * that is playing, so never beside live pause's stack, and never while paused (live pause included).
     * Every start, pause or stop, from the app, notification, widget, Bluetooth, Tend or a call, posts a
     * PlayerStatusEvent, so it follows at once.
     */
    private void checkOtherPlaying() {
        Context app = requireContext().getApplicationContext();
        if (otherCheck != null) {
            disposables.remove(otherCheck); // 1.0.11: the newest check wins (also cancels the old one)
        }
        otherCheck = Single.fromCallable(() -> WorldOf.playing(app))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(playing -> {
                    if (root != null) {
                        boolean other = playing != WorldOf.NONE && playing != world();
                        root.findViewById(R.id.worldOtherStop).setVisibility(other ? View.VISIBLE : View.GONE);
                    }
                }, error -> Log.e("WorldSurface", Log.getStackTraceString(error)));
        disposables.add(otherCheck);
    }

    /**
     * Stops what another world is playing. An episode, book, file or recording pauses where it is (its place
     * is kept); live radio, or radio playing behind live, just stops, with no live pause and no buffer. The
     * big circle keeps offering this world's own thing.
     */
    private void stopOther() {
        root.findViewById(R.id.worldOtherStop).setVisibility(View.GONE);
        Context app = requireContext().getApplicationContext();
        disposables.add(Single.fromCallable(() -> WorldOf.playing(app))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(playing -> PlaybackController.bindToMedia3Service(app, controller -> {
                    if (playing == RADIO) {
                        controller.stop();
                    } else {
                        controller.pause();
                    }
                }), error -> Log.e("WorldSurface", Log.getStackTraceString(error))));
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onQueueChanged(QueueEvent event) {
        refresh();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onFeedUpdateRunning(FeedUpdateRunningEvent event) {
        if (!event.isFeedUpdateRunning) {
            refresh();
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onTipChanged(Tip.ChangedEvent event) {
        TipMark.bind(this, root);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPositionChanged(PlaybackPositionEvent event) {
        onPosition(event);
    }

    protected void openTend() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).openWorld(world());
        }
    }

    protected void openPlayer() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).openPlayer();
        }
    }

    static boolean isCurrent(@Nullable FeedMedia media) {
        return media != null && media.getId() == PlaybackPreferences.getCurrentlyPlayingFeedMediaId();
    }

    static boolean isPlaying(@Nullable FeedMedia media) {
        return isCurrent(media) && Media3PlaybackService.isRunning
                && PlaybackPreferences.getCurrentPlayerStatus() == PlaybackPreferences.PLAYER_STATUS_PLAYING;
    }

    protected void pause() {
        PlaybackController.bindToMedia3Service(requireContext(), controller -> controller.pause());
    }

    protected void showPlaying(boolean playing) {
        playingShown = playing;
        if (starting && soundOn && (playing || soundKnown)) {
            clearStarting();
        } else if (!starting) {
            drawPlayIcon();
        }
        root.findViewById(R.id.worldPlay).setContentDescription(
                getString(playing ? R.string.pause_label : R.string.play_label));
    }

    private void drawPlayIcon() {
        ImageView icon = root.findViewById(R.id.worldPlayIcon);
        icon.setImageResource(playingShown ? R.drawable.wildink_pause : R.drawable.wildink_play_centred);
    }

    protected String duration(long millis) {
        long minutes = Math.max(0, Math.round(millis / 60000.0));
        if (minutes >= 60) {
            return getString(R.string.world_hours_minutes, (int) (minutes / 60), (int) (minutes % 60));
        }
        return getResources().getQuantityString(R.plurals.world_minutes, (int) minutes, (int) minutes);
    }
}
