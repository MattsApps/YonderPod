package de.danoeh.antennapod.smartplay.app;

import android.app.Notification;
import android.content.Context;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.work.ForegroundInfo;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.io.File;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.smartplay.radio.RecordingRules;
import de.danoeh.antennapod.smartplay.radio.ShowTimes;
import de.danoeh.antennapod.ui.notifications.NotificationUtils;

public class RecordingBurstWorker extends Worker {
    private static final String TAG = "RecordingBurst";
    private static final long GIVE_UP_AFTER_END = 30 * 60_000L;
    private static final int MAX_ATTEMPTS = 6;
    /** The locks' safety-net timeout for a quick download (plus 5 minutes): it normally takes a minute or two. */
    private static final long QUICK_LOCK_MILLIS = 25 * 60_000L;
    /**
     * 1.0.15 fix: the airings being downloaded right now (show id and airing start). The catch-up at start
     * (tryNow) and the scheduled download are separate pieces of work, so both could start for one airing and
     * write into the same file; the second one now steps aside.
     */
    private static final java.util.Set<String> RUNNING = new java.util.HashSet<>();

    /** 1.0.21: true while a quick download of any airing of the show is running in this process. */
    static boolean isRunning(long showId) {
        String prefix = showId + ":";
        synchronized (RUNNING) {
            for (String key : RUNNING) {
                if (key.startsWith(prefix)) {
                    return true;
                }
            }
        }
        return false;
    }

    public RecordingBurstWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        long showId = getInputData().getLong(Recordings.KEY_SHOW, -1);
        RecordingStore.Show show = RecordingStore.getInstance(context).getShow(showId);
        if (show == null) {
            return Result.success();
        }
        if (Recordings.isLeftOver(show)) {
            Recordings.forget(context, show);
            return Result.success();
        }
        if (show.stopped) {
            return Result.success();
        }
        ShowTimes.Airing airing = new ShowTimes.Airing(getInputData().getLong(Recordings.KEY_START, 0),
                getInputData().getLong(Recordings.KEY_END, 0));
        File part = Recorder.partFile(Recordings.folder(context, show), Recordings.fileName(show, airing));
        if (show.lastSavedAiring >= airing.getStart()) {
            // Already saved (by the other download, or before a retry): saving it again would replace the
            // recording with itself.
            Recorder.note(part, "Burst: show " + show.id + " airing already saved, nothing to do");
            return Result.success();
        }
        String key = show.id + ":" + airing.getStart();
        synchronized (RUNNING) {
            if (!RUNNING.add(key)) {
                // 1.0.21: checked again later rather than given up, in case that download doesn't finish.
                Recorder.note(part, "Burst: show " + show.id + " airing already downloading, checking again later");
                return Result.retry();
            }
        }
        try {
            return download(context, show, airing, part);
        } finally {
            synchronized (RUNNING) {
                RUNNING.remove(key);
            }
        }
    }

    private Result download(Context context, RecordingStore.Show show, ShowTimes.Airing airing, File part) {
        long showId = show.id;
        try {
            setForegroundAsync(foregroundInfo(context, show));
        } catch (Exception e) {
            Log.d(TAG, "Could not run in the foreground: " + e.getMessage());
        }
        RecordingLocks locks = null;
        Recorder.Stats stats = new Recorder.Stats();
        try {
            Recorder.Saved saved;
            RecordingRecovery.begin(context, part, show.id, airing, 0, 0, false);
            // 1.0.15: a quick save gets the whole airing or nothing, so it misses nothing: "missed: none".
            RecordingGaps.begin(context, part, airing.getStart(), airing.getEnd());
            RecordingHttp.begin(Recordings.userAgent(context, show));
            locks = RecordingLocks.acquire(context, RecordingLocks.QUICK, part, QUICK_LOCK_MILLIS);
            try {
                saved = Recorder.burst(show.sourceUrl, Recordings.maxBitrate(show), airing, part, stats);
            } finally {
                locks.release();
                RecordingHttp.end();
            }
            // A quick save holds the whole airing plus padding, whenever it finished saving.
            Recordings.saved(context, show, saved, airing, System.currentTimeMillis(),
                    airing.getEnd() + RecordingRules.LIVE_PADDING_MILLIS);
        } catch (Recorder.NotYetException e) {
            if (System.currentTimeMillis() < airing.getEnd() + GIVE_UP_AFTER_END) {
                return Result.retry();
            }
            Recordings.missed(context, show, airing, R.string.recording_missed_window, true);
        } catch (Recorder.GoneException e) {
            Recordings.missed(context, show, airing, R.string.recording_missed_window, true);
        } catch (Recorder.UnsupportedException e) {
            Log.d(TAG, "Quick saving isn't possible: " + e.getMessage());
            show.method = RecordingRules.Method.LIVE.name();
            RecordingStore.getInstance(context).setMethod(show.id, show.method);
            Recordings.quickUnsupported(context, show);
            Recordings.missed(context, show, airing, R.string.recording_missed_unsupported, false);
        } catch (Exception e) {
            Log.e(TAG, "Quick save failed", e);
            Recorder.note(part, "Burst: show " + showId + " not saved (" + e.getClass().getSimpleName() + ": "
                    + e.getMessage() + ")");
            if (getRunAttemptCount() < MAX_ATTEMPTS
                    && RecordingRules.stillInWindow(airing, show.rewindSeconds, System.currentTimeMillis())) {
                return Result.retry();
            }
            Recordings.missed(context, show, airing, R.string.recording_missed_connection, true);
        } finally {
            if (locks != null) {
                locks.release();
                Recorder.note(part, "Summary: method quick, from " + stats.recordedFrom.replaceAll("\\?.*", "")
                        + ", segments " + stats.segments + ", missed 0, retried 0, wake lock "
                        + RecordingLocks.duration(locks.heldMillis()));
            }
            RecordingGaps.end();
            RecordingRecovery.end(context, part);
        }
        // No longer running, so scheduling the next airing below isn't skipped as "downloading" (1.0.21).
        synchronized (RUNNING) {
            RUNNING.remove(showId + ":" + airing.getStart());
        }
        RecordingStore.Show latest = RecordingStore.getInstance(context).getShow(showId);
        if (latest != null) {
            Recordings.scheduleAfter(context, latest, airing.getEnd());
        }
        return Result.success();
    }

    static ForegroundInfo foregroundInfo(Context context, RecordingStore.Show show) {
        Notification notification = new NotificationCompat.Builder(context, NotificationUtils.CHANNEL_ID_DOWNLOADING)
                .setContentTitle(context.getString(R.string.recording_saving, show.name))
                .setSmallIcon(R.drawable.ic_notification_sync)
                .setOngoing(true)
                .setSilent(true)
                .build();
        int id = (int) (2000 + show.id);
        if (Build.VERSION.SDK_INT >= 29) {
            return new ForegroundInfo(id, notification, Build.VERSION.SDK_INT >= 34
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        }
        return new ForegroundInfo(id, notification);
    }
}
