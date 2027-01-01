package de.danoeh.antennapod.ui.screen.playback.audio;

import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.fragment.app.Fragment;
import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.smartplay.app.RecordingGaps;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.event.PlayerStatusEvent;
import de.danoeh.antennapod.event.playback.PlaybackPositionEvent;
import de.danoeh.antennapod.event.playback.PlaybackServiceEvent;
import de.danoeh.antennapod.event.playback.SoundStateEvent;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.playback.Playable;
import de.danoeh.antennapod.playback.base.RadioStarts;
import de.danoeh.antennapod.playback.base.SoundState;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.playback.service.Media3PlaybackService;
import de.danoeh.antennapod.playback.service.PlaybackServiceStarter;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.ui.episodes.ImageResourceUtils;
import de.danoeh.antennapod.ui.screen.playback.PlayButton;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Maybe;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;

/**
 * Fragment which is supposed to be displayed outside of the MediaplayerActivity.
 */
public class ExternalPlayerFragment extends Fragment {
    public static final String TAG = "ExternalPlayerFragment";

    private ImageView imgvCover;
    private TextView txtvTitle;
    private PlayButton butPlay;
    private TextView feedName;
    private ProgressBar progressBar;
    private Disposable disposable;
    private Playable currentMedia;

    public ExternalPlayerFragment() {
        super();
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        inflater = ThemeSwitcher.sheetInflater(this, inflater); // 1.0.21: in the colours of the world it's opened in
        View root = inflater.inflate(R.layout.external_player_fragment, container, false);
        imgvCover = root.findViewById(R.id.imgvCover);
        txtvTitle = root.findViewById(R.id.txtvTitle);
        butPlay = root.findViewById(R.id.butPlay);
        feedName = root.findViewById(R.id.txtvAuthor);
        progressBar = root.findViewById(R.id.episodeProgress);

        root.findViewById(R.id.fragmentLayout).setOnClickListener(v -> {
            Log.d(TAG, "layoutInfo was clicked");

            if (currentMedia != null) {
                // 1.0.11: video episodes open the player like audio ones; the picture is on the video circle.
                ((MainActivity) getActivity()).getBottomSheet().setState(BottomSheetBehavior.STATE_EXPANDED);
            }
        });
        butPlay.setOnClickListener(v -> {
            if (isPlaying()) {
                if (SoundState.isStarting()) {
                    return; // 1.0.32: the hourglass only says the press was heard
                }
                PlaybackController.bindToMedia3Service(getContext(), controller -> controller.pause());
            } else if (!butPlay.isWaiting()) {
                butPlay.showPressed();
                RadioStarts.tap("mini player");
                if (currentMedia instanceof FeedMedia
                        && Media3PlaybackService.tapMovesOn(getContext(), (FeedMedia) currentMedia)) {
                    PlaybackController.playInstead(getContext());
                    return;
                }
                new PlaybackServiceStarter(getContext(), currentMedia)
                        .callEvenIfRunning(true)
                        .start();
            }
        });
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        loadMediaInfo();
        EventBus.getDefault().register(this);
    }

    @Override
    public void onStop() {
        super.onStop();
        EventBus.getDefault().unregister(this);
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
        loadMediaInfo();
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPositionObserverUpdate(PlaybackPositionEvent event) {
        if (event.getPosition() == Playable.INVALID_TIME || event.getDuration() == Playable.INVALID_TIME
                || isLiveRadio(currentMedia)) {
            return;
        }
        progressBar.setProgress((int) ((double) event.getPosition() / event.getDuration() * 100));
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onPlaybackServiceChanged(PlaybackServiceEvent event) {
        if (event.action == PlaybackServiceEvent.Action.SERVICE_SHUT_DOWN) {
            ((MainActivity) getActivity()).setPlayerVisible(false);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        Log.d(TAG, "Fragment is about to be destroyed");
        if (disposable != null) {
            disposable.dispose();
        }
    }

    private void loadMediaInfo() {
        Log.d(TAG, "Loading media info");

        if (disposable != null) {
            disposable.dispose();
        }
        final Context appContext = getContext() != null ? getContext().getApplicationContext() : null;
        disposable = Maybe.fromCallable(() -> {
            RecordingGaps.warm(appContext);
            return DBReader.getFeedMedia(PlaybackPreferences.getCurrentlyPlayingFeedMediaId());
        })
                .subscribeOn(Schedulers.computation())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(this::updateUi,
                        error -> Log.e(TAG, Log.getStackTraceString(error)),
                        () -> ((MainActivity) getActivity()).setPlayerVisible(false));
    }

    private static boolean isLiveRadio(Playable media) {
        return media instanceof FeedMedia && ((FeedMedia) media).isLiveRadio();
    }

    private void updateUi(Playable media) {
        if (media == null) {
            return;
        }
        currentMedia = media;
        ((MainActivity) getActivity()).setPlayerVisible(true);
        txtvTitle.setText(media.getEpisodeTitle());
        // 1.0.16: a saved radio recording's second line is its status (its title already names the show).
        feedName.setText(isLiveRadio(media) ? getString(R.string.radio_live)
                : RecordingGaps.statusOr(requireContext(), media.getFeedTitle(), media.getLocalFileUrl()));
        progressBar.setVisibility(isLiveRadio(media) ? View.INVISIBLE : View.VISIBLE);
        onPositionObserverUpdate(new PlaybackPositionEvent(media.getPosition(), media.getDuration()));
        updatePlayButton();

        RequestOptions options = new RequestOptions()
                .placeholder(R.color.light_gray)
                .error(R.color.light_gray)
                .fitCenter()
                .dontAnimate();

        Glide.with(this)
                .load(ImageResourceUtils.getEpisodeListImageLocation(media))
                .error(Glide.with(this)
                        .load(ImageResourceUtils.getFallbackImageLocation(media))
                        .apply(options))
                .apply(options)
                .into(imgvCover);

        // 1.0.11: AntennaPod's lock for video (play button hidden, player sheet kept shut) is gone.
        butPlay.setVisibility(View.VISIBLE);
        ((MainActivity) getActivity()).getBottomSheet().setLocked(false);
    }
}
