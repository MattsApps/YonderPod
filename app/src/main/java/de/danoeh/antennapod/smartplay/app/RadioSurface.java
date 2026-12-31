package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.util.Log;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.playback.base.LiveBehind;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.playback.service.PlaybackServiceStarter;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.NextUpPreferences;
import de.danoeh.antennapod.storage.preferences.RadioPreferences;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public class RadioSurface extends WorldSurface {
    private static final String TAG = "RadioSurface";
    private static final int READY = 3;

    private static final class State {
        FeedItem station;
        String country = "";
        String shortName = "";
        FeedItem recording;
        final List<FeedItem> ready = new ArrayList<>();
        final List<Waiting> waiting = new ArrayList<>();
    }

    private static final class Waiting {
        long pendingId;
        String name;
        String note;
    }

    @Override
    protected int world() {
        return RADIO;
    }

    @Override
    protected int layout() {
        return R.layout.world_radio;
    }

    @Override
    protected void load() {
        Context app = requireContext().getApplicationContext();
        boolean first = isFirstLoad();
        disposables.add(Observable.<Runnable>create(emitter -> {
            State state = new State();
            state.station = Radio.lastStation(app);
            if (state.station != null) {
                RadioPreferences.Station details = RadioPreferences.get(state.station.getId());
                state.country = RadioBrowser.countryName(details.country, details.countryCode);
                state.shortName = Radio.shortName(app, state.station);
            }
            FeedMedia last = DBReader.getFeedMedia(NextUpPreferences.getRadioLast());
            if (last != null && !last.isLiveRadio()) {
                FeedItem item = DBReader.getFeedItem(last.getItemId());
                if (item != null && !item.isPlayed() && item.getMedia() != null && item.getFeed() != null
                        && Recordings.isRecordingsFeed(item.getFeed())) {
                    // 1.0.5: the last thing played from Radio was a recording, so the circle offers it.
                    state.recording = item;
                }
            }
            if (first) {
                // 1.0.30: the circle first; recording statuses and the ready list follow.
                emitter.onNext(() -> show(state, false));
            }
            RecordingGaps.warm(app);
            for (RecordingStore.Show show : RecordingStore.getInstance(app).getShows()) {
                for (RecordingStore.Pending pending : Recordings.waitingFor(app, show.id)) {
                    Waiting waiting = new Waiting();
                    waiting.pendingId = pending.id;
                    waiting.name = show.name;
                    waiting.note = Recordings.heldLine(app, show, pending);
                    state.waiting.add(waiting);
                }
                Feed feed = DBReader.getFeed(show.feedId, false, 0, 0);
                if (feed != null) {
                    state.ready.addAll(DBReader.getFeedItemList(feed, new FeedItemFilter(FeedItemFilter.UNPLAYED),
                            SortOrder.DATE_NEW_OLD, 0, READY));
                }
            }
            Collections.sort(state.ready, (a, b) -> Long.compare(time(b), time(a)));
            while (state.ready.size() > READY) {
                state.ready.remove(state.ready.size() - 1);
            }
            emitter.onNext(() -> show(state, true));
            emitter.onComplete();
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(Runnable::run, error -> {
                    Log.e(TAG, Log.getStackTraceString(error));
                    loadFailed();
                }));
    }

    @Nullable
    private static String localFile(FeedItem item) {
        return item.getMedia() != null ? item.getMedia().getLocalFileUrl() : null;
    }

    private static long time(FeedItem item) {
        return item.getPubDate() != null ? item.getPubDate().getTime() : 0;
    }

    private void show(State state, boolean complete) {
        if (root == null || (!complete && !isFirstLoad())) {
            return;
        }
        TextView subtitle = root.findViewById(R.id.worldShow);
        TextView title = root.findViewById(R.id.worldTitle);
        TextView hint = root.findViewById(R.id.worldHint);
        View live = root.findViewById(R.id.worldLive);
        FeedItem station = state.station;
        if (state.recording != null) {
            showRecording(state.recording, subtitle, title, hint, live, complete);
        } else if (station == null) {
            subtitle.setVisibility(View.GONE);
            live.setVisibility(View.INVISIBLE);
            showLivePause(false);
            title.setText(R.string.world_radio_empty);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44);
            hint.setText(R.string.world_radio_empty_hint);
            hint.setVisibility(View.VISIBLE);
            offer(null);
            showPlaying(false);
            circleReady(this::openTend);
        } else {
            String name = station.getTitle() != null ? station.getTitle() : "";
            subtitle.setText(state.country.isEmpty() ? name : getString(R.string.detail_joined, name,
                    state.country));
            subtitle.setVisibility(View.VISIBLE);
            title.setText(state.shortName);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, state.shortName.length() > 12 ? 40 : 56);
            hint.setVisibility(View.GONE);
            FeedMedia media = station.getMedia();
            boolean behind = LiveBehind.isActive() && isCurrent(media);
            live.setVisibility(behind ? View.GONE : View.VISIBLE);
            showLivePause(behind);
            offer(behind ? null : media);
            showPlaying(behind ? !LiveBehind.isPaused() : isPlaying(media));
            circleReady(() -> {
                if (LiveBehind.isActive() && isCurrent(media)) {
                    // Paused or behind live: play carries on from the buffer, pause pauses it.
                    if (LiveBehind.isPaused()) {
                        showStarting();
                        PlaybackController.bindToMedia3Service(requireContext(), controller -> controller.play());
                    } else {
                        pause();
                    }
                } else if (isPlaying(media)) {
                    pause();
                } else {
                    if (media != null) {
                        showStarting();
                    }
                    RadioFragment.play(requireContext(), station);
                }
            });
            View.OnClickListener open = v -> {
                if (isCurrent(media)) {
                    openPlayer();
                }
            };
            title.setOnClickListener(open);
            subtitle.setOnClickListener(open);
        }
        if (!complete) {
            return;
        }
        LinearLayout list = root.findViewById(R.id.worldReadyList);
        list.removeAllViews();
        root.findViewById(R.id.worldReady).setVisibility(state.ready.isEmpty() && state.waiting.isEmpty()
                ? View.GONE : View.VISIBLE);
        LayoutInflater inflater = LayoutInflater.from(root.getContext());
        Context app = requireContext().getApplicationContext();
        for (Waiting waiting : state.waiting) {
            View row = inflater.inflate(R.layout.world_ready_row, list, false);
            ((TextView) row.findViewById(R.id.readyTitle)).setText(waiting.name);
            TextView note = row.findViewById(R.id.readyNote);
            note.setText(waiting.note);
            note.setVisibility(View.VISIBLE);
            TextView when = row.findViewById(R.id.readyWhen);
            when.setText(R.string.recording_listen_now);
            row.setOnClickListener(v -> listenNow(app, waiting.pendingId));
            list.addView(row);
        }
        for (FeedItem item : state.ready) {
            View row = inflater.inflate(R.layout.world_ready_row, list, false);
            ((TextView) row.findViewById(R.id.readyTitle))
                    .setText(item.getFeed() != null ? item.getFeed().getTitle() : item.getTitle());
            // 1.0.16: each ready recording's status beside it ("complete"), in place of the day it was recorded;
            // nothing for one made before 1.0.15.
            String status = RecordingGaps.status(app, localFile(item));
            TextView when = row.findViewById(R.id.readyWhen);
            when.setText(status);
            when.setVisibility(status != null ? View.VISIBLE : View.GONE);
            row.setOnClickListener(v -> {
                if (item.getMedia() != null) {
                    NextUpPreferences.startWorld(item.getMedia().getId(), NextUpPreferences.WORLD_RADIO);
                    new PlaybackServiceStarter(requireContext(), item.getMedia()).callEvenIfRunning(true).start();
                }
            });
            list.addView(row);
        }
        loaded();
    }

    private void showRecording(FeedItem item, TextView subtitle, TextView title, TextView hint, View live,
                               boolean complete) {
        FeedMedia media = item.getMedia();
        // 1.0.16: the recording's status on the line above its name ("2 mins missed"), in place of the day it
        // was recorded; nothing for one made before 1.0.15.
        String status = complete || RecordingGaps.isWarm()
                ? RecordingGaps.status(requireContext(), localFile(item)) : null;
        subtitle.setText(status);
        subtitle.setVisibility(status != null ? View.VISIBLE : View.GONE);
        String name = item.getFeed().getTitle() != null ? item.getFeed().getTitle() : "";
        title.setText(name);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, name.length() > 12 ? 40 : 56);
        hint.setVisibility(View.GONE);
        live.setVisibility(View.INVISIBLE);
        showLivePause(false);
        offer(media);
        showPlaying(isPlaying(media));
        circleReady(() -> {
            if (isPlaying(media)) {
                pause();
            } else {
                showStarting();
                NextUpPreferences.startWorld(media.getId(), NextUpPreferences.WORLD_RADIO);
                new PlaybackServiceStarter(requireContext(), media).callEvenIfRunning(true).start();
            }
        });
        View.OnClickListener open = v -> {
            if (isCurrent(media)) {
                openPlayer();
            }
        };
        title.setOnClickListener(open);
        subtitle.setOnClickListener(open);
    }

    /** Live pause's stack beside the play circle (placed by LivePauseFit): live, how far behind, stop. */
    private void showLivePause(boolean behind) {
        View stack = root.findViewById(R.id.worldLivePause);
        stack.setVisibility(behind ? View.VISIBLE : View.GONE);
        if (!behind) {
            return;
        }
        root.findViewById(R.id.worldLivePaused).setVisibility(LiveBehind.isPaused() ? View.VISIBLE : View.GONE);
        ((TextView) root.findViewById(R.id.worldLiveBehind)).setText(
                getString(R.string.live_pause_minutes_behind, LiveBehind.minutes()));
        root.findViewById(R.id.worldLiveCircle).setOnClickListener(v ->
                PlaybackController.bindToMedia3Service(requireContext(), controller -> controller.seekToNext()));
        root.findViewById(R.id.worldLiveStop).setOnClickListener(v ->
                PlaybackController.bindToMedia3Service(requireContext(), controller -> controller.stop()));
        stack.requestLayout();
    }

    public static void listenNow(Context app, long pendingId) {
        Disposable ignored = Single.fromCallable(() -> {
            FeedItem item = Recordings.releaseNow(app, pendingId);
            if (item == null || item.getMedia() == null) {
                throw new IllegalStateException("Recording missing");
            }
            return item;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(item -> {
                    NextUpPreferences.startWorld(item.getMedia().getId(), NextUpPreferences.WORLD_RADIO);
                    new PlaybackServiceStarter(app, item.getMedia()).callEvenIfRunning(true).start();
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }
}
