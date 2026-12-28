package de.danoeh.antennapod.smartplay.app;

import android.app.ActivityManager;
import android.content.Context;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.playback.base.RecordingStatus;

/**
 * 1.0.15: what a recording missed, and the single most likely cause.
 *
 * <p>Each recording gets a row (RecordingStore, by its finished file's path) when it starts, written again
 * as each gap happens, so a recording cut short keeps what it knew. Missed time is measured only from what
 * the recorder knows: a segment that never came counts its own length, a stretch that left a live playlist
 * before Yonder fetched it counts those segments' lengths, a plain stream counts the time between the last
 * audio before a drop and the first audio after it, and a live recording that started late or picked up
 * after Yonder was closed counts the time it wasn't running. Only time inside the show counts (not the
 * padding), and the cut-off end of a recording cut short never counts.
 *
 * <p>Evidence for each gap is taken at the time: whether the phone slept with the wake lock held (the clock
 * that counts sleep ran ahead of the one that doesn't), whether Yonder's thread was paused while the phone
 * was awake, background restriction and battery optimisation with the phone idle, network errors, and on
 * Android 11 and newer, whether Android ended Yonder's process. When the evidence doesn't clearly point to
 * one cause (80% of the missed time), the cause is "not sure".
 */
public final class RecordingGaps {
    private static final String TAG = "RecordingGaps";
    /** The phone's sleeping clock ran this far ahead of its awake clock: the phone slept. */
    private static final long SLEPT_MILLIS = 20_000L;
    /** A one-second sleep that took this much longer than asked, with the phone awake: Yonder was paused. */
    private static final long PAUSED_MILLIS = 20_000L;
    /** One cause must account for this share of the missed time to be named. */
    private static final double CLEAR_SHARE = 0.8;

    private static final ThreadLocal<Watch> CURRENT = new ThreadLocal<>();

    private RecordingGaps() {
    }

    public enum Cause {
        BATTERY, PAUSED, CONNECTION, ANDROID, UNKNOWN,
        /** 1.0.24: known for certain, so they're named whenever they cost the most. */
        WIFI, PHONE_OFF, CLOSED, CRASHED;

        boolean isCertain() {
            return this == WIFI || this == PHONE_OFF || this == CLOSED || this == CRASHED;
        }

        @Nullable
        static Cause parse(@Nullable String name) {
            if (name == null) {
                return null;
            }
            try {
                return Cause.valueOf(name);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        /** The two battery causes tap through to Yonder's own battery settings page. */
        public boolean isBattery() {
            return this == BATTERY || this == PAUSED;
        }
    }

    /** One recording's gaps, as stored. */
    public static final class Record {
        public long missedMillis;
        public int places;
        public boolean cutShort;
        /** When a cut-short recording stopped. */
        public long cutAt;
        /** Why a cut-short recording stopped, if known (for the gap before the rest of the show). */
        @Nullable
        public Cause stoppedCause;
        final Map<Cause, Long> causes = new EnumMap<>(Cause.class);

        void add(long millis, Cause cause, boolean newPlace) {
            missedMillis += millis;
            if (newPlace) {
                places++;
            }
            Long before = causes.get(cause);
            causes.put(cause, (before != null ? before : 0L) + millis);
        }

        /** The single most likely cause, or UNKNOWN when the evidence doesn't clearly point to one. */
        public Cause mainCause() {
            Cause best = Cause.UNKNOWN;
            long bestMillis = -1;
            long total = 0;
            for (Map.Entry<Cause, Long> entry : causes.entrySet()) {
                total += entry.getValue();
                if (entry.getValue() > bestMillis) {
                    best = entry.getKey();
                    bestMillis = entry.getValue();
                }
            }
            return total > 0 && (best.isCertain() || bestMillis >= total * CLEAR_SHARE) ? best : Cause.UNKNOWN;
        }

        /** 1.0.24: the known cause that cost the most time, or UNKNOWN when none is known. */
        Cause biggestCause() {
            Cause best = Cause.UNKNOWN;
            long bestMillis = 0;
            for (Map.Entry<Cause, Long> entry : causes.entrySet()) {
                if (entry.getKey() != Cause.UNKNOWN && entry.getValue() > bestMillis) {
                    best = entry.getKey();
                    bestMillis = entry.getValue();
                }
            }
            return best;
        }

        /** Adds another piece's missed time to this one. */
        void addAll(Record other) {
            missedMillis += other.missedMillis;
            places += other.places;
            for (Map.Entry<Cause, Long> entry : other.causes.entrySet()) {
                Long before = causes.get(entry.getKey());
                causes.put(entry.getKey(), (before != null ? before : 0L) + entry.getValue());
            }
        }

        String writeCauses() {
            StringBuilder text = new StringBuilder();
            for (Map.Entry<Cause, Long> entry : causes.entrySet()) {
                text.append(text.length() > 0 ? "," : "").append(entry.getKey().name()).append(':')
                        .append(entry.getValue());
            }
            return text.toString();
        }

        void readCauses(@Nullable String text) {
            causes.clear();
            if (TextUtils.isEmpty(text)) {
                return;
            }
            for (String part : text.split(",")) {
                String[] pair = part.split(":");
                Cause cause = pair.length == 2 ? Cause.parse(pair[0]) : null;
                if (cause == null) {
                    continue;
                }
                try {
                    causes.put(cause, Long.parseLong(pair[1]));
                } catch (NumberFormatException ignored) {
                    // skip
                }
            }
        }

        String describe() {
            return "missed " + missedMillis / 1000 + " s in " + places + " places" + (cutShort ? ", cut short" : "")
                    + (causes.isEmpty() ? "" : " (" + writeCauses() + ")");
        }
    }

    /**
     * Watches one recording as it's made. Used only on the recording's own thread, which it's attached to
     * so the recorder's sleeps can report a phone that slept or a Yonder that was paused.
     */
    public static final class Watch {
        private final Context context;
        private final String file;
        private final File part;
        private final Record record = new Record();
        private volatile long showStart;
        private volatile long showEnd;
        private boolean inGap;
        /** The strongest evidence seen since audio last arrived, or null. */
        @Nullable
        private Cause suspect;
        /** What the last failed fetch points to, or null. */
        @Nullable
        private Cause errorCause;
        private long beatElapsed = SystemClock.elapsedRealtime();
        private long beatUptime = SystemClock.uptimeMillis();

        private Watch(Context context, File part, long showStart, long showEnd) {
            this.context = context.getApplicationContext();
            this.part = part;
            File target = Recorder.finalFileFor(part);
            this.file = (target != null ? target : part).getAbsolutePath();
            this.showStart = showStart;
            this.showEnd = showEnd;
            save();
        }

        /** The show was lengthened or shortened while recording. */
        public void setShowEnd(long end) {
            showEnd = end;
        }

        public Record record() {
            return record;
        }

        /** Audio was written: any gap has ended. */
        void received() {
            inGap = false;
            suspect = null;
            errorCause = null;
            beat();
        }

        /** A fetch failed. */
        void error(IOException e) {
            Cause slept = sleptSinceBeat();
            Cause cause = slept != null ? slept : classify(e);
            errorCause = cause;
            if (slept != null) {
                suspect = strongest(suspect, slept);
            }
            Recorder.note(part, "Gaps: fetch failed (" + e.getClass().getSimpleName() + "), points to " + cause);
        }

        /** A one-second sleep step asked for askedMillis, and took elapsed (phone asleep counted) and uptime. */
        void slept(long askedMillis, long elapsed, long uptime) {
            Cause cause = null;
            if (elapsed - uptime > SLEPT_MILLIS) {
                cause = Cause.BATTERY;
                Recorder.note(part, "Gaps: the phone slept " + (elapsed - uptime) / 1000
                        + " s with the wake lock held");
            } else if (elapsed - askedMillis > PAUSED_MILLIS) {
                cause = batteryHeld() ? Cause.BATTERY : Cause.PAUSED;
                Recorder.note(part, "Gaps: Yonder was paused for " + (elapsed - askedMillis) / 1000
                        + " s with the phone awake (" + evidence() + ")");
            }
            if (cause != null) {
                suspect = strongest(suspect, cause);
            }
            beat();
        }

        /** Audio from..to is missing (clock times); it counts only where it overlaps the show. */
        void missingBetween(long from, long to) {
            missingBetween(from, to, currentCause());
        }

        void missingBetween(long from, long to, Cause cause) {
            long start = Math.max(from, showStart);
            long end = Math.min(to, showEnd);
            if (end <= start) {
                return;
            }
            record.add(end - start, cause, !inGap);
            inGap = true;
            Recorder.note(part, "Gaps: missing " + (end - start) / 1000 + " s, cause " + cause + "; "
                    + record.describe());
            save();
        }

        /** The recording stopped before it should have (the end is never counted as missed). */
        void cutShort(long at, @Nullable Cause cause) {
            record.cutShort = true;
            record.cutAt = at;
            record.stoppedCause = cause;
            save();
        }

        private Cause currentCause() {
            if (suspect != null) {
                return suspect;
            }
            if (errorCause != null) {
                return errorCause;
            }
            return Cause.UNKNOWN;
        }

        private void beat() {
            beatElapsed = SystemClock.elapsedRealtime();
            beatUptime = SystemClock.uptimeMillis();
        }

        @Nullable
        private Cause sleptSinceBeat() {
            long elapsed = SystemClock.elapsedRealtime() - beatElapsed;
            long uptime = SystemClock.uptimeMillis() - beatUptime;
            return elapsed - uptime > SLEPT_MILLIS ? Cause.BATTERY : null;
        }

        private Cause classify(IOException e) {
            String message = e.getMessage() != null ? e.getMessage() : "";
            if (message.startsWith("HTTP ")) {
                return Cause.UNKNOWN; // the station's server answered: not the phone's connection
            }
            if (idleAndOptimised(context)) {
                return Cause.BATTERY; // the idle phone cut Yonder's network to save battery
            }
            return Cause.CONNECTION;
        }

        private boolean batteryHeld() {
            return backgroundRestricted(context) || idleAndOptimised(context);
        }

        private String evidence() {
            return "restricted " + backgroundRestricted(context) + ", idle " + deviceIdle(context)
                    + ", optimised " + UpdateScheduler.isBatteryOptimised(context) + ", network "
                    + hasNetwork(context);
        }

        private void save() {
            try {
                RecordingStore.getInstance(context).putGaps(file, record);
            } catch (Exception e) {
                Log.w(TAG, "Could not save gaps: " + e.getMessage());
            }
        }
    }

    /** Starts watching a recording on this thread. showStart..showEnd is the show itself, without padding. */
    public static Watch begin(Context context, File part, long showStart, long showEnd) {
        Watch watch = new Watch(context, part, showStart, showEnd);
        CURRENT.set(watch);
        return watch;
    }

    /** Stops watching on this thread. */
    public static void end() {
        CURRENT.remove();
    }

    @Nullable
    static Watch current() {
        return CURRENT.get();
    }

    /** A recording's gaps, or null for one made before 1.0.15. */
    @Nullable
    public static Record forFile(Context context, @Nullable String file) {
        return file != null ? all(context).get(file) : null; // 1.0.16: from the cache
    }

    /** Marks a saved recording as cut short, if it has a row (recordings from before 1.0.15 don't). */
    static void markCutShort(Context context, File saved, long at, @Nullable Cause cause) {
        RecordingStore store = RecordingStore.getInstance(context);
        Record record = store.getGaps(saved.getAbsolutePath());
        if (record == null) {
            return;
        }
        record.cutShort = true;
        record.cutAt = at;
        record.stoppedCause = cause;
        store.putGaps(saved.getAbsolutePath(), record);
        Record split = all(context).get(splitKey(saved.getAbsolutePath()));
        if (split != null && isLaterPiece(saved.getAbsolutePath())) {
            split = copyOf(split);
            split.cutShort = true; // the last piece stopped early too, and nothing has come after it yet
            store.putGaps(splitKey(saved.getAbsolutePath()), split);
        }
    }

    // 1.0.24: split recordings. A recording that stopped and picked up again is saved in pieces ("<airing>" and
    // "<airing>_from_<time>"). When a later piece is saved, one extra row, "split:<airing>", holds the total missed
    // across the pieces, so it's still right once the first piece has played and deleted itself.
    private static final String SPLIT = "split:";
    private static final Pattern LATER_PIECE = Pattern.compile("_from_\\d{6}(?=\\.[^./]+$)");

    private static boolean isLaterPiece(String file) {
        return LATER_PIECE.matcher(file).find();
    }

    /** The file of the airing's first piece. */
    private static String firstPiece(String file) {
        return LATER_PIECE.matcher(file).replaceFirst("");
    }

    private static String splitKey(String file) {
        return SPLIT + firstPiece(file);
    }

    /**
     * The piece cut short most recently before then, of the airing this file belongs to, or null. The gap before a
     * third piece counts from the second one, not from the first.
     */
    @Nullable
    static Record lastCut(Context context, File file, long before) {
        String first = firstPiece(file.getAbsolutePath());
        Record last = null;
        for (Map.Entry<String, Record> entry : all(context).entrySet()) {
            Record record = entry.getValue();
            if (record.cutShort && record.cutAt > 0 && record.cutAt < before && !entry.getKey().startsWith(SPLIT)
                    && first.equals(firstPiece(entry.getKey())) && (last == null || record.cutAt > last.cutAt)) {
                last = record;
            }
        }
        return last;
    }

    /**
     * A later piece of an airing has been saved: if what came before it was cut short, the airing is now split, not
     * cut short. An extra part added by making a finished show longer isn't a split.
     */
    static void pieceSaved(Context context, File saved) {
        String file = saved.getAbsolutePath();
        Record piece = all(context).get(file);
        Record first = all(context).get(firstPiece(file));
        if (!isLaterPiece(file) || piece == null || first == null) {
            return;
        }
        Record before = all(context).get(splitKey(file));
        if (before == null && !first.cutShort) {
            return;
        }
        Record split = copyOf(before != null ? before : first);
        split.addAll(piece);
        split.cutShort = false;
        split.stoppedCause = null;
        RecordingStore.getInstance(context).putGaps(splitKey(file), split);
        Log.d(TAG, "Split recording: " + split.describe());
    }

    /** The whole airing's row if this recording was split, or null. */
    @Nullable
    public static Record splitOf(Context context, @Nullable String file) {
        return file != null ? all(context).get(splitKey(file)) : null;
    }

    /** "Split: 4 mins missed", "Split: 6 mins missed across 2 places"; on its own page the cause follows. */
    public static String splitText(Context context, Record split, boolean withCause) {
        String missed = minutesMissed(context, split);
        String text = split.places > 1
                ? context.getResources().getQuantityString(R.plurals.recording_status_split_places, split.places,
                        missed, split.places)
                : context.getString(R.string.recording_status_split, missed);
        if (split.cutShort) {
            text = context.getString(R.string.missed_and_cut_short, text);
        }
        String reason = withCause ? reason(context, split.biggestCause(), true) : null;
        return reason != null ? context.getString(R.string.recording_with_reason, text, reason) : text;
    }

    /** A cause in a few words after a dash, or null when it isn't known. stopped: it ended a recording. */
    @Nullable
    static String reason(Context context, Cause cause, boolean stopped) {
        switch (cause) {
            case WIFI:
                return context.getString(R.string.recording_reason_wifi);
            case PHONE_OFF:
                return context.getString(stopped ? R.string.recording_reason_phone_turned_off
                        : R.string.recording_reason_phone_off);
            case CLOSED:
                return context.getString(R.string.recording_reason_closed);
            case CRASHED:
                return context.getString(R.string.recording_reason_crashed);
            case ANDROID:
                return context.getString(stopped ? R.string.recording_reason_android_stopped
                        : R.string.recording_reason_android_refused);
            case CONNECTION:
                return context.getString(R.string.recording_reason_connection);
            case BATTERY:
            case PAUSED:
                return context.getString(R.string.recording_reason_battery);
            default:
                return null;
        }
    }

    /**
     * The episode page's line (1.0.16 wording): "complete", "1 min missed", "2 mins missed, in 3 places",
     * "cut short", or "2 mins missed, in 3 places, and cut short" when a cut-short part also had gaps.
     */
    public static String line(Context context, Record record) {
        if (record.missedMillis <= 0) {
            return context.getString(record.cutShort ? R.string.recording_status_cut_short
                    : R.string.recording_status_complete);
        }
        String text = minutesMissed(context, record);
        if (record.places > 1) {
            text = context.getString(R.string.missed_in_places, text, context.getResources()
                    .getQuantityString(R.plurals.missed_places, record.places, record.places));
        }
        return record.cutShort ? context.getString(R.string.missed_and_cut_short, text) : text;
    }

    /**
     * The short status beside a recording's name (1.0.16): "complete" when nothing at all is missing, "cut short"
     * for a cut-short part (its missing end isn't counted as minutes), otherwise "_ mins missed". Any gap counts:
     * a few seconds is "1 min missed".
     */
    public static String status(Context context, Record record) {
        if (record.cutShort) {
            return context.getString(R.string.recording_status_cut_short);
        }
        if (record.missedMillis <= 0) {
            return context.getString(R.string.recording_status_complete);
        }
        return minutesMissed(context, record);
    }

    private static String minutesMissed(Context context, Record record) {
        int minutes = (int) Math.max(1, Math.round(record.missedMillis / 60_000.0));
        return context.getResources().getQuantityString(R.plurals.recording_status_missed, minutes, minutes);
    }

    // 1.0.16: every saved recording's status is shown beside its name in lists, so the gaps rows are kept in
    // memory: read once (a handful of rows, since recordings go within 48 hours), then kept up to date by
    // RecordingStore's writes. Lists never query per row.
    @Nullable
    private static volatile Map<String, Record> cache;
    /** Counts writes, so a read that overlapped one isn't kept. */
    private static final AtomicInteger writes = new AtomicInteger();

    /** At app start: lets the notification and Android Auto ask, and fills the cache off the main thread. */
    public static void init(Context context) {
        Context app = context.getApplicationContext();
        RecordingStatus.setLookup((name, file) -> statusOr(app, name, file));
        new Thread(() -> warm(app), "RecordingGapsWarm").start();
    }

    /** Fills the cache if it's empty. Call it off the main thread before showing a list. */
    public static void warm(@Nullable Context context) {
        if (context != null) {
            all(context);
        }
    }

    /** 1.0.30: whether statuses can be shown without reading anything. */
    static boolean isWarm() {
        return cache != null;
    }

    private static Map<String, Record> all(Context context) {
        Map<String, Record> current = cache;
        for (int attempt = 0; current == null && attempt < 3; attempt++) {
            int before = writes.get();
            Map<String, Record> read;
            try {
                read = Collections.unmodifiableMap(RecordingStore.getInstance(context).getAllGaps());
            } catch (Exception e) {
                Log.w(TAG, "Could not read gaps: " + e.getMessage());
                return Collections.emptyMap();
            }
            if (writes.get() == before) {
                // Nothing was written while reading, so this copy is up to date.
                cache = read;
            }
            current = read;
        }
        return current;
    }

    /** Called by RecordingStore after it writes a row. */
    static synchronized void stored(String file, Record record) {
        writes.incrementAndGet();
        Map<String, Record> current = cache;
        if (current == null) {
            return;
        }
        Map<String, Record> copy = new HashMap<>(current);
        copy.put(file, copyOf(record));
        cache = Collections.unmodifiableMap(copy);
    }

    /** Called by RecordingStore after it prunes rows: read them again on the thread that pruned. */
    static void reload(Context context) {
        writes.incrementAndGet();
        cache = null;
        all(context);
    }

    private static Record copyOf(Record record) {
        Record copy = new Record();
        copy.missedMillis = record.missedMillis;
        copy.places = record.places;
        copy.cutShort = record.cutShort;
        copy.cutAt = record.cutAt;
        copy.stoppedCause = record.stoppedCause;
        copy.causes.putAll(record.causes);
        return copy;
    }

    /** A saved recording's short status, or null (not a recording, or one made before 1.0.15). */
    @Nullable
    public static String status(Context context, @Nullable String file) {
        if (file == null) {
            return null;
        }
        Record split = splitOf(context, file);
        if (split != null) {
            return splitText(context, split, false); // 1.0.24
        }
        Record record = all(context).get(file);
        return record != null ? status(context, record) : null;
    }

    /**
     * For a line under an episode's title, whose title already names the show: a recording's status alone,
     * otherwise the name as it is (6 Dec: the name only once in each box).
     */
    @Nullable
    public static String statusOr(Context context, @Nullable String name, @Nullable String file) {
        String status = status(context, file);
        return status != null ? status : name;
    }

    /** "name · complete" for a recording with a status, otherwise the name as it is. */
    @Nullable
    public static String withStatus(Context context, @Nullable String name, @Nullable String file) {
        String status = status(context, file);
        if (status == null) {
            return name;
        }
        return name == null || name.isEmpty() ? status : context.getString(R.string.detail_joined, name, status);
    }

    /** The cause line under it, or null when nothing was missed (cut short alone gets none). */
    @Nullable
    public static String causeLine(Context context, Record record) {
        if (record.missedMillis <= 0) {
            return null;
        }
        switch (record.mainCause()) {
            case BATTERY:
                return context.getString(R.string.missed_cause_battery);
            case PAUSED:
                return context.getString(R.string.missed_cause_paused);
            case CONNECTION:
                return context.getString(R.string.missed_cause_connection);
            case ANDROID:
                return context.getString(R.string.missed_cause_android);
            case WIFI:
                return context.getString(R.string.missed_cause_wifi);
            case PHONE_OFF:
                return context.getString(R.string.missed_cause_phone_off);
            case CLOSED:
                return context.getString(R.string.missed_cause_closed);
            case CRASHED:
                return context.getString(R.string.missed_cause_crashed);
            default:
                return context.getString(R.string.missed_cause_unknown);
        }
    }

    private static Cause strongest(@Nullable Cause a, Cause b) {
        if (a == null) {
            return b;
        }
        return rank(b) < rank(a) ? b : a;
    }

    private static int rank(Cause cause) {
        switch (cause) {
            case BATTERY:
                return 0;
            case PAUSED:
                return 1;
            case ANDROID:
                return 2;
            case CONNECTION:
                return 3;
            default:
                return 4;
        }
    }

    static boolean backgroundRestricted(Context context) {
        if (Build.VERSION.SDK_INT < 28) {
            return false;
        }
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        return manager != null && manager.isBackgroundRestricted();
    }

    static boolean deviceIdle(Context context) {
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return power != null && power.isDeviceIdleMode();
    }

    private static boolean idleAndOptimised(Context context) {
        return deviceIdle(context) && UpdateScheduler.isBatteryOptimised(context);
    }

    static boolean hasNetwork(Context context) {
        ConnectivityManager connectivity = (ConnectivityManager) context.getSystemService(
                Context.CONNECTIVITY_SERVICE);
        return connectivity != null && connectivity.getActiveNetwork() != null;
    }

    static String debug(Record record) {
        return String.format(Locale.ROOT, "%s, main cause %s", record.describe(), record.mainCause());
    }
}
