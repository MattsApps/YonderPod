package de.danoeh.antennapod.playback.service;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.audiofx.LoudnessEnhancer;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.view.KeyEvent;
import android.webkit.URLUtil;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.annotation.RequiresApi;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.core.util.Pair;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.DeviceInfo;
import androidx.media3.common.FlagSet;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.util.Util;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.session.DefaultMediaNotificationProvider;
import androidx.media3.session.MediaLibraryService;
import androidx.media3.session.MediaSession;
import androidx.media3.session.SessionCommand;
import androidx.media3.session.SessionResult;
import androidx.work.NetworkType;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.event.FeedItemEvent;
import de.danoeh.antennapod.event.PlayerErrorEvent;
import de.danoeh.antennapod.event.StreamingConfirmationEvent;
import de.danoeh.antennapod.event.settings.SoundDefaultsChangedEvent;
import de.danoeh.antennapod.event.settings.SpeedPresetChangedEvent;
import de.danoeh.antennapod.event.settings.UsualSpeedChangedEvent;
import de.danoeh.antennapod.event.settings.VolumeAdaptionChangedEvent;
import de.danoeh.antennapod.event.PlayerStatusEvent;
import de.danoeh.antennapod.event.playback.BufferUpdateEvent;
import de.danoeh.antennapod.event.playback.PlaybackPositionEvent;
import de.danoeh.antennapod.event.playback.PlaybackServiceEvent;
import de.danoeh.antennapod.event.playback.PlaybackStartedEvent;
import de.danoeh.antennapod.event.playback.RadioDataQuestionEvent;
import de.danoeh.antennapod.event.settings.MobileDataChangedEvent;
import de.danoeh.antennapod.event.playback.RebuildSmartPlayEvent;
import de.danoeh.antennapod.event.playback.SleepTimerUpdatedEvent;
import de.danoeh.antennapod.event.playback.SoundStateEvent;
import de.danoeh.antennapod.event.playback.SpeedChangedEvent;
import de.danoeh.antennapod.model.feed.Chapter;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.FeedPreferences;
import de.danoeh.antennapod.model.feed.VolumeAdaptionSetting;
import de.danoeh.antennapod.net.common.NetworkUtils;
import de.danoeh.antennapod.net.download.serviceinterface.AutoDownloadManager;
import de.danoeh.antennapod.playback.base.CantPlay;
import de.danoeh.antennapod.playback.base.ColdStart;
import de.danoeh.antennapod.playback.base.LiveBehind;
import de.danoeh.antennapod.playback.base.MediaItemAdapter;
import de.danoeh.antennapod.playback.base.PlayerStatus;
import de.danoeh.antennapod.playback.base.RadioStarts;
import de.danoeh.antennapod.playback.base.SoundState;
import de.danoeh.antennapod.playback.cast.CastPlayerWrapper;
import de.danoeh.antennapod.playback.service.internal.ExoPlayerUtils;
import de.danoeh.antennapod.playback.service.internal.LiveRadioDataSource;
import de.danoeh.antennapod.playback.service.internal.MediaLibrarySessionCallback;
import de.danoeh.antennapod.playback.service.internal.PlayableUtils;
import de.danoeh.antennapod.playback.service.internal.SkipUtils;
import de.danoeh.antennapod.playback.service.internal.AudioFocusPolicy;
import de.danoeh.antennapod.playback.service.internal.ButtonPressHandler;
import de.danoeh.antennapod.playback.service.internal.DuckingFocus;
import de.danoeh.antennapod.playback.service.internal.SleepTimer;
import de.danoeh.antennapod.playback.service.internal.StreamPermission;
import de.danoeh.antennapod.playback.service.internal.ClockSleepTimer;
import de.danoeh.antennapod.playback.service.internal.EpisodeSleepTimer;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.ui.appstartintent.MediaButtonStarter;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.storage.preferences.RadioPreferences;
import de.danoeh.antennapod.storage.preferences.ButtonPress;
import de.danoeh.antennapod.storage.preferences.ControlsPreferences;
import de.danoeh.antennapod.storage.preferences.NextUpPreferences;
import de.danoeh.antennapod.storage.preferences.SleepTimerPreferences;
import de.danoeh.antennapod.storage.preferences.SleepTimerType;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.appstartintent.MainActivityStarter;
import de.danoeh.antennapod.ui.appstartintent.PlaybackSpeedActivityStarter;
import de.danoeh.antennapod.ui.chapters.ChapterUtils;
import de.danoeh.antennapod.ui.episodes.PlaybackSpeedUtils;
import de.danoeh.antennapod.ui.notifications.NotificationUtils;
import de.danoeh.antennapod.ui.widget.CantPlayWorker;
import de.danoeh.antennapod.ui.widget.WidgetUpdater;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.io.EOFException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.TimeUnit;

public class Media3PlaybackService extends MediaLibraryService {
    private static final String TAG = "M3PlaybackService";
    private static final String RECORDING_GUID_PREFIX = "yonderpod-recording:";
    private static final long POSITION_SAVE_INTERVAL_MS = 5000;
    private static final String BOOK_CATEGORY = "Audiobooks";
    private static final int REBUILD_WAIT_TRIES = 20;
    private static final long REBUILD_WAIT_MS = 500;
    private static final long FOREGROUND_HAND_BACK_MS = 15000;
    private static final long FOREGROUND_CHECK_MS = 3000;
    private static final long IDLE_CHECK_DELAY_MS = 2000;
    private static final long LIVE_TICK_MS = 15_000;
    private static final long LIVE_KEEP_PLAYED_MS = 60_000;
    private static final long LIVE_EDGE_MS = 2000;
    private static final long IDLE_AFTER_LIVE_PAUSE_MS = 10 * 60_000L;
    private static final long RAN_OUT_NEAR_END_MS = 60_000;
    private static final long CALL_CHECK_MS = 500;
    private static final long CALL_LOOK_MS = 5000;
    /** 1.0.32: how long a stream may take to start, and how long it may be silent once it was playing. */
    private static final long GIVE_UP_STARTING_MS = 30_000;
    private static final long GIVE_UP_DROPPED_MS = 60_000;
    /** Silence shorter than this isn't shown. */
    private static final long DROPOUT_SHOWN_MS = 2000;
    /** The longest a press outside Zennor may take to reach the player, a Smart Play rebuild included. */
    private static final long PRESS_MAX_MS = 15_000;
    /** The same question asked twice within this is one question. */
    private static final long SAME_QUESTION_MS = 1500;
    private static final String ANDROID_CONTROLS = "com.android.systemui";

    /**
     * Yonder's "is playing" flag (1.0.10, moved here from AntennaPod's older PlaybackService, now deleted). True
     * while the player is playing or about to play; set only by this service, read across the app (widget, sleep
     * sheet, world surfaces, car mode, media buttons).
     */
    public static volatile boolean isRunning = false;
    /** 1.0.30: until when (elapsedRealtime) a play that's on its way to the player is ignored; 0 for never. */
    private static volatile long startCancelledUntil = 0;
    /** The longest a tap takes to reach the player, starting the player included. */
    private static final long START_CANCEL_MS = 5000;
    /** 1.0.30: how long something loaded without playing waits for its artwork. While playing it isn't waited for. */
    private static final long ARTWORK_WAIT_MS = 2000;
    private String artworkAskedFor = null;
    private Disposable artworkDisposable;
    private ExoPlayer exoPlayer;
    private Player player;
    private MediaLibrarySession mediaSession;
    private FeedMedia currentPlayable;
    private boolean allowStreamingThisTime = false;
    /** The mobile data question came as it was loaded, so it's already rewound a little, as after any pause. */
    private boolean askedAsLoaded = false;
    // 1.0.32: see updateSound. The media id last heard since play was pressed, and the one being waited for.
    @Nullable
    private String heardId = null;
    @Nullable
    private String waitingId = null;
    private boolean waitingAfterSound = false;
    /** Play was pressed outside Zennor and hasn't reached the player yet. */
    private boolean pressed = false;
    /** What couldn't play and is being left for something on the phone: its place and status stay as they are. */
    private long leftAloneId = -1;
    private long askedAboutId = -1;
    private long askedAt = 0;
    /** 1.0.33: the station the question about radio and mobile data came up for, so it comes once each listen. */
    private long radioDataAskedId = -1;
    private Disposable mediaLoaderDisposable;
    private Disposable positionObserverDisposable;
    private Disposable queueLoaderDisposable;
    private long lastPositionSaveTime = 0;
    private String playedMediaId = null;
    private int playbackStartPosition = -1;
    private int playedDurationCountedUntil = -1;
    private SleepTimer sleepTimer;
    // 1.0.11: the running timer was set automatically for starting inside the sleep window (not by hand).
    private boolean sleepTimerAuto = false;
    private long lastStopAtCheck = 0;
    private ButtonPressHandler buttonPressHandler;
    private AudioDeviceCallback audioDeviceCallback;
    private boolean pausedByDisconnect = false;
    // 1.0.24: for a dropout: when losing the sound output paused playback, and the device that went
    // (elapsedRealtime). Kept only in memory, so nothing resumes after the service stops or is killed.
    private long disconnectPausedAt = 0;
    private String lostDevice = null;
    private long lostDeviceAt = 0;
    private static final long DROPOUT_MILLIS = 60_000L;
    /** The "sound output gone" pause and the device going arrive separately, up to this far apart. */
    private static final long SAME_DISCONNECT_MILLIS = 15_000L;
    private long suppressionStartedAt = 0;
    private DuckingFocus duckingFocus;
    private float duckFactor = 1.0f;
    private float lastBaseVolume = 1.0f;
    private final Handler fadeInHandler = new Handler(Looper.getMainLooper());
    private final Handler foregroundHandler = new Handler(Looper.getMainLooper());
    private long playingSince = 0;
    private boolean foregroundLogged = false;
    private boolean notForegroundWarned = false;
    private String idleReason = "";
    // 1.0.11: the controller of the open video screen, null while no video screen is open.
    @Nullable
    private MediaSession.ControllerInfo videoScreen;
    // 1.0.8: when playback last paused (elapsedRealtime), for the idle stop's log line; 0 while playing.
    private long pausedAt = 0;
    // Live pause (0.9.26): set while a live station is paused with a buffer, or playing behind live.
    @Nullable
    private LiveBuffer liveBuffer;
    @Nullable
    private MediaItem liveItem;
    private long bufferItemStart;
    private long keepForegroundUntil;
    private boolean pausingForSleep;
    // A phone call during live radio (0.9.32): live pause from the call's start, carrying on after it.
    private boolean callPause;
    private boolean callPauseAtLive;
    private long callLookUntil;
    private final CopyOnWriteArraySet<Player.Listener> metadataListeners = new CopyOnWriteArraySet<>();
    private float fadeInVolume = 1.0f;
    @Nullable
    private LoudnessEnhancer loudnessEnhancer = null;
    private float volumeAdaptionFactor = 1.0f;

    @UnstableApi
    @Override
    public void onCreate() {
        ColdStart.stage("player service created");
        super.onCreate();
        LiveBuffer.deleteLeftovers(this);
        EventBus.getDefault().register(this);
        CantPlay.setListener(() -> foregroundHandler.post(this::onCantPlayChanged));
        buttonPressHandler = new ButtonPressHandler(this, this::performButtonAction);
        registerAudioDeviceCallback();
        ContextCompat.registerReceiver(this, screenOnReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON),
                ContextCompat.RECEIVER_NOT_EXPORTED);
        DefaultMediaNotificationProvider notificationProvider = new DefaultMediaNotificationProvider(this,
                session -> R.id.notification_playing,
                NotificationUtils.CHANNEL_ID_PLAYING, R.string.notification_channel_playing);
        notificationProvider.setSmallIcon(R.drawable.ic_notification);
        setMediaNotificationProvider(notificationProvider);

        exoPlayer = ExoPlayerUtils.buildPlayer(this);
        applyPictureTrack();
        exoPlayer.addAnalyticsListener(new AnalyticsListener() {
            @Override
            public void onAudioPositionAdvancing(@NonNull EventTime eventTime, long playoutStartSystemTimeMs) {
                ColdStart.firstAudio();
                RadioStarts.sound(playoutStartSystemTimeMs);
            }
        });
        duckingFocus = new DuckingFocus(this, duckingListener);
        exoPlayer.addListener(new Player.Listener() {
            @Override
            public void onAudioSessionIdChanged(int audioSessionId) {
                initLoudnessEnhancer(audioSessionId);
            }
        });
        initLoudnessEnhancer(exoPlayer.getAudioSessionId());
        // Casting is switched off for now (1.0.10): a plain ExoPlayer, not wrapped in the cast player. The switch is
        // castingEnabled at the top of common.gradle.
        Player maybeCastPlayer = BuildConfig.CASTING_ENABLED ? CastPlayerWrapper.wrap(exoPlayer, this) : exoPlayer;
        player = new ForwardingPlayer(maybeCastPlayer) {
            @Override
            @NonNull
            public Player.Commands getAvailableCommands() {
                return super.getAvailableCommands()
                        .buildUpon()
                        .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                        .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                        .add(Player.COMMAND_SEEK_TO_NEXT)
                        .remove(Player.COMMAND_SET_REPEAT_MODE)
                        .remove(Player.COMMAND_SET_SHUFFLE_MODE)
                        .build();
            }

            @Override
            public void setRepeatMode(int repeatMode) {
                // Ignored, some car stereos set this via Bluetooth, which would make episodes loop forever
            }

            @Override
            public void setShuffleModeEnabled(boolean shuffleModeEnabled) {
                // Ignored, some car stereos set this via Bluetooth
            }

            @Override
            public void prepare() {
                RadioStarts.prepare();
                super.prepare();
            }

            @Override
            public void play() {
                if (isRequestOfAndroidControls()) {
                    RadioStarts.tapOutside("notification");
                } else if (isRequestOfOtherApp()) {
                    RadioStarts.tapOutside("another app, a car or headphones");
                }
                if (startCancelledUntil > SystemClock.elapsedRealtime()) {
                    startCancelledUntil = 0;
                    Log.d(TAG, "Play ignored: the listener moved to another world before the sound started");
                    pressed = false;
                    super.pause();
                    updateSound();
                    Integer type = getMediaMetadata().mediaType;
                    if (type != null && type == MediaMetadata.MEDIA_TYPE_RADIO_STATION && liveBuffer == null) {
                        super.stop();
                    }
                    EventBus.getDefault().post(new PlayerStatusEvent());
                    return;
                }
                if (isRequestOfOtherApp() && playInstead()) {
                    return;
                }
                if (liveBuffer != null && isLiveStationLoaded()) {
                    // Resume behind live: the buffer is local, so no streaming question.
                    applyAudioAttributes();
                    goForeground("play");
                    super.play();
                    return;
                }
                boolean streamNow = allowStreamingThisTime;
                allowStreamingThisTime = false;
                if (!streamNow && !SoundState.isSounding() && SoundState.get() != SoundState.DROPPED_OUT) {
                    StreamPermission.newListen();
                    radioDataAskedId = -1;
                }
                if (isCurrentLoaded() && cantStream(currentPlayable)) {
                    askedAsLoaded = false;
                    showStreamingConfirmation(currentPlayable);
                    return;
                }
                clearCantPlay();

                if (isLiveStationLoaded()) {
                    if (!SoundState.isSounding()
                            && (!getPlayWhenReady() || getPlaybackState() == Player.STATE_IDLE)) {
                        RadioStarts.again();
                    }
                    if (getPlaybackState() == Player.STATE_IDLE) {
                        prepare();
                    } else if (!getPlayWhenReady()) {
                        seekToDefaultPosition();
                    }
                    applyAudioAttributes();
                    goForeground("play");
                    super.play();
                    return;
                }
                if (currentPlayable != null && !getPlayWhenReady()) {
                    MediaItem item = getCurrentMediaItem();
                    if (item != null && String.valueOf(currentPlayable.getId()).equals(item.mediaId)
                            && !(streamNow && askedAsLoaded)) {
                        int savedPosition = (int) getCurrentPosition();
                        int startPosition = ControlsPreferences.positionWithRewind(currentPlayable.getId(),
                                savedPosition, currentPlayable.getLastPlayedTimeStatistics());
                        if (startPosition != savedPosition) {
                            seekTo(startPosition);
                        }
                    }
                    startFadeIn();
                }
                applyAudioAttributes();
                goForeground("play");
                super.play();
            }

            @Override
            public void setPlayWhenReady(boolean playWhenReady) {
                if (AudioFocusPolicy.holdsFocus(playWhenReady)) {
                    applyAudioAttributes();
                }
                if (playWhenReady) {
                    goForeground("next");
                }
                super.setPlayWhenReady(playWhenReady);
                if (!playWhenReady) {
                    maybeStartLivePause();
                }
            }

            @Override
            public void pause() {
                if (SoundState.isStarting() && isRequestOfAndroidControls()) {
                    Log.d(TAG, "Pause ignored, a play is still starting");
                    return;
                }
                // 1.0.32: paused while the signal is gone. There's nothing to buffer, so live radio just stops.
                boolean dropped = SoundState.get() == SoundState.DROPPED_OUT && liveBuffer == null
                        && isLiveStationLoaded();
                super.pause();
                if (dropped) {
                    super.stop();
                } else {
                    maybeStartLivePause();
                }
            }

            @Override
            public void stop() {
                callPause = false;
                if (liveBuffer != null) {
                    endLivePause(false);
                }
                super.stop();
                // 1.0.36: a stopped player still marked as "play" took the next play/pause press as a pause.
                super.setPlayWhenReady(false);
            }

            @Override
            @NonNull
            public MediaMetadata getMediaMetadata() {
                MediaMetadata metadata = super.getMediaMetadata();
                String line = liveBuffer != null ? liveLine() : cantPlayLine();
                return line == null ? metadata : metadata.buildUpon().setArtist(line).setSubtitle(line).build();
            }

            @Override
            public void addListener(@NonNull Player.Listener listener) {
                super.addListener(listener);
                metadataListeners.add(listener);
            }

            @Override
            public void removeListener(@NonNull Player.Listener listener) {
                super.removeListener(listener);
                metadataListeners.remove(listener);
            }

            @Override
            public void setPlaybackSpeed(float speed) {
                super.setPlaybackSpeed(speed);
                PlaybackPreferences.setCurrentlyPlayingTemporaryPlaybackSpeed(speed);
                EventBus.getDefault().post(new SpeedChangedEvent(speed));
            }

            @Override
            public void seekBack() {
                if (liveBuffer != null) {
                    moveInBuffer(-UserPreferences.getRewindSecs() * 1000L);
                    return;
                }
                seekTo(Math.max(0, getCurrentPosition() - UserPreferences.getRewindSecs() * 1000L));
            }

            @Override
            public void seekForward() {
                if (liveBuffer != null) {
                    moveInBuffer(UserPreferences.getFastForwardSecs() * 1000L);
                    return;
                }
                long duration = getDuration();
                long target = getCurrentPosition() + UserPreferences.getFastForwardSecs() * 1000L;
                if (isLiveStationLoaded()) {
                    if (isCurrentMediaItemSeekable() && duration > 0) {
                        seekTo(Math.min(target, duration));
                    }
                    return;
                }

                if (duration > 0 && target >= duration) {
                    noteEnd("Skipped forward past the end");
                    handlePlaybackEnded();
                    return;
                }

                seekTo(target);
            }

            @Override
            public void seekToNextMediaItem() {
                if (liveBuffer != null) {
                    goLive();
                    return;
                }
                if (isRequestOfOtherApp()) {
                    // Some controllers (e.g. Gadgetbridge) call this directly, bypassing
                    // onMediaButtonEvent, so the remap needs to apply here too.
                    buttonPressHandler.onCommand(ButtonPress.NEXT, controllerPackage());
                    return;
                }
                skipToNextEpisode();
            }

            @Override
            public void seekToNext() {
                if (liveBuffer != null) {
                    goLive();
                    return;
                }
                buttonPressHandler.onCommand(ButtonPress.NEXT, controllerPackage());
            }

            @Override
            public void seekToPreviousMediaItem() {
                if (liveBuffer != null) {
                    seekBack();
                    return;
                }
                if (isRequestOfOtherApp()) {
                    buttonPressHandler.onCommand(ButtonPress.PREVIOUS, controllerPackage());
                    return;
                }
                super.seekToPreviousMediaItem();
            }

            @Override
            public void seekToPrevious() {
                if (liveBuffer != null) {
                    seekBack();
                    return;
                }
                buttonPressHandler.onCommand(ButtonPress.PREVIOUS, controllerPackage());
            }

            @Override
            public void seekTo(long positionMs) {
                super.seekTo(positionMs);
                EventBus.getDefault().post(
                        new PlaybackPositionEvent((int) positionMs, (int) player.getDuration()));
            }
        };
        player.addListener(playerListener);
        mediaSession = new MediaLibraryService.MediaLibrarySession.Builder(this, player, sessionCallback)
                .setSessionActivity(new MainActivityStarter(this).withPlayingWorld().getPendingIntent())
                .build();
        if (isCasting()) {
            keepServiceRunningWhileCasting();
            loadCurrentMediaWhileCasting();
        }
        ColdStart.stage("player service ready (player and media session built)");
    }

    /**
     * 1.0.30: the listener swiped to another world while the play circle still showed its hourglass, so that play
     * is called off: stopped if it has reached the player, otherwise ignored when it does.
     */
    public static void cancelStart(Context context) {
        startCancelledUntil = SystemClock.elapsedRealtime() + START_CANCEL_MS;
        if (!isRunning || SoundState.isSounding()) {
            return;
        }
        PlaybackController.bindToMedia3Service(context, controller -> {
            startCancelledUntil = 0;
            stopTrying(controller);
        });
    }

    /** 1.0.30: a new tap on play: whatever was called off before no longer matters. */
    public static void allowStart() {
        startCancelledUntil = 0;
    }

    /** Stops a play that hasn't sounded yet: live radio stops, so no live pause starts; anything else pauses. */
    public static void stopTrying(Player player) {
        if (!player.getPlayWhenReady()) {
            return;
        }
        Integer type = player.getMediaMetadata().mediaType;
        if (type != null && type == MediaMetadata.MEDIA_TYPE_RADIO_STATION && !LiveBehind.isActive()) {
            player.stop();
        } else {
            player.pause();
        }
    }

    private boolean isLiveStationLoaded() {
        if (currentPlayable == null || !currentPlayable.isLiveRadio() || player == null) {
            return false;
        }
        MediaItem item = player.getCurrentMediaItem();
        return item != null && String.valueOf(currentPlayable.getId()).equals(item.mediaId);
    }

    @UnstableApi
    private boolean isRequestOfOtherApp() {
        MediaSession.ControllerInfo controller = mediaSession.getControllerForCurrentRequest();
        // Skip buttons of the app itself (player screen, notification, widget) are not remapped
        return controller != null && !getPackageName().equals(controller.getPackageName());
    }

    /** The notification or lock screen's own buttons, which Android runs from version 13 on. */
    @UnstableApi
    private boolean isRequestOfAndroidControls() {
        MediaSession.ControllerInfo controller = mediaSession.getControllerForCurrentRequest();
        return controller != null && ANDROID_CONTROLS.equals(controller.getPackageName());
    }

    private void loadCurrentMediaWhileCasting() {
        long mediaId = PlaybackPreferences.getCurrentlyPlayingFeedMediaId();
        if (mediaId == PlaybackPreferences.NO_MEDIA_PLAYING) {
            return;
        }
        PlaybackController.bindToMedia3Service(this, controller -> {
            if (player.getCurrentMediaItem() != null || exoPlayer.getMediaItemCount() > 0 || !isCasting()) {
                return;
            }
            controller.setPlayWhenReady(false);
            controller.setMediaItem(MediaItemAdapter.fromMediaIdStub(mediaId));
            controller.prepare();
        });
    }

    /**
     * When freshly binding to the service to start playback (while chromecast is already connected),
     * the service gets started but casting does not transition to PLAYING fast enough. So when unbinding,
     * the service gets destroyed again and releases the session, which stops casting again.
     * This method manually starts the service, to be used when connected to chromecast.
     */
    private void keepServiceRunningWhileCasting() {
        try {
            startService(new Intent(this, Media3PlaybackService.class));
        } catch (IllegalStateException e) {
            Log.e(TAG, "Unable to keep service running while casting", e);
        }
    }

    MediaLibrarySessionCallback sessionCallback = new MediaLibrarySessionCallback(this) {
        @Override
        @NonNull
        @UnstableApi
        public ListenableFuture<SessionResult> onCustomCommand(@NonNull MediaSession session,
                @NonNull MediaSession.ControllerInfo controller,
                @NonNull SessionCommand customCommand,
                @NonNull Bundle args) {
            if (customCommand.customAction.equals(SESSION_COMMAND_PLAYBACK_SPEED.customAction)) {
                setNextPlaybackSpeed();
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            } else if (customCommand.customAction.equals(SESSION_COMMAND_NEXT_CHAPTER.customAction)) {
                seekToNextChapter();
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            } else if (customCommand.customAction.equals(SESSION_COMMAND_SKIP_SILENCE.customAction)) {
                // Never on live radio or live pause (1.0.1); recordings may (changed by coding thread 18).
                boolean enabled = MediaLibrarySessionCallback.getBoolean(args, false) && showSettingsApply()
                        && videoScreen == null; // 1.0.11: never while watching (it drops video frames)
                exoPlayer.setSkipSilenceEnabled(enabled);
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            } else if (customCommand.customAction.equals(SESSION_COMMAND_SET_SLEEP_TIMER.customAction)) {
                startSleepTimer(SleepTimerPreferences.timerMillisOrEpisodes());
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            } else if (customCommand.customAction.equals(SESSION_COMMAND_DISABLE_SLEEP_TIMER.customAction)) {
                disableSleepTimer();
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            } else if (customCommand.customAction.equals(SESSION_COMMAND_EXTEND_SLEEP_TIMER.customAction)) {
                extendSleepTimer(MediaLibrarySessionCallback.getLong(args, 0));
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            } else if (customCommand.customAction.equals(
                    MediaLibrarySessionCallback.SESSION_COMMAND_GO_LIVE.customAction)) {
                goLive();
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            } else if (customCommand.customAction.equals(
                    MediaLibrarySessionCallback.SESSION_COMMAND_STOP_LIVE.customAction)) {
                player.stop();
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            } else if (customCommand.customAction.equals(
                    MediaLibrarySessionCallback.SESSION_COMMAND_UNLOAD.customAction)) {
                unloadNow();
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            } else if (customCommand.customAction.equals(
                    MediaLibrarySessionCallback.SESSION_COMMAND_VIDEO_SCREEN.customAction)) {
                boolean open = MediaLibrarySessionCallback.getBoolean(args, false);
                if (open) {
                    setVideoScreen(controller);
                } else if (controller.equals(videoScreen)) {
                    setVideoScreen(null);
                }
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            } else if (customCommand.customAction.equals(
                    MediaLibrarySessionCallback.SESSION_COMMAND_STREAM_NOW.customAction)) {
                streamNow(MediaLibrarySessionCallback.getLong(args, -1));
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            } else if (customCommand.customAction.equals(
                    MediaLibrarySessionCallback.SESSION_COMMAND_PLAY_INSTEAD.customAction)) {
                if (!playInstead()) {
                    updateSound();
                    EventBus.getDefault().post(new SoundStateEvent(true));
                }
                return Futures.immediateFuture(new SessionResult(SessionResult.RESULT_SUCCESS));
            }
            return super.onCustomCommand(session, controller, customCommand, args);
        }

        @Override
        public void onDisconnected(@NonNull MediaSession session, @NonNull MediaSession.ControllerInfo controller) {
            // 1.0.11: the video screen went away without saying so (closed by Android): it's closed.
            if (controller.equals(videoScreen)) {
                setVideoScreen(null);
            }
        }

        @Override
        @UnstableApi
        public boolean onMediaButtonEvent(@NonNull MediaSession session,
                @NonNull MediaSession.ControllerInfo controllerInfo, @NonNull Intent intent) {
            allowStart();
            KeyEvent keyEvent = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
            String source = intent.getStringExtra(MediaButtonStarter.EXTRA_MEDIA_BUTTON_SOURCE);
            if (keyEvent != null && MediaButtonStarter.MEDIA_BUTTON_SOURCE_WIDGET.equals(source)
                    && isPlayPauseKey(keyEvent.getKeyCode())) {
                if (SoundState.isStarting()) {
                    // 1.0.8: a second widget tap while a play is starting is ignored, not taken as pause.
                    Log.d(TAG, "Widget: play/pause ignored, a play is still starting");
                    return true;
                }
                if (Util.shouldShowPlayButton(player)) {
                    if (playInstead()) {
                        return true;
                    }
                    pressPlay();
                }
            } else if (keyEvent != null && MediaButtonStarter.MEDIA_BUTTON_SOURCE_APP.equals(source)) {
                if (keyEvent.getKeyCode() == KeyEvent.KEYCODE_MEDIA_NEXT) {
                    skipToNextEpisode(intent.getBooleanExtra(MediaButtonStarter.EXTRA_DELETED, false));
                    return true;
                }
            } else if (keyEvent != null && source == null
                    && (keyEvent.getDownTime() > 0 || keyEvent.getEventTime() > 0)) {
                if (!AudioFocusPolicy.takesButtons(player.getPlayWhenReady(), isMusicActive())) {
                    Log.d(TAG, "Media button ignored, another app is playing: "
                            + KeyEvent.keyCodeToString(keyEvent.getKeyCode()));
                    return true;
                }
                if (keyEvent.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PLAY && isFirstPress(keyEvent)
                        && playInstead()) {
                    return true;
                }
                if (buttonPressHandler.onKeyEvent(keyEvent)) {
                    return true;
                }
            } else if (keyEvent != null && source == null && isFirstPress(keyEvent)
                    && (isPlayPauseKey(keyEvent.getKeyCode())
                    || keyEvent.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PAUSE)) {
                // Zennor's own notification (before Android 13).
                if (SoundState.isStarting()) {
                    Log.d(TAG, "Notification: play/pause ignored, a play is still starting");
                    return true;
                }
                if (Util.shouldShowPlayButton(player) && playInstead()) {
                    return true;
                }
            }
            return super.onMediaButtonEvent(session, controllerInfo, intent);
        }
    };

    @UnstableApi
    private final Player.Listener playerListener = new Player.Listener() {
        private boolean wasTemporarilySuspended = false;

        @Override
        public void onEvents(@NonNull Player changed, @NonNull Player.Events events) {
            updateSound();
        }

        @Override
        public void onPlaybackSuppressionReasonChanged(int playbackSuppressionReason) {
            Log.d(TAG, "Audio focus: suppression " + playbackSuppressionReason
                    + ", playWhenReady " + player.getPlayWhenReady());
            if (playbackSuppressionReason
                    == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) {
                wasTemporarilySuspended = true;
                suppressionStartedAt = System.currentTimeMillis();
                lookForCall();
            } else if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                    && wasTemporarilySuspended && currentPlayable != null) {
                wasTemporarilySuspended = false;
                long savedPosition = player.getCurrentPosition();
                long away = System.currentTimeMillis() - suppressionStartedAt;
                long back = Math.max(ControlsPreferences.getInterruptionBackSeconds() * 1000L,
                        ControlsPreferences.rewindMillisAfter(away));
                long target = AudioFocusPolicy.seekAfterInterruption(true, player.getPlayWhenReady(),
                        savedPosition, back);
                if (target != AudioFocusPolicy.NO_SEEK) {
                    player.seekTo(target);
                }
            } else {
                wasTemporarilySuspended = false;
            }
        }

        @Override
        public void onPlaybackStateChanged(int playbackState) {
            updateSound();
            if (playbackState == Player.STATE_BUFFERING) {
                ColdStart.play("player prepare started (buffering)");
            } else if (playbackState == Player.STATE_READY) {
                ColdStart.play("player ready");
                RadioStarts.ready();
            }
            if (playbackState == Player.STATE_BUFFERING) {
                EventBus.getDefault().post(BufferUpdateEvent.started());
                isRunning = player.getPlayWhenReady(); // Immediately show as playing
                updatePlaybackPreferences();
            } else {
                EventBus.getDefault().post(BufferUpdateEvent.ended());
            }
            if ((playbackState == Player.STATE_READY && player.getPlayWhenReady())
                    || playbackState == Player.STATE_ENDED) {
                saveCurrentPosition();
            }
            if (playbackState == Player.STATE_ENDED && currentPlayable != null) {
                noteEnd("Reached the end");
                handlePlaybackEnded();
            }
        }

        @Override
        public void onPositionDiscontinuity(@NonNull Player.PositionInfo oldPosition,
                                            @NonNull Player.PositionInfo newPosition, int reason) {
            if ((reason != Player.DISCONTINUITY_REASON_SEEK && reason != Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT)
                    || currentPlayable == null || oldPosition.mediaItem == null || newPosition.mediaItem == null
                    || !oldPosition.mediaItem.mediaId.equals(newPosition.mediaItem.mediaId)
                    || !String.valueOf(currentPlayable.getId()).equals(newPosition.mediaItem.mediaId)) {
                return;
            }
            checkpointPlayedDuration((int) oldPosition.positionMs);
            playedDurationCountedUntil = (int) newPosition.positionMs;
        }

        @Override
        public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
            Log.d(TAG, "Audio focus: playWhenReady " + playWhenReady + ", reason " + reason);
            updateSound();
            pausedByDisconnect = AudioFocusPolicy.pausedByDisconnect(playWhenReady,
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY);
            disconnectPausedAt = pausedByDisconnect ? SystemClock.elapsedRealtime() : 0;
            if (AudioFocusPolicy.holdsFocus(playWhenReady)) {
                applyAudioAttributes();
            } else {
                releaseAudioFocus();
            }
            isRunning = !Util.shouldShowPlayButton(player);
            updatePlaybackPreferences();
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            updateSound();
            isRunning = !Util.shouldShowPlayButton(player);
            updateLiveBehind(false);
            if (isPlaying && player.getCurrentMediaItem() != null) {
                playedMediaId = player.getCurrentMediaItem().mediaId;
                saveCurrentPosition();
            }
            if (isRunning) {
                pausedAt = 0;
                lastPositionSaveTime = System.currentTimeMillis();
                setupPositionObserver();
                playingSince = System.currentTimeMillis();
                foregroundLogged = false;
                notForegroundWarned = false;
            } else {
                if (pausedAt == 0) {
                    pausedAt = SystemClock.elapsedRealtime();
                }
                cancelPositionObserver();
                saveCurrentPosition();
            }
            WidgetUpdater.WidgetState widgetState = new WidgetUpdater.WidgetState(currentPlayable,
                    isRunning ? PlayerStatus.PLAYING : PlayerStatus.PAUSED,
                    (int) player.getContentPosition(), (int) player.getDuration(),
                    player.getPlaybackParameters().speed);
            Schedulers.io().scheduleDirect(() ->
                    WidgetUpdater.updateWidget(Media3PlaybackService.this, widgetState));
            updatePlaybackPreferences();
            if (isPlaying) {
                postPlaybackStarted();
                addArtwork.run();
            }

            // An automatic timer from the sleep window that's still waiting goes once the window has ended.
            if (isRunning) {
                endAutoSleepTimerAfterWindow();
            }
            // Auto-enable sleep timer when playback starts
            if (isRunning && sleepTimer == null && SleepTimerPreferences.autoEnable()) {
                int currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
                if (SleepTimerPreferences.isInTimeRange(
                        SleepTimerPreferences.autoEnableFrom(),
                        SleepTimerPreferences.autoEnableTo(),
                        currentHour)) {
                    int bedtime = SleepTimerPreferences.bedtimeMinutes();
                    if (bedtime == SleepTimerPreferences.EPISODE_ENDS) {
                        if (currentPlayable == null || !currentPlayable.isLiveRadio()) {
                            startSleepTimer(SleepTimerType.EPISODES, 1);
                            sleepTimerAuto = true;
                        }
                    } else {
                        startSleepTimer(SleepTimerType.CLOCK, TimeUnit.MINUTES.toMillis(bedtime));
                        sleepTimerAuto = true;
                    }
                }
            }
        }

        @Override
        public void onDeviceInfoChanged(@NonNull DeviceInfo deviceInfo) {
            if (deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE) {
                keepServiceRunningWhileCasting();
                loadCurrentMediaWhileCasting();
            }
        }

        @Override
        public void onMediaItemTransition(@Nullable MediaItem mediaItem, int reason) {
            if (liveBuffer != null && !isBufferItem(mediaItem)) {
                Log.d(TAG, "Live pause: something else was loaded, deleting the buffer");
                abandonLivePause();
            }
            if (mediaItem == null) {
                if (currentPlayable != null
                        && BuildConfig.CASTING_ENABLED
                        && CastPlayerWrapper.hasPlaybackJustFinished(Media3PlaybackService.this)) {
                    handlePlaybackEnded();
                } else {
                    currentPlayable = null;
                }
            } else {
                ensureCurrentMediaLoaded();
                artworkAskedFor = null;
                foregroundHandler.removeCallbacks(addArtwork);
                foregroundHandler.postDelayed(addArtwork, ARTWORK_WAIT_MS);
            }
        }

        @Override
        public void onPlayerError(@NonNull PlaybackException error) {
            RadioStarts.playerError(error.getErrorCodeName());
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW && liveBuffer == null
                    && isLiveStationLoaded() && player.getPlayWhenReady()) {
                // 1.0.32: the signal was gone for longer than the station keeps: carry on from live.
                Log.d(TAG, "Sound: fell behind the live stream, back to live");
                exoPlayer.seekToDefaultPosition();
                exoPlayer.prepare();
                return;
            }
            isRunning = false;
            if (liveBuffer == null && ranOutOfAudio(error)) {
                noteEnd("Ran out of audio (" + error.getErrorCodeName() + ", " + error.getCause()
                        + "), counted as finished");
                handlePlaybackEnded();
                return;
            }
            if (currentPlayable != null && !currentPlayable.isLiveRadio()) {
                noteEnd("Playback error " + error.getErrorCodeName() + ", " + error.getCause());
            }
            exoPlayer.setPlayWhenReady(false); // 1.0.36: as stop does, so the next press plays
            if (liveBuffer != null) {
                Log.e(TAG, "Live pause: the buffer couldn't be played", error);
                endLivePause(false);
            } else if (isCurrentLoaded() && needsStreaming(currentPlayable)) {
                if (isUnreachable(error)) {
                    giveUp();
                    return;
                }
                setCantPlay(CantPlay.TAP_FOR_NEXT, currentPlayable.getId(), currentPlayable.isLiveRadio());
            }
            // 1.0.31: still saved as playing, the next play of the same track changed nothing, so every play
            // button stayed on play while it sounded. The widget stayed on pause after the failure too.
            updatePlaybackPreferences();
            redrawWidget();
            EventBus.getDefault().post(new PlayerErrorEvent(
                    ExoPlayerUtils.translateErrorReason(error, Media3PlaybackService.this), loadedMediaId()));
            EventBus.getDefault().post(new PlayerStatusEvent());
        }
    };

    @UnstableApi
    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        int result = super.onStartCommand(intent, flags, startId);
        if (intent == null) {
            // Android restarted the service by itself after killing it. A new process can't be playing
            // anything (ClientConfigurator shows it paused), so stop again rather than sit idle.
            Log.d(TAG, "Idle: restarted by Android with nothing playing");
            scheduleIdleCheck("restarted by Android");
            return START_NOT_STICKY;
        }
        if (startsPlayback(intent)) {
            String source = intent.getStringExtra(MediaButtonStarter.EXTRA_MEDIA_BUTTON_SOURCE);
            ColdStart.play((source != null ? source : "media button") + " tap arrived at the player service");
            RadioStarts.tapOutside(source != null ? source : "headphones or another button");
            goForeground(source != null ? source : "media button");
        }
        // Media3 sends itself a start request each time it goes (or stays) in the foreground, so while
        // playing the latest answer is sticky, and once paused it isn't: Android restarts the player only
        // if it was playing.
        return isPlayerIdle() ? START_NOT_STICKY : result;
    }

    private boolean startsPlayback(@Nullable Intent intent) {
        if (intent == null || !Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())
                || player == null || player.getPlayWhenReady()) {
            return false;
        }
        KeyEvent keyEvent = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (keyEvent == null || keyEvent.getAction() != KeyEvent.ACTION_DOWN) {
            return false;
        }
        return isPlayPauseKey(keyEvent.getKeyCode());
    }

    private static boolean isPlayPauseKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_MEDIA_PLAY || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || keyCode == KeyEvent.KEYCODE_HEADSETHOOK;
    }

    private static boolean isFirstPress(KeyEvent keyEvent) {
        return keyEvent.getAction() == KeyEvent.ACTION_DOWN && keyEvent.getRepeatCount() == 0;
    }

    // Is there sound? (1.0.32) ---------------------------------------------------------------------------

    /**
     * Works out SoundState from the player: every change of it comes through here. From play being pressed until
     * the first sound it's starting; a gap after that counts as a dropout once it has lasted 2 seconds. Each wait
     * has a limit, then Zennor gives up. A phone call or another app taking the sound isn't a dropout.
     */
    @OptIn(markerClass = UnstableApi.class)
    private void updateSound() {
        if (player == null) {
            return;
        }
        MediaItem item = player.getCurrentMediaItem();
        String id = item != null ? item.mediaId : "";
        boolean asked = !Util.shouldShowPlayButton(player);
        if (isRunning != asked) {
            isRunning = asked;
            updatePlaybackPreferences();
        }
        if (player.isPlaying()) {
            pressed = false;
            heardId = id;
            stopWaiting();
            setSound(SoundState.SOUNDING);
        } else if (asked) {
            pressed = false;
            boolean afterSound = id.equals(heardId);
            if (!id.equals(waitingId) || afterSound != waitingAfterSound) {
                stopWaiting();
                waitingId = id;
                waitingAfterSound = afterSound;
                LiveRadioDataSource.newWait();
                foregroundHandler.postDelayed(giveUpWaiting,
                        afterSound ? GIVE_UP_DROPPED_MS : GIVE_UP_STARTING_MS);
                if (afterSound) {
                    foregroundHandler.postDelayed(showDropout, DROPOUT_SHOWN_MS);
                }
            }
            if (!afterSound) {
                RadioStarts.waiting();
                setSound(SoundState.STARTING);
            }
        } else {
            heardId = null;
            RadioStarts.stopped();
            stopWaiting();
            setSound(pressed ? SoundState.STARTING : SoundState.NOT_PLAYING);
        }
    }

    private void stopWaiting() {
        waitingId = null;
        foregroundHandler.removeCallbacks(giveUpWaiting);
        foregroundHandler.removeCallbacks(showDropout);
    }

    private void setSound(int state) {
        if (state == SoundState.get()) {
            return;
        }
        SoundState.set(state);
        Log.d(TAG, "Sound: " + (state == SoundState.STARTING ? "starting, hourglass"
                : state == SoundState.SOUNDING ? "playing"
                : state == SoundState.DROPPED_OUT ? "dropped out, hourglass" : "not playing"));
        EventBus.getDefault().post(new SoundStateEvent(false));
        redrawWidget();
    }

    private final Runnable showDropout = () -> setSound(SoundState.DROPPED_OUT);

    private final Runnable giveUpWaiting = this::giveUp;

    /**
     * No sound for too long, or nothing there: stops properly, so nothing is tried again or kept awake. A stream
     * is then said to be out of reach, or, if only mobile data is left and it isn't allowed, Zennor asks (when
     * it's next opened, if it isn't on screen).
     */
    private void giveUp() {
        RadioStarts.gaveUp();
        FeedMedia media = isCurrentLoaded() ? currentPlayable : null;
        Log.d(TAG, "Sound: gave up, " + NetworkUtils.describeNetwork());
        pressed = false;
        stopWaiting();
        exoPlayer.setPlayWhenReady(false);
        player.stop();
        isRunning = false;
        updatePlaybackPreferences();
        updateSound();
        if (media != null && needsStreaming(media)) {
            setCantPlay(CantPlay.TAP_FOR_NEXT, media.getId(), media.isLiveRadio());
            if (!NetworkUtils.isOffline() && !mayStream(media)) {
                EventBus.getDefault().postSticky(new StreamingConfirmationEvent(media.getSize(), media.getId(),
                        media.isLiveRadio()));
            } else {
                sayCantReach(media);
            }
        }
        EventBus.getDefault().post(new SoundStateEvent(true));
        EventBus.getDefault().post(new PlayerStatusEvent());
        redrawWidget();
    }

    /** In Zennor. Offline, the next tap on the circle or in the player plays something on the phone instead. */
    private void sayCantReach(FeedMedia media) {
        EventBus.getDefault().post(new MessageEvent(getString(NetworkUtils.isOffline()
                ? R.string.cant_reach_tap_for_next : R.string.cant_reach_right_now,
                media.isLiveRadio() ? media.getEpisodeTitle() : media.getFeedTitle())));
    }

    /** The connection or the server, rather than the sound itself. A missing episode keeps the fuller message. */
    private boolean isUnreachable(PlaybackException error) {
        return error.errorCode >= PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                && error.errorCode < PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
                && (currentPlayable.isLiveRadio()
                || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                || error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT);
    }

    private boolean isCurrentLoaded() {
        return currentPlayable != null && currentPlayable.getId() == loadedMediaId();
    }

    /** Play was pressed outside Zennor: the hourglass from now, before it has reached the player. */
    private void pressPlay() {
        pressed = true;
        foregroundHandler.removeCallbacks(pressTimeout);
        foregroundHandler.postDelayed(pressTimeout, PRESS_MAX_MS);
        ColdStart.play("widget shows the hourglass");
        updateSound();
    }

    private final Runnable pressTimeout = () -> {
        if (pressed) {
            Log.d(TAG, "Sound: a press never reached the player");
            pressed = false;
            updateSound();
        }
    };

    // Can't play right now (1.0.32) ----------------------------------------------------------------------

    private void setCantPlay(int kind, long mediaId, boolean liveRadio) {
        Log.d(TAG, "Can't play " + mediaId + " right now" + (kind == CantPlay.NOTHING_ON_PHONE
                ? ", nothing on the phone" : ""));
        CantPlay.set(this, kind, mediaId, liveRadio, connection(liveRadio));
        NetworkType waitFor = NetworkType.NOT_REQUIRED;
        if (NetworkUtils.isOffline() || !isAllowedNow(liveRadio)) {
            boolean onMobile = liveRadio ? UserPreferences.isAllowMobileRadio()
                    : UserPreferences.isAllowMobileStreaming();
            waitFor = !onMobile && NetworkUtils.isNetworkRestricted()
                    ? NetworkType.UNMETERED : NetworkType.CONNECTED;
        }
        CantPlayWorker.enqueue(this, waitFor);
    }

    private void clearCantPlay() {
        EventBus.getDefault().removeStickyEvent(StreamingConfirmationEvent.class);
        if (CantPlay.clear(this)) {
            CantPlayWorker.cancel(this);
        }
    }

    private static String connection(boolean liveRadio) {
        return NetworkUtils.describeNetwork() + ", streaming " + isAllowedNow(liveRadio);
    }

    /** Whether the connection there is now may be used without asking: live radio has its own tick (1.0.33). */
    private static boolean isAllowedNow(boolean liveRadio) {
        return liveRadio ? NetworkUtils.isRadioAllowed() : NetworkUtils.isStreamingAllowed();
    }

    private static boolean mayStream(FeedMedia media) {
        return StreamPermission.mayStream(String.valueOf(media.getId()), media.isLiveRadio());
    }

    private void onCantPlayChanged() {
        if (player == null) {
            return;
        }
        announceMetadata();
        redrawWidget();
    }

    @Nullable
    private String cantPlayLine() {
        return CantPlay.kind(this) != CantPlay.NO && CantPlay.mediaId(this) == loadedMediaId()
                ? WidgetUpdater.cantPlayLine(this) : null;
    }

    /** 1.0.32: a tap on play in Zennor plays something on the phone: this couldn't play and there's no signal. */
    public static boolean tapMovesOn(Context context, @Nullable FeedMedia media) {
        return media != null && CantPlay.kind(context) != CantPlay.NO && CantPlay.mediaId(context) == media.getId()
                && NetworkUtils.isOffline();
    }

    /**
     * Play pressed on the widget, the notification or headphones, or in Zennor while offline (tapMovesOn). If
     * what's loaded couldn't play and still can't, the next thing on the phone plays instead (true). Never a yes
     * to mobile data.
     */
    private boolean playInstead() {
        if (CantPlay.kind(this) == CantPlay.NO || SoundState.isStarting()) {
            return false;
        }
        boolean liveRadio = CantPlay.isLiveRadio(this);
        if (isAllowedNow(liveRadio) && !NetworkUtils.isOffline()
                && !connection(liveRadio).equals(CantPlay.network(this))) {
            Log.d(TAG, "Can play again: the connection has changed");
            clearCantPlay();
            return false;
        }
        long left = CantPlay.mediaId(this);
        if (loadedMediaId() != left && loadedMediaId() != PlayerErrorEvent.NO_MEDIA) {
            clearCantPlay(); // something else has been chosen since
            return false;
        }
        exoPlayer.setPlayWhenReady(false);
        if (exoPlayer.getPlaybackState() != Player.STATE_IDLE) {
            exoPlayer.stop();
        }
        pressPlay();
        if (queueLoaderDisposable != null) {
            queueLoaderDisposable.dispose();
        }
        queueLoaderDisposable = Maybe.fromCallable(() -> NextUpRule.nextOnPhone(DBReader.getFeedMedia(left)))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(next -> {
                    Log.d(TAG, "On the phone instead: " + next.getTitle());
                    leftAloneId = left;
                    clearCantPlay();
                    new PlaybackServiceStarter(this, next.getMedia()).start();
                }, error -> {
                    Log.e(TAG, "Couldn't look for something on the phone", error);
                    nothingOnPhone(left);
                }, () -> nothingOnPhone(left));
        return true;
    }

    private void nothingOnPhone(long left) {
        pressed = false;
        setCantPlay(CantPlay.NOTHING_ON_PHONE, left, CantPlay.isLiveRadio(this));
        updateSound();
        EventBus.getDefault().post(new SoundStateEvent(true));
        EventBus.getDefault().post(new MessageEvent(getString(R.string.nothing_downloaded_to_play)));
    }

    /**
     * 1.0.30: sound has started. Until what's playing has been looked up, currentPlayable may still be what was
     * loaded before, so the event goes without it and switchToPlayable posts it again.
     */
    private void postPlaybackStarted() {
        MediaItem item = player.getCurrentMediaItem();
        boolean known = currentPlayable != null && item != null
                && String.valueOf(currentPlayable.getId()).equals(item.mediaId);
        EventBus.getDefault().post(new PlaybackStartedEvent(known ? currentPlayable : null));
        if (known && noteRadioDataQuestion(currentPlayable)) {
            EventBus.getDefault().post(new RadioDataQuestionEvent());
        }
    }

    /**
     * 1.0.33: live radio is being played and Zennor hasn't had an answer yet about radio and mobile data. The question
     * is noted here and shown in Zennor, now if it's on screen or when it's next opened, so nothing pressed outside
     * Zennor can answer it. True if it's newly noted.
     */
    private boolean noteRadioDataQuestion(FeedMedia media) {
        if (!media.isLiveRadio() || media.getId() == radioDataAskedId || RadioPreferences.isDataAnswered()) {
            return false;
        }
        radioDataAskedId = media.getId();
        RadioPreferences.setDataWaiting(true);
        return true;
    }

    /**
     * 1.0.33: a tick taken off in Tune works straight away. A station playing over mobile data stops, and Zennor asks
     * when it's back on screen; one paused with live pause stops saving until there's Wi-Fi.
     */
    @Subscribe(threadMode = ThreadMode.MAIN)
    @SuppressWarnings("unused")
    public void mobileDataChanged(MobileDataChangedEvent event) {
        if (liveBuffer != null) {
            liveBuffer.checkPermission();
        } else if (isRunning && isLiveStationLoaded() && !mayStream(currentPlayable)) {
            giveUp();
        }
    }

    /**
     * 1.0.30: adds the artwork to what's loaded, once its sound has started. Only the item's metadata changes, so
     * Media3 updates it in place (MediaSource.canUpdateMediaItem: the same address): the sound carries on and no new
     * item is announced, only new metadata, which the notification, lock screen and Android Auto follow.
     */
    private final Runnable addArtwork = new Runnable() {
        @Override
        public void run() {
            foregroundHandler.removeCallbacks(this);
            MediaItem item = player != null ? player.getCurrentMediaItem() : null;
            if (item == null || item.mediaMetadata.artworkData != null || isCasting()
                    || item.mediaId.equals(artworkAskedFor)) {
                return;
            }
            long mediaId;
            try {
                mediaId = Long.parseLong(item.mediaId);
            } catch (NumberFormatException e) {
                return;
            }
            artworkAskedFor = item.mediaId;
            if (artworkDisposable != null) {
                artworkDisposable.dispose();
            }
            artworkDisposable = Maybe.fromCallable(() -> {
                FeedMedia media = DBReader.getFeedMedia(mediaId);
                return media == null ? null
                        : MediaItemAdapter.withArtwork(Media3PlaybackService.this, item.mediaMetadata, media);
            })
                    .subscribeOn(Schedulers.io())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe(metadata -> showArtwork(item.mediaId, metadata),
                            error -> Log.e(TAG, "Couldn't add the artwork", error));
        }
    };

    private void showArtwork(String mediaId, MediaMetadata metadata) {
        MediaItem item = player != null ? player.getCurrentMediaItem() : null;
        if (item == null || !item.mediaId.equals(mediaId) || isCasting()) {
            return;
        }
        if (liveItem != null && liveItem.mediaId.equals(mediaId)) {
            liveItem = liveItem.buildUpon().setMediaMetadata(metadata).build();
        }
        player.replaceMediaItem(player.getCurrentMediaItemIndex(),
                item.buildUpon().setMediaMetadata(metadata).build());
        Log.d(TAG, "Artwork added");
    }

    /** Redraws the widgets now, from the player if something is loaded, otherwise from what was last played. */
    private void redrawWidget() {
        if (currentPlayable != null && player != null) {
            updateWidgetNow();
            return;
        }
        Schedulers.io().scheduleDirect(() -> {
            FeedMedia media = DBReader.getFeedMedia(PlaybackPreferences.getCurrentlyPlayingFeedMediaId());
            WidgetUpdater.updateWidget(this, media == null ? new WidgetUpdater.WidgetState(PlayerStatus.STOPPED)
                    : new WidgetUpdater.WidgetState(media, PlayerStatus.PAUSED, media.getPosition(),
                    media.getDuration(), PlaybackSpeedUtils.getCurrentPlaybackSpeed(media)));
        });
    }

    @OptIn(markerClass = UnstableApi.class)
    private void goForeground(String reason) {
        if (Build.VERSION.SDK_INT < 31) {
            return;
        }
        if (isForeground()) {
            Log.d(TAG, "Foreground: already, for " + reason);
            return;
        }
        try {
            Util.setForegroundServiceNotification(this, R.id.notification_playing, foregroundNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, "mediaPlayback");
            Log.d(TAG, "Foreground: started for " + reason);
        } catch (IllegalStateException e) {
            Log.e(TAG, "Foreground: not allowed for " + reason + ", playing in the background", e);
        }
        foregroundHandler.removeCallbacks(handBackForeground);
        foregroundHandler.postDelayed(handBackForeground, FOREGROUND_HAND_BACK_MS);
    }

    @RequiresApi(29)
    private boolean isForeground() {
        return getForegroundServiceType() != 0;
    }

    private Notification foregroundNotification() {
        NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (notificationManager != null) {
            for (StatusBarNotification shown : notificationManager.getActiveNotifications()) {
                if (shown.getId() == R.id.notification_playing) {
                    return shown.getNotification();
                }
            }
        }
        CharSequence title = currentPlayable != null && currentPlayable.getItem() != null
                ? currentPlayable.getItem().getTitle() : getApplicationInfo().loadLabel(getPackageManager());
        return new NotificationCompat.Builder(this, NotificationUtils.CHANNEL_ID_PLAYING)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentIntent(new MainActivityStarter(this).withPlayingWorld().getPendingIntent())
                .setSilent(true)
                .setOngoing(true)
                .build();
    }

    private final Runnable handBackForeground = new Runnable() {
        @Override
        @OptIn(markerClass = UnstableApi.class)
        public void run() {
            if (getSessions().isEmpty()) {
                Util.stopForeground(Media3PlaybackService.this, true);
            } else {
                triggerNotificationUpdate();
            }
        }
    };

    private void checkForeground() {
        if (Build.VERSION.SDK_INT < 31 || player == null || !player.isPlaying()
                || System.currentTimeMillis() - playingSince < FOREGROUND_CHECK_MS) {
            return;
        }
        if (isForeground()) {
            if (!foregroundLogged) {
                Log.d(TAG, "Foreground: playing in the foreground");
                foregroundLogged = true;
            }
            notForegroundWarned = false;
        } else if (!notForegroundWarned) {
            notForegroundWarned = true;
            foregroundLogged = false;
            Log.w(TAG, "Foreground: playing without foreground status");
            goForeground("playing check");
        }
    }

    @Nullable
    @Override
    public MediaLibrarySession onGetSession(@NonNull MediaSession.ControllerInfo controllerInfo) {
        return mediaSession;
    }

    /**
     * The one place that decides whether the player is idle (0.9.25). Idle means nothing is playing or
     * about to play, so the service can stop. Live pause (0.9.26) adds its buffer here: a live station
     * paused with a buffer running counts as busy.
     */
    private boolean isPlayerIdle() {
        if (player == null) {
            return true;
        }
        if (isCasting() || liveBuffer != null) {
            // A live buffer counts as busy: the idle stop starts only once it has ended.
            return false;
        }
        if (pressed) {
            return false;
        }
        if (videoScreen != null) {
            // 1.0.11: an open video screen counts as busy, even paused, so the player is never taken from it.
            return false;
        }
        int state = player.getPlaybackState();
        boolean playing = player.getPlayWhenReady()
                && (state == Player.STATE_READY || state == Player.STATE_BUFFERING);
        return !playing;
    }

    /**
     * Media3 calls this on every notification change. When it no longer needs the foreground (10 minutes
     * after a pause, or once there's nothing to play), the player service stops if it's idle.
     */
    @Override
    @UnstableApi
    public void onUpdateNotification(@NonNull MediaSession session, boolean startInForegroundRequired) {
        // While a live buffer runs (and for 10 minutes after it ends while paused), stay in the foreground
        // even though nothing is audible, so the buffer keeps recording with the screen off.
        boolean keep = liveBuffer != null || System.currentTimeMillis() < keepForegroundUntil;
        startInForegroundRequired = startInForegroundRequired || keep;
        super.onUpdateNotification(session, startInForegroundRequired);
        if (startInForegroundRequired) {
            foregroundHandler.removeCallbacks(idleCheck);
        } else {
            scheduleIdleCheck("left the foreground");
        }
    }

    /** Checks again a moment later, so a play that is just starting is never mistaken for idle. */
    private void scheduleIdleCheck(String reason) {
        idleReason = reason;
        foregroundHandler.removeCallbacks(idleCheck);
        foregroundHandler.postDelayed(idleCheck, IDLE_CHECK_DELAY_MS);
    }

    /** 1.0.8: for the idle stop's log line: how long since playback paused, or nothing if it never played. */
    private String sincePause() {
        if (pausedAt == 0) {
            return ", nothing had played";
        }
        long seconds = (SystemClock.elapsedRealtime() - pausedAt) / 1000;
        return ", " + (seconds / 60) + " min " + (seconds % 60) + " s after the pause";
    }

    private final Runnable idleCheck = new Runnable() {
        @Override
        @OptIn(markerClass = UnstableApi.class)
        public void run() {
            if (!isPlayerIdle()) {
                return;
            }
            Log.d(TAG, "Idle: stopping the player service (" + idleReason + ")" + sincePause());
            saveCurrentPosition();
            if (Build.VERSION.SDK_INT >= 29 && isForeground()) {
                pauseAllPlayersAndStopSelf();
            } else {
                stopSelf();
            }
        }
    };

    // Video screen (1.0.11) -----------------------------------------------------------------------------

    /** The video screen opened (its controller) or closed (null). */
    private void setVideoScreen(@Nullable MediaSession.ControllerInfo controller) {
        boolean wasOpen = videoScreen != null;
        videoScreen = controller;
        boolean open = controller != null;
        if (open == wasOpen) {
            return;
        }
        Log.d(TAG, "Video screen: " + (open ? "open, picture on, skip silence off" : "closed, picture off"));
        applyPictureTrack();
        applySoundSettings();
        if (!open) {
            scheduleIdleCheck("video screen closed");
        }
    }

    /**
     * The picture track is selected only while the video screen is open: decoding no picture nobody sees saves
     * battery (a streamed MP4 still downloads it, as picture and sound are in one file). Turning it back on shows
     * black for a moment until the next keyframe.
     */
    @OptIn(markerClass = UnstableApi.class)
    private void applyPictureTrack() {
        if (exoPlayer == null) {
            return;
        }
        exoPlayer.setTrackSelectionParameters(exoPlayer.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, videoScreen == null)
                .build());
    }

    // Live pause (0.9.26) ------------------------------------------------------------------------------

    private static boolean isBufferItem(@Nullable MediaItem item) {
        return item != null && item.localConfiguration != null
                && LiveBufferDataSource.isBuffer(item.localConfiguration.uri);
    }

    /** The station's live item, played from the buffer from time onwards. */
    private MediaItem bufferItem(MediaItem live, long time) {
        return live.buildUpon()
                .setUri(LiveBufferDataSource.uriFrom(time))
                .setMimeType(null)
                .setCustomCacheKey(null)
                .build();
    }

    /** The moment of the stream being heard (or waiting to be heard, while paused). */
    private long heardTime() {
        if (player != null && isBufferItem(player.getCurrentMediaItem())) {
            return bufferItemStart + Math.max(0, player.getCurrentPosition());
        }
        return bufferItemStart;
    }

    /** A live station was just paused by the listener: start buffering behind them. */
    private void maybeStartLivePause() {
        if (liveBuffer == null && !pausingForSleep && isLiveStationLoaded()) {
            foregroundHandler.post(this::startLivePause);
        }
    }

    /** A short audio focus loss while a live station plays: look for a phone call for a few seconds. */
    private void lookForCall() {
        if (callPause || liveBuffer != null || !isLiveStationLoaded()) {
            return;
        }
        callLookUntil = System.currentTimeMillis() + CALL_LOOK_MS;
        foregroundHandler.removeCallbacks(callWatch);
        foregroundHandler.post(callWatch);
    }

    /** A phone call while a live station plays: pause behind live from the call's start. */
    private boolean startCallPause() {
        if (callPause || liveBuffer != null || isCasting() || !isLiveStationLoaded() || !inCall()) {
            return false;
        }
        Log.d(TAG, "Live pause: phone call, pausing behind live");
        callPause = true;
        callPauseAtLive = false;
        player.pause();
        foregroundHandler.removeCallbacks(callWatch);
        foregroundHandler.postDelayed(callWatch, CALL_CHECK_MS);
        return true;
    }

    /**
     * Before a call: looks for one while the focus loss lasts. During one: when the call is over, carries on
     * from where it began, as podcasts resume after a call. Play, live or stop meanwhile ends the watch.
     */
    private final Runnable callWatch = new Runnable() {
        @Override
        public void run() {
            if (player == null) {
                callPause = false;
                return;
            }
            if (!callPause) {
                if (System.currentTimeMillis() < callLookUntil && player.getPlayWhenReady()
                        && exoPlayer.getPlaybackSuppressionReason()
                        == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
                        && !startCallPause()) {
                    foregroundHandler.postDelayed(this, CALL_CHECK_MS);
                }
                return;
            }
            if (player.getPlayWhenReady() || (liveBuffer == null && !callPauseAtLive)) {
                callPause = false;
                return;
            }
            if (inCall()) {
                foregroundHandler.postDelayed(this, CALL_CHECK_MS);
                return;
            }
            callPause = false;
            Log.d(TAG, "Live pause: call over, carrying on from where it began");
            player.play();
        }
    };

    private boolean inCall() {
        AudioManager audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        try {
            return audioManager != null && audioManager.getMode() != AudioManager.MODE_NORMAL;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void startLivePause() {
        if (player == null || liveBuffer != null || player.getPlayWhenReady() || isCasting()
                || !isLiveStationLoaded() || player.getPlaybackState() == Player.STATE_IDLE) {
            return;
        }
        MediaItem live = player.getCurrentMediaItem();
        if (live == null || live.localConfiguration == null || isBufferItem(live)) {
            return;
        }
        String mimeType = live.localConfiguration.mimeType != null ? live.localConfiguration.mimeType
                : currentPlayable.getMimeType();
        liveItem = live;
        bufferItemStart = System.currentTimeMillis();
        keepForegroundUntil = 0;
        long station = live.requestMetadata.extras != null
                ? live.requestMetadata.extras.getLong(MediaItemAdapter.KEY_STATION, -1) : -1;
        liveBuffer = LiveBuffer.start(this, live.mediaId, live.localConfiguration.uri.toString(), mimeType,
                station > 0 ? RadioPreferences.listenerTag(station) : null, this::onLiveBufferUnsupported);
        Log.d(TAG, "Live pause: paused, buffering behind the listener");
        // The live connection closes; the player waits, paused, at the start of the buffer.
        switchItem(bufferItem(live, bufferItemStart));
        player.prepare();
        foregroundHandler.removeCallbacks(liveTick);
        foregroundHandler.postDelayed(liveTick, LIVE_TICK_MS);
        updateLiveBehind(true);
    }

    private void onLiveBufferUnsupported(LiveBuffer buffer, String why) {
        if (buffer != liveBuffer) {
            return;
        }
        Log.d(TAG, "Live pause: this station can't be buffered (" + why + "), paused at live as before");
        callPauseAtLive = callPause;
        endLivePause(false);
    }

    /** Back to live: deletes the buffer and plays the station live. */
    private void goLive() {
        if (liveBuffer == null) {
            return;
        }
        Log.d(TAG, "Live pause: back to live");
        RadioStarts.tap("live button");
        MediaItem live = liveItem;
        endLivePause(true);
        if (live != null) {
            player.prepare();
            player.play();
        }
    }

    /**
     * Ends live pause: stops the buffer and deletes it, and puts the station's live item back. With resume
     * false (stop, the 1-hour limit, an error) the station is left paused at live, and the service stays in
     * the foreground for 10 more minutes before the usual idle stop.
     */
    @OptIn(markerClass = UnstableApi.class)
    private void endLivePause(boolean resume) {
        LiveBuffer buffer = liveBuffer;
        MediaItem live = liveItem;
        liveBuffer = null;
        liveItem = null;
        foregroundHandler.removeCallbacks(liveTick);
        if (buffer != null) {
            buffer.stop();
        }
        if (!resume) {
            keepForegroundUntil = System.currentTimeMillis() + IDLE_AFTER_LIVE_PAUSE_MS;
            foregroundHandler.postDelayed(idleAfterLivePause, IDLE_AFTER_LIVE_PAUSE_MS + 1000);
        }
        if (live != null && player != null) {
            switchItem(live);
        }
        if (!resume && exoPlayer != null) {
            exoPlayer.setPlayWhenReady(false); // 1.0.36: as stop does, so the next press plays
        }
        updateLiveBehind(true);
    }

    /**
     * Swaps between the live stream and the buffer with a fresh audio decoder. Swapping in place kept the
     * decoder from before, flushed, and George FM then sounded duller from the swap on, even back at live
     * (the decoder can lose the high-frequency part of HE-AAC, which it only detects when it starts).
     * Stopping first releases the decoder, as a fresh start does.
     */
    private void switchItem(MediaItem item) {
        exoPlayer.stop();
        player.setMediaItem(item);
    }

    /** 10 minutes after live pause ended while paused: let the usual idle stop happen. */
    private final Runnable idleAfterLivePause = new Runnable() {
        @Override
        @OptIn(markerClass = UnstableApi.class)
        public void run() {
            triggerNotificationUpdate();
        }
    };

    /** Something else was loaded (another station or an episode): just drop the buffer. */
    private void abandonLivePause() {
        LiveBuffer buffer = liveBuffer;
        liveBuffer = null;
        liveItem = null;
        foregroundHandler.removeCallbacks(liveTick);
        if (buffer != null) {
            buffer.stop();
        }
        updateLiveBehind(true);
    }

    /** Rewind or skip forward within the buffer: never before its start, never past live. */
    private void moveInBuffer(long byMillis) {
        LiveBuffer buffer = liveBuffer;
        MediaItem live = liveItem;
        if (buffer == null || live == null || buffer.oldest() < 0) {
            return;
        }
        long now = System.currentTimeMillis();
        long earliest = Math.max(buffer.oldest(), now - LiveBehind.LIMIT_MILLIS + 60_000);
        long latest = Math.max(earliest, buffer.newest() - LIVE_EDGE_MS);
        long target = Math.max(earliest, Math.min(latest, heardTime() + byMillis));
        boolean play = player.getPlayWhenReady();
        bufferItemStart = target;
        switchItem(bufferItem(live, target));
        player.prepare();
        player.setPlayWhenReady(play);
        updateLiveBehind(true);
    }

    /** Every 15 seconds while live pause runs: the 1-hour limit, deleting what's been played, the minutes. */
    private final Runnable liveTick = new Runnable() {
        @Override
        public void run() {
            LiveBuffer buffer = liveBuffer;
            if (buffer == null || player == null) {
                return;
            }
            long heard = heardTime();
            if (System.currentTimeMillis() - heard >= LiveBehind.LIMIT_MILLIS) {
                Log.d(TAG, "Live pause: 1 hour behind, stopping and deleting the buffer");
                player.stop();
                return;
            }
            buffer.deleteBefore(heard - LIVE_KEEP_PLAYED_MS);
            updateLiveBehind(false);
            foregroundHandler.postDelayed(this, LIVE_TICK_MS);
        }
    };

    /** "paused · 12 min behind · stops at 1 hour" or "12 min behind live", for the notification. */
    @Nullable
    private String liveLine() {
        if (!LiveBehind.isActive()) {
            return null;
        }
        return LiveBehind.isPaused()
                ? getString(R.string.live_pause_notification_paused, LiveBehind.minutes())
                : getString(R.string.live_pause_notification_behind, LiveBehind.minutes());
    }

    /**
     * Works out paused or playing and the minutes behind, and when they change (or force), tells the
     * notification, Android's media controls, the widget and the app.
     */
    @OptIn(markerClass = UnstableApi.class)
    private void updateLiveBehind(boolean force) {
        boolean active = liveBuffer != null;
        boolean paused = active && player != null && !player.getPlayWhenReady();
        int minutes = active ? (int) ((System.currentTimeMillis() - heardTime()) / 60_000) : 0;
        boolean wasActive = LiveBehind.isActive();
        if (!force && active == wasActive && paused == LiveBehind.isPaused() && minutes == LiveBehind.minutes()) {
            return;
        }
        LiveBehind.set(active, paused, minutes);
        if (active != wasActive) {
            sessionCallback.refreshNotification(mediaSession);
        }
        announceMetadata();
        WidgetUpdater.WidgetState widgetState = new WidgetUpdater.WidgetState(currentPlayable,
                player.getPlayWhenReady() ? PlayerStatus.PLAYING : PlayerStatus.PAUSED,
                (int) player.getContentPosition(), (int) player.getDuration(),
                player.getPlaybackParameters().speed);
        Schedulers.io().scheduleDirect(() -> WidgetUpdater.updateWidget(Media3PlaybackService.this, widgetState));
        EventBus.getDefault().post(new PlayerStatusEvent());
    }

    /** The line under the title has changed: tells the notification and Android's media controls. */
    @OptIn(markerClass = UnstableApi.class)
    private void announceMetadata() {
        MediaMetadata metadata = player.getMediaMetadata();
        Player.Events events = new Player.Events(new FlagSet.Builder()
                .add(Player.EVENT_MEDIA_METADATA_CHANGED).build());
        for (Player.Listener listener : metadataListeners) {
            listener.onMediaMetadataChanged(metadata);
            listener.onEvents(player, events);
        }
    }

    /**
     * Zennor was swiped away from recent apps, or "Close all". It plays on, unless the switch in Tune is on (1.0.33):
     * then it pauses as if the listener had, so nothing starts it again by itself, and live radio stops. The screen
     * going off, the home screen and other apps never come here. Recordings run in RecordingService and
     * RecordingBurstWorker, which this never touches.
     */
    @UnstableApi
    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        boolean speedDialog = rootIntent != null
                && PlaybackSpeedActivityStarter.INTENT.equals(rootIntent.getAction());
        if (player != null && !speedDialog && ControlsPreferences.stopWhenSwipedAway()) {
            pauseForSwipe();
        }
        super.onTaskRemoved(rootIntent);
    }

    private void pauseForSwipe() {
        Log.d(TAG, "Swiped away: pausing");
        pausedByDisconnect = false;
        pressed = false;
        Integer type = player.getMediaMetadata().mediaType;
        if (liveBuffer != null || (type != null && type == MediaMetadata.MEDIA_TYPE_RADIO_STATION)) {
            player.stop();
        } else {
            player.pause();
        }
        duckingFocus.abandon();
        updateSound();
    }

    @UnstableApi
    @Override
    public void onDestroy() {
        isRunning = false;
        RadioStarts.somethingElse();
        CantPlay.setListener(null);
        SoundState.set(SoundState.NOT_PLAYING);
        if (liveBuffer != null) {
            liveBuffer.stop();
            liveBuffer = null;
            LiveBehind.set(false, false, 0);
        }
        cancelPositionObserver();
        unregisterAudioDeviceCallback();
        unregisterReceiver(screenOnReceiver);
        fadeInHandler.removeCallbacksAndMessages(null);
        foregroundHandler.removeCallbacksAndMessages(null);
        if (sleepTimer != null) {
            sleepTimer.stop();
            sleepTimer = null;
        }
        EventBus.getDefault().unregister(this);
        if (mediaLoaderDisposable != null) {
            mediaLoaderDisposable.dispose();
            mediaLoaderDisposable = null;
        }
        if (queueLoaderDisposable != null) {
            queueLoaderDisposable.dispose();
            queueLoaderDisposable = null;
        }
        if (artworkDisposable != null) {
            artworkDisposable.dispose();
            artworkDisposable = null;
        }
        saveCurrentPosition();
        if (loudnessEnhancer != null) {
            loudnessEnhancer.release();
            loudnessEnhancer = null;
        }
        if (duckingFocus != null) {
            duckingFocus.abandon();
        }
        if (player != null) {
            player.removeListener(playerListener);
            player.release();
        }
        ExoPlayerUtils.releaseCache();
        if (mediaSession != null) {
            mediaSession.release();
        }
        super.onDestroy();
    }

    private void setupPositionObserver() {
        if (positionObserverDisposable != null) {
            positionObserverDisposable.dispose();
        }

        positionObserverDisposable = Observable.interval(1, TimeUnit.SECONDS)
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                        ignored -> {
                            if (currentPlayable == null || player == null) {
                                return;
                            }
                            checkForeground();
                            checkStopAt();
                            endAutoSleepTimerAfterWindow();
                            long position = player.getCurrentPosition();
                            long duration = player.getDuration();
                            float speed = player.getPlaybackParameters().speed;
                            if (duration > 0) {
                                EventBus.getDefault().post(
                                        new PlaybackPositionEvent((int) position, (int) duration));
                                if (isScreenOn() && !SoundState.isWaiting()) {
                                    updateWidgetNow();
                                }
                                long currentTime = System.currentTimeMillis();
                                if (currentTime - lastPositionSaveTime >= POSITION_SAVE_INTERVAL_MS) {
                                    saveCurrentPosition();
                                    lastPositionSaveTime = currentTime;
                                }
                                if (SkipUtils.skipEndingIfNecessary(this, currentPlayable, position, duration, speed)) {
                                    player.seekTo(player.getDuration());
                                }
                            } else if (sleepTimer instanceof ClockSleepTimer && player.isPlaying()) {
                                // Live radio has no length, so no position ticks: count the sleep timer down here.
                                ((ClockSleepTimer) sleepTimer).tick();
                            }
                        }, error -> Log.e(TAG, "Position observer error", error));
    }

    private final BroadcastReceiver screenOnReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateWidgetNow();
        }
    };

    private boolean isScreenOn() {
        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        return powerManager == null || powerManager.isInteractive();
    }

    private void updateWidgetNow() {
        if (currentPlayable == null || player == null) {
            return;
        }
        WidgetUpdater.WidgetState widgetState = new WidgetUpdater.WidgetState(currentPlayable,
                Util.shouldShowPlayButton(player) ? PlayerStatus.PAUSED : PlayerStatus.PLAYING,
                (int) player.getCurrentPosition(), (int) player.getDuration(),
                player.getPlaybackParameters().speed);
        Schedulers.io().scheduleDirect(() -> WidgetUpdater.updateWidget(this, widgetState));
    }

    private void cancelPositionObserver() {
        if (positionObserverDisposable != null) {
            positionObserverDisposable.dispose();
            positionObserverDisposable = null;
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    private void ensureCurrentMediaLoaded() {
        if (player == null || player.getCurrentMediaItem() == null) {
            return;
        }
        StreamPermission.loaded(player.getCurrentMediaItem().mediaId);
        long leftAlone = leftAloneId;
        leftAloneId = -1;
        try {
            long mediaId = Long.parseLong(player.getCurrentMediaItem().mediaId);
            if (currentPlayable == null || currentPlayable.getId() != mediaId) {
                if (mediaLoaderDisposable != null) {
                    mediaLoaderDisposable.dispose();
                }
                mediaLoaderDisposable = Single.fromCallable(() -> {
                    long previousMediaId = PlaybackPreferences.getCurrentlyPlayingFeedMediaId();
                    if (previousMediaId != PlaybackPreferences.NO_MEDIA_PLAYING && previousMediaId != mediaId
                            && previousMediaId != leftAlone) {
                        updateDatabaseAfterPlayback(DBReader.getFeedMedia(previousMediaId), -1, false, false, true);
                    }
                    FeedMedia media = DBReader.getFeedMedia(mediaId);
                    if (media == null || media.localFileAvailable()) {
                        ChapterUtils.loadChapters(media, this, false);
                    }
                    if (media != null && media.getItem() != null && !media.getItem().isTagged(FeedItem.TAG_QUEUE)
                            && !media.isLiveRadio() && previousMediaId != PlaybackPreferences.NO_MEDIA_PLAYING
                            && previousMediaId != mediaId && mediaId != NextUpPreferences.getWorldStart()
                            && !(NextUpPreferences.getWorld() != NextUpPreferences.WORLD_SMART_PLAY
                            && previousMediaId == NextUpPreferences.getWorldStart())) {
                        // A detour: the interrupted episode resumes after it, even if half-played ones are off.
                        NextUpPreferences.setDetourResume(previousMediaId);
                    }
                    noteRecordingWorld(media);
                    return media;
                })
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(media -> {
                            if (player == null) {
                                return;
                            }
                            media.setPosition((int) player.getCurrentPosition());
                            if (media.getItem() != null && !media.getItem().isTagged(FeedItem.TAG_QUEUE)
                                    && !media.isLiveRadio()) {
                                addPlayedToQueue(media);
                            }
                            switchToPlayable(media);
                            if (confirmStreamingIfNeeded(media)) {
                                return;
                            }
                            if (!media.localFileAvailable()) {
                                // 1.0.11: a stream's chapters load after it's taken on, never holding it up.
                                Schedulers.io().scheduleDirect(() -> ChapterUtils.loadChapters(media,
                                        Media3PlaybackService.this, false));
                            }
                            PlaybackException pending = player.getPlayerError();
                            if (pending != null && liveBuffer == null && ranOutOfAudio(pending)) {
                                noteEnd("Ran out of audio as it loaded (" + pending.getErrorCodeName()
                                        + "), counted as finished");
                                handlePlaybackEnded();
                            }
                        },
                                error -> Log.e(TAG, "Failed to load current media", error));

            }
        } catch (NumberFormatException e) {
            Log.e(TAG, "Invalid media ID: " + (player != null && player.getCurrentMediaItem() != null
                    ? player.getCurrentMediaItem().mediaId
                    : "null"), e);
        }
    }

    /**
     * 1.0.7: a radio recording belongs to Radio unless it's played inside a podcast smart play, that is, loaded
     * from the playlist while playing from a smart play (not a detour or a detour's extra part). Noted as it
     * loads, and (1.0.8) when the "what plays next" rule moves on to it. Radio routes start the Radio world
     * first (1.0.8: the show page and episode page too), so they're never "playing from a smart play".
     */
    private static void noteRecordingWorld(FeedMedia media) {
        if (media == null || media.getItem() == null || media.isLiveRadio()) {
            return;
        }
        FeedItem item = media.getItem();
        Feed feed = item.getFeed() != null ? item.getFeed() : DBReader.getFeed(item.getFeedId(), false, 0, 0);
        if (feed == null || feed.getDownloadUrl() == null
                || !feed.getDownloadUrl().startsWith(Feed.RECORDINGS_URL_PREFIX)) {
            return;
        }
        boolean inSmartPlay = NextUpPreferences.getWorld() == NextUpPreferences.WORLD_SMART_PLAY
                && item.isTagged(FeedItem.TAG_QUEUE)
                && !NextUpPreferences.getDetourKept().contains(item.getId());
        NextUpPreferences.noteRecordingStarted(media.getId(), inSmartPlay);
        Log.d(TAG, "Recording " + media.getEpisodeTitle() + (inSmartPlay ? " plays in a smart play (Podcasts)"
                : " belongs to Radio"));
    }

    @OptIn(markerClass = UnstableApi.class)
    private boolean confirmStreamingIfNeeded(FeedMedia media) {
        if (cantStream(media)) {
            askedAsLoaded = true;
            showStreamingConfirmation(media);
            return true;
        }
        return false;
    }

    @OptIn(markerClass = UnstableApi.class)
    private void switchToPlayable(FeedMedia media) {
        currentPlayable = media;
        if (media.getId() == NextUpPreferences.getDetourResume()) {
            NextUpPreferences.setDetourResume(-1);
        }
        NextUpPreferences.setNothingNew(null);
        playbackStartPosition = Math.max(currentPlayable.getPosition(), 0);
        playedDurationCountedUntil = playbackStartPosition;

        boolean radio = currentPlayable.isLiveRadio();
        if (radio && sleepTimer instanceof EpisodeSleepTimer && sleepTimer.isActive()) {
            // Live radio never ends, so an "end of episode" timer would never fire: it goes off.
            disableSleepTimer();
        }
        float speed = radio ? 1.0f : PlaybackSpeedUtils.getCurrentPlaybackSpeed(currentPlayable);
        player.setPlaybackSpeed(speed);
        // The show's own skip silence decides (1.0.1): a value saved for an earlier load no longer wins.
        PlaybackPreferences.clearCurrentlyPlayingTemporarySkipSilence();
        int maxAudioBitrate = radio && currentPlayable.getItem() != null
                ? RadioPreferences.maxBitrate(currentPlayable.getItem().getId()) : Integer.MAX_VALUE;
        exoPlayer.setTrackSelectionParameters(exoPlayer.getTrackSelectionParameters().buildUpon()
                .setMaxAudioBitrate(maxAudioBitrate).build());
        applySoundSettings();
        updatePlaybackPreferences();
        WidgetUpdater.WidgetState widgetState = new WidgetUpdater.WidgetState(currentPlayable,
                isRunning ? PlayerStatus.PLAYING : PlayerStatus.PAUSED,
                currentPlayable.getPosition(), currentPlayable.getDuration(), speed);
        Schedulers.io().scheduleDirect(() -> WidgetUpdater.updateWidget(this, widgetState));
        if (player.isPlaying()) {
            postPlaybackStarted();
        }
    }

    private void updatePlaybackPreferences() {
        int statusBefore = PlaybackPreferences.getCurrentPlayerStatus();
        long mediaBefore = PlaybackPreferences.getCurrentlyPlayingFeedMediaId();
        if (currentPlayable != null) {
            PlaybackPreferences.writeMediaPlaying(currentPlayable);
        }
        int status = isRunning ? PlaybackPreferences.PLAYER_STATUS_PLAYING
                : PlaybackPreferences.PLAYER_STATUS_PAUSED;
        PlaybackPreferences.setCurrentPlayerStatus(status);
        if (status != statusBefore || (currentPlayable != null && currentPlayable.getId() != mediaBefore)) {
            EventBus.getDefault().post(new PlayerStatusEvent());
        }
    }

    private void saveCurrentPosition() {
        if (currentPlayable == null || player == null || currentPlayable.isLiveRadio()) {
            return;
        }
        try {
            if (player.getCurrentMediaItem() == null
                    || currentPlayable.getId() != Long.parseLong(player.getCurrentMediaItem().mediaId)
                    || !player.getCurrentMediaItem().mediaId.equals(playedMediaId)) {
                return;
            }
        } catch (NumberFormatException e) {
            return;
        }
        if (player.isCurrentMediaItemSeekable() && player.getDuration() > 0) {
            currentPlayable.setDuration((int) player.getDuration());
        }
        long position = player.getCurrentPosition();
        long timestamp = System.currentTimeMillis();
        checkpointPlayedDuration((int) position);
        PlayableUtils.saveCurrentPosition(currentPlayable, (int) position, timestamp);
    }

    private void checkpointPlayedDuration(int position) {
        if (playedDurationCountedUntil < 0) {
            return;
        }
        if (position > playedDurationCountedUntil) {
            currentPlayable.incrementPlayedDuration(position - playedDurationCountedUntil);
        }
        playedDurationCountedUntil = position;
    }

    private void updateDatabaseAfterPlayback(FeedMedia media, int startPosition,
                                             boolean ended, boolean skipped, boolean playingNext) {
        if (media == null || media.isLiveRadio()) {
            return;
        }

        FeedItem item = media.getItem();
        int smartMarkAsPlayedSecs = UserPreferences.getSmartMarkAsPlayedSecs();
        boolean almostEnded = media.getDuration() > 0
                && media.getPosition() >= media.getDuration() - smartMarkAsPlayedSecs * 1000;

        almostEnded = almostEnded && !skipped;
        if (almostEnded && !ended) {
            EpisodeEndLog.note(this, "Counted as played near the end: " + media.getEpisodeTitle() + " at "
                    + EpisodeEndLog.describe(media.getPosition(), media.getDuration())
                    + (playingNext ? ", another episode was picked" : ""));
        }
        if (item != null) {
            boolean recording = item.getFeed() != null && item.getFeed().getDownloadUrl() != null
                    && item.getFeed().getDownloadUrl().startsWith(Feed.RECORDINGS_URL_PREFIX);
            if (ended || almostEnded || (skipped && recording)) {
                DBWriter.markItemsPlayed(FeedItem.PLAYED, true, Collections.singletonList(item));
            }
            if (ended || almostEnded || (skipped && !UserPreferences.shouldSkipKeepEpisode())) {
                DBWriter.removeQueueItem(this, ended, item);
                FeedPreferences.AutoDeleteAction action = item.getFeed().getPreferences().getCurrentAutoDelete();
                boolean deletionAllowed = AutoDownloadManager.getInstance() == null
                        || AutoDownloadManager.getInstance().isDeletionAllowed(item.getFeedId());
                boolean autoDeleteEnabledGlobally = UserPreferences.isAutoDelete()
                        && (!item.getFeed().isLocalFeed() || UserPreferences.isAutoDeleteLocal() || deletionAllowed);
                boolean shouldAutoDelete = action == FeedPreferences.AutoDeleteAction.ALWAYS
                        || (action == FeedPreferences.AutoDeleteAction.GLOBAL && autoDeleteEnabledGlobally);
                if (shouldAutoDelete && (!item.isTagged(FeedItem.TAG_FAVORITE)
                        || !UserPreferences.shouldFavoriteKeepEpisode())
                        && deletionAllowed) {
                    DBWriter.deleteFeedMediaOfItem(this, media);
                }
            }
        }
        if (ended || ((skipped || playingNext) && String.valueOf(media.getId()).equals(playedMediaId))) {
            DBWriter.addItemToPlaybackHistory(media);
        }
    }

    private void setNextPlaybackSpeed() {
        if (player == null) {
            return;
        }
        List<Float> selectedSpeeds = UserPreferences.getPlaybackSpeedArray();
        if (selectedSpeeds.size() <= 1) {
            return;
        }

        float currentSpeed = player.getPlaybackParameters().speed;
        int speedPosition = selectedSpeeds.indexOf(currentSpeed);
        float newSpeed;

        if (speedPosition == selectedSpeeds.size() - 1 || speedPosition == -1) {
            newSpeed = selectedSpeeds.get(0);
        } else {
            newSpeed = selectedSpeeds.get(speedPosition + 1);
        }

        player.setPlaybackSpeed(newSpeed);
    }

    @UnstableApi
    private void seekToNextChapter() {
        if (currentPlayable == null || player == null) {
            return;
        }
        List<Chapter> chapters = currentPlayable.getChapters();
        if (chapters == null) {
            if (currentPlayable.getItem() != null) {
                startNextInQueue(currentPlayable, true, false);
            }
            return;
        }

        int nextChapter = Chapter.getAfterPosition(chapters, (int) player.getCurrentPosition()) + 1;

        if (chapters.size() < nextChapter + 1) {
            if (currentPlayable.getItem() != null) {
                startNextInQueue(currentPlayable, true, false);
            }
            return;
        }

        player.seekTo(chapters.get(nextChapter).getStart());
    }

    /** It would have to stream, and there's no connection, or only mobile data without a yes. */
    private boolean cantStream(FeedMedia media) {
        return needsStreaming(media) && !isCasting() && (NetworkUtils.isDisconnected() || !mayStream(media));
    }

    /** "Stream now" in Zennor's question: the only yes to mobile data there is. */
    @OptIn(markerClass = UnstableApi.class)
    private void streamNow(long mediaId) {
        if (mediaId < 0) {
            return;
        }
        Log.d(TAG, "Stream now: " + mediaId);
        // 1.0.33: after "Yes" the tick allows it, so taking the tick off again stops it.
        boolean ticked = isCurrentLoaded() && currentPlayable.getId() == mediaId && currentPlayable.isLiveRadio()
                && NetworkUtils.isRadioAllowed();
        if (!ticked) {
            StreamPermission.approve(String.valueOf(mediaId));
        }
        allowStreamingThisTime = true;
        if (loadedMediaId() == mediaId) {
            Util.handlePlayButtonAction(player);
            return;
        }
        PlaybackController.bindToMedia3Service(this, controller -> {
            controller.setMediaItem(MediaItemAdapter.fromMediaIdStub(mediaId));
            controller.prepare();
            controller.play();
        });
    }

    /**
     * Zennor asks before using mobile data. What was pressed stays loaded, stopped, so pressing play in Zennor asks
     * again. If Zennor isn't on screen nobody sees the question; the widgets and the notification say it can't play.
     * With no connection at all there's nothing to ask, so Zennor says it can't be reached.
     */
    @UnstableApi
    private void showStreamingConfirmation(FeedMedia media) {
        boolean again = askedAboutId == media.getId()
                && SystemClock.elapsedRealtime() - askedAt < SAME_QUESTION_MS;
        askedAboutId = media.getId();
        askedAt = SystemClock.elapsedRealtime();
        pressed = false;
        exoPlayer.setPlayWhenReady(false);
        exoPlayer.stop();
        isRunning = false;
        updatePlaybackPreferences();
        updateSound();
        setCantPlay(CantPlay.TAP_FOR_NEXT, media.getId(), media.isLiveRadio());
        if (!again && NetworkUtils.isDisconnected()) {
            sayCantReach(media);
        } else if (!again) {
            noteRadioDataQuestion(media);
            EventBus.getDefault().post(new StreamingConfirmationEvent(media.getSize(), media.getId(),
                    media.isLiveRadio()));
        }
        EventBus.getDefault().post(new SoundStateEvent(true));
        EventBus.getDefault().post(new PlayerStatusEvent());
    }

    private static boolean needsStreaming(FeedMedia media) {
        return !media.localFileAvailable() && !URLUtil.isContentUrl(media.getStreamUrl());
    }

    /**
     * A detour (played from outside the playlists) isn't added to any Smart Play's list (0.9.36). A recording
     * played by hand still brings its extra parts: they're kept as part of the detour and play straight after it.
     * 1.0.22: they're no longer put in the list, so they never show in a smart play or stay there.
     */
    private void addPlayedToQueue(FeedMedia media) {
        FeedItem item = media.getItem();
        if (media.isLiveRadio()) {
            return;
        }
        Schedulers.io().scheduleDirect(() -> {
            Feed feed = item.getFeed() != null ? item.getFeed() : DBReader.getFeed(item.getFeedId(), false, 0, 0);
            boolean book = feed != null && feed.getPreferences() != null
                    && feed.getPreferences().getTags().contains(BOOK_CATEGORY);
            List<FeedItem> parts = book ? new ArrayList<>() : extraPartsOf(item);
            if (parts.isEmpty()) {
                return;
            }
            Set<Long> kept = new HashSet<>();
            for (FeedItem part : parts) {
                kept.add(part.getId());
            }
            NextUpPreferences.setDetourKept(kept);
            Log.d(TAG, "Detour: " + item.getTitle() + " brings " + parts.size() + " extra part(s)");
        });
    }

    private static List<FeedItem> extraPartsOf(FeedItem main) {
        List<FeedItem> parts = new ArrayList<>();
        String guid = main.getItemIdentifier();
        if (guid == null || !guid.startsWith(RECORDING_GUID_PREFIX)
                || guid.substring(RECORDING_GUID_PREFIX.length()).split(":").length != 2) {
            return parts;
        }
        Feed feed = DBReader.getFeed(main.getFeedId(), false, 0, Integer.MAX_VALUE);
        if (feed == null || feed.getItems() == null) {
            return parts;
        }
        for (FeedItem item : feed.getItems()) {
            String itemGuid = item.getItemIdentifier();
            if (itemGuid != null && itemGuid.startsWith(guid + ":") && item.getMedia() != null
                    && item.getMedia().localFileAvailable()) {
                parts.add(item);
            }
        }
        Collections.sort(parts, (a, b) -> Long.compare(partStart(a), partStart(b)));
        return parts;
    }

    static long partStart(FeedItem part) {
        String guid = part.getItemIdentifier();
        try {
            return Long.parseLong(guid.substring(guid.lastIndexOf(':') + 1).split("-")[0]);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    @UnstableApi
    private void handlePlaybackEnded() {
        if (currentPlayable != null && currentPlayable.isLiveRadio()) {
            player.stop();
            EventBus.getDefault().post(new PlayerStatusEvent());
            scheduleIdleCheck("live station ended");
            return;
        }
        FeedMedia media = currentPlayable;
        currentPlayable = null; // To avoid position updater saving position after we already reset it
        if (sleepTimer != null && sleepTimer.isActive()) {
            sleepTimer.episodeFinishedPlayback();
            if (!sleepTimer.shouldContinueToNextEpisode()) {
                EpisodeEndLog.note(this, "Sleep timer: stopping after "
                        + (media != null ? media.getEpisodeTitle() : "nothing"));
                updateDatabaseAfterPlayback(media, playbackStartPosition, true, false, false);
                player.stop();
                player.clearMediaItems();
                PlaybackPreferences.writeNoMediaPlaying();
                EventBus.getDefault().post(
                        new PlaybackServiceEvent(PlaybackServiceEvent.Action.SERVICE_SHUT_DOWN));
                EventBus.getDefault().post(new PlayerStatusEvent());
                scheduleIdleCheck("sleep timer ended");
                return;
            }
        }
        startNextInQueue(media, false, true);
    }

    private boolean isCasting() {
        return player.getDeviceInfo().playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE;
    }

    /**
     * An episode whose audio runs out before its reported length can't be read any further: the player
     * reports an error (no audio at that position, or the file ending mid-read) instead of reaching the end.
     * Near the end, that counts as finished, so it is never left unplayable a few seconds from the end.
     */
    private boolean ranOutOfAudio(PlaybackException error) {
        if (currentPlayable == null || currentPlayable.isLiveRadio() || player == null) {
            return false;
        }
        boolean noAudioThere = error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
                || error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED;
        for (Throwable cause = error.getCause(); cause != null && !noAudioThere; cause = cause.getCause()) {
            noAudioThere = cause instanceof EOFException;
        }
        long duration = player.getDuration() > 0 ? player.getDuration() : currentPlayable.getDuration();
        return noAudioThere && duration > 0 && duration - player.getCurrentPosition() <= RAN_OUT_NEAR_END_MS;
    }

    private long loadedMediaId() {
        MediaItem item = player != null ? player.getCurrentMediaItem() : null;
        try {
            return item != null ? Long.parseLong(item.mediaId) : PlayerErrorEvent.NO_MEDIA;
        } catch (NumberFormatException e) {
            return PlayerErrorEvent.NO_MEDIA;
        }
    }

    private void noteEnd(String what) {
        if (currentPlayable == null || player == null) {
            return;
        }
        EpisodeEndLog.note(this, what + ": " + currentPlayable.getEpisodeTitle() + " at "
                + EpisodeEndLog.describe(player.getCurrentPosition(), player.getDuration())
                + (currentPlayable.localFileAvailable() ? ", downloaded" : ", streaming")
                + (isScreenOn() ? "" : ", screen off"));
    }

    /**
     * Loads what the central rule ({@link NextUpRule}) chooses, and starts it if the rule says so. Otherwise
     * it waits, paused, for play from any route. The rule may ask a question (keep playing or choose, or
     * half-played episodes), shown in Yonder or as a notification.
     */
    @UnstableApi
    private void startNextInQueue(FeedMedia media, boolean wasSkipped, boolean ended) {
        startNextInQueue(media, wasSkipped, ended, false);
    }

    private void startNextInQueue(FeedMedia media, boolean wasSkipped, boolean ended, boolean deleted) {
        if (queueLoaderDisposable != null) {
            queueLoaderDisposable.dispose();
        }
        if (media == null) {
            return;
        }
        FeedItem item = media.getItem();
        if (item == null) {
            return;
        }
        int startPosition = playbackStartPosition;
        queueLoaderDisposable = Single.fromCallable(() -> {
            if (ended) {
                NextUpPreferences.setLastFinished(item.getId());
                if (PlaybackPreferences.getCurrentlyPlayingFeedMediaId() == media.getId()) {
                    PlaybackPreferences.writeNoMediaPlaying();
                }
            }
            List<FeedItem> queue = DBReader.getQueue();
            if (deleted) {
                // 1.0.18: deleted while playing. The rule below still sees the playlist as it was, so the
                // next in line plays; the episode leaves the playlist and is marked played. The app deletes
                // the file once its "deleted" message has gone (it can be undone until then).
                EpisodeEndLog.note(this, "Deleted while playing: " + media.getEpisodeTitle());
                DBWriter.markItemsPlayed(FeedItem.PLAYED, true, Collections.singletonList(item));
                DBWriter.removeQueueItem(this, false, item);
            } else {
                // Marks it played and takes it out of the playlist before any Smart Play rebuild, as before.
                updateDatabaseAfterPlayback(media, startPosition, ended, wasSkipped, false);
            }
            NextUpRule.Choice choice = NextUpRule.afterEpisode(item, ended, wasSkipped, queue,
                    Media3PlaybackService::rebuiltQueue);
            NextUpPreferences.setNothingNew(choice.nothingNewShow);
            if (choice.item != null && choice.item.getMedia() != null) {
                // 1.0.8: a recording that plays next by itself is noted too (Radio in Radio, a podcast in a
                // smart play's list); it's switched to before it loads, so the load doesn't note it.
                noteRecordingWorld(DBReader.getFeedMedia(choice.item.getMedia().getId()));
            }
            MediaItem mediaItem = choice.item != null ? MediaItemAdapter.fromPlayable(
                    Media3PlaybackService.this, choice.item.getMedia(), false) : null;
            return new Pair<>(choice, mediaItem);
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(
                        pair -> {
                            NextUpRule.Choice choice = pair.first;
                            if (choice.questions != 0) {
                                NextUpAsk.ask(this, choice.questions);
                            }
                            if (ended) {
                                EpisodeEndLog.note(this, "After " + media.getEpisodeTitle() + ": "
                                        + (choice.item != null ? choice.item.getTitle() : "nothing") + ", "
                                        + choice.reason + (choice.play ? ", playing" : ", waiting for play")
                                        + (choice.questions != 0 ? ", asking " + choice.questions : "")
                                        + (player == null ? ", but the player had gone" : ""));
                            }
                            if (player == null) {
                                return;
                            }
                            if (choice.item == null) {
                                if (choice.offline) {
                                    // 1.0.25: nothing downloaded left to play while offline.
                                    EpisodeEndLog.note(this, "Offline: nothing downloaded left to play");
                                    NextUpRule.sayOffline(this);
                                }
                                stopWithNothingNext(wasSkipped);
                                return;
                            }
                            final FeedMedia nextMedia = choice.item.getMedia();
                            Log.d(TAG, "Next: " + (nextMedia.localFileAvailable() ? "downloaded" : "streaming")
                                    + ", skipped " + wasSkipped + ", " + choice.reason
                                    + (choice.play ? "" : ", waiting for play"));
                            switchToPlayable(nextMedia);
                            if (nextMedia.isLiveRadio()) {
                                RadioStarts.tap("came next");
                            }
                            boolean ask = cantStream(nextMedia);
                            player.setPlayWhenReady(choice.play && !ask);
                            player.setMediaItem(pair.second, resumePosition(nextMedia));
                            if (ask) {
                                askedAsLoaded = true;
                                showStreamingConfirmation(nextMedia);
                                return;
                            }
                            player.prepare();
                        },
                        error -> {
                            Log.e(TAG, "Failed to load next queue item", error);
                            EpisodeEndLog.note(this, "After " + media.getEpisodeTitle()
                                    + ": couldn't load what plays next, " + error);
                        });
    }

    /**
     * What's loaded is being deleted (a show or station deleted while it plays, 0.9.34): stop now, end any live
     * pause (its buffer is deleted), and unload it with nothing next, so Yonder is left paused and responsive,
     * the same as after Android kills it. The next play asks the "what plays next" rule as usual.
     */
    private void unloadNow() {
        EpisodeEndLog.note(this, "Deleted while loaded: stopping "
                + (currentPlayable != null ? currentPlayable.getEpisodeTitle() : "nothing") + ", nothing next");
        player.stop();
        stopWithNothingNext(false);
        if (mediaLoaderDisposable != null) {
            // Ending live pause puts the live item back; don't let its loading bring the station back.
            mediaLoaderDisposable.dispose();
        }
    }

    private void stopWithNothingNext(boolean wasSkipped) {
        if (wasSkipped && currentPlayable != null) {
            return;
        }
        currentPlayable = null;
        player.stop();
        player.clearMediaItems();
        PlaybackPreferences.writeNoMediaPlaying();
        EventBus.getDefault().post(new PlayerStatusEvent());
        EventBus.getDefault().post(
                new PlaybackServiceEvent(PlaybackServiceEvent.Action.SERVICE_SHUT_DOWN));
        if (wasSkipped) {
            EventBus.getDefault().post(new MessageEvent(getString(R.string.no_following_in_queue)));
        }
        scheduleIdleCheck("ended with nothing next");
    }

    private long resumePosition(FeedMedia media) {
        long start = SkipUtils.skipIntroIfNecessary(this, media);
        if (media.getPosition() > 0 && start == media.getPosition() && !media.isLiveRadio()) {
            start = ControlsPreferences.positionWithRewind(media.getId(), media.getPosition(),
                    media.getLastPlayedTimeStatistics());
        }
        return start;
    }

    /** Rebuilds the Smart Play (the playlist ran out) and waits briefly for the new list. */
    private static List<FeedItem> rebuiltQueue(FeedItem ended) {
        EventBus.getDefault().post(new RebuildSmartPlayEvent());
        for (int attempt = 0; attempt < REBUILD_WAIT_TRIES; attempt++) {
            try {
                Thread.sleep(REBUILD_WAIT_MS);
            } catch (InterruptedException e) {
                return new ArrayList<>();
            }
            List<FeedItem> queue = DBReader.getQueue();
            for (FeedItem queueItem : queue) {
                if (queueItem.getId() != ended.getId() && queueItem.getMedia() != null
                        && !queueItem.getMedia().isLiveRadio()) {
                    return queue;
                }
            }
        }
        return new ArrayList<>();
    }

    @UnstableApi
    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onSleepTimerUpdated(SleepTimerUpdatedEvent event) {
        if (event.isOver()) {
            Log.d(TAG, "Sleep timer expired, pausing playback");
            if (player != null) {
                pausingForSleep = true;
                player.pause();
                pausingForSleep = false;
                applyVolumeAdaption(1.0f);
            }
            sleepTimer = null;
            sessionCallback.refreshNotification(mediaSession);
        } else if (event.isCancelled()) {
            applyVolumeAdaption(1.0f);
            sessionCallback.refreshNotification(mediaSession);
        } else if (!event.wasJustEnabled()) {
            long millisLeft = event.getMillisTimeLeft();
            if (millisLeft < SleepTimer.FADE_MILLIS && millisLeft > 0) {
                float volume = (float) millisLeft / SleepTimer.FADE_MILLIS;
                applyVolumeAdaption(volume * volume);
            } else {
                applyVolumeAdaption(1.0f);
            }
        }
    }

    @UnstableApi
    private void startSleepTimer(long timeOrEpisodes) {
        startSleepTimer(SleepTimerPreferences.getSleepTimerType(), timeOrEpisodes);
    }

    @UnstableApi
    private void startSleepTimer(SleepTimerType type, long timeOrEpisodes) {
        if (sleepTimer != null) {
            sleepTimer.stop();
        }
        sleepTimerAuto = false; // set by hand (or by "stop at") unless the automatic start says otherwise
        if (type == SleepTimerType.EPISODES) {
            sleepTimer = new EpisodeSleepTimer(this);
            SleepTimerPreferences.setGridChoice(timeOrEpisodes == 1
                    ? SleepTimerPreferences.GRID_EPISODE_ENDS : SleepTimerPreferences.GRID_EPISODES);
        } else {
            sleepTimer = new ClockSleepTimer(this);
            SleepTimerPreferences.setGridChoice((int) TimeUnit.MILLISECONDS.toMinutes(timeOrEpisodes));
        }
        sleepTimer.start(timeOrEpisodes);
        sessionCallback.refreshNotification(mediaSession);
    }

    /**
     * 1.0.11: a timer Yonder set automatically, for a podcast started inside the sleep window, is cancelled as soon
     * as the window has ended, playing or paused (checked every second while playing and when play starts), so it
     * never stops a morning listen. A timer set by hand always fires.
     */
    @OptIn(markerClass = UnstableApi.class)
    private void endAutoSleepTimerAfterWindow() {
        if (!sleepTimerAuto || sleepTimer == null) {
            return;
        }
        int currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (SleepTimerPreferences.autoEnable() && SleepTimerPreferences.isInTimeRange(
                SleepTimerPreferences.autoEnableFrom(), SleepTimerPreferences.autoEnableTo(), currentHour)) {
            return;
        }
        Log.d(TAG, "Sleep timer: the automatic one ends with the sleep window");
        sleepTimerAuto = false;
        disableSleepTimer();
        sessionCallback.refreshNotification(mediaSession);
    }

    @OptIn(markerClass = UnstableApi.class)
    private void checkStopAt() {
        long now = System.currentTimeMillis();
        long previous = lastStopAtCheck;
        lastStopAtCheck = now;
        if (!SleepTimerPreferences.stopAtEnabled() || previous == 0 || now - previous > 15000
                || player == null || !player.isPlaying()) {
            return;
        }
        // Live radio never finishes, so "finish the episode" stops at the set time there.
        boolean finishEpisode = SleepTimerPreferences.stopAtFinishEpisode() && !isLiveStationLoaded();
        long trigger = SleepTimerPreferences.stopAtTrigger(now, finishEpisode ? 0 : SleepTimer.FADE_MILLIS);
        if (trigger < 0 || trigger <= previous || trigger > now) {
            return;
        }
        if (finishEpisode) {
            long remaining = player.getDuration() - player.getCurrentPosition();
            if (sleepTimer == null || !sleepTimer.isActive() || !sleepTimer.isEndingThisEpisode(remaining)) {
                startSleepTimer(SleepTimerType.EPISODES, 1);
            }
        } else if (sleepTimer == null || !sleepTimer.isActive()
                || sleepTimer.getTimeLeft().getMillisValue() > SleepTimer.FADE_MILLIS) {
            startSleepTimer(SleepTimerType.CLOCK, SleepTimer.FADE_MILLIS);
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    private void skipToNextEpisode() {
        skipToNextEpisode(false);
    }

    /** deleted (1.0.18): the playing episode was deleted; see MediaButtonStarter.EXTRA_DELETED. */
    private void skipToNextEpisode(boolean deleted) {
        if (liveBuffer != null) {
            goLive();
            return;
        }
        if (currentPlayable != null) {
            saveCurrentPosition();
            startNextInQueue(currentPlayable, true, false, deleted);
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    private String controllerPackage() {
        MediaSession.ControllerInfo controller = mediaSession.getControllerForCurrentRequest();
        return controller != null ? controller.getPackageName() : "unknown";
    }

    @OptIn(markerClass = UnstableApi.class)
    private void performButtonAction(ButtonPress press) {
        if (player == null) {
            return;
        }
        if (liveBuffer != null && press == ButtonPress.NEXT) {
            goLive();
            return;
        } else if (liveBuffer != null && press == ButtonPress.PREVIOUS) {
            player.seekBack();
            return;
        }
        switch (ControlsPreferences.getButtonAction(press)) {
            case SKIP_FORWARD:
                player.seekForward();
                break;
            case SKIP_BACK:
                player.seekBack();
                break;
            case NEXT_EPISODE:
                skipToNextEpisode();
                break;
            case PREVIOUS_EPISODE:
                playPreviousEpisode();
                break;
            case REBUILD_SMART_PLAY:
                EventBus.getDefault().post(new RebuildSmartPlayEvent());
                break;
            case PLAY_PAUSE:
            default:
                if (SoundState.isStarting()) {
                    Log.d(TAG, "Media button: play/pause ignored, a play is still starting");
                } else if (player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_IDLE) {
                    player.pause();
                } else if (playInstead()) {
                    Log.d(TAG, "Media button: playing something on the phone instead");
                } else if (player.getCurrentMediaItem() != null) {
                    Util.handlePlayButtonAction(player);
                } else {
                    player.play();
                }
                break;
        }
    }

    private void playPreviousEpisode() {
        FeedMedia media = currentPlayable;
        if (media == null) {
            return;
        }
        Single.fromCallable(() -> {
            List<FeedItem> queue = DBReader.getQueue();
            for (int i = 0; i < queue.size(); i++) {
                if (queue.get(i).getId() == media.getItemId() && i > 0 && queue.get(i - 1).getMedia() != null) {
                    return queue.get(i - 1).getMedia();
                }
            }
            return media;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(previous -> {
                    if (previous.getId() == media.getId()) {
                        player.seekTo(0);
                    } else {
                        saveCurrentPosition();
                        new PlaybackServiceStarter(this, previous).callEvenIfRunning(true).start();
                    }
                }, error -> Log.e(TAG, "Previous episode failed", error));
    }

    @OptIn(markerClass = UnstableApi.class)
    private void applyAudioAttributes() {
        boolean duck = ControlsPreferences.duckNotifications();
        exoPlayer.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(duck ? C.AUDIO_CONTENT_TYPE_MUSIC : C.AUDIO_CONTENT_TYPE_SPEECH)
                .build(), !duck);
        if (duck) {
            duckingFocus.request();
        } else {
            duckingFocus.abandon();
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    private void releaseAudioFocus() {
        exoPlayer.setAudioAttributes(exoPlayer.getAudioAttributes(), false);
        if (!duckingFocus.keepsFocusWhilePaused()) {
            duckingFocus.abandon();
        }
    }

    private final DuckingFocus.Listener duckingListener = new DuckingFocus.Listener() {
        @Override
        public void onDuck(boolean ducked) {
            duckFactor = AudioFocusPolicy.duckVolume(ducked);
            if (player != null) {
                applyVolumeAdaption(lastBaseVolume);
            }
        }

        @Override
        public void onInterrupted() {
            suppressionStartedAt = System.currentTimeMillis();
            if (exoPlayer.getPlayWhenReady()) {
                if (startCallPause()) {
                    return;
                }
                exoPlayer.pause();
            } else {
                duckingFocus.abandon();
            }
        }

        @Override
        public void onInterruptionOver() {
            if (callPause) {
                return;
            }
            if (currentPlayable == null || exoPlayer.getPlayWhenReady()) {
                return;
            }
            long away = System.currentTimeMillis() - suppressionStartedAt;
            long back = Math.max(ControlsPreferences.getInterruptionBackSeconds() * 1000L,
                    ControlsPreferences.rewindMillisAfter(away));
            long target = AudioFocusPolicy.seekAfterInterruption(true, true,
                    exoPlayer.getCurrentPosition(), back);
            if (target != AudioFocusPolicy.NO_SEEK) {
                exoPlayer.seekTo(target);
            }
            goForeground("after interruption");
            exoPlayer.play();
        }

        @Override
        public void onLost() {
            if (exoPlayer.getPlayWhenReady()) {
                exoPlayer.pause();
            }
        }
    };

    private boolean isMusicActive() {
        AudioManager audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        return audioManager != null && audioManager.isMusicActive();
    }

    private void startFadeIn() {
        fadeInHandler.removeCallbacksAndMessages(null);
        if (!ControlsPreferences.fadeIn() || (sleepTimer != null && sleepTimer.isActive()
                && sleepTimer.getTimeLeft().getMillisValue() < SleepTimer.FADE_MILLIS)) {
            return;
        }
        fadeInVolume = 0.05f;
        applyVolumeAdaption(fadeInVolume);
        fadeInHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                fadeInVolume = Math.min(1.0f, fadeInVolume + 0.05f);
                applyVolumeAdaption(fadeInVolume);
                if (fadeInVolume < 1.0f) {
                    fadeInHandler.postDelayed(this, 150);
                }
            }
        }, 150);
    }

    private void registerAudioDeviceCallback() {
        AudioManager audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }
        audioDeviceCallback = new AudioDeviceCallback() {
            @Override
            public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
                for (AudioDeviceInfo device : addedDevices) {
                    onAudioDeviceConnected(device);
                }
            }

            @Override
            public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
                for (AudioDeviceInfo device : removedDevices) {
                    if (isBluetoothOutput(device) || isWiredOutput(device)) {
                        lostDevice = deviceKey(device);
                        lostDeviceAt = SystemClock.elapsedRealtime();
                    }
                }
            }
        };
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, new Handler(Looper.getMainLooper()));
    }

    private void unregisterAudioDeviceCallback() {
        AudioManager audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audioManager != null && audioDeviceCallback != null) {
            audioManager.unregisterAudioDeviceCallback(audioDeviceCallback);
        }
        audioDeviceCallback = null;
    }

    private static String deviceName(AudioDeviceInfo device) {
        return device.getProductName() != null ? device.getProductName().toString() : "";
    }

    private static boolean isBluetoothOutput(AudioDeviceInfo device) {
        return device.isSink() && ControlsPreferences.isBluetooth(device.getType());
    }

    private static boolean isWiredOutput(AudioDeviceInfo device) {
        int type = device.getType();
        return device.isSink() && (type == AudioDeviceInfo.TYPE_WIRED_HEADSET
                || type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || type == AudioDeviceInfo.TYPE_USB_HEADSET);
    }

    /** How a device is told apart from others: a Bluetooth one by name, wired headphones all alike. */
    private static String deviceKey(AudioDeviceInfo device) {
        return isBluetoothOutput(device) ? "bluetooth:" + deviceName(device) : "wired";
    }

    /**
     * 1.0.24: each device has its own choice. "Always" carries on whenever it connects after a disconnect paused
     * playback. "After a dropout" only if it's the device that went, back within a minute. Never after a pause of
     * the listener's own, and never once the service has stopped (10 minutes paused).
     */
    private void onAudioDeviceConnected(AudioDeviceInfo device) {
        boolean bluetooth = isBluetoothOutput(device);
        if (!bluetooth && !isWiredOutput(device)) {
            return;
        }
        String name = deviceName(device);
        if (bluetooth) {
            ControlsPreferences.rememberDevice(name);
        }
        buttonPressHandler.onDeviceConnected(bluetooth, name);
        if (!pausedByDisconnect || player == null) {
            return;
        }
        String mode = ControlsPreferences.getResumeMode(bluetooth ? name : null);
        long pausedFor = SystemClock.elapsedRealtime() - disconnectPausedAt;
        boolean dropout = deviceKey(device).equals(lostDevice)
                && Math.abs(lostDeviceAt - disconnectPausedAt) <= SAME_DISCONNECT_MILLIS;
        boolean hasMedia = currentPlayable != null;
        boolean resume = AudioFocusPolicy.resumesOnReconnect(ControlsPreferences.RESUME_ALWAYS.equals(mode),
                true, player.getPlayWhenReady(), hasMedia, isMusicActive())
                || AudioFocusPolicy.resumesAfterDropout(ControlsPreferences.RESUME_DROPOUT.equals(mode)
                        ? DROPOUT_MILLIS : 0, dropout, pausedFor, player.getPlayWhenReady(), hasMedia,
                        isMusicActive());
        Log.d(TAG, "Reconnected " + pausedFor / 1000 + " s after the pause (" + mode + ", "
                + (dropout ? "the device that went" : "not the device that went") + "): "
                + (resume ? "carrying on" : "waiting for play"));
        if (resume) {
            pausedByDisconnect = false;
            player.play();
        }
    }

    private void disableSleepTimer() {
        if (sleepTimer != null) {
            sleepTimer.stop();
            sleepTimer = null;
        } else if (!BuildConfig.DEBUG) {
            // Unblock user in case we somehow got into an inconsistent state
            EventBus.getDefault().postSticky(SleepTimerUpdatedEvent.cancelled());
        }
        if (player != null) {
            applyVolumeAdaption(1.0f);
        }
    }

    private void extendSleepTimer(long additionalTime) {
        if (sleepTimer != null && sleepTimer.isActive()) {
            long currentLeft = sleepTimer.getTimeLeft().getDisplayValue();
            sleepTimer.updateRemainingTime(currentLeft + additionalTime);
            sleepTimerAuto = false; // extended by hand, so it's yours now
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    @SuppressWarnings("unused")
    public void volumeAdaptionChanged(VolumeAdaptionChangedEvent event) {
        FeedPreferences preferences = playingShowPreferences(event.getFeedId());
        if (preferences != null) {
            preferences.setVolumeAdaptionSetting(event.getVolumeAdaptionSetting());
            applySoundSettings();
        }
    }

    /** A show's skip silence changed (its settings page or the player's speed dialog): applies at once. */
    @Subscribe(threadMode = ThreadMode.MAIN)
    @SuppressWarnings("unused")
    public void speedPresetChanged(SpeedPresetChangedEvent event) {
        FeedPreferences preferences = playingShowPreferences(event.getFeedId());
        if (preferences != null) {
            boolean speedChosen = preferences.getFeedPlaybackSpeed() != event.getSpeed();
            preferences.setFeedPlaybackSpeed(event.getSpeed());
            preferences.setFeedSkipSilence(event.getSkipSilence());
            applySoundSettings();
            if (speedChosen) {
                // A speed chosen on the show's settings page is heard now, not from the next episode (thread 18).
                applyShowSpeed();
            }
        }
    }

    /** Tune's usual speed changed: the playing show, if it's left on usual, changes speed now (thread 18). */
    @Subscribe(threadMode = ThreadMode.MAIN)
    @SuppressWarnings("unused")
    public void usualSpeedChanged(UsualSpeedChangedEvent event) {
        if (currentPlayable != null && currentPlayable.getItem() != null
                && currentPlayable.getItem().getFeed() != null
                && currentPlayable.getItem().getFeed().getPreferences() != null
                && currentPlayable.getItem().getFeed().getPreferences().getFeedPlaybackSpeed()
                == FeedPreferences.SPEED_USE_GLOBAL) {
            applyShowSpeed();
        }
    }

    /**
     * Sets the loaded show's speed (its own, or the usual one) on the player now, replacing any speed picked for
     * this episode with the player's speed button. Never on live radio or live pause.
     */
    private void applyShowSpeed() {
        if (currentPlayable == null || currentPlayable.isLiveRadio() || player == null
                || currentPlayable.getItem() == null || currentPlayable.getItem().getFeed() == null
                || currentPlayable.getItem().getFeed().getPreferences() == null) {
            return;
        }
        float speed = currentPlayable.getItem().getFeed().getPreferences().getFeedPlaybackSpeed();
        if (speed == FeedPreferences.SPEED_USE_GLOBAL) {
            speed = UserPreferences.getPlaybackSpeed();
        }
        Log.d(TAG, "Speed now " + speed);
        player.setPlaybackSpeed(speed);
    }

    /** Tune's usual skip silence or volume boost changed, or a station's own boost (coding thread 18). */
    @Subscribe(threadMode = ThreadMode.MAIN)
    @SuppressWarnings("unused")
    public void soundDefaultsChanged(SoundDefaultsChangedEvent event) {
        if (currentPlayable != null) {
            applySoundSettings();
        }
    }

    @Nullable
    private FeedPreferences playingShowPreferences(long feedId) {
        if (currentPlayable == null || currentPlayable.getItem() == null
                || currentPlayable.getItem().getFeed() == null
                || currentPlayable.getItem().getFeed().getId() != feedId) {
            return null;
        }
        return currentPlayable.getItem().getFeed().getPreferences();
    }

    /**
     * A show's skip silence and volume boost apply to podcasts, books, own audio and radio recordings (recordings
     * since coding thread 18), never to live radio or live pause (which keeps the station loaded).
     */
    private boolean showSettingsApply() {
        if (currentPlayable == null || currentPlayable.isLiveRadio() || currentPlayable.getItem() == null) {
            return false;
        }
        Feed feed = currentPlayable.getItem().getFeed();
        return feed != null && feed.getPreferences() != null;
    }

    /**
     * Applies the loaded show's skip silence and volume boost (or Tune's usual ones) to the player. A recording's
     * extra part is in its main show's feed, so it follows the same settings. Live radio and live pause get the
     * station's own boost (kept with the station, usual unless changed) and never skip silence.
     */
    @OptIn(markerClass = UnstableApi.class)
    private void applySoundSettings() {
        // 1.0.11: skip silence is off while the video screen is open (it drops video frames), then goes back to
        // the show's own setting.
        boolean skipSilence = showSettingsApply() && videoScreen == null
                && PlaybackSpeedUtils.getCurrentSkipSilencePreference(currentPlayable)
                == FeedPreferences.SkipSilence.AGGRESSIVE;
        exoPlayer.setSkipSilenceEnabled(skipSilence);
        VolumeAdaptionSetting volume = VolumeAdaptionSetting.OFF;
        if (currentPlayable != null && currentPlayable.getItem() != null) {
            if (currentPlayable.isLiveRadio()) {
                volume = RadioPreferences.boost(currentPlayable.getItem().getId())
                        .orUsual(UserPreferences.getVolumeBoostUsual());
            } else if (showSettingsApply()) {
                volume = currentPlayable.getItem().getFeed().getPreferences().getVolumeAdaptionSetting()
                        .orUsual(UserPreferences.getVolumeBoostUsual());
            }
        }
        if (volume.isBoost() && !VolumeAdaptionSetting.isBoostSupported()) {
            volume = VolumeAdaptionSetting.OFF;
        }
        volumeAdaptionFactor = volume.getAdaptionFactor();
        Log.d(TAG, "Sound: skip silence " + skipSilence + ", volume " + volume);
        applyVolumeAdaption(1.0f);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    @SuppressWarnings("unused")
    public void feedItemsUpdated(FeedItemEvent event) {
        if (currentPlayable == null || !currentPlayable.localFileAvailable()) {
            return;
        }
        int index = FeedItemEvent.indexOfItemWithId(event.items, currentPlayable.getItemId());
        if (index >= 0 && event.items.get(index).getMedia() != null
                && !event.items.get(index).getMedia().localFileAvailable()) {
            player.stop();
            player.clearMediaItems();
            currentPlayable = null;
            PlaybackPreferences.writeNoMediaPlaying();
            EventBus.getDefault().post(new PlayerStatusEvent());
        }
    }

    private void initLoudnessEnhancer(int audioSessionId) {
        if (!VolumeAdaptionSetting.isBoostSupported()) {
            return;
        }
        LoudnessEnhancer oldEnhancer = this.loudnessEnhancer;
        try {
            LoudnessEnhancer newEnhancer = new LoudnessEnhancer(audioSessionId);
            if (oldEnhancer != null) {
                newEnhancer.setEnabled(oldEnhancer.getEnabled());
                if (oldEnhancer.getEnabled()) {
                    newEnhancer.setTargetGain((int) oldEnhancer.getTargetGain());
                }
                oldEnhancer.release();
            }
            this.loudnessEnhancer = newEnhancer;
        } catch (Exception e) {
            Log.d(TAG, e.toString());
            this.loudnessEnhancer = null;
        }
    }

    private void applyVolumeAdaption(float baseVolume) {
        lastBaseVolume = baseVolume;
        float v = baseVolume * volumeAdaptionFactor * duckFactor;
        if (v > 1) {
            player.setVolume(1.0f);
            try {
                if (loudnessEnhancer != null) {
                    loudnessEnhancer.setEnabled(true);
                    loudnessEnhancer.setTargetGain((int) (1000 * (v - 1)));
                }
            } catch (Exception e) {
                Log.d(TAG, e.toString());
            }
        } else {
            player.setVolume(v);
            try {
                if (loudnessEnhancer != null) {
                    loudnessEnhancer.setEnabled(false);
                }
            } catch (Exception e) {
                Log.d(TAG, e.toString());
            }
        }
    }
}
