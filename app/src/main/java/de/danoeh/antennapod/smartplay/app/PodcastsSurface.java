package de.danoeh.antennapod.smartplay.app;

import android.content.Context;

import androidx.annotation.Nullable;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.playback.service.NextUpRule;
import de.danoeh.antennapod.storage.preferences.NextUpPreferences;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.event.playback.PlaybackPositionEvent;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.playback.MediaType;
import de.danoeh.antennapod.model.playback.Playable;
import de.danoeh.antennapod.playback.service.PlaybackServiceStarter;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import de.danoeh.antennapod.ui.appstartintent.VideoPlayerActivityStarter;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public class PodcastsSurface extends WorldSurface {
    private static final String TAG = "PodcastsSurface";

    private FeedMedia shown;
    /**
     * 1.0.11: the load in flight. A new load cancels it, so the newest one always wins: starting an episode
     * posts two status changes close together (playing, then the new episode), and the earlier read (still the
     * old episode) could finish last and leave the screen showing the old one.
     */
    @Nullable
    private Disposable loading;

    private static final class State {
        FeedMedia media;
        FeedItem next;
        String smartPlay = "";
        String nothingNew;
        /** Play starts the podcast smart play rather than the episode shown (it's finished). */
        boolean playPlaylist;
        /** 1.0.21 fix: found off the main thread, for the "then" link (it read the database on tap). */
        long podcastsId = -1;
    }

    @Override
    protected int world() {
        return PODCASTS;
    }

    @Override
    protected int layout() {
        return R.layout.world_podcasts;
    }

    @Override
    protected void load() {
        Context app = requireContext().getApplicationContext();
        if (loading != null) {
            disposables.remove(loading); // also cancels it
        }
        boolean firstLoad = isFirstLoad();
        loading = Observable.<Runnable>create(emitter -> {
            State state = new State();
            Set<Long> books = WorldOf.filesBooks(app);
            FeedMedia current = DBReader.getFeedMedia(PlaybackPreferences.getCurrentlyPlayingFeedMediaId());
            SmartPlayQueueManager manager = SmartPlayQueueManager.getInstance();
            // 1.0.5: while another world's Smart Play is highlighted, the playlist isn't Podcasts'.
            state.podcastsId = manager != null ? manager.podcastsId() : -1;
            boolean podcastsActive = manager == null || manager.getActiveId() == state.podcastsId;
            List<FeedItem> queue = podcastsActive ? null : new ArrayList<>();
            FeedMedia last = isPodcast(current, books) ? current : WorldOf.lastPodcast(books);
            FeedMedia latest;
            if (last != null) {
                // 1.0.2: the last podcast played, resumed, even while another world plays.
                state.media = last;
            } else if (!podcastsActive && (latest = WorldOf.lastPodcastPlayed(books)) != null) {
                // 1.0.10: another world's smart play (a book's) is highlighted, so Podcasts can't see its own
                // playlist. Show the podcast played most recently; play starts the podcast smart play.
                state.media = latest;
                state.playPlaylist = true;
            } else {
                // Nothing loaded: show what play would play, by the same rule every route uses.
                List<FeedItem> podcasts = new ArrayList<>();
                if (queue == null) {
                    queue = DBReader.getQueue();
                }
                for (FeedItem item : queue) {
                    if (isPodcast(item.getMedia(), books)) {
                        podcasts.add(item);
                    }
                }
                FeedItem first = NextUpRule.firstInPlaylist(podcasts);
                state.media = first != null ? first.getMedia() : null;
                state.nothingNew = first == null ? NextUpPreferences.getNothingNew() : null;
            }
            state.smartPlay = manager != null ? manager.podcastsName() : "";
            if (firstLoad) {
                // 1.0.30: the circle first; the "then" line and recording statuses follow.
                emitter.onNext(() -> show(state, false));
            }
            RecordingGaps.warm(app);
            if (queue == null) {
                queue = DBReader.getQueue();
            }
            long shownItem = state.media != null ? state.media.getItemId() : -1;
            boolean passed = shownItem < 0;
            for (FeedItem item : queue) {
                if (passed && item.getId() != shownItem && item.getMedia() != null) {
                    state.next = item;
                    break;
                }
                if (item.getId() == shownItem) {
                    passed = true;
                }
            }
            if (state.next == null) {
                for (FeedItem item : queue) {
                    if (item.getId() != shownItem && item.getMedia() != null) {
                        state.next = item;
                        break;
                    }
                }
            }
            Log.d(TAG, "Shows " + (state.media != null ? state.media.getId() + " " + state.media.getEpisodeTitle()
                    : "nothing") + " (loaded " + (current != null ? current.getId() : -1) + ")");
            emitter.onNext(() -> show(state, true));
            emitter.onComplete();
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(Runnable::run, error -> {
                    Log.e(TAG, Log.getStackTraceString(error));
                    loadFailed();
                });
        disposables.add(loading);
    }

    private static boolean isPodcast(FeedMedia media, Set<Long> books) {
        return media != null && media.getItem() != null && WorldOf.of(media, books) == PODCASTS;
    }

    private void show(State state, boolean complete) {
        if (root == null || (!complete && !isFirstLoad())) {
            return;
        }
        shown = state.media;
        TextView from = root.findViewById(R.id.worldFrom);
        from.setText(state.smartPlay.isEmpty() ? "" : getString(R.string.world_from, state.smartPlay));
        TextView show = root.findViewById(R.id.worldShow);
        TextView title = root.findViewById(R.id.worldTitle);
        TextView hint = root.findViewById(R.id.worldHint);
        TextView next = root.findViewById(R.id.worldNext);
        View progressRow = root.findViewById(R.id.worldProgressRow);
        if (shown == null) {
            show.setVisibility(View.GONE);
            title.setText(R.string.world_podcasts_empty);
            hint.setText(R.string.world_podcasts_empty_hint);
            hint.setVisibility(View.VISIBLE);
            progressRow.setVisibility(View.INVISIBLE);
        } else {
            show.setVisibility(View.VISIBLE);
            // 1.0.16: a recording played from the podcast smart play shows its status (its title names the show).
            show.setText(complete || RecordingGaps.isWarm() ? RecordingGaps.statusOr(requireContext(),
                    shown.getFeedTitle(), shown.getLocalFileUrl()) : shown.getFeedTitle());
            String episode = shown.getEpisodeTitle();
            title.setText(episode);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, episode != null && episode.length() > 40 ? 34 : 44);
            hint.setVisibility(View.GONE);
            progressRow.setVisibility(View.VISIBLE);
            onPosition(new PlaybackPositionEvent(shown.getPosition(), shown.getDuration()));
        }
        next.setOnClickListener(v -> {
            if (!(getActivity() instanceof MainActivity)) {
                return;
            }
            // 1.0.10: as on Podcasts Tend, the playlist opened from Podcasts is the podcast smart play's, even
            // while another world's (hidden) smart play is still highlighted.
            SmartPlayQueueManager manager = SmartPlayQueueManager.getInstance();
            if (manager != null && manager.getActiveId() != state.podcastsId) {
                manager.returnToPodcasts();
                v.postDelayed(() -> {
                    if (getActivity() instanceof MainActivity) {
                        ((MainActivity) getActivity()).openPlaylist();
                    }
                }, 300);
                return;
            }
            ((MainActivity) getActivity()).openPlaylist();
        });
        if (!complete) {
            next.setVisibility(View.INVISIBLE);
        } else if (state.next != null && state.next.getFeed() != null) {
            next.setText(getString(R.string.world_then, RecordingGaps.withStatus(requireContext(),
                    state.next.getFeed().getDisplayTitle(),
                    state.next.getMedia() != null ? state.next.getMedia().getLocalFileUrl() : null)));
            next.setVisibility(View.VISIBLE);
        } else if (shown == null) {
            next.setText(R.string.moving_link);
            next.setVisibility(View.VISIBLE);
            next.setOnClickListener(v -> {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).hideWorlds();
                    ((MainActivity) getActivity()).loadChildFragment(new MovingFragment());
                }
            });
        } else {
            next.setVisibility(View.INVISIBLE);
        }
        offer(shown);
        showPlaying(isPlaying(shown));
        showVideoCircle(shown);
        FeedMedia media = shown;
        circleReady(() -> {
            if (media == null && state.nothingNew != null) {
                Toast.makeText(requireContext(), getString(R.string.next_up_nothing_new, state.nothingNew),
                        Toast.LENGTH_SHORT).show();
            }
            SmartPlayQueueManager manager = SmartPlayQueueManager.getInstance();
            if (media != null && isPlaying(media)) {
                pause();
            } else if (manager != null) {
                showStarting();
                manager.playPodcasts(state.playPlaylist ? null : media, this::clearStarting);
            } else if (media != null) {
                showStarting();
                new PlaybackServiceStarter(requireContext(), media).callEvenIfRunning(true).start();
            }
        });
        root.findViewById(R.id.worldDetails).setOnClickListener(v -> {
            if (isCurrent(media)) {
                openPlayer();
            }
        });
        if (complete) {
            loaded();
        }
    }

    /**
     * 1.0.11: the video circle shows only while the loaded podcast episode is a video. Tapping it opens the video
     * screen for that episode without pausing: it only attaches the picture.
     */
    private void showVideoCircle(FeedMedia media) {
        View video = root.findViewById(R.id.worldVideo);
        boolean show = media != null && isCurrent(media) && media.getMediaType() == MediaType.VIDEO;
        video.setVisibility(show ? View.VISIBLE : View.GONE);
        video.setOnClickListener(show ? v -> new VideoPlayerActivityStarter(requireContext()).start() : null);
    }

    @Override
    protected void onPosition(PlaybackPositionEvent event) {
        if (root == null || shown == null) {
            return;
        }
        boolean current = isCurrent(shown);
        int position = current ? event.getPosition() : shown.getPosition();
        int duration = current ? event.getDuration() : shown.getDuration();
        if (position == Playable.INVALID_TIME || duration <= 0) {
            return;
        }
        ((WildInkBar) root.findViewById(R.id.worldProgress)).setProgress((float) position / duration);
        ((TextView) root.findViewById(R.id.worldTime)).setText(duration(duration - position));
    }
}
