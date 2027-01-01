package de.danoeh.antennapod.ui.screen.playback.audio;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.graphics.drawable.Drawable;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.cardview.widget.CardView;
import androidx.fragment.app.Fragment;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;
import androidx.media3.session.MediaController;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetBehavior;

import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.playback.base.RadioStarts;
import de.danoeh.antennapod.playback.base.SoundState;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.playback.service.Media3PlaybackService;
import de.danoeh.antennapod.playback.service.PlaybackServiceStarter;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.ui.appstartintent.MainActivityStarter;
import de.danoeh.antennapod.ui.appstartintent.OnlineFeedviewActivityStarter;
import de.danoeh.antennapod.ui.chapters.ChapterUtils;
import de.danoeh.antennapod.ui.episodes.PlaybackSpeedUtils;
import de.danoeh.antennapod.ui.episodes.TimeSpeedConverter;
import de.danoeh.antennapod.ui.screen.playback.MediaPlayerErrorDialog;
import de.danoeh.antennapod.ui.screen.playback.PlayButton;
import de.danoeh.antennapod.smartplay.app.BookDialogs;
import de.danoeh.antennapod.smartplay.app.Books;
import de.danoeh.antennapod.smartplay.app.CarModeActivity;
import de.danoeh.antennapod.smartplay.app.RadioStationFragment;
import de.danoeh.antennapod.smartplay.app.RecordingGaps;
import de.danoeh.antennapod.smartplay.app.TendRows;
import de.danoeh.antennapod.ui.screen.playback.VolumeBoostDialog;
import de.danoeh.antennapod.ui.common.ThemeUtils;
import de.danoeh.antennapod.ui.screen.chapter.ChaptersFragment;
import de.danoeh.antennapod.smartplay.app.SleepTimerGridDialog;
import de.danoeh.antennapod.ui.screen.playback.TranscriptDialogFragment;
import de.danoeh.antennapod.ui.screen.playback.VariableSpeedDialog;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.text.DecimalFormat;
import java.text.NumberFormat;
import java.util.Collections;
import java.util.List;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.ui.common.Converter;
import de.danoeh.antennapod.ui.screen.feed.preferences.SkipPreferenceDialog;
import de.danoeh.antennapod.event.FeedItemEvent;
import de.danoeh.antennapod.event.PlayerErrorEvent;
import de.danoeh.antennapod.event.PlayerStatusEvent;
import de.danoeh.antennapod.event.playback.BufferUpdateEvent;
import de.danoeh.antennapod.event.playback.PlaybackPositionEvent;
import de.danoeh.antennapod.event.playback.PlaybackServiceEvent;
import de.danoeh.antennapod.event.playback.SleepTimerUpdatedEvent;
import de.danoeh.antennapod.event.playback.SoundStateEvent;
import de.danoeh.antennapod.event.playback.SpeedChangedEvent;
import de.danoeh.antennapod.ui.episodeslist.FeedItemMenuHandler;
import de.danoeh.antennapod.model.feed.Chapter;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.playback.Playable;
import de.danoeh.antennapod.storage.preferences.ControlsPreferences;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;
import de.danoeh.antennapod.smartplay.app.PlayingWorld;

/**
 * Shows the audio player.
 */
public class AudioPlayerFragment extends Fragment implements
        ChapterSeekBar.OnSeekBarChangeListener, MaterialToolbar.OnMenuItemClickListener {
    public static final String TAG = "AudioPlayerFragment";
    public static final int POS_COVER = 0;
    public static final int POS_DESCRIPTION = 1;
    private static final int NUM_CONTENT_FRAGMENTS = 2;

    private TextView txtvPlaybackSpeed;
    private ViewPager2 pager;
    private TextView txtvPosition;
    private TextView txtvLength;
    private ChapterSeekBar sbPosition;
    private ImageButton butRev;
    private TextView txtvRev;
    private PlayButton butPlay;
    private ImageButton butFF;
    private TextView txtvFF;
    private ImageButton butSkip;
    private MaterialToolbar toolbar;
    private ProgressBar progressIndicator;
    private CardView cardViewSeek;
    private TextView txtvSeek;

    private FeedMedia currentMedia;
    private Disposable disposable;
    private final CompositeDisposable thenDisposable = new CompositeDisposable();
    private boolean showTimeLeft;
    private boolean seekedToChapterStart = false;
    private int currentChapterIndex = -1;
    /** 1.0.21: the world of what's playing, worked out with the media. */
    private volatile int playingWorld = -1;

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        inflater = ThemeSwitcher.sheetInflater(this, inflater); // 1.0.21: in the colours of the world it's opened in
        super.onCreateView(inflater, container, savedInstanceState);
        View root = inflater.inflate(R.layout.audioplayer_fragment, container, false);
        root.setOnTouchListener((v, event) -> true); // Avoid clicks going through player to fragments below
        toolbar = root.findViewById(R.id.toolbar);
        toolbar.setTitle("");
        toolbar.setNavigationOnClickListener(v ->
                ((MainActivity) getActivity()).getBottomSheet().setState(BottomSheetBehavior.STATE_COLLAPSED));
        toolbar.setOnMenuItemClickListener(this);
        toolbar.inflateMenu(R.menu.mediaplayer);

        ExternalPlayerFragment externalPlayerFragment = new ExternalPlayerFragment();
        getChildFragmentManager().beginTransaction()
                .replace(R.id.playerFragment, externalPlayerFragment, ExternalPlayerFragment.TAG)
                .commit();

        txtvPlaybackSpeed = root.findViewById(R.id.txtvPlaybackSpeed);
        sbPosition = root.findViewById(R.id.sbPosition);
        txtvPosition = root.findViewById(R.id.txtvPosition);
        txtvLength = root.findViewById(R.id.txtvLength);
        butRev = root.findViewById(R.id.butRev);
        txtvRev = root.findViewById(R.id.txtvRev);
        butPlay = root.findViewById(R.id.butPlay);
        butFF = root.findViewById(R.id.butFF);
        txtvFF = root.findViewById(R.id.txtvFF);
        butSkip = root.findViewById(R.id.butSkip);
        progressIndicator = root.findViewById(R.id.progLoading);
        cardViewSeek = root.findViewById(R.id.cardViewSeek);
        txtvSeek = root.findViewById(R.id.txtvSeek);

        setupLengthTextView();
        setupControlButtons();
        final ImageButton butPlaybackSpeed = root.findViewById(R.id.butPlaybackSpeed);
        butPlaybackSpeed.setOnClickListener(v -> new VariableSpeedDialog().show(getChildFragmentManager(), null));
        root.findViewById(R.id.butSleep).setOnClickListener(v ->
                new SleepTimerGridDialog().show(getChildFragmentManager(), "SleepTimerDialog"));
        root.findViewById(R.id.butCarMode).setOnClickListener(v ->
                startActivity(new Intent(getContext(), CarModeActivity.class)));
        root.findViewById(R.id.butChapters).setOnClickListener(v ->
                new ChaptersFragment().show(getChildFragmentManager(), ChaptersFragment.TAG));
        sbPosition.setOnSeekBarChangeListener(this);

        pager = root.findViewById(R.id.pager);
        pager.setAdapter(new AudioPlayerPagerAdapter(this));
        //noinspection WrongConstant
        pager.setOffscreenPageLimit(NUM_CONTENT_FRAGMENTS);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                pager.post(() -> {
                    if (getActivity() != null) {
                        // By the time this is posted, the activity might be closed again.
                        ((MainActivity) getActivity()).getBottomSheet().updateScrollingChild();
                    }
                });
            }
        });

        return root;
    }

    private void setChapterDividers() {
        if (currentMedia == null) {
            return;
        }

        float[] dividerPos = null;

        if (currentMedia.getChapters() != null && !currentMedia.getChapters().isEmpty()) {
            List<Chapter> chapters = currentMedia.getChapters();
            int duration = currentMedia.getDuration();
            if (duration > 0) {
                dividerPos = new float[chapters.size()];
                for (int i = 0; i < chapters.size(); i++) {
                    dividerPos[i] = chapters.get(i).getStart() / (float) duration;
                }
            }
        }

        sbPosition.setDividerPos(dividerPos);
    }

    private void setupControlButtons() {
        butRev.setOnClickListener(v -> {
            final FeedMedia media = currentMedia;
            PlaybackController.bindToMedia3Service(getContext(), controller -> {
                if (controller.getCurrentMediaItem() != null) {
                    controller.seekBack();
                } else if (media != null) {
                    seekWithoutPlaybackService(media,
                            Math.max(0, media.getPosition() - UserPreferences.getRewindSecs() * 1000));
                }
            });
        });
        butRev.setOnLongClickListener(v -> {
            SkipPreferenceDialog.showSkipPreference(getContext(),
                    SkipPreferenceDialog.SkipDirection.SKIP_REWIND, txtvRev);
            return true;
        });
        butPlay.setOnClickListener(v -> {
            if (isPlaying()) {
                if (SoundState.isStarting()) {
                    return; // 1.0.32: the hourglass only says the press was heard
                }
                PlaybackController.bindToMedia3Service(getContext(), MediaController::pause);
            } else if (!butPlay.isWaiting()) {
                butPlay.showPressed();
                RadioStarts.tap("player screen");
                if (Media3PlaybackService.tapMovesOn(getContext(), currentMedia)) {
                    PlaybackController.playInstead(getContext());
                    return;
                }
                new PlaybackServiceStarter(getContext(), currentMedia)
                        .callEvenIfRunning(true)
                        .start();
            }
        });
        butFF.setOnClickListener(v -> {
            final FeedMedia media = currentMedia;
            PlaybackController.bindToMedia3Service(getContext(), controller -> {
                if (controller.getCurrentMediaItem() != null) {
                    controller.seekForward();
                } else if (media != null) {
                    seekWithoutPlaybackService(media, Math.min(media.getDuration(),
                            media.getPosition() + UserPreferences.getFastForwardSecs() * 1000));
                }
            });
        });
        butFF.setOnLongClickListener(v -> {
            SkipPreferenceDialog.showSkipPreference(getContext(),
                    SkipPreferenceDialog.SkipDirection.SKIP_FORWARD, txtvFF);
            return false;
        });
        butSkip.setOnClickListener(v -> {
            PlaybackController.bindToMedia3Service(getContext(), MediaController::seekToNextMediaItem);
        });
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onItemsUpdate(FeedItemEvent event) {
        if (currentMedia == null) {
            return;
        }
        if (FeedItemEvent.indexOfItemWithId(event.items, currentMedia.getItemId()) != -1) {
            AudioPlayerFragment.this.loadMediaInfo(false);
        }
        if (event.items.isEmpty()) {
            // The unread update event is sometimes abused to trigger UI updates
            updatePosition(new PlaybackPositionEvent(currentMedia.getPosition(),
                    currentMedia.getDuration()));
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPlaybackServiceChanged(PlaybackServiceEvent event) {
        if (event.action == PlaybackServiceEvent.Action.SERVICE_SHUT_DOWN) {
            ((MainActivity) getActivity()).getBottomSheet().setState(BottomSheetBehavior.STATE_COLLAPSED);
        }
    }

    private void setupLengthTextView() {
        showTimeLeft = UserPreferences.shouldShowRemainingTime();
        txtvLength.setOnClickListener(v -> {
            if (currentMedia == null) {
                return;
            }
            showTimeLeft = !showTimeLeft;
            UserPreferences.setShowRemainTimeSetting(showTimeLeft);
            updatePosition(new PlaybackPositionEvent(currentMedia.getPosition(),
                    currentMedia.getDuration()));
        });
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void updatePlaybackSpeedButton(SpeedChangedEvent event) {
        String speedStr = new DecimalFormat("0.00").format(event.getNewSpeed());
        txtvPlaybackSpeed.setText(speedStr);
    }

    private void loadMediaInfo(boolean includingChapters) {
        if (disposable != null) {
            disposable.dispose();
        }
        final Context appContext = getContext() != null ? getContext().getApplicationContext() : null;
        disposable = Maybe.<FeedMedia>create(emitter -> {
            FeedMedia media = DBReader.getFeedMedia(PlaybackPreferences.getCurrentlyPlayingFeedMediaId());
            if (media != null && appContext != null) {
                playingWorld = PlayingWorld.of(appContext, media); // 1.0.21: the player takes its world's colours
            }
            if (media != null) {
                if (includingChapters) {
                    ChapterUtils.loadChapters(media, getContext(), false);
                }
                emitter.onSuccess(media);
            } else {
                emitter.onComplete();
            }
        })
        .subscribeOn(Schedulers.computation())
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(media -> {
            currentMedia = media;
            if (playingWorld >= 0 && getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).onPlayingWorld(playingWorld);
            }
            updateUi();
            if (media.getChapters() == null && !includingChapters) {
                loadMediaInfo(true);
            }
        }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private void updateUi() {
        if (currentMedia == null) {
            return;
        }
        applyLiveMode(currentMedia.isLiveRadio());
        updatePosition(new PlaybackPositionEvent(currentMedia.getPosition(), currentMedia.getDuration()));
        updatePlaybackSpeedButton(new SpeedChangedEvent(PlaybackSpeedUtils.getCurrentPlaybackSpeed(currentMedia)));
        setChapterDividers();
        setupOptionsMenu();
        boolean hasChapters = currentMedia.getChapters() != null && !currentMedia.getChapters().isEmpty();
        // Invisible rather than gone, so the buttons beside it never move (coding thread 18).
        getView().findViewById(R.id.butChapters).setVisibility(hasChapters ? View.VISIBLE : View.INVISIBLE);
        loadThen(currentMedia);
        updatePlayButton();
    }

    private void loadThen(FeedMedia media) {
        long itemId = media.getItemId();
        thenDisposable.clear();
        final Context appContext = getContext() != null ? getContext().getApplicationContext() : null;
        thenDisposable.add(Single.fromCallable(() -> {
            List<FeedItem> queue = DBReader.getQueue();
            for (int i = 0; i < queue.size() - 1; i++) {
                if (queue.get(i).getId() == itemId && queue.get(i + 1).getFeed() != null) {
                    // 1.0.16: a recording coming next shows its status too.
                    FeedItem next = queue.get(i + 1);
                    String name = appContext == null ? next.getFeed().getTitle()
                            : RecordingGaps.withStatus(appContext, next.getFeed().getTitle(),
                                    next.getMedia() != null ? next.getMedia().getLocalFileUrl() : null);
                    return name != null ? name : "";
                }
            }
            return "";
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(next -> {
                    TextView then = getView() != null ? getView().findViewById(R.id.txtvThen) : null;
                    if (then != null) {
                        then.setText(next.isEmpty() || media.isLiveRadio() ? "" : getString(R.string.world_then, next));
                    }
                }, error -> Log.e(TAG, Log.getStackTraceString(error))));
    }

    private static boolean isPlaying() {
        return Media3PlaybackService.isRunning
                && PlaybackPreferences.getCurrentPlayerStatus() == PlaybackPreferences.PLAYER_STATUS_PLAYING;
    }

    private void updatePlayButton() {
        butPlay.setIsShowPlay(!isPlaying());
        butPlay.setIsWaiting(isPlaying() && SoundState.isWaiting());
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onSoundStateChanged(SoundStateEvent event) {
        updatePlayButton();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPlayerStatusEvent(PlayerStatusEvent event) {
        loadMediaInfo(false);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    @SuppressWarnings("unused")
    public void sleepTimerUpdate(SleepTimerUpdatedEvent event) {
        boolean timerActive = !event.isCancelled() && !event.isOver();
        toolbar.getMenu().findItem(R.id.set_sleeptimer_item).setVisible(!timerActive);
        toolbar.getMenu().findItem(R.id.disable_sleeptimer_item).setVisible(timerActive);
        ((ImageButton) getView().findViewById(R.id.butSleep)).setColorFilter(timerActive
                ? ThemeUtils.getColorFromAttr(toolbar.getContext(), R.attr.colorPrimary)
                : ThemeUtils.getColorFromAttr(toolbar.getContext(), android.R.attr.textColorSecondary));
        if (event.isCancelled() || event.wasJustEnabled() || event.isOver()) {
            AudioPlayerFragment.this.loadMediaInfo(false);
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        loadMediaInfo(false);
        EventBus.getDefault().register(this);
        txtvRev.setText(NumberFormat.getInstance().format(UserPreferences.getRewindSecs()));
        txtvFF.setText(NumberFormat.getInstance().format(UserPreferences.getFastForwardSecs()));
        int speedVisibility = ControlsPreferences.showSpeedButton() ? View.VISIBLE : View.INVISIBLE;
        getView().findViewById(R.id.butPlaybackSpeed).setVisibility(speedVisibility);
        txtvPlaybackSpeed.setVisibility(speedVisibility);
    }

    @Override
    public void onStop() {
        super.onStop();
        progressIndicator.setVisibility(View.GONE);
        EventBus.getDefault().unregister(this);
        if (disposable != null) {
            disposable.dispose();
        }
        thenDisposable.clear();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    @SuppressWarnings("unused")
    public void bufferUpdate(BufferUpdateEvent event) {
        if (event.hasStarted() || event.hasEnded()) {
            // 1.0.32: the play button's hourglass says it's loading.
            progressIndicator.setVisibility(View.GONE);
        } else if (currentMedia != null && !currentMedia.localFileAvailable()) {
            sbPosition.setSecondaryProgress((int) (event.getProgress() * sbPosition.getMax()));
        } else {
            sbPosition.setSecondaryProgress(0);
        }
    }

    private void applyLiveMode(boolean live) {
        sbPosition.setVisibility(live ? View.INVISIBLE : View.VISIBLE);
        float alpha = live ? 0.3f : 1f;
        for (View view : new View[] {butRev, txtvRev, butFF, txtvFF}) {
            view.setEnabled(!live);
            view.setAlpha(alpha);
        }
        int speedVisibility = !live && ControlsPreferences.showSpeedButton() ? View.VISIBLE : View.INVISIBLE;
        getView().findViewById(R.id.butPlaybackSpeed).setVisibility(speedVisibility);
        txtvPlaybackSpeed.setVisibility(speedVisibility);
        if (live) {
            txtvPosition.setText(R.string.radio_live);
            txtvPosition.setContentDescription(getString(R.string.radio_live));
            txtvLength.setText("");
            txtvLength.setContentDescription(null);
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void updatePosition(PlaybackPositionEvent event) {
        if (txtvPosition == null || txtvLength == null || sbPosition == null) {
            return;
        }
        if (currentMedia != null && currentMedia.isLiveRadio()) {
            return;
        }

        float playbackSpeed = currentMedia != null ? PlaybackSpeedUtils.getCurrentPlaybackSpeed(currentMedia) : 1.0f;
        TimeSpeedConverter converter = new TimeSpeedConverter(playbackSpeed);
        int convertedPosition = converter.convert(event.getPosition());
        int convertedDuration = converter.convert(event.getDuration());
        int remainingTime = converter.convert(Math.max(event.getDuration() - event.getPosition(), 0));
        if (currentMedia != null) {
            currentChapterIndex = Chapter.getAfterPosition(currentMedia.getChapters(), convertedPosition);
        }
        Log.d(TAG, "currentPosition " + Converter.getDurationStringLong(convertedPosition));
        if (convertedPosition == Playable.INVALID_TIME || convertedDuration == Playable.INVALID_TIME) {
            Log.w(TAG, "Could not react to position observer update because of invalid time");
            return;
        }
        txtvPosition.setText(Converter.getDurationStringLong(convertedPosition));
        txtvPosition.setContentDescription(getString(R.string.position,
                Converter.getDurationStringLocalized(getContext(), convertedPosition)));
        showTimeLeft = UserPreferences.shouldShowRemainingTime();
        if (showTimeLeft) {
            txtvLength.setContentDescription(getString(R.string.remaining_time,
                    Converter.getDurationStringLocalized(getContext(), remainingTime)));
            txtvLength.setText(((remainingTime > 0) ? "-" : "") + Converter.getDurationStringLong(remainingTime));
        } else {
            txtvLength.setContentDescription(getString(R.string.chapter_duration,
                    Converter.getDurationStringLocalized(getContext(), convertedDuration)));
            txtvLength.setText(Converter.getDurationStringLong(convertedDuration));
        }

        if (!sbPosition.isPressed()) {
            float progress = ((float) event.getPosition()) / event.getDuration();
            sbPosition.setProgress((int) (progress * sbPosition.getMax()));
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void mediaPlayerError(PlayerErrorEvent event) {
        MediaPlayerErrorDialog.show(getActivity(), event);
    }

    @Override
    public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
        if (currentMedia == null || txtvLength == null) {
            return;
        }

        if (fromUser) {
            float prog = progress / ((float) seekBar.getMax());
            float playbackSpeed = PlaybackSpeedUtils.getCurrentPlaybackSpeed(currentMedia);
            TimeSpeedConverter converter = new TimeSpeedConverter(playbackSpeed);
            int duration = currentMedia.getDuration();
            int position = converter.convert((int) (prog * duration));
            int newChapterIndex = Chapter.getAfterPosition(currentMedia.getChapters(), position);
            if (newChapterIndex > -1) {
                if (!sbPosition.isPressed() && currentChapterIndex != newChapterIndex) {
                    currentChapterIndex = newChapterIndex;
                    position = (int) currentMedia.getChapters().get(currentChapterIndex).getStart();
                    seekedToChapterStart = true;
                    final int positionFinal = position;
                    PlaybackController.bindToMedia3Service(getContext(), controller ->
                            controller.seekTo(positionFinal));
                    sbPosition.highlightCurrentChapter();
                }
                txtvSeek.setText(currentMedia.getChapters().get(newChapterIndex).getTitle()
                                + "\n" + Converter.getDurationStringLong(position));
            } else {
                txtvSeek.setText(Converter.getDurationStringLong(position));
            }
        }
    }

    @Override
    public void onStartTrackingTouch(SeekBar seekBar) {
        // interrupt position Observer, restart later
        cardViewSeek.setScaleX(.8f);
        cardViewSeek.setScaleY(.8f);
        cardViewSeek.animate()
                .setInterpolator(new FastOutSlowInInterpolator())
                .alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(200)
                .start();
    }

    @Override
    public void onStopTrackingTouch(SeekBar seekBar) {
        if (seekedToChapterStart) {
            seekedToChapterStart = false;
        } else if (currentMedia != null) {
            final float prog = seekBar.getProgress() / ((float) seekBar.getMax());
            final FeedMedia media = currentMedia;
            PlaybackController.bindToMedia3Service(getContext(), controller -> {
                if (controller.getCurrentMediaItem() != null) {
                    controller.seekTo((long) (controller.getDuration() * prog));
                } else {
                    seekWithoutPlaybackService(media, (int) (media.getDuration() * prog));
                }
            });
        }
        cardViewSeek.setScaleX(1f);
        cardViewSeek.setScaleY(1f);
        cardViewSeek.animate()
                .setInterpolator(new FastOutSlowInInterpolator())
                .alpha(0f).scaleX(.8f).scaleY(.8f)
                .setDuration(200)
                .start();
    }

    private void seekWithoutPlaybackService(FeedMedia media, int position) {
        media.setPosition(position);
        DBWriter.setFeedMediaPlaybackInformation(media);
        EventBus.getDefault().post(new PlaybackPositionEvent(media.getPosition(), media.getDuration()));
    }

    public void setupOptionsMenu() {
        toolbar.getMenu().findItem(R.id.open_feed_item).setVisible(true);
        FeedItemMenuHandler.onPrepareMenu(toolbar.getMenu(),
                Collections.singletonList(currentMedia.getItem()));
        // No cast button on this player (coding thread 18): the speaker button has its place.
        boolean live = currentMedia.isLiveRadio();
        if (live) {
            for (int id : new int[] {R.id.add_to_favorites_item, R.id.remove_from_favorites_item,
                    R.id.open_feed_item, R.id.playback_speed, R.id.player_show_chapters, R.id.transcript_item,
                    R.id.open_social_interact_url, R.id.share_item}) {
                MenuItem menuItem = toolbar.getMenu().findItem(id);
                if (menuItem != null) {
                    menuItem.setVisible(false);
                }
            }
        }
        keepSlots(live);
        final long feedId = currentMedia.getItem() != null ? currentMedia.getItem().getFeedId() : -1;
        final Context appContext = requireContext().getApplicationContext();
        Single.fromCallable(() -> Books.isBook(appContext, feedId))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(book -> toolbar.getMenu().findItem(R.id.add_bookmark_item).setVisible(book),
                        error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    /**
     * Every top-bar button keeps its place on every player (coding thread 18): one that doesn't apply (the star
     * and share on live radio, share on your own files) stays as an empty, untappable slot, and on live radio the
     * ⋮ menu keeps "Open station", so nothing beside it moves.
     */
    private void keepSlots(boolean live) {
        MenuItem add = toolbar.getMenu().findItem(R.id.add_to_favorites_item);
        MenuItem remove = toolbar.getMenu().findItem(R.id.remove_from_favorites_item);
        if (add.isVisible() || remove.isVisible()) {
            slot(add.isVisible() ? add : remove, true);
        } else {
            slot(add, false);
        }
        MenuItem share = toolbar.getMenu().findItem(R.id.share_item);
        slot(share, share.isVisible());
        slot(toolbar.getMenu().findItem(R.id.volume_boost_item), true);
        toolbar.getMenu().findItem(R.id.open_station_item).setVisible(live);
    }

    private static void slot(MenuItem item, boolean shown) {
        item.setVisible(true);
        item.setEnabled(shown);
        Drawable icon = item.getIcon();
        if (icon != null) {
            icon = icon.mutate();
            icon.setAlpha(shown ? 255 : 0);
            item.setIcon(icon);
        }
    }

    @Override
    public boolean onMenuItemClick(MenuItem item) {
        if (currentMedia == null) {
            return false;
        }

        final @Nullable FeedItem feedItem = currentMedia.getItem();
        if (feedItem != null && FeedItemMenuHandler.onMenuItemClicked(this, item.getItemId(), feedItem)) {
            return true;
        }

        final int itemId = item.getItemId();
        if (itemId == R.id.add_bookmark_item) {
            final FeedMedia media = currentMedia;
            PlaybackController.bindToMedia3Service(requireContext(), controller -> {
                int position = controller.getMediaItemCount() > 0
                        ? (int) controller.getCurrentPosition() : media.getPosition();
                if (isAdded()) {
                    BookDialogs.addBookmark(requireContext(), media, position);
                }
            });
            return true;
        } else if (itemId == R.id.volume_boost_item) {
            VolumeBoostDialog.show(ThemeSwitcher.sheetContext(this), currentMedia); // 1.0.21: the world's colours
            return true;
        } else if (itemId == R.id.open_station_item) {
            if (feedItem != null) {
                ((MainActivity) getActivity()).getBottomSheet().setState(BottomSheetBehavior.STATE_COLLAPSED);
                TendRows.open(this, RadioStationFragment.newInstance(feedItem.getId()));
            }
            return true;
        } else if (itemId == R.id.car_mode_item) {
            startActivity(new Intent(getContext(), CarModeActivity.class));
            return true;
        } else if (itemId == R.id.disable_sleeptimer_item || itemId == R.id.set_sleeptimer_item) {
            new SleepTimerGridDialog().show(getChildFragmentManager(), "SleepTimerDialog");
            return true;
        } else if (itemId == R.id.transcript_item) {
            new TranscriptDialogFragment().show(
                    getActivity().getSupportFragmentManager(), TranscriptDialogFragment.TAG);
            return true;
        } else if (itemId == R.id.open_feed_item) {
            if (feedItem != null) {
                openFeed(feedItem.getFeed());
            }
            return true;
        }
        return false;
    }

    private void openFeed(Feed feed) {
        if (feed == null) {
            return;
        }
        if (feed.getState() == Feed.STATE_NOT_SUBSCRIBED) {
            startActivity(new OnlineFeedviewActivityStarter(getContext(), feed.getDownloadUrl()).getIntent());
        } else {
            new MainActivityStarter(getContext()).withOpenFeed(feed.getId()).withClearTop().start();
        }
    }

    public void fadePlayerToToolbar(float slideOffset) {
        float playerFadeProgress = Math.max(0.0f, Math.min(0.2f, slideOffset - 0.2f)) / 0.2f;
        View player = getView().findViewById(R.id.playerFragment);
        player.setAlpha(1 - playerFadeProgress);
        player.setVisibility(playerFadeProgress > 0.99f ? View.INVISIBLE : View.VISIBLE);
        float toolbarFadeProgress = Math.max(0.0f, Math.min(0.2f, slideOffset - 0.6f)) / 0.2f;
        toolbar.setAlpha(toolbarFadeProgress);
        toolbar.setVisibility(toolbarFadeProgress < 0.01f ? View.INVISIBLE : View.VISIBLE);
    }

    private static class AudioPlayerPagerAdapter extends FragmentStateAdapter {
        private static final String TAG = "AudioPlayerPagerAdapter";

        public AudioPlayerPagerAdapter(@NonNull Fragment fragment) {
            super(fragment);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            Log.d(TAG, "getItem(" + position + ")");

            switch (position) {
                case POS_COVER:
                    return new CoverFragment();
                default:
                case POS_DESCRIPTION:
                    return new ItemDescriptionFragment();
            }
        }

        @Override
        public int getItemCount() {
            return NUM_CONTENT_FRAGMENTS;
        }
    }

    public void scrollToPage(int page, boolean smoothScroll) {
        if (pager == null) {
            return;
        }

        pager.setCurrentItem(page, smoothScroll);

        Fragment visibleChild = getChildFragmentManager().findFragmentByTag("f" + POS_DESCRIPTION);
        if (visibleChild instanceof ItemDescriptionFragment) {
            ((ItemDescriptionFragment) visibleChild).scrollToTop();
        }
    }

    public void scrollToPage(int page) {
        scrollToPage(page, false);
    }
}
