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
import de.danoeh.antennapod.event.playback.SoundStateEvent;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.base.ColdStart;
import de.danoeh.antennapod.playback.base.RadioStarts;
import de.danoeh.antennapod.playback.base.SoundState;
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
    /** A tap's hourglass can't outlast this. The player gives up first, 30 seconds after the tap reaches it. */
    private static final long STARTING_MAX_MS = 40_000;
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
    /** 1.0.32: the player has taken on what was tapped (so if it then stops, the hourglass goes). */
    private boolean reachedPlayer;
    /** 1.0.32: what the circle offers, and whether a tap on it moved on to something else on the phone. */
    @Nullable
    private FeedMedia offered;
    private boolean movingOn;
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
        View from = root.findViewById(R.id.worldFrom);
        if (from != null) {
            from.setOnClickListener(v -> {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).openPlaylist();
                }
            });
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
        if (starting && !tapWaiting && SoundState.isSounding()) {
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
        stopTurning();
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
    protected void refresh() {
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
        if (starting || (playingShown && SoundState.isStarting())) {
            return;
        }
        ColdStart.play("play circle tapped (" + NAMES[world()] + (circleTap != null ? ")" : ", still loading)"));
        RadioStarts.tap("circle");
        if (circleTap != null && !playingShown
                && Media3PlaybackService.tapMovesOn(requireContext(), offered)) {
            showStarting();
            movingOn = true;
            PlaybackController.playInstead(requireContext().getApplicationContext());
            return;
        }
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

    /** The hourglass, from a tap that starts something until its sound starts, or the player gives up. */
    protected void showStarting() {
        tapStarted = true;
        if (starting) {
            return;
        }
        starting = true;
        Media3PlaybackService.allowStart();
        soundOn = false;
        soundKnown = false;
        reachedPlayer = false;
        movingOn = false;
        drawPlayIcon();
        startingHandler.removeCallbacks(startingTimeout);
        startingHandler.postDelayed(startingTimeout, STARTING_MAX_MS);
    }

    protected void clearStarting() {
        startingHandler.removeCallbacks(startingTimeout);
        if (!starting) {
            return;
        }
        starting = false;
        movingOn = false;
        drawPlayIcon();
    }

    /**
     * The safety net: nothing has sounded and the player never gave up either. A play that's still trying is
     * stopped, so the circle shows play and the next tap starts afresh.
     */
    private void giveUpStarting() {
        boolean onlyLoading = tapWaiting;
        tapWaiting = false;
        clearStarting();
        if (onlyLoading || getContext() == null || !Media3PlaybackService.isRunning
                || SoundState.isSounding()) {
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
        if (movingOn && event.media != null) {
            movingOn = false;
            showWorldOf(event.media);
        }
        if (starting && !tapWaiting) {
            soundOn = true;
            soundKnown = event.media != null;
            load(); // showPlaying then puts pause in place of the hourglass
        }
    }

    /** What plays instead may be from another world: Zennor goes there, so its own circle shows it. */
    private void showWorldOf(FeedMedia media) {
        Context app = requireContext().getApplicationContext();
        disposables.add(Single.fromCallable(() -> PlayingWorld.of(app, media))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(playing -> {
                    if (playing != world() && isOnScreen() && getActivity() instanceof MainActivity) {
                        ((MainActivity) getActivity()).showWorld(playing);
                    }
                }, error -> Log.e("WorldSurface", Log.getStackTraceString(error))));
    }

    /** 1.0.32: sound started, dropped out or stopped, or the player gave up. */
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onSoundStateChanged(SoundStateEvent event) {
        if (starting && !tapWaiting) {
            if (SoundState.isStarting()) {
                reachedPlayer = true;
            } else if (event.gaveUp || (reachedPlayer && SoundState.get() == SoundState.NOT_PLAYING)) {
                clearStarting();
                return;
            }
        }
        drawPlayIcon();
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

    /** What the circle offers (called just before showPlaying). */
    protected void offer(@Nullable FeedMedia media) {
        offered = media;
    }

    protected void showNext(String text, String description, Runnable play) {
        TextView next = root.findViewById(R.id.worldNext);
        next.setText(text);
        next.setContentDescription(description);
        next.setVisibility(View.VISIBLE);
        next.setOnClickListener(v -> {
            if (!starting && !SoundState.isStarting()) {
                ColdStart.play("next line tapped (" + NAMES[world()] + ")");
                RadioStarts.tap("line under the circle");
                play.run();
            }
        });
    }

    protected void hideNext() {
        View next = root.findViewById(R.id.worldNext);
        next.setVisibility(View.INVISIBLE);
        next.setOnClickListener(null);
    }

    protected void showPlaying(boolean playing) {
        playingShown = playing;
        if (starting && soundOn && (playing || soundKnown)) {
            clearStarting();
        } else {
            drawPlayIcon();
        }
    }

    /** The turning hourglass while this world's tap is starting, or what it's playing has no sound (1.0.32). */
    private void drawPlayIcon() {
        ImageView icon = root.findViewById(R.id.worldPlayIcon);
        boolean waiting = starting || (playingShown && SoundState.isWaiting());
        root.findViewById(R.id.worldPlay).setContentDescription(getString(waiting ? R.string.waiting_for_sound
                : playingShown ? R.string.pause_label : R.string.play_label));
        if (waiting) {
            if (turning == null) {
                // On the play symbol's grid and turned about its own centre, so it stays centred in the circle.
                icon.setImageResource(R.drawable.widget_hourglass);
                turning = ObjectAnimator.ofFloat(icon, View.ROTATION, 0f, 360f);
                turning.setDuration(TURN_MS);
                turning.setInterpolator(new LinearInterpolator());
                turning.setRepeatCount(ValueAnimator.INFINITE);
                turning.start();
            }
            return;
        }
        stopTurning();
        icon.setImageResource(playingShown ? R.drawable.wildink_pause : R.drawable.wildink_play_centred);
    }

    private void stopTurning() {
        if (turning != null) {
            turning.cancel();
            turning = null;
            root.findViewById(R.id.worldPlayIcon).setRotation(0);
        }
    }

    protected String duration(long millis) {
        long minutes = Math.max(0, Math.round(millis / 60000.0));
        if (minutes >= 60) {
            return getString(R.string.world_hours_minutes, (int) (minutes / 60), (int) (minutes % 60));
        }
        return getResources().getQuantityString(R.plurals.world_minutes, (int) minutes, (int) minutes);
    }
}
