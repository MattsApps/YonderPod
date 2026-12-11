package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;

import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.event.playback.SleepTimerUpdatedEvent;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.playback.service.Media3PlaybackService;
import de.danoeh.antennapod.playback.service.internal.MediaLibrarySessionCallback;
import de.danoeh.antennapod.smartplay.radio.ShowTimes;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.storage.preferences.SleepTimerPreferences;
import de.danoeh.antennapod.storage.preferences.SleepTimerType;
import de.danoeh.antennapod.ui.common.Converter;
import de.danoeh.antennapod.ui.screen.preferences.PreferenceActivity;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import android.app.Dialog;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;

public class SleepTimerGridDialog extends BottomSheetDialogFragment {

    /** 1.0.21: in the colours of the world it's opened in (the player's: the world of what's playing). */
    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        return ThemeSwitcher.bottomSheet(this, getTheme());
    }
    private static final int[] MINUTES = {15, 30, 45, 60, 75};
    private static final int[] MINUTE_BUTTONS = {R.id.sleep_15, R.id.sleep_30, R.id.sleep_45, R.id.sleep_60,
        R.id.sleep_75};

    private View root;
    private Disposable liveCheck;
    private boolean episodeUnavailable = false;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        root = inflater.inflate(R.layout.sleep_grid_dialog, container, false);
        root.findViewById(R.id.sleep_episode).setOnClickListener(v -> start(SleepTimerType.EPISODES, 1));
        for (int i = 0; i < MINUTES.length; i++) {
            int minutes = MINUTES[i];
            Button button = root.findViewById(MINUTE_BUTTONS[i]);
            button.setText(getString(R.string.sleep_grid_minutes, minutes));
            button.setOnClickListener(v -> start(SleepTimerType.CLOCK, minutes));
        }
        root.findViewById(R.id.sleep_off).setOnClickListener(v -> {
            PlaybackController.bindToMedia3Service(requireActivity(), controller -> controller.sendCustomCommand(
                    MediaLibrarySessionCallback.SESSION_COMMAND_DISABLE_SLEEP_TIMER, Bundle.EMPTY));
            dismiss();
        });
        root.findViewById(R.id.sleep_custom_start).setOnClickListener(v -> {
            EditText custom = root.findViewById(R.id.sleep_custom);
            try {
                int minutes = Integer.parseInt(custom.getText().toString().trim());
                if (minutes > 0) {
                    start(SleepTimerType.CLOCK, minutes);
                }
            } catch (NumberFormatException e) {
                Toast.makeText(getContext(), R.string.time_dialog_invalid_input, Toast.LENGTH_SHORT).show();
            }
        });
        root.findViewById(R.id.sleep_settings).setOnClickListener(v -> {
            Intent intent = new Intent(getActivity(), PreferenceActivity.class);
            intent.putExtra(PreferenceActivity.OPEN_SLEEP_SETTINGS, true);
            startActivity(intent);
            dismiss();
        });
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        EventBus.getDefault().register(this);
        SleepTimerUpdatedEvent sticky = EventBus.getDefault().getStickyEvent(SleepTimerUpdatedEvent.class);
        show(sticky);
        checkLive();
    }

    private void checkLive() {
        long mediaId = PlaybackPreferences.getCurrentlyPlayingFeedMediaId();
        Context app = requireContext().getApplicationContext();
        liveCheck = Single.fromCallable(() -> {
            FeedMedia media = DBReader.getFeedMedia(mediaId);
            if (media == null || !media.isLiveRadio()) {
                return 0L;
            }
            ShowTimes.Airing airing = Recordings.airingNow(app, media.getItemId());
            return airing == null ? -1L : airing.getEnd();
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(showEnd -> {
                    if (root == null || showEnd == 0) {
                        return;
                    }
                    MaterialButton button = root.findViewById(R.id.sleep_episode);
                    if (showEnd < 0) {
                        // 1.0.5: live radio never ends, so "end of episode" is greyed out.
                        episodeUnavailable = true;
                        button.setEnabled(false);
                        return;
                    }
                    button.setText(R.string.sleep_grid_show);
                    button.setOnClickListener(v -> start(SleepTimerType.CLOCK,
                            (int) Math.max(1, (showEnd - System.currentTimeMillis() + 59_999) / 60_000)));
                }, error -> Log.e("SleepTimerGridDialog", Log.getStackTraceString(error)));
    }

    @Override
    public void onStop() {
        super.onStop();
        EventBus.getDefault().unregister(this);
        if (liveCheck != null) {
            liveCheck.dispose();
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onSleepTimerUpdated(SleepTimerUpdatedEvent event) {
        show(event);
    }

    private void start(SleepTimerType type, int value) {
        if (!Media3PlaybackService.isRunning) {
            Toast.makeText(getContext(), R.string.no_media_playing_label, Toast.LENGTH_SHORT).show();
            return;
        }
        SleepTimerPreferences.setSleepTimerType(type);
        SleepTimerPreferences.setLastTimer(String.valueOf(value));
        PlaybackController.bindToMedia3Service(requireActivity(), controller -> controller.sendCustomCommand(
                MediaLibrarySessionCallback.SESSION_COMMAND_SET_SLEEP_TIMER, Bundle.EMPTY));
        dismiss();
    }

    private void show(@Nullable SleepTimerUpdatedEvent event) {
        if (root == null) {
            return;
        }
        boolean active = Media3PlaybackService.isRunning && event != null && !event.isCancelled() && !event.isOver();
        int choice = SleepTimerPreferences.gridChoice();
        TextView status = root.findViewById(R.id.sleep_status);
        if (!active) {
            status.setText(R.string.sleep_status_off);
        } else if (choice == SleepTimerPreferences.GRID_EPISODE_ENDS) {
            status.setText(R.string.sleep_status_episode);
        } else if (choice == SleepTimerPreferences.GRID_EPISODES) {
            int episodes = (int) event.getDisplayTimeLeft();
            status.setText(getResources().getQuantityString(R.plurals.sleep_status_episodes, episodes, episodes));
        } else {
            status.setText(getString(R.string.sleep_status_minutes,
                    Converter.getDurationStringLong((int) event.getMillisTimeLeft())));
        }
        boolean playing = Media3PlaybackService.isRunning;
        MaterialButton episode = root.findViewById(R.id.sleep_episode);
        episode.setChecked(active && choice == SleepTimerPreferences.GRID_EPISODE_ENDS);
        episode.setEnabled(playing && !episodeUnavailable);
        for (int i = 0; i < MINUTES.length; i++) {
            MaterialButton button = root.findViewById(MINUTE_BUTTONS[i]);
            button.setChecked(active && choice == MINUTES[i]);
            button.setEnabled(playing);
            tickOnlyWhenChosen(button);
        }
        root.findViewById(R.id.sleep_custom_start).setEnabled(playing);
        MaterialButton off = root.findViewById(R.id.sleep_off);
        off.setChecked(!active);
        tickOnlyWhenChosen(off);
    }

    /** 1.0.10: the narrow tiles have no room to keep a blank tick space, so the tick shows only when chosen. */
    private void tickOnlyWhenChosen(MaterialButton tile) {
        tile.setIcon(tile.isChecked()
                ? androidx.appcompat.content.res.AppCompatResources.getDrawable(tile.getContext(), R.drawable.ic_check)
                : null);
    }
}
