package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.playback.base.MediaItemAdapter;
import de.danoeh.antennapod.playback.base.RadioStarts;
import de.danoeh.antennapod.storage.preferences.RadioPreferences;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;

public class RadioSearchFragment extends FindFragment {
    private static final String TAG = "RadioSearch";
    private static final String COUNTRY = "country:";
    private static final String TAG_PREFIX = "tag:";
    private static final String ARG_MOVE_SHOW = "moveShow";
    /** 1.0.15: the list appears when the rewind checks finish, or after this at most. */
    private static final long CHECK_LIMIT_MILLIS = 3000;
    private static final ExecutorService CHECKS = Executors.newFixedThreadPool(8, runnable -> {
        Thread thread = new Thread(runnable, "RadioSearchCheck");
        thread.setDaemon(true);
        return thread;
    });

    /**
     * 1.0.15: "other streams may be available" on a live show's page: a station search with the station's
     * name typed in. Picking a result follows it as a new station in the usual way and moves the show to it.
     */
    public static RadioSearchFragment toMoveShow(String stationName, long showId) {
        RadioSearchFragment fragment = new RadioSearchFragment();
        Bundle args = new Bundle();
        args.putString(ARG_QUERY, stationName);
        args.putLong(ARG_MOVE_SHOW, showId);
        fragment.setArguments(args);
        return fragment;
    }

    private long moveShowId() {
        return getArguments() != null ? getArguments().getLong(ARG_MOVE_SHOW, -1) : -1;
    }

    @Override
    protected int world() {
        return R.string.world_radio;
    }

    @Override
    protected int hint() {
        return R.string.radio_search_hint;
    }

    @Override
    protected boolean openOnSecondTab() {
        return false; // "near me" and the others are a tap away (Matt, 4 Dec)
    }

    @Override
    protected int[] tabLabels() {
        return new int[] {R.string.find_results, R.string.find_near_me, R.string.find_countries,
            R.string.find_genres};
    }

    @Override
    protected int actionLabel() {
        return R.string.find_add;
    }

    @Override
    protected int doneLabel() {
        return R.string.find_added;
    }

    @Override
    protected int footer() {
        return R.string.find_paste_stream;
    }

    @Override
    protected boolean footerIsLink() {
        return true;
    }

    @Override
    protected void onFooter() {
        RadioFragment.showAddLink(requireContext(), () -> { });
    }

    @Override
    protected List<Result> fetch(int tab, String query) throws Exception {
        Context app = requireContext().getApplicationContext();
        List<Result> results = new ArrayList<>();
        if (tab == 2) {
            for (RadioBrowser.Country country : RadioBrowser.countries()) {
                Result result = new Result();
                result.title = country.name;
                result.meta = String.valueOf(country.stations);
                result.choice = true;
                result.choiceQuery = COUNTRY + country.code;
                results.add(result);
            }
            return results;
        }
        if (tab == 3) {
            for (String genre : app.getResources().getStringArray(R.array.find_radio_genres)) {
                Result result = new Result();
                result.title = genre;
                result.choice = true;
                result.choiceQuery = TAG_PREFIX + genre.toLowerCase(Locale.ROOT);
                results.add(result);
            }
            return results;
        }
        List<RadioBrowser.Station> stations;
        if (tab == 1) {
            stations = RadioBrowser.byCountry(Locale.getDefault().getCountry());
        } else if (query.startsWith(COUNTRY)) {
            stations = RadioBrowser.byCountry(query.substring(COUNTRY.length()));
        } else if (query.startsWith(TAG_PREFIX)) {
            stations = RadioBrowser.byTag(query.substring(TAG_PREFIX.length()));
        } else {
            stations = RadioBrowser.search(query);
        }
        Set<String> added = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (FeedItem station : Radio.stations(app)) {
            if (station.getMedia() != null) {
                added.add(station.getMedia().getDownloadUrl());
            }
            names.add(station.getTitle());
        }
        for (RadioBrowser.Station station : stations) {
            Result result = new Result();
            result.title = station.name;
            List<String> meta = new ArrayList<>();
            if (!station.country.isEmpty()) {
                meta.add(station.country);
            }
            String quality = RadioFragment.quality(app, station.codec, station.bitrate);
            if (!quality.isEmpty()) {
                meta.add(quality);
            }
            result.meta = TextUtils.join(getString(R.string.detail_separator), meta);
            result.artUrl = station.logoUrl;
            result.payload = station;
            result.done = added.contains(station.streamUrl) || names.contains(station.name);
            results.add(result);
        }
        return bestForRecordingFirst(app, results);
    }

    /**
     * 1.0.15: only results that stream in chunks (HLS) are checked for rewind: a quick look at the playlist,
     * no audio, sent with the plain Yonder User-Agent and no listener tag (these threads never set one), the
     * same way recording checks a station (Recorder.rewindCandidates, so a ".norewind" address or a stream
     * inside a master playlist counts). Results that can rewind are labelled "best for recording" and come
     * first, otherwise in the directory's order. Checks still running after 3 seconds are dropped: those
     * results get no label, and the list never changes once it's shown.
     */
    private List<Result> bestForRecordingFirst(Context app, List<Result> results) {
        List<Result> chunked = new ArrayList<>();
        for (Result result : results) {
            RadioBrowser.Station station = (RadioBrowser.Station) result.payload;
            if (station != null && (station.hls
                    || station.streamUrl.toLowerCase(Locale.ROOT).contains(".m3u8"))) {
                chunked.add(result);
            }
        }
        if (chunked.isEmpty()) {
            return results;
        }
        showChecking();
        List<Future<Boolean>> checks = new ArrayList<>();
        for (Result result : chunked) {
            String url = ((RadioBrowser.Station) result.payload).streamUrl;
            checks.add(CHECKS.submit(() -> canRewind(url)));
        }
        long deadline = System.currentTimeMillis() + CHECK_LIMIT_MILLIS;
        Set<Result> rewinds = new HashSet<>();
        for (int i = 0; i < checks.size(); i++) {
            Future<Boolean> check = checks.get(i);
            try {
                long left = deadline - System.currentTimeMillis();
                Boolean rewind = left > 0 ? check.get(left, TimeUnit.MILLISECONDS)
                        : check.isDone() ? check.get() : null;
                if (Boolean.TRUE.equals(rewind)) {
                    rewinds.add(chunked.get(i));
                }
            } catch (Exception e) {
                // not checked in time, or the check failed: no label
            }
        }
        for (Future<Boolean> check : checks) {
            check.cancel(true);
        }
        Log.d(TAG, "Checked " + chunked.size() + " chunked results, " + rewinds.size() + " can rewind");
        List<Result> ordered = new ArrayList<>();
        for (Result result : results) {
            if (rewinds.contains(result)) {
                String label = app.getString(R.string.radio_best_for_recording);
                result.meta = TextUtils.isEmpty(result.meta) ? label
                        : label + app.getString(R.string.detail_separator) + result.meta;
                ordered.add(result);
            }
        }
        for (Result result : results) {
            if (!rewinds.contains(result)) {
                ordered.add(result);
            }
        }
        return ordered;
    }

    private static boolean canRewind(String url) {
        String[] chosen = {url};
        de.danoeh.antennapod.smartplay.radio.RewindWindow window = Recorder.bestWindow(
                Recorder.rewindCandidates(url, Integer.MAX_VALUE), chosen);
        return window != null && window.getKind() == de.danoeh.antennapod.smartplay.radio.RewindWindow.Kind.REWIND;
    }

    @Override
    protected void act(Result result, Runnable onDone) {
        add((RadioBrowser.Station) result.payload, onDone, false);
    }

    @Override
    protected void open(Result result) {
        RadioBrowser.Station station = (RadioBrowser.Station) result.payload;
        add(station, () -> {
            result.done = true;
        }, moveShowId() < 0);
    }

    private void add(RadioBrowser.Station found, Runnable onDone, boolean play) {
        Context app = requireContext().getApplicationContext();
        Toast.makeText(app, getString(R.string.radio_adding, found.name), Toast.LENGTH_SHORT).show();
        long moveShow = moveShowId();
        String[] moved = {null};
        disposables.add(Single.fromCallable(() -> {
            String mimeType = found.hls ? MediaItemAdapter.MIME_HLS : null;
            String streamUrl = found.streamUrl;
            try {
                StreamCheck.Result check = StreamCheck.check(found.streamUrl);
                streamUrl = check.streamUrl;
                mimeType = check.mimeType;
            } catch (Exception e) {
                Log.d(TAG, "Could not check " + found.streamUrl);
            }
            RadioBrowser.countClick(found.id);
            FeedItem station = Radio.add(app, found.name, streamUrl, mimeType, found.homepage, found.logoUrl,
                    new RadioPreferences.Station(found.country, found.countryCode, found.codec, found.bitrate,
                            found.id, RadioPreferences.Quality.STANDARD));
            if (moveShow >= 0 && Recordings.moveShow(app, moveShow, station)) {
                RecordingStore.Show show = RecordingStore.getInstance(app).getShow(moveShow);
                moved[0] = app.getString(R.string.show_moved_to_station, show != null ? show.name : "",
                        station.getTitle());
            }
            return station;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(station -> {
                    onDone.run();
                    if (moved[0] != null) {
                        Toast.makeText(app, moved[0], Toast.LENGTH_LONG).show();
                        if (isAdded()) {
                            getParentFragmentManager().popBackStack();
                        }
                        return;
                    }
                    if (play) {
                        RadioStarts.tap("station search");
                        RadioFragment.play(app, station);
                    }
                }, error -> {
                    Log.e(TAG, Log.getStackTraceString(error));
                    Toast.makeText(app, R.string.radio_link_failed, Toast.LENGTH_LONG).show();
                }));
    }
}
