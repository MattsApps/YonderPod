package de.danoeh.antennapod.smartplay.app;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import java.util.TreeMap;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.smartplay.radio.RecordingRules;
import de.danoeh.antennapod.smartplay.radio.ShowTimes;

/**
 * 1.0.20 (Zennor code 1, after the recording gap audit): getting a live recording started, and saying so when it
 * can't be.
 *
 * <p>Android only lets an app in the background start a foreground service in a short window (about 10 s) after
 * an exact alarm fires, unless it's on Android's own battery exemption list (Samsung's "Unrestricted" doesn't put
 * it there). So every try is a fresh exact alarm, never a Handler or timer: every minute from
 * {@link #START_LEAD_MILLIS} before a live show until the show starts, then every 5 minutes while it airs (nothing
 * happens while it's recording; if Zennor was killed it restarts, and the rest records as an extra part), and one
 * last check just after the show ends. A running recording's own end re-sets the alarm for the next airing, so
 * the last check only fires when the show was never recorded or the recording was killed.</p>
 *
 * <p>A refused start is written to recording-check-log.txt, feeds the late and missed lines, and once per airing
 * (from the show's start) posts a silent "Couldn't record &lt;show&gt; — tap to fix" notification.</p>
 */
public final class RecordingStarts {
    private static final String TAG = "RecordingStarts";

    /** How long before a live show the first alarm fires (the recording itself still begins 1 minute before). */
    public static final long START_LEAD_MILLIS = 3 * 60_000L;
    private static final long BEFORE_SHOW_EVERY_MILLIS = 60_000L;
    private static final long DURING_SHOW_EVERY_MILLIS = 5 * 60_000L;
    /** The last check comes after the recording's own end padding, so a recording that ran has finished. */
    private static final long LAST_CHECK_AFTER_END_MILLIS = RecordingRules.LIVE_PADDING_MILLIS + 60_000L;

    private static final String PREFS = "ZennorRecordingStarts";
    private static final String KEY_REFUSED = "refused";
    private static final String KEY_NOTICED = "noticed";
    private static final String KEY_BLOCKED = "blocked";
    private static final String CHANNEL_ID = "recording_problems";
    private static final int NOTIFICATION_BASE = 19_910_000;

    private RecordingStarts() {
    }

    /** True when the alarm firing now is the last check of its airing rather than a try. */
    static boolean isLastCheck(long end, long now) {
        return now >= end;
    }

    /** Sets the next try for the airing start–end (the show's alarm, so it replaces any other alarm it had). */
    static void armNext(Context context, long showId, @Nullable String name, long start, long end, long now) {
        long next = now < start ? now + BEFORE_SHOW_EVERY_MILLIS : now + DURING_SHOW_EVERY_MILLIS;
        if (next >= end) {
            next = end + LAST_CHECK_AFTER_END_MILLIS;
        }
        if (next <= now) {
            return;
        }
        Recordings.setAlarm(context, showId, name, start, end, next);
    }

    /**
     * Android refused to start the recording (or to let it into the foreground). Logged, remembered for the late
     * and missed lines, and from the show's start a notification once per airing. The next alarm tries again.
     */
    static void refused(Context context, long showId, @Nullable String name, long start, String reason) {
        Context app = context.getApplicationContext();
        Recorder.noteIn(app.getNoBackupFilesDir(), "Show " + showId + ": Android refused to start the recording ("
                + reason + ")");
        prefs(app).edit().putLong(KEY_REFUSED + showId, start).apply();
        blocked(app, showId, start, RecordingGaps.Cause.ANDROID);
        if (System.currentTimeMillis() >= start) {
            notice(app, showId, name, start);
        }
    }

    /**
     * 1.0.24: from now on this is what's keeping the airing from recording, so a late start can be put down to
     * whatever cost the most time (an hour away from Wi-Fi, not the one start Android refused at the end of it).
     * Kept as "airing start|time:cause,time:cause", one airing per show.
     */
    static synchronized void blocked(Context context, long showId, long start, RecordingGaps.Cause cause) {
        String saved = prefs(context).getString(KEY_BLOCKED + showId, "");
        String list = saved.startsWith(start + "|") ? saved.substring(saved.indexOf('|') + 1) : "";
        if (list.endsWith(":" + cause.name())) {
            return;
        }
        prefs(context).edit().putString(KEY_BLOCKED + showId, start + "|" + (list.isEmpty() ? "" : list + ",")
                + System.currentTimeMillis() + ":" + cause.name()).apply();
    }

    /** What kept the airing from recording, in time order: when each cause took over. */
    static TreeMap<Long, RecordingGaps.Cause> blockedTimes(Context context, long showId, long start) {
        TreeMap<Long, RecordingGaps.Cause> times = new TreeMap<>();
        String saved = prefs(context).getString(KEY_BLOCKED + showId, "");
        if (!saved.startsWith(start + "|")) {
            return times;
        }
        for (String part : saved.substring(saved.indexOf('|') + 1).split(",")) {
            String[] pair = part.split(":");
            RecordingGaps.Cause cause = pair.length == 2 ? RecordingGaps.Cause.parse(pair[1]) : null;
            if (cause != null) {
                try {
                    times.put(Long.parseLong(pair[0]), cause);
                } catch (NumberFormatException ignored) {
                    // A damaged entry is skipped.
                }
            }
        }
        return times;
    }

    /** 1.0.24: true if the airing's latest try found no Wi-Fi. */
    static boolean wasWaitingForWifi(Context context, long showId, long start) {
        TreeMap<Long, RecordingGaps.Cause> times = blockedTimes(context, showId, start);
        return !times.isEmpty() && times.lastEntry().getValue() == RecordingGaps.Cause.WIFI;
    }

    /** True if a start was refused at any point for the airing that starts at airingStart. */
    static boolean wasRefused(Context context, long showId, long airingStart) {
        return airingStart > 0 && prefs(context).getLong(KEY_REFUSED + showId, 0) == airingStart;
    }

    /** The recording is under way: any "couldn't record" notification for the show goes. */
    static void started(Context context, long showId, long start) {
        Context app = context.getApplicationContext();
        if (wasRefused(app, showId, start)) {
            Recorder.noteIn(app.getNoBackupFilesDir(), "Show " + showId + ": the recording started after a refusal");
        }
        try {
            NotificationManagerCompat.from(app).cancel(NOTIFICATION_BASE + (int) showId);
        } catch (Exception e) {
            Log.d(TAG, "Could not clear the notice: " + e.getMessage());
        }
    }

    /**
     * The last check, just after the show ended. If nothing of the airing was recorded, the missed line says why
     * and the notification goes up (once). Then the alarm moves on to the next airing.
     */
    static void lastCheck(Context context, long showId, long start, long end) {
        RecordingStore.Show show = RecordingStore.getInstance(context).getShow(showId);
        if (show == null || show.stopped) {
            return;
        }
        if (RecordingService.isRunning(showId)) {
            return; // still finishing: its end sets the next alarm
        }
        if (Recordings.isLeftOver(show)) {
            Recordings.forget(context, show);
            return;
        }
        boolean recorded = show.lastSavedAiring >= start || start <= show.skipAiring
                || Recordings.hasRecordingOf(context, show, start);
        if (!recorded) {
            if (wasWaitingForWifi(context, showId, start)) {
                // 1.0.24: nothing for battery help to fix, so no notification.
                Recorder.noteIn(context.getNoBackupFilesDir(), "Show " + showId + ": the show ended without Wi-Fi");
                Recordings.missed(context, show, new ShowTimes.Airing(start, end), R.string.recording_missed_wifi,
                        false);
                Recordings.scheduleAfter(context, show, end);
                return;
            }
            boolean refused = wasRefused(context, showId, start);
            Recorder.noteIn(context.getNoBackupFilesDir(), "Show " + showId + ": the show ended without a recording"
                    + (refused ? " (Android refused to start it)" : ""));
            Recordings.missed(context, show, new ShowTimes.Airing(start, end),
                    refused ? R.string.recording_missed_android : R.string.recording_missed_not_started, false);
            notice(context, showId, show.name, start);
        }
        Recordings.scheduleAfter(context, show, end);
    }

    /**
     * An airing that ended without a recording, found when Zennor started again (so its last check never ran):
     * the notification, once, if the show ended in the last 12 hours and the phone wasn't simply off.
     */
    static void noticeIfRecent(Context context, RecordingStore.Show show, ShowTimes.Airing airing) {
        long now = System.currentTimeMillis();
        long bootTime = now - android.os.SystemClock.elapsedRealtime();
        if (now - airing.getEnd() > 12 * 3_600_000L || bootTime > airing.getStart()) {
            return;
        }
        Recorder.noteIn(context.getNoBackupFilesDir(), "Show " + show.id + ": the show ended without a recording"
                + (wasRefused(context, show.id, airing.getStart()) ? " (Android refused to start it)" : ""));
        notice(context, show.id, show.name, airing.getStart());
    }

    /** "Couldn't record <show> — tap to fix", silent, once per airing. */
    private static void notice(Context context, long showId, @Nullable String name, long start) {
        SharedPreferences prefs = prefs(context);
        if (prefs.getLong(KEY_NOTICED + showId, 0) >= start) {
            return;
        }
        prefs.edit().putLong(KEY_NOTICED + showId, start).apply();
        try {
            NotificationManagerCompat manager = NotificationManagerCompat.from(context);
            if (!manager.areNotificationsEnabled()) {
                return;
            }
            ensureChannel(context);
            Intent fix;
            if (!Recordings.canScheduleExact(context)) {
                fix = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + context.getPackageName()));
            } else {
                fix = new Intent(context, MainActivity.class);
                fix.putExtra(MainActivity.EXTRA_BATTERY_HELP, true);
            }
            fix.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent tap = PendingIntent.getActivity(context, NOTIFICATION_BASE + (int) showId, fix,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            String show = TextUtils.isEmpty(name) ? context.getString(R.string.recording_problem_a_show) : name;
            NotificationCompat.Builder builder = new NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification_sync)
                    .setContentTitle(context.getString(R.string.recording_problem_title, show))
                    .setContentText(context.getString(R.string.recording_problem_text))
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .setSilent(true)
                    .setOnlyAlertOnce(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW);
            manager.notify(NOTIFICATION_BASE + (int) showId, builder.build());
        } catch (SecurityException e) {
            Log.d(TAG, "Not allowed to post the notice: " + e.getMessage());
        } catch (Exception e) {
            Log.e(TAG, "Could not post the notice", e);
        }
    }

    /** Its own channel: low importance, so no sound, no vibration and no heads-up. */
    private static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || manager.getNotificationChannel(CHANNEL_ID) != null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                context.getString(R.string.recording_problem_channel), NotificationManager.IMPORTANCE_LOW);
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
