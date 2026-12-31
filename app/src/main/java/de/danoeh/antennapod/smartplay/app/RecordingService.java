package de.danoeh.antennapod.smartplay.app;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.IBinder;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import org.apache.commons.io.FileUtils;
import org.greenrobot.eventbus.EventBus;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.smartplay.radio.RecordingRules;
import de.danoeh.antennapod.smartplay.radio.ShowTimes;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.ui.notifications.NotificationUtils;

public class RecordingService extends Service {
    private static final String TAG = "RecordingService";
    private static final int NOTIFICATION_ID = 1991;
    private static final String KEY_EXTRA_START = "extraStart";
    private static final String KEY_EXTRA_END = "extraEnd";
    /** extraStart for "work out what's still to record" (1.0.20: an alarm's try doesn't read the database). */
    private static final long PLAN = -1;

    private static final Map<Long, Control> CONTROLS = new ConcurrentHashMap<>();
    /** Shows this process has taken on, from the start command until they finish (1.0.20). */
    private static final Set<Long> STARTED = ConcurrentHashMap.newKeySet();

    /** Shows recording now, by id, with the name the notification shows. */
    private final Map<Long, String> recording = new LinkedHashMap<>();
    private volatile boolean destroyed = false;
    private volatile boolean cutShort = false;

    /** What a running live recording should do: when to stop, and whether to throw away what it has. */
    private static final class Control {
        final long start;
        /** The airing's end (it moves if the show's times are changed while it records). */
        volatile long end;
        volatile long stopAt;
        volatile boolean discard;
        /** The listener stopped it ("stop today's recording"), so it isn't called cut short. */
        volatile boolean stoppedByListener;
        volatile boolean extra;
        /** The wake lock and Wi-Fi lock held while this recording runs (1.0.14). */
        volatile RecordingLocks locks;
        /** What this recording has missed so far (1.0.15). */
        volatile RecordingGaps.Watch watch;

        Control(long start, long end, long stopAt) {
            this.start = start;
            this.end = end;
            this.stopAt = stopAt;
        }
    }

    /** True while this process is starting or recording the show (gone if Android killed Zennor). */
    static boolean isRunning(long showId) {
        return STARTED.contains(showId);
    }

    /** Start time of the airing this show is recording now, or -1 if it isn't recording. */
    static long recordingStart(long showId) {
        Control control = CONTROLS.get(showId);
        return control != null ? control.start : -1;
    }

    static boolean recordingExtra(long showId) {
        Control control = CONTROLS.get(showId);
        return control != null && control.extra;
    }

    /**
     * The running recording takes a new end. If that's still ahead it stops then (plus the usual padding);
     * if it has passed, it stops now and keeps what it has.
     */
    static void changeEnd(long showId, long newEnd) {
        Control control = CONTROLS.get(showId);
        if (control == null) {
            return;
        }
        long now = System.currentTimeMillis();
        control.end = newEnd;
        control.stopAt = newEnd <= now ? now : newEnd + RecordingRules.LIVE_PADDING_MILLIS;
        if (newEnd <= now) {
            control.stoppedByListener = true;
        }
        RecordingGaps.Watch watch = control.watch;
        if (watch != null && !control.extra) {
            watch.setShowEnd(newEnd);
        }
        RecordingLocks locks = control.locks;
        if (locks != null && control.stopAt > now) {
            locks.renew(control.stopAt - now);
        }
        Log.d(TAG, "Recording " + showId + " now ends at " + newEnd);
    }

    /**
     * Stops the running recording now and keeps what it has, saved as a normal recording. The airing's end
     * is left alone, so the next recording is scheduled from the next airing, not this one.
     */
    static void stopNow(long showId) {
        Control control = CONTROLS.get(showId);
        if (control != null) {
            control.stoppedByListener = true;
            control.stopAt = System.currentTimeMillis();
            Log.d(TAG, "Recording " + showId + " stopped; keeping what it has");
        }
    }

    /** Stops the running recording at once and deletes what it recorded. */
    static void discard(long showId) {
        Control control = CONTROLS.get(showId);
        if (control != null) {
            control.discard = true;
            Log.d(TAG, "Recording " + showId + " stopped and discarded");
        }
    }

    /** Records whatever of the airing start–end is still to record (worked out once in the foreground). */
    public static void startPlanned(Context context, long showId, @Nullable String name, long start, long end) {
        startExtra(context, showId, name, start, end, PLAN, 0);
    }

    /**
     * Records extraStart–extraEnd as the extra part of the airing start–end (a show lengthened after its
     * recording finished). extraStart 0 records the airing itself. A refused start is logged and noted
     * (1.0.20, never quietly); the show's next alarm tries again.
     */
    static void startExtra(Context context, long showId, @Nullable String name, long start, long end,
                           long extraStart, long extraEnd) {
        if (showId < 0) {
            return;
        }
        if (isRunning(showId)) {
            // Already starting or recording: the service would ignore it, but Android could refuse it, and that
            // isn't a recording that couldn't start (1.0.24).
            return;
        }
        Intent intent = new Intent(context, RecordingService.class);
        intent.putExtra(Recordings.KEY_SHOW, showId);
        intent.putExtra(Recordings.KEY_NAME, name);
        intent.putExtra(Recordings.KEY_START, start);
        intent.putExtra(Recordings.KEY_END, end);
        intent.putExtra(KEY_EXTRA_START, extraStart);
        intent.putExtra(KEY_EXTRA_END, extraEnd);
        try {
            ContextCompat.startForegroundService(context, intent);
        } catch (Exception e) {
            Log.e(TAG, "Could not start recording", e);
            RecordingStarts.refused(context, showId, name, start, e.getClass().getSimpleName());
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        long showId = intent != null ? intent.getLongExtra(Recordings.KEY_SHOW, -1) : -1;
        String name = intent != null ? intent.getStringExtra(Recordings.KEY_NAME) : null;
        boolean already;
        synchronized (recording) {
            already = showId >= 0 && recording.containsKey(showId);
            if (showId >= 0 && !already) {
                recording.put(showId, name != null ? name : "");
                STARTED.add(showId);
            }
        }
        // First thing, before any database read (1.0.20): Android needs the service in the foreground after every
        // start, even one that does nothing, and a slow start under memory pressure can miss its window.
        boolean foreground = startInForeground();
        if (showId < 0) {
            stopIfIdle();
            return START_NOT_STICKY;
        }
        if (already) {
            return START_NOT_STICKY;
        }
        long start = intent.getLongExtra(Recordings.KEY_START, 0);
        long end = intent.getLongExtra(Recordings.KEY_END, 0);
        long extraStart = intent.getLongExtra(KEY_EXTRA_START, 0);
        long extraEnd = intent.getLongExtra(KEY_EXTRA_END, 0);
        new Thread(() -> begin(showId, name, start, end, extraStart, extraEnd, foreground),
                "Recording-" + showId).start();
        return START_NOT_STICKY;
    }

    /** Off the main thread, once the service is in the foreground: checks the show, then records. */
    private void begin(long showId, @Nullable String name, long start, long end, long extraStart, long extraEnd,
                       boolean foreground) {
        Context context = getApplicationContext();
        try {
            RecordingStore.Show show = RecordingStore.getInstance(context).getShow(showId);
            if (show == null || show.stopped) {
                if (show != null) {
                    Recordings.schedule(context, show); // a stopped show has no alarm
                }
                finished(showId);
                return;
            }
            if (!foreground) {
                RecordingStarts.refused(context, showId, show.name, start, "not allowed into the foreground");
                finished(showId); // the next alarm tries again
                return;
            }
            if (Recordings.isLeftOver(show)) {
                Recordings.forget(context, show);
                finished(showId);
                return;
            }
            if (!show.name.equals(name)) {
                synchronized (recording) {
                    if (recording.containsKey(showId)) {
                        recording.put(showId, show.name);
                    }
                }
                startInForeground();
            }
            ShowTimes.Airing airing = new ShowTimes.Airing(start, end);
            long from = extraStart;
            long to = extraEnd;
            if (from == PLAN) {
                // A part cut short when Zennor was killed is saved first, so only the rest is recorded, as an
                // extra part in a file of its own (found testing 1.0.20: a restart wiped the first part).
                RecordingRecovery.recoverOnce(context);
                long[] plan = Recordings.stillToRecord(context, show, airing);
                if (plan == null) {
                    // Nothing left of this airing to record: the alarm moves on to the next one.
                    Recordings.scheduleAfter(context, show, end);
                    finished(showId);
                    return;
                }
                airing = new ShowTimes.Airing(plan[0], plan[1]);
                from = plan[2];
                to = plan[3];
            }
            record(show, airing, from, to);
        } catch (Exception e) {
            Log.e(TAG, "Could not begin recording", e);
            finished(showId);
        }
    }

    /**
     * One notification while anything records, naming every show recording now. It has no stop button:
     * recordings are set on purpose and stopped from the show's page. Tapping it opens the radio section.
     */
    private boolean startInForeground() {
        List<String> names;
        synchronized (recording) {
            names = new ArrayList<>(recording.values());
        }
        String title = names.size() <= 1
                ? getString(R.string.recording_live_notification, names.isEmpty() ? "" : names.get(0))
                : getString(R.string.recording_live_notification_many, names.size());
        Intent open = new Intent(this, MainActivity.class);
        open.putExtra(MainActivity.EXTRA_OPEN_WORLD, WorldSurface.RADIO);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this,
                NotificationUtils.CHANNEL_ID_DOWNLOADING)
                .setContentTitle(title)
                .setSmallIcon(R.drawable.ic_notification_sync)
                .setContentIntent(PendingIntent.getActivity(this, NOTIFICATION_ID, open,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true);
        if (names.size() > 1) {
            builder.setContentText(TextUtils.join(", ", names));
            NotificationCompat.InboxStyle style = new NotificationCompat.InboxStyle();
            for (String name : names) {
                style.addLine(name);
            }
            builder.setStyle(style);
        }
        Notification notification = builder.build();
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification,
                    Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Android didn't let the recording run in the background", e);
            return false;
        }
    }

    private void record(RecordingStore.Show show, ShowTimes.Airing airing, long extraStart, long extraEnd) {
        Context context = getApplicationContext();
        boolean extra = extraStart > 0;
        // A show whose rewind check failed is checked again first; if it can now download in one go, it does.
        if (!extra) {
            try {
                if (Recordings.recheckBeforeAiring(context, show)) {
                    finished(show.id);
                    return;
                }
            } catch (Exception e) {
                Log.w(TAG, "Rewind recheck failed, recording live: " + e.getMessage());
            }
        }
        long began = System.currentTimeMillis();
        long stopAt = extra ? extraEnd + (extraEnd >= airing.getEnd() ? RecordingRules.LIVE_PADDING_MILLIS : 0)
                : airing.getEnd() + RecordingRules.LIVE_PADDING_MILLIS;
        Control control = new Control(airing.getStart(), airing.getEnd(), stopAt);
        control.extra = extra;
        CONTROLS.put(show.id, control);
        // So pages showing "recording the rest" under a cut-short part catch up as soon as it starts.
        EventBus.getDefault().post(new Radio.ChangedEvent());
        File folder = null;
        File part = null;
        RecordingLocks locks = null;
        Recorder.Stats stats = new Recorder.Stats();
        boolean waitingForWifi = false;
        try {
            FeedItem station = DBReader.getFeedItem(show.stationItemId);
            ConnectivityManager connectivity = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (station == null || station.getMedia() == null) {
                return;
            }
            if (!show.mayUseMobile() && connectivity != null && connectivity.isActiveNetworkMetered()) {
                RecordingStarts.blocked(context, show.id, airing.getStart(), RecordingGaps.Cause.WIFI);
                Recorder.noteIn(context.getNoBackupFilesDir(), "Show " + show.id + ": not on Wi-Fi, so not recording");
                if (!extra) {
                    Recordings.note(context, show.id, airing.getStart(), getString(
                            R.string.recording_status_waiting_wifi, Recordings.dayTime(context, airing.getStart())));
                }
                // 1.0.24: Wi-Fi may come back while the show is on, so the alarm keeps trying. It used to give up on
                // the whole airing (George FM, 16 Dec: 53 minutes lost). The last check says if it was missed.
                waitingForWifi = true;
                return;
            }
            // 1.0.24: logged and noted only now, past the Wi-Fi check ("started" used to show for one that didn't).
            RecordingStarts.started(context, show.id, airing.getStart());
            if (!extra && RecordingStarts.wasWaitingForWifi(context, show.id, airing.getStart())) {
                Recordings.note(context, show.id, airing.getStart(), ""); // no longer waiting
            }
            RecordingRecovery.Late late = extra ? null : RecordingRecovery.late(context, show, airing, began);
            folder = Recordings.folder(context, show);
            part = Recorder.partFile(folder, extra ? Recordings.tailFileName(show, airing, extraStart)
                    : Recordings.fileName(show, airing));
            // Noted before the file exists, so if Yonder is closed part-way it's found and kept next time.
            RecordingRecovery.begin(context, part, show.id, airing, extraStart, extraEnd, true);
            // The stop time lives in control, so changing the show's times can move it while recording.
            Recorder.Saved saved;
            // The rewindable version when there is one (1.0.14): with hours to rewind, no pause loses audio.
            String url = station.getMedia().getDownloadUrl();
            String mimeType = station.getMedia().getMimeType();
            if (show.rewindSeconds > 0 && !TextUtils.isEmpty(show.sourceUrl) && !show.sourceUrl.equals(url)) {
                url = show.sourceUrl;
                mimeType = "application/x-mpegURL";
            }
            locks = RecordingLocks.acquire(context, RecordingLocks.LIVE, part,
                    control.stopAt - System.currentTimeMillis());
            control.locks = locks;
            // 1.0.15: what the recording misses, counted inside the show only (not the padding).
            RecordingGaps.Watch watch = RecordingGaps.begin(context, part, airing.getStart(),
                    extra ? extraEnd : control.end);
            control.watch = watch;
            if (late != null) {
                // Yonder wasn't running when the show began (or Android refused to start it, 1.0.20).
                // 1.0.24: each stretch counts towards its own cause.
                for (Map.Entry<Long, RecordingGaps.Cause> entry : late.causes.entrySet()) {
                    Long next = late.causes.higherKey(entry.getKey());
                    watch.missingBetween(entry.getKey(), next != null ? next : began, entry.getValue());
                }
            } else if (extra) {
                // The rest of a show cut short: the time Yonder wasn't running before it picked up again. 1.0.24: the
                // watch covers the airing from its start, not from this part's, or this gap falls outside it and
                // counts as nothing (so it has since 1.0.15).
                RecordingGaps.Record main = RecordingGaps.lastCut(context,
                        Recorder.finalFile(folder, Recordings.fileName(show, airing)), extraStart);
                // 1.0.21: any gap counts as missed, however short (it was only counted over 30 seconds).
                if (main != null) {
                    watch.missingBetween(main.cutAt, extraStart,
                            main.stoppedCause != null ? main.stoppedCause : RecordingGaps.Cause.UNKNOWN);
                }
            }
            // 1.0.20: the service starts up to 3 minutes early, so a slow start still lands in time; the recording
            // itself begins at the usual minute before the show (the locks keep the phone awake meanwhile).
            if (!extra) {
                long recordFrom = airing.getStart() - RecordingRules.LIVE_PADDING_MILLIS;
                while (!destroyed && !control.discard && System.currentTimeMillis() < recordFrom
                        && System.currentTimeMillis() < control.stopAt) {
                    Thread.sleep(Math.min(1000L, Math.max(1L, recordFrom - System.currentTimeMillis())));
                }
                if (destroyed || control.discard) {
                    return;
                }
            }
            RecordingHttp.begin(Recordings.userAgent(context, show));
            try {
                saved = Recorder.recordLive(url, mimeType, part, () -> destroyed || control.discard
                                || System.currentTimeMillis() >= control.stopAt, stats);
            } finally {
                RecordingHttp.end();
                locks.release();
            }
            long finished = System.currentTimeMillis();
            if (control.discard) {
                FileUtils.deleteQuietly(saved.file);
                return;
            }
            // Use the show as it is now: its name or times may have been changed while it recorded.
            RecordingStore.Show current = RecordingStore.getInstance(context).getShow(show.id);
            if (current == null) {
                FileUtils.deleteQuietly(saved.file);
                return;
            }
            if (extra) {
                // Its title shows the times it covers: to its planned end, or the show's new end if the show
                // was lengthened again while it recorded, or when it stopped if that was earlier.
                long due = control.end == airing.getEnd() ? extraEnd : control.end;
                Recordings.savedTail(context, current, saved, airing, extraStart, Math.min(finished, due), finished);
            } else {
                ShowTimes.Airing recorded = control.end == airing.getEnd() ? airing
                        : new ShowTimes.Airing(airing.getStart(), control.end);
                Recordings.saved(context, current, saved, recorded, finished, finished);
            }
            if (!control.stoppedByListener && finished < control.stopAt - RecordingRecovery.SHORT_BY_MILLIS) {
                RecordingGaps.markCutShort(context, saved.file, finished,
                        cutShort ? RecordingGaps.Cause.ANDROID : RecordingGaps.Cause.UNKNOWN);
                String time = ScheduleText.time(context, finished);
                Recordings.note(context, show.id, airing.getStart(), getString(cutShort
                        ? R.string.recording_cut_short_android : R.string.recording_cut_short_unknown, time));
            } else if (late != null) {
                Recordings.note(context, show.id, airing.getStart(), late.text);
            }
        } catch (Recorder.UnsupportedException e) {
            if (!control.discard && !extra) {
                missedLatest(context, show.id, airing, R.string.recording_missed_unsupported);
            }
        } catch (Exception e) {
            if (!control.discard) {
                Log.e(TAG, "Live recording failed", e);
                if (!extra) {
                    missedLatest(context, show.id, airing, R.string.recording_missed_connection);
                }
            }
        } finally {
            if (locks != null) {
                locks.release();
                Recorder.note(part, "Summary: method live, from " + stats.recordedFrom.replaceAll("\\?.*", "")
                        + ", segments " + stats.segments + ", missed " + stats.missed + ", retried "
                        + stats.retried + ", failed " + stats.failed + ", wake lock "
                        + RecordingLocks.duration(locks.heldMillis())
                        + (control.watch != null ? ", gaps: " + RecordingGaps.debug(control.watch.record()) : ""));
            }
            RecordingGaps.end();
            CONTROLS.remove(show.id, control);
            if (part != null) {
                RecordingRecovery.end(context, part);
            }
            if (control.discard && folder != null) {
                FileUtils.deleteQuietly(folder);
            }
            RecordingStore.Show latest = RecordingStore.getInstance(context).getShow(show.id);
            if (latest != null) {
                latest.preferLiveNext = false;
                RecordingStore.getInstance(context).setPreferLive(latest.id, false);
                long now = System.currentTimeMillis();
                if (waitingForWifi && !control.discard && !latest.stopped && now < control.end) {
                    RecordingStarts.armNext(context, show.id, latest.name, airing.getStart(), control.end, now);
                } else {
                    Recordings.scheduleAfter(context, latest, control.end);
                }
            }
            finished(show.id);
        }
    }

    /** A show stopped recording: the notification drops it, and goes when nothing's left. */
    private void finished(long showId) {
        boolean idle;
        synchronized (recording) {
            recording.remove(showId);
            STARTED.remove(showId);
            idle = recording.isEmpty();
        }
        if (idle) {
            stopIfIdle();
        } else if (!destroyed) {
            startInForeground();
        }
    }

    /** Notes a failed recording on the show as it is now, so a change made while recording isn't undone. */
    private static void missedLatest(Context context, long showId, ShowTimes.Airing airing, int reason) {
        RecordingStore.Show current = RecordingStore.getInstance(context).getShow(showId);
        if (current != null) {
            Recordings.missed(context, current, airing, reason, false);
        }
    }

    private void stopIfIdle() {
        synchronized (recording) {
            if (recording.isEmpty()) {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
                stopSelf();
            }
        }
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        Log.w(TAG, "Android stopped the recording early");
        cutShort = true;
        destroyed = true;
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        for (Control control : CONTROLS.values()) {
            RecordingLocks locks = control.locks;
            if (locks != null) {
                locks.release();
            }
        }
        super.onDestroy();
    }
}
