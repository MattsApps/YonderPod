package de.danoeh.antennapod.smartplay.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.danoeh.antennapod.smartplay.radio.RecordingRules;
import de.danoeh.antennapod.smartplay.radio.ShowTimes;
import de.danoeh.antennapod.storage.preferences.UserPreferences;

public class RecordingStore extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "recordings.db";
    private static final int DATABASE_VERSION = 9;
    private static final String SHOWS = "shows";
    private static final String PENDING = "pending";
    private static final String FINISHED = "finished";
    private static final String UNFINISHED = "unfinished";
    private static final String GAPS = "gaps";

    private static RecordingStore instance;

    public static final class Show {
        public long id;
        public long stationItemId;
        public String name;
        public String zoneId;
        public int weekdays;
        public int startMinute;
        public int endMinute;
        public boolean sameLocalTime = true;
        public boolean allowMobile;

        /** 1.0.32: its own switch, or "record live radio" under "use mobile data for" in Tune. */
        public boolean mayUseMobile() {
            return allowMobile || UserPreferences.isAllowMobileRecording();
        }

        public long feedId = -1;
        public String sourceUrl = "";
        public String method = RecordingRules.Method.LIVE.name();
        public long rewindSeconds;
        public String status = "";
        public boolean preferLiveNext;
        public long lastSavedAiring;
        public long lastMissedAiring;
        public boolean mixIn;
        public Set<Long> playsIn;
        public String listenerTag;
        /** "stop recording this show": nothing records until the listener starts it again. */
        public boolean stopped;
        /** Start of an airing the listener stopped part-way ("stop today's recording"); it isn't recorded again. */
        public long skipAiring;
        /** When the show was set up (0 for a show set up before 0.9.21). Airings before this were never due. */
        public long created;

        public ShowTimes.Spec spec() {
            return new ShowTimes.Spec(zoneId, weekdays, startMinute, endMinute);
        }

        public RecordingRules.Method method() {
            try {
                return RecordingRules.Method.valueOf(method);
            } catch (IllegalArgumentException e) {
                return RecordingRules.Method.LIVE;
            }
        }
    }

    public static final class Pending {
        public final long id;
        public final long showId;
        public final String file;
        public final String mimeType;
        public final long airingStart;
        public final long airingEnd;
        /** When it actually finished recording, or 0 for one saved before 0.9.20. */
        public final long finished;
        /** The extra part of a lengthened airing: its times, or 0 for the airing's main recording. */
        public final long tailStart;
        public final long tailEnd;
        /** Where its audio ends, or 0 if not known (saved before 0.9.21). */
        public final long covered;

        Pending(long id, long showId, String file, String mimeType, long airingStart, long airingEnd,
                long finished, long tailStart, long tailEnd, long covered) {
            this.id = id;
            this.showId = showId;
            this.file = file;
            this.mimeType = mimeType;
            this.airingStart = airingStart;
            this.airingEnd = airingEnd;
            this.finished = finished;
            this.tailStart = tailStart;
            this.tailEnd = tailEnd;
            this.covered = covered;
        }

        public boolean isTail() {
            return tailStart > 0;
        }
    }

    /**
     * A recording being written, kept so one cut short (force stop, crash, phone off) can be found and finished
     * when Yonder next starts.
     */
    public static final class Unfinished {
        public final String file;
        public final long showId;
        public final long airingStart;
        public final long airingEnd;
        public final long tailStart;
        public final long tailEnd;
        public final long started;
        public final int pid;
        public final boolean live;

        Unfinished(String file, long showId, long airingStart, long airingEnd, long tailStart, long tailEnd,
                   long started, int pid, boolean live) {
            this.file = file;
            this.showId = showId;
            this.airingStart = airingStart;
            this.airingEnd = airingEnd;
            this.tailStart = tailStart;
            this.tailEnd = tailEnd;
            this.started = started;
            this.pid = pid;
            this.live = live;
        }
    }

    private final Context context;

    private RecordingStore(Context context) {
        super(context.getApplicationContext(), DATABASE_NAME, null, DATABASE_VERSION);
        this.context = context.getApplicationContext();
    }

    public static synchronized RecordingStore getInstance(Context context) {
        if (instance == null) {
            instance = new RecordingStore(context);
        }
        return instance;
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + SHOWS + " (id INTEGER PRIMARY KEY AUTOINCREMENT, station INTEGER NOT NULL, "
                + "name TEXT NOT NULL, zone TEXT NOT NULL, weekdays INTEGER NOT NULL, start_minute INTEGER NOT NULL, "
                + "end_minute INTEGER NOT NULL, same_local INTEGER NOT NULL, mobile INTEGER NOT NULL, keep INTEGER NOT NULL, "
                + "feed INTEGER NOT NULL, source TEXT NOT NULL, method TEXT NOT NULL, rewind INTEGER NOT NULL, "
                + "status TEXT NOT NULL, prefer_live INTEGER NOT NULL, last_saved INTEGER NOT NULL, "
                + "last_missed INTEGER NOT NULL DEFAULT 0, mix_in INTEGER NOT NULL DEFAULT 0, plays_in TEXT, "
                + "listener_tag TEXT, stopped INTEGER NOT NULL DEFAULT 0, skip_airing INTEGER NOT NULL DEFAULT 0, "
                + "created INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE " + PENDING + " (id INTEGER PRIMARY KEY AUTOINCREMENT, show INTEGER NOT NULL, "
                + "file TEXT NOT NULL, mime TEXT, airing_start INTEGER NOT NULL, airing_end INTEGER NOT NULL, "
                + "finished INTEGER NOT NULL DEFAULT 0, tail_start INTEGER NOT NULL DEFAULT 0, "
                + "tail_end INTEGER NOT NULL DEFAULT 0, covered INTEGER NOT NULL DEFAULT 0)");
        createFinished(db);
        db.execSQL("ALTER TABLE " + FINISHED + " ADD COLUMN covered INTEGER NOT NULL DEFAULT 0");
        createUnfinished(db);
        createGaps(db);
    }

    /**
     * 1.0.15: what each recording missed, by its finished file's path (the same path while it's held and once
     * it's saved). Written as gaps happen, so a recording cut short keeps what it knew.
     */
    private static void createGaps(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + GAPS + " (file TEXT PRIMARY KEY, missed INTEGER NOT NULL DEFAULT 0, "
                + "places INTEGER NOT NULL DEFAULT 0, cut_short INTEGER NOT NULL DEFAULT 0, "
                + "cut_at INTEGER NOT NULL DEFAULT 0, causes TEXT, stopped_cause TEXT, at INTEGER NOT NULL)");
    }

    /** When each saved recording actually finished recording, by its guid. Delete times count from this. */
    private static void createFinished(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + FINISHED + " (guid TEXT PRIMARY KEY, at INTEGER NOT NULL)");
    }

    private static void createUnfinished(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + UNFINISHED + " (file TEXT PRIMARY KEY, show INTEGER NOT NULL, "
                + "airing_start INTEGER NOT NULL, airing_end INTEGER NOT NULL, tail_start INTEGER NOT NULL, "
                + "tail_end INTEGER NOT NULL, started INTEGER NOT NULL, pid INTEGER NOT NULL, live INTEGER NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE " + SHOWS + " ADD COLUMN last_missed INTEGER NOT NULL DEFAULT 0");
            db.execSQL("UPDATE " + SHOWS + " SET last_missed = last_saved + 1 WHERE status != ''");
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE " + SHOWS + " ADD COLUMN mix_in INTEGER NOT NULL DEFAULT 0");
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE " + SHOWS + " ADD COLUMN plays_in TEXT");
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE " + SHOWS + " ADD COLUMN listener_tag TEXT");
        }
        if (oldVersion < 6) {
            db.execSQL("ALTER TABLE " + SHOWS + " ADD COLUMN stopped INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE " + SHOWS + " ADD COLUMN skip_airing INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE " + PENDING + " ADD COLUMN finished INTEGER NOT NULL DEFAULT 0");
            createFinished(db);
        }
        if (oldVersion < 7) {
            db.execSQL("ALTER TABLE " + SHOWS + " ADD COLUMN created INTEGER NOT NULL DEFAULT 0");
            // Shows already set up count as set up now, so no earlier airing is reported as not recorded.
            db.execSQL("UPDATE " + SHOWS + " SET created = " + System.currentTimeMillis());
            db.execSQL("ALTER TABLE " + PENDING + " ADD COLUMN tail_start INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE " + PENDING + " ADD COLUMN tail_end INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE " + PENDING + " ADD COLUMN covered INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE " + FINISHED + " ADD COLUMN covered INTEGER NOT NULL DEFAULT 0");
            createUnfinished(db);
        }
        if (oldVersion < 8) {
            // 1.0.13: the listener tag is one per station (RadioPreferences); the old per-recording tags go.
            db.execSQL("UPDATE " + SHOWS + " SET listener_tag = NULL");
        }
        if (oldVersion < 9) {
            createGaps(db);
        }
    }

    /** A recording's gaps row (1.0.15), or null if it has none (recordings made before 1.0.15). */
    public synchronized RecordingGaps.Record getGaps(String file) {
        if (file == null) {
            return null;
        }
        try (Cursor cursor = getReadableDatabase().query(GAPS, null, "file = ?", new String[] {file},
                null, null, null)) {
            if (!cursor.moveToFirst()) {
                return null;
            }
            return readGaps(cursor);
        }
    }

    private static RecordingGaps.Record readGaps(Cursor cursor) {
        RecordingGaps.Record record = new RecordingGaps.Record();
        record.missedMillis = cursor.getLong(cursor.getColumnIndexOrThrow("missed"));
        record.places = cursor.getInt(cursor.getColumnIndexOrThrow("places"));
        record.cutShort = cursor.getInt(cursor.getColumnIndexOrThrow("cut_short")) != 0;
        record.cutAt = cursor.getLong(cursor.getColumnIndexOrThrow("cut_at"));
        record.readCauses(cursor.getString(cursor.getColumnIndexOrThrow("causes")));
        record.stoppedCause = RecordingGaps.Cause.parse(
                cursor.getString(cursor.getColumnIndexOrThrow("stopped_cause")));
        return record;
    }

    public synchronized void putGaps(String file, RecordingGaps.Record record) {
        if (file == null) {
            return;
        }
        ContentValues values = new ContentValues();
        values.put("file", file);
        values.put("missed", record.missedMillis);
        values.put("places", record.places);
        values.put("cut_short", record.cutShort ? 1 : 0);
        values.put("cut_at", record.cutAt);
        values.put("causes", record.writeCauses());
        values.put("stopped_cause", record.stoppedCause != null ? record.stoppedCause.name() : null);
        values.put("at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict(GAPS, null, values, SQLiteDatabase.CONFLICT_REPLACE);
        RecordingGaps.stored(file, record);
    }

    /** 1.0.16: every gaps row at once, by file, for the status beside each recording's name. */
    public synchronized Map<String, RecordingGaps.Record> getAllGaps() {
        Map<String, RecordingGaps.Record> result = new HashMap<>();
        try (Cursor cursor = getReadableDatabase().query(GAPS, null, null, null, null, null, null)) {
            while (cursor.moveToNext()) {
                result.put(cursor.getString(cursor.getColumnIndexOrThrow("file")), readGaps(cursor));
            }
        }
        return result;
    }

    /** Drops gaps rows for recordings long gone (every recording goes within 48 hours of ending). */
    public synchronized void pruneGaps(long before) {
        if (getWritableDatabase().delete(GAPS, "at < ?", new String[] {String.valueOf(before)}) > 0) {
            RecordingGaps.reload(context);
        }
    }

    public synchronized List<Show> getShows() {
        List<Show> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(SHOWS, null, null, null, null, null, "id ASC")) {
            while (cursor.moveToNext()) {
                result.add(fromCursor(cursor));
            }
        }
        return result;
    }

    public synchronized Show getShow(long id) {
        try (Cursor cursor = getReadableDatabase().query(SHOWS, null, "id = ?", new String[] {String.valueOf(id)},
                null, null, null)) {
            return cursor.moveToFirst() ? fromCursor(cursor) : null;
        }
    }

    public synchronized Show showForFeed(long feedId) {
        try (Cursor cursor = getReadableDatabase().query(SHOWS, null, "feed = ?",
                new String[] {String.valueOf(feedId)}, null, null, null)) {
            return cursor.moveToFirst() ? fromCursor(cursor) : null;
        }
    }

    public synchronized long insert(Show show) {
        show.created = System.currentTimeMillis();
        ContentValues values = values(show);
        values.put("status", show.status);
        values.put("prefer_live", show.preferLiveNext ? 1 : 0);
        values.put("last_saved", show.lastSavedAiring);
        values.put("last_missed", show.lastMissedAiring);
        putPlaysIn(values, show.playsIn);
        values.put("created", show.created);
        show.id = getWritableDatabase().insert(SHOWS, null, values);
        return show.id;
    }

    /**
     * Writes the show's settings (name, times, station, address, method and so on). 1.0.21: never what has
     * happened to its recordings (last saved, last missed, the note, live next time) or "play in…": those have
     * their own writes below, so a copy of the show loaded earlier can't undo them (a saved airing that
     * "un-saved" itself was downloading again and again).
     */
    public synchronized void update(Show show) {
        getWritableDatabase().update(SHOWS, values(show), "id = ?", new String[] {String.valueOf(show.id)});
    }

    /** 1.0.21: an airing was saved. Last saved only ever moves forward; the note and "live next time" clear. */
    public synchronized void markSaved(long id, long airingStart) {
        getWritableDatabase().execSQL("UPDATE " + SHOWS + " SET last_saved = MAX(last_saved, ?), status = '', "
                + "prefer_live = 0 WHERE id = ?", new Object[] {airingStart, id});
    }

    /** 1.0.21: an airing was missed: its note, and whether the next airing records live. */
    public synchronized void markMissed(long id, long airingStart, String status, boolean preferLive) {
        getWritableDatabase().execSQL("UPDATE " + SHOWS + " SET last_missed = MAX(last_missed, ?), status = ?, "
                + "prefer_live = ? WHERE id = ?", new Object[] {airingStart, status, preferLive ? 1 : 0, id});
    }

    /** 1.0.21: a note on an airing ("Cut short at …"), without touching anything else. */
    public synchronized void setNote(long id, long airingStart, String status) {
        getWritableDatabase().execSQL("UPDATE " + SHOWS + " SET last_missed = MAX(last_missed, ?), status = ? "
                + "WHERE id = ?", new Object[] {airingStart, status, id});
    }

    public synchronized void setPreferLive(long id, boolean preferLive) {
        ContentValues values = new ContentValues();
        values.put("prefer_live", preferLive ? 1 : 0);
        getWritableDatabase().update(SHOWS, values, "id = ?", new String[] {String.valueOf(id)});
    }

    public synchronized void setMethod(long id, String method) {
        ContentValues values = new ContentValues();
        values.put("method", method);
        getWritableDatabase().update(SHOWS, values, "id = ?", new String[] {String.valueOf(id)});
    }

    public synchronized void setPlaysIn(long id, Set<Long> playsIn) {
        ContentValues values = new ContentValues();
        putPlaysIn(values, playsIn);
        getWritableDatabase().update(SHOWS, values, "id = ?", new String[] {String.valueOf(id)});
    }

    public synchronized void setListenerTag(long id, String tag) {
        ContentValues values = new ContentValues();
        values.put("listener_tag", tag);
        getWritableDatabase().update(SHOWS, values, "id = ?", new String[] {String.valueOf(id)});
    }

    public synchronized void setStopped(long id, boolean stopped) {
        ContentValues values = new ContentValues();
        values.put("stopped", stopped ? 1 : 0);
        getWritableDatabase().update(SHOWS, values, "id = ?", new String[] {String.valueOf(id)});
    }

    public synchronized void setSkipAiring(long id, long airingStart) {
        ContentValues values = new ContentValues();
        values.put("skip_airing", airingStart);
        getWritableDatabase().update(SHOWS, values, "id = ?", new String[] {String.valueOf(id)});
    }

    /** When the recording with this guid finished recording, or 0 if it was never stamped. */
    public synchronized long getFinished(String guid) {
        if (guid == null) {
            return 0;
        }
        try (Cursor cursor = getReadableDatabase().query(FINISHED, new String[] {"at"}, "guid = ?",
                new String[] {guid}, null, null, null)) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }

    public synchronized void setFinished(String guid, long at) {
        setFinished(guid, at, 0);
    }

    /** at: when it finished recording (delete times count from it). covered: where its audio ends, or 0. */
    public synchronized void setFinished(String guid, long at, long covered) {
        if (guid == null) {
            return;
        }
        ContentValues values = new ContentValues();
        values.put("guid", guid);
        values.put("at", at);
        values.put("covered", covered);
        getWritableDatabase().insertWithOnConflict(FINISHED, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Where the recording with this guid's audio ends, or 0 if not known. */
    public synchronized long getCovered(String guid) {
        if (guid == null) {
            return 0;
        }
        try (Cursor cursor = getReadableDatabase().query(FINISHED, new String[] {"covered"}, "guid = ?",
                new String[] {guid}, null, null, null)) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }

    public synchronized void deleteFinished(String guid) {
        if (guid != null) {
            getWritableDatabase().delete(FINISHED, "guid = ?", new String[] {guid});
        }
    }

    /** Drops stamps for recordings long gone (every recording goes within 48 hours). */
    public synchronized void pruneFinished(long before) {
        getWritableDatabase().delete(FINISHED, "at < ?", new String[] {String.valueOf(before)});
    }

    public synchronized void delete(long id) {
        getWritableDatabase().delete(SHOWS, "id = ?", new String[] {String.valueOf(id)});
    }

    public synchronized long addPending(long showId, String file, String mimeType, long airingStart,
                                        long airingEnd, long finished, long tailStart, long tailEnd, long covered) {
        ContentValues values = new ContentValues();
        values.put("finished", finished);
        values.put("tail_start", tailStart);
        values.put("tail_end", tailEnd);
        values.put("covered", covered);
        values.put("show", showId);
        values.put("file", file);
        values.put("mime", mimeType);
        values.put("airing_start", airingStart);
        values.put("airing_end", airingEnd);
        return getWritableDatabase().insert(PENDING, null, values);
    }

    public synchronized List<Pending> getPending() {
        List<Pending> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(PENDING, null, null, null, null, null, "id ASC")) {
            while (cursor.moveToNext()) {
                result.add(new Pending(cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("show")),
                        cursor.getString(cursor.getColumnIndexOrThrow("file")),
                        cursor.getString(cursor.getColumnIndexOrThrow("mime")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("airing_start")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("airing_end")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("finished")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("tail_start")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("tail_end")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("covered"))));
            }
        }
        return result;
    }

    public synchronized void addUnfinished(String file, long showId, long airingStart, long airingEnd,
                                           long tailStart, long tailEnd, long started, int pid, boolean live) {
        ContentValues values = new ContentValues();
        values.put("file", file);
        values.put("show", showId);
        values.put("airing_start", airingStart);
        values.put("airing_end", airingEnd);
        values.put("tail_start", tailStart);
        values.put("tail_end", tailEnd);
        values.put("started", started);
        values.put("pid", pid);
        values.put("live", live ? 1 : 0);
        getWritableDatabase().insertWithOnConflict(UNFINISHED, null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized List<Unfinished> getUnfinished() {
        List<Unfinished> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(UNFINISHED, null, null, null, null, null, "started ASC")) {
            while (cursor.moveToNext()) {
                result.add(new Unfinished(cursor.getString(cursor.getColumnIndexOrThrow("file")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("show")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("airing_start")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("airing_end")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("tail_start")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("tail_end")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("started")),
                        cursor.getInt(cursor.getColumnIndexOrThrow("pid")),
                        cursor.getInt(cursor.getColumnIndexOrThrow("live")) != 0));
            }
        }
        return result;
    }

    public synchronized void deleteUnfinished(String file) {
        getWritableDatabase().delete(UNFINISHED, "file = ?", new String[] {file});
    }

    public synchronized void setPendingFinished(long id, long finished) {
        ContentValues values = new ContentValues();
        values.put("finished", finished);
        getWritableDatabase().update(PENDING, values, "id = ?", new String[] {String.valueOf(id)});
    }

    public synchronized void setPendingFile(long id, String file) {
        ContentValues values = new ContentValues();
        values.put("file", file);
        getWritableDatabase().update(PENDING, values, "id = ?", new String[] {String.valueOf(id)});
    }

    public synchronized void deletePending(long id) {
        getWritableDatabase().delete(PENDING, "id = ?", new String[] {String.valueOf(id)});
    }

    private static ContentValues values(Show show) {
        ContentValues values = new ContentValues();
        values.put("station", show.stationItemId);
        values.put("name", show.name);
        values.put("zone", show.zoneId);
        values.put("weekdays", show.weekdays);
        values.put("start_minute", show.startMinute);
        values.put("end_minute", show.endMinute);
        values.put("same_local", show.sameLocalTime ? 1 : 0);
        values.put("mobile", show.allowMobile ? 1 : 0);
        values.put("keep", 0);
        values.put("feed", show.feedId);
        values.put("source", show.sourceUrl);
        values.put("method", show.method);
        values.put("rewind", show.rewindSeconds);
        values.put("mix_in", show.mixIn ? 1 : 0);
        if (show.listenerTag != null) {
            values.put("listener_tag", show.listenerTag);
        }
        return values;
    }

    private static void putPlaysIn(ContentValues values, Set<Long> playsIn) {
        if (playsIn == null) {
            values.putNull("plays_in");
        } else {
            StringBuilder ids = new StringBuilder();
            for (long id : playsIn) {
                ids.append(ids.length() > 0 ? "," : "").append(id);
            }
            values.put("plays_in", ids.toString());
        }
    }

    private static Show fromCursor(Cursor cursor) {
        Show show = new Show();
        show.id = cursor.getLong(cursor.getColumnIndexOrThrow("id"));
        show.stationItemId = cursor.getLong(cursor.getColumnIndexOrThrow("station"));
        show.name = cursor.getString(cursor.getColumnIndexOrThrow("name"));
        show.zoneId = cursor.getString(cursor.getColumnIndexOrThrow("zone"));
        show.weekdays = cursor.getInt(cursor.getColumnIndexOrThrow("weekdays"));
        show.startMinute = cursor.getInt(cursor.getColumnIndexOrThrow("start_minute"));
        show.endMinute = cursor.getInt(cursor.getColumnIndexOrThrow("end_minute"));
        show.sameLocalTime = cursor.getInt(cursor.getColumnIndexOrThrow("same_local")) != 0;
        show.allowMobile = cursor.getInt(cursor.getColumnIndexOrThrow("mobile")) != 0;
        show.feedId = cursor.getLong(cursor.getColumnIndexOrThrow("feed"));
        show.sourceUrl = cursor.getString(cursor.getColumnIndexOrThrow("source"));
        show.method = cursor.getString(cursor.getColumnIndexOrThrow("method"));
        show.rewindSeconds = cursor.getLong(cursor.getColumnIndexOrThrow("rewind"));
        show.status = cursor.getString(cursor.getColumnIndexOrThrow("status"));
        show.preferLiveNext = cursor.getInt(cursor.getColumnIndexOrThrow("prefer_live")) != 0;
        show.lastSavedAiring = cursor.getLong(cursor.getColumnIndexOrThrow("last_saved"));
        show.lastMissedAiring = cursor.getLong(cursor.getColumnIndexOrThrow("last_missed"));
        show.mixIn = cursor.getInt(cursor.getColumnIndexOrThrow("mix_in")) != 0;
        show.listenerTag = cursor.getString(cursor.getColumnIndexOrThrow("listener_tag"));
        // Written only through setStopped and setSkipAiring, never by update(), so a show loaded earlier
        // can't undo them.
        show.stopped = cursor.getInt(cursor.getColumnIndexOrThrow("stopped")) != 0;
        show.skipAiring = cursor.getLong(cursor.getColumnIndexOrThrow("skip_airing"));
        show.created = cursor.getLong(cursor.getColumnIndexOrThrow("created"));
        int playsIn = cursor.getColumnIndexOrThrow("plays_in");
        if (!cursor.isNull(playsIn)) {
            show.playsIn = new LinkedHashSet<>();
            for (String id : cursor.getString(playsIn).split(",")) {
                try {
                    show.playsIn.add(Long.parseLong(id.trim()));
                } catch (NumberFormatException ignored) {
                    // skip
                }
            }
        }
        return show;
    }
}
