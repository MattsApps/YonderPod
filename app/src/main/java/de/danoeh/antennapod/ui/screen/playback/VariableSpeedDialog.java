package de.danoeh.antennapod.ui.screen.playback;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.chip.Chip;
import com.google.android.material.snackbar.Snackbar;
import de.danoeh.antennapod.ui.common.MessageBar;
import de.danoeh.antennapod.R;
import de.danoeh.antennapod.ui.common.ThemeUtils;
import de.danoeh.antennapod.event.playback.SpeedChangedEvent;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.event.settings.SpeedPresetChangedEvent;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.FeedPreferences;
import de.danoeh.antennapod.model.playback.Playable;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.ui.episodes.PlaybackSpeedUtils;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.common.ItemOffsetDecoration;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import android.app.Dialog;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;

public class VariableSpeedDialog extends BottomSheetDialogFragment {

    /** 1.0.21: in the colours of the world it's opened in (the player's: the world of what's playing). */
    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        return ThemeSwitcher.bottomSheet(this, getTheme());
    }
    private static final String TAG = "VariableSpeedDialog";
    private static final String ARG_NO_SKIP_SILENCE = "noSkipSilence";

    /**
     * 1.0.11: from the video screen, where skip silence is always off while watching (it drops picture frames),
     * so its tick would do nothing there and is left out.
     */
    public static VariableSpeedDialog withoutSkipSilence() {
        VariableSpeedDialog dialog = new VariableSpeedDialog();
        Bundle args = new Bundle();
        args.putBoolean(ARG_NO_SKIP_SILENCE, true);
        dialog.setArguments(args);
        return dialog;
    }
    private SpeedSelectionAdapter adapter;
    private final List<Float> selectedSpeeds;
    private float pendingDeleteSpeed = -1;
    private PlaybackSpeedSeekBar speedSeekBar;
    private Chip addCurrentSpeedChip;
    private CheckBox skipSilenceCheckbox;
    private Disposable disposable;

    public VariableSpeedDialog() {
        DecimalFormatSymbols format = new DecimalFormatSymbols(Locale.US);
        format.setDecimalSeparator('.');
        selectedSpeeds = new ArrayList<>(UserPreferences.getPlaybackSpeedArray());
    }

    @Override
    public void onStart() {
        super.onStart();
        EventBus.getDefault().register(this);
        loadMediaInfo();
    }

    @Override
    public void onStop() {
        super.onStop();
        EventBus.getDefault().unregister(this);
        if (disposable != null) {
            disposable.dispose();
        }
    }

    private void loadMediaInfo() {
        if (disposable != null) {
            disposable.dispose();
        }
        // 1.0.10: reads the loaded episode and its speed straight from the database and preferences (what the old
        // PlaybackController did when, as always with the Media3 player, it had no old service to ask).
        disposable = Single.fromCallable(() -> {
            Playable media = DBReader.getFeedMedia(PlaybackPreferences.getCurrentlyPlayingFeedMediaId());
            return new Object[] {media, PlaybackSpeedUtils.getCurrentPlaybackSpeed(media)};
        })
                .subscribeOn(Schedulers.computation())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(loaded -> {
                    if (getContext() == null) {
                        return;
                    }
                    updateSpeed(new SpeedChangedEvent((Float) loaded[1]));
                    showSkipSilence((Playable) loaded[0]);
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));

    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void updateSpeed(SpeedChangedEvent event) {
        speedSeekBar.updateSpeed(event.getNewSpeed());
        addCurrentSpeedChip.setText(String.format(Locale.getDefault(), "%1$.2f", event.getNewSpeed()));
    }

    /**
     * "Skip silence in &lt;show&gt;": the playing show's own setting (1.0.1), saved on the show and applied at
     * once. Hidden with nothing loaded and on live radio; radio recordings have it (coding thread 18).
     */
    private void showSkipSilence(Playable media) {
        skipSilenceCheckbox.setOnCheckedChangeListener(null);
        Feed feed = null;
        if (media instanceof FeedMedia && !((FeedMedia) media).isLiveRadio()
                && ((FeedMedia) media).getItem() != null) {
            feed = ((FeedMedia) media).getItem().getFeed();
        }
        boolean noSkipSilence = getArguments() != null && getArguments().getBoolean(ARG_NO_SKIP_SILENCE, false);
        if (feed == null || feed.getPreferences() == null || noSkipSilence) {
            skipSilenceCheckbox.setVisibility(View.GONE);
            return;
        }
        skipSilenceCheckbox.setText(getString(R.string.player_skip_silence_show, feed.getTitle()));
        skipSilenceCheckbox.setChecked(PlaybackSpeedUtils.getCurrentSkipSilencePreference(media)
                == FeedPreferences.SkipSilence.AGGRESSIVE);
        skipSilenceCheckbox.setVisibility(View.VISIBLE);
        final Feed shown = feed;
        skipSilenceCheckbox.setOnCheckedChangeListener((buttonView, isChecked) -> {
            FeedPreferences.SkipSilence chosen = isChecked
                    ? FeedPreferences.SkipSilence.AGGRESSIVE : FeedPreferences.SkipSilence.OFF;
            shown.getPreferences().setFeedSkipSilence(chosen);
            long feedId = shown.getId();
            Schedulers.io().scheduleDirect(() -> {
                Feed fresh = DBReader.getFeed(feedId, false, 0, 0);
                FeedPreferences preferences = fresh != null && fresh.getPreferences() != null
                        ? fresh.getPreferences() : shown.getPreferences();
                preferences.setFeedSkipSilence(chosen);
                DBWriter.setFeedPreferences(preferences);
                EventBus.getDefault().post(new SpeedPresetChangedEvent(preferences.getFeedPlaybackSpeed(),
                        feedId, chosen));
            });
        });
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.speed_select_dialog, null); // 1.0.21: the sheet's (world's) colours
        speedSeekBar = root.findViewById(R.id.speed_seek_bar);
        speedSeekBar.setProgressChangedListener(multiplier -> {
            UserPreferences.setPlaybackSpeed(multiplier);
            PlaybackController.bindToMedia3Service(getContext(),
                    controller -> controller.setPlaybackSpeed(multiplier));
        });
        RecyclerView selectedSpeedsGrid = root.findViewById(R.id.selected_speeds_grid);
        selectedSpeedsGrid.setLayoutManager(new GridLayoutManager(getContext(), 3));
        selectedSpeedsGrid.addItemDecoration(new ItemOffsetDecoration(getContext(), 4));
        adapter = new SpeedSelectionAdapter();
        adapter.setHasStableIds(true);
        selectedSpeedsGrid.setAdapter(adapter);

        addCurrentSpeedChip = root.findViewById(R.id.add_current_speed_chip);
        addCurrentSpeedChip.setCloseIconVisible(true);
        addCurrentSpeedChip.setCloseIconResource(R.drawable.ic_add);
        addCurrentSpeedChip.setOnCloseIconClickListener(v -> addCurrentSpeed());
        addCurrentSpeedChip.setCloseIconContentDescription(getString(R.string.add_preset));
        addCurrentSpeedChip.setOnClickListener(v -> addCurrentSpeed());

        skipSilenceCheckbox = root.findViewById(R.id.skipSilence);
        skipSilenceCheckbox.setVisibility(View.GONE);
        return root;
    }

    private void addCurrentSpeed() {
        float newSpeed = speedSeekBar.getCurrentSpeed();
        if (selectedSpeeds.contains(newSpeed)) {
            MessageBar.make(addCurrentSpeedChip,
                    getString(R.string.preset_already_exists, newSpeed), Snackbar.LENGTH_LONG).show();
        } else {
            selectedSpeeds.add(newSpeed);
            Collections.sort(selectedSpeeds);
            UserPreferences.setPlaybackSpeedArray(selectedSpeeds);
            adapter.notifyDataSetChanged();
        }
    }

    public class SpeedSelectionAdapter extends RecyclerView.Adapter<SpeedSelectionAdapter.ViewHolder> {

        @Override
        @NonNull
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Chip chip = new Chip(parent.getContext()); // 1.0.21: the sheet's colours
            chip.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
            return new ViewHolder(chip);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            float speed = selectedSpeeds.get(position);

            holder.chip.setText(String.format(Locale.getDefault(), "%1$.2f", speed));
            if (pendingDeleteSpeed == speed) {
                holder.chip.setChipBackgroundColor(ColorStateList.valueOf(
                        ThemeUtils.getColorFromAttr(holder.chip.getContext(), R.attr.icon_red)));
                holder.chip.setTextColor(0xffffffff);
                holder.chip.setChipIconResource(R.drawable.ic_delete);
                holder.chip.setChipIconTintResource(R.color.white);
            } else {
                holder.chip.setChipBackgroundColor(null);
                holder.chip.setChipIcon(null);
                holder.chip.setTextColor(ThemeUtils.getColorFromAttr(
                        holder.chip.getContext(), android.R.attr.textColorPrimary));
            }
            holder.chip.setOnLongClickListener(v -> {
                if (pendingDeleteSpeed == speed) {
                    pendingDeleteSpeed = -1;
                } else {
                    pendingDeleteSpeed = speed;
                }
                notifyDataSetChanged();
                return true;
            });
            holder.chip.setOnClickListener(v -> {
                if (pendingDeleteSpeed == speed) {
                    selectedSpeeds.remove(speed);
                    UserPreferences.setPlaybackSpeedArray(selectedSpeeds);
                    pendingDeleteSpeed = -1;
                    notifyDataSetChanged();
                    return;
                }
                UserPreferences.setPlaybackSpeed(speed);
                PlaybackController.bindToMedia3Service(getContext(),
                        controller -> controller.setPlaybackSpeed(speed));
                new Handler(Looper.getMainLooper()).postDelayed(() -> dismiss(), 200);
            });
        }

        @Override
        public int getItemCount() {
            return selectedSpeeds.size();
        }

        @Override
        public long getItemId(int position) {
            return selectedSpeeds.get(position).hashCode();
        }

        public class ViewHolder extends RecyclerView.ViewHolder {
            Chip chip;

            ViewHolder(Chip itemView) {
                super(itemView);
                chip = itemView;
            }
        }
    }
}
