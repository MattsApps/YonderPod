package de.danoeh.antennapod.playback.service;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.URLUtil;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.net.common.NetworkUtils;
import de.danoeh.antennapod.smartplay.support.NextInShow;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.NextUpPreferences;

/**
 * The one "what plays next" rule. Every route asks it: an episode ending, skip to next, and play pressed
 * with nothing loaded (widget, notification, Bluetooth or other media buttons, the app). No route decides
 * for itself. Call it on a background thread.
 *
 * <p>In order: the next in line in the playlist (the Smart Play's list), then the Smart Play rebuilt if the
 * list ran out. In "I'll choose" mode, or until the listener has chosen, Yonder stops at the end of each
 * episode, and if the Smart Play has nothing it takes the next newer episode of the show just finished,
 * otherwise that show's newest unplayed one (earlier parts first), otherwise nothing ("Nothing new in …").
 *
 * <p>Half-played episodes are left out when Yonder picks, if the listener turned them off. The episode a
 * detour interrupted always resumes. A detour is in no list (0.9.36): after it come its recording's extra
 * parts, then the episode it interrupted, then the Smart Play. Picking an episode yourself never comes here.
 */
public final class NextUpRule {
    private static final String TAG = "NextUpRule";
    private static final int TAKE = 0;
    private static final int LEAVE_OUT = 1;
    private static final int TAKE_AND_ASK = 2;

    private NextUpRule() {
    }

    /** What the rule chose. item is null for nothing. */
    public static final class Choice {
        @Nullable
        public final FeedItem item;
        /** Start playing now (otherwise it's loaded, paused, ready for play). */
        public final boolean play;
        /** NextUpPreferences.QUESTION_* to ask now. */
        public final int questions;
        /** The show with nothing new, for "Nothing new in …". */
        @Nullable
        public final String nothingNewShow;
        public final String reason;
        /** 1.0.25: nothing to play, and something was passed over because it isn't downloaded and we're offline. */
        public final boolean offline;

        Choice(@Nullable FeedItem item, boolean play, int questions, @Nullable String nothingNewShow,
               String reason) {
            this.item = item;
            this.play = play;
            this.questions = questions;
            this.nothingNewShow = nothingNewShow;
            this.reason = reason;
            this.offline = item == null && SKIPPED_OFFLINE.get();
        }
    }

    /** 1.0.25: set when the rule passes over an episode that would stream while the phone is offline. */
    private static final ThreadLocal<Boolean> SKIPPED_OFFLINE = ThreadLocal.withInitial(() -> false);

    /**
     * 1.0.25: offline, an episode that isn't downloaded can't play, so the rule goes on to the next downloaded
     * one. The one passed over keeps its place, isn't marked played and comes round again. Folders, books on the
     * phone and recordings are on the phone, so they always can.
     */
    static boolean cantPlayOffline(FeedItem item) {
        FeedMedia media = item.getMedia();
        if (media == null || media.isDownloaded() || media.isLiveRadio()
                || (item.getFeed() != null && item.getFeed().isLocalFeed())) {
            return false;
        }
        try {
            return NetworkUtils.isOffline();
        } catch (RuntimeException e) {
            return false; // can't tell: try it, as before
        }
    }

    /** "This one isn't downloaded, and you're offline." */
    public static void sayOffline(Context context) {
        Context app = context.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(app,
                app.getString(R.string.playlist_offline_not_downloaded), Toast.LENGTH_LONG).show());
    }

    /** Rebuilds the Smart Play and returns the new playlist (empty if nothing came). */
    public interface Rebuild {
        List<FeedItem> rebuiltQueue(FeedItem ended);
    }

    /**
     * 1.0.5: what comes next in Radio (the next ready recording) or among added files; when those run out in
     * "keep playing", the Podcasts Smart Play. The app notes which world it is then.
     */
    public interface WorldNext {
        @Nullable
        FeedItem after(FeedItem finished, int world);
    }

    @Nullable
    private static volatile WorldNext worldNext;

    /**
     * 1.0.22: what comes after a folder track or a book chapter: the next track or chapter, then (moveOn) the next
     * folder or the next unfinished book. Null if finished is neither. The app notes the Files world then.
     */
    public interface FilesNext {
        @Nullable
        FilesPick after(FeedItem finished, boolean moveOn);
    }

    /** What FilesNext chose. item is null for nothing. sameCollection: still in the folder or book just played. */
    public static final class FilesPick {
        @Nullable
        public final FeedItem item;
        public final boolean sameCollection;
        public final String reason;

        public FilesPick(@Nullable FeedItem item, boolean sameCollection, String reason) {
            this.item = item;
            this.sameCollection = sameCollection;
            this.reason = reason;
        }
    }

    @Nullable
    private static volatile FilesNext filesNext;

    /**
     * 1.0.24: whether a folder track or book chapter was put in a podcast smart play on purpose and played from its
     * list. Then the smart play chooses what's next, not Files.
     */
    public interface SmartPlayOrigin {
        boolean playedFromSmartPlay(FeedItem finished, boolean inList);
    }

    @Nullable
    private static volatile SmartPlayOrigin smartPlayOrigin;

    /**
     * 1.0.32: what to play, already on the phone, when what was pressed (cantPlay) can't play right now. The app
     * looks world by world, and notes the world it chose from. Null for nothing.
     */
    public interface OnPhone {
        @Nullable
        FeedItem next(@Nullable FeedMedia cantPlay);
    }

    @Nullable
    private static volatile OnPhone onPhone;

    public static void setOnPhone(OnPhone next) {
        onPhone = next;
    }

    @Nullable
    static FeedItem nextOnPhone(@Nullable FeedMedia cantPlay) {
        OnPhone hook = onPhone;
        return hook != null ? hook.next(cantPlay) : null;
    }

    /** Plays without the internet. Live radio never does. */
    public static boolean isOnPhone(FeedItem item) {
        FeedMedia media = item.getMedia();
        return media != null && !media.isLiveRadio()
                && (media.localFileAvailable() || URLUtil.isContentUrl(media.getStreamUrl()));
    }

    /** The next in the playlist after an episode, back to the top at its end, that can play now. */
    @Nullable
    public static FeedItem nextOnPhoneIn(List<FeedItem> queue, long afterItemId, Predicate<FeedItem> playable) {
        int at = -1;
        for (int i = 0; i < queue.size(); i++) {
            if (queue.get(i).getId() == afterItemId) {
                at = i;
            }
        }
        for (int step = 1; step <= queue.size(); step++) {
            FeedItem item = queue.get(Math.floorMod(at + step, queue.size()));
            if (item.getId() != afterItemId && playable.test(item) && take(item, false, null)) {
                return item;
            }
        }
        return null;
    }

    public static void setSmartPlayOrigin(SmartPlayOrigin origin) {
        smartPlayOrigin = origin;
    }

    public static void setFilesNext(FilesNext next) {
        filesNext = next;
    }

    public static void setWorldNext(WorldNext next) {
        worldNext = next;
    }

    /**
     * After an episode ended (ended) or the listener skipped to the next (skipped). queue is the playlist as
     * it was before the finished episode was taken out of it.
     */
    public static Choice afterEpisode(FeedItem finished, boolean ended, boolean skipped, List<FeedItem> queue,
                                      Rebuild rebuild) {
        SKIPPED_OFFLINE.set(false);
        boolean asked = NextUpPreferences.isContinuousAsked();
        boolean keep = NextUpPreferences.keepPlaying();
        boolean auto = ended && !skipped;
        // Moving on by itself: only in "keep playing" mode, and only when an episode ends.
        boolean byItself = auto && keep;
        int[] questions = {auto && !asked ? NextUpPreferences.QUESTION_CONTINUOUS : 0};
        String reason = "next in the playlist";
        FeedItem next;
        FilesNext files = filesNext;
        SmartPlayOrigin origin = smartPlayOrigin;
        boolean fromSmartPlay = worldOf(finished) == NextUpPreferences.WORLD_SMART_PLAY && origin != null
                && origin.playedFromSmartPlay(finished, contains(queue, finished.getId()));
        FilesPick pick = files != null && !fromSmartPlay ? files.after(finished, keep || !asked || skipped) : null;
        if (pick != null) {
            return inFiles(finished, pick, auto, skipped, keep, questions);
        }
        int world = worldOf(finished);
        if (world != NextUpPreferences.WORLD_SMART_PLAY) {
            return inWorld(finished, world, auto, skipped, keep, byItself, queue, questions);
        }
        if (!contains(queue, finished.getId())) {
            // A detour (0.9.36: never in any list): its recording's extra parts, then the episode it
            // interrupted, then the Smart Play carries on.
            next = afterDetour(finished, queue, byItself, questions);
            reason = "after a detour";
            if (next == null && auto) {
                next = firstInQueue(rebuild.rebuiltQueue(finished), finished.getId(), byItself, questions);
                reason = "first after rebuilding the Smart Play";
            }
        } else {
            next = afterInQueue(queue, finished, byItself, questions);
        }
        if (next == null && skipped) {
            next = firstInQueue(queue, finished.getId(), false, questions);
        }
        if (next == null && auto && contains(queue, finished.getId())) {
            next = firstInQueue(rebuild.rebuiltQueue(finished), finished.getId(), byItself, questions);
            reason = "first after rebuilding the Smart Play";
        }
        String nothingNew = null;
        if (next == null && auto && !keep) {
            next = fromShow(finished);
            reason = "from " + showTitle(finished);
            if (next == null) {
                nothingNew = showTitle(finished);
                reason = "nothing new in " + nothingNew;
            }
        }
        boolean play = next != null && (skipped || (keep && questions[0] == 0));
        Log.d(TAG, "After " + finished.getTitle() + (skipped ? " (skipped)" : "") + ": "
                + (next != null ? next.getTitle() : "nothing") + ", " + reason
                + (play ? ", playing" : ", stopped") + (questions[0] != 0 ? ", asking " + questions[0] : ""));
        return new Choice(next, play, questions[0], nothingNew, reason);
    }

    /**
     * 1.0.5: started from Radio or an added file on the Files screen. That world carries on (its recording's
     * extra parts, then the next ready recording, or the next added file); what was left never comes back.
     */
    private static Choice inWorld(FeedItem finished, int world, boolean auto, boolean skipped, boolean keep,
                                  boolean byItself, List<FeedItem> queue, int[] questions) {
        FeedItem next = null;
        String reason = "nothing more here";
        if (world == NextUpPreferences.WORLD_RADIO) {
            next = nextKeptPart(finished, byItself, questions);
            if (next != null) {
                reason = "its extra part";
            }
        }
        WorldNext hook = worldNext;
        if (next == null && (auto || skipped) && hook != null) {
            next = hook.after(finished, world);
            reason = "next in this world, or Podcasts";
        }
        boolean play = next != null && (skipped || (keep && questions[0] == 0));
        Log.d(TAG, "After " + finished.getTitle() + (skipped ? " (skipped)" : "") + " in world " + world + ": "
                + (next != null ? next.getTitle() : "nothing") + ", " + reason
                + (play ? ", playing" : ", stopped") + (questions[0] != 0 ? ", asking " + questions[0] : ""));
        return new Choice(next, play, questions[0], null, reason);
    }

    /**
     * 1.0.22: a folder track or book chapter, however it was started. The folder or book plays to its end (also
     * in "I'll choose"), never as a detour. Then, in "keep playing", the next folder or the next unfinished book;
     * it never switches to Podcasts or Radio.
     */
    private static Choice inFiles(FeedItem finished, FilesPick pick, boolean auto, boolean skipped, boolean keep,
                                  int[] questions) {
        boolean play;
        int ask;
        if (pick.sameCollection) {
            ask = 0;
            play = pick.item != null && (auto || skipped || keep);
        } else {
            ask = questions[0];
            play = pick.item != null && (skipped || (keep && ask == 0));
        }
        Log.d(TAG, "After " + finished.getTitle() + (skipped ? " (skipped)" : "") + " in Files: "
                + (pick.item != null ? pick.item.getTitle() : "nothing") + ", " + pick.reason
                + (play ? ", playing" : ", stopped") + (ask != 0 ? ", asking " + ask : ""));
        return new Choice(pick.item, play, ask, null, pick.reason);
    }

    /** Which world the finished item was played from: Radio or added files only if started there. */
    private static int worldOf(FeedItem finished) {
        int world = NextUpPreferences.getWorld();
        FeedMedia media = finished.getMedia();
        if (world == NextUpPreferences.WORLD_SMART_PLAY || media == null || media.isLiveRadio()) {
            return NextUpPreferences.WORLD_SMART_PLAY;
        }
        if (media.getId() == NextUpPreferences.getWorldStart()
                || (world == NextUpPreferences.WORLD_RADIO
                && NextUpPreferences.getDetourKept().contains(finished.getId()))) {
            return world;
        }
        return NextUpPreferences.WORLD_SMART_PLAY;
    }

    /**
     * Play pressed with nothing loaded: what to load. The episode last loaded (in PlaybackPreferences)
     * comes before this; this is only for when there isn't one.
     */
    public static Choice whenNothingLoaded() {
        SKIPPED_OFFLINE.set(false);
        FeedItem next = firstInQueue(DBReader.getQueue(), -1, false, null);
        String reason = "first in the playlist";
        if (next == null && !NextUpPreferences.keepPlaying()) {
            long lastId = NextUpPreferences.getLastFinished();
            FeedItem last = lastId > 0 ? DBReader.getFeedItem(lastId) : null;
            if (last != null) {
                next = fromShow(last);
                reason = "from " + showTitle(last);
            }
        }
        String nothingNew = next == null ? NextUpPreferences.getNothingNew() : null;
        Log.d(TAG, "Nothing loaded: " + (next != null ? next.getTitle() : "nothing") + ", " + reason);
        return new Choice(next, true, 0, nothingNew, reason);
    }

    /** "Nothing new in <show>", briefly, when play is pressed and there's nothing to play. */
    public static void sayNothingNew(Context context, String show) {
        Context app = context.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(app,
                app.getString(R.string.next_up_nothing_new, show), Toast.LENGTH_SHORT).show());
    }

    /** The first episode in the playlist the rule would play, for showing on the home screen. */
    @Nullable
    public static FeedItem firstInPlaylist(List<FeedItem> queue) {
        return firstInQueue(queue, -1, false, null);
    }

    /** 1.0.22: the detour's next extra part, in time order (kept beside the detour, never in a list). */
    @Nullable
    private static FeedItem nextKeptPart(FeedItem finished, boolean byItself, int[] questions) {
        List<FeedItem> parts = new ArrayList<>();
        for (long id : NextUpPreferences.getDetourKept()) {
            FeedItem part = id != finished.getId() ? DBReader.getFeedItem(id) : null;
            if (part != null && !part.isPlayed()) {
                parts.add(part);
            }
        }
        Collections.sort(parts, (a, b) -> Long.compare(Media3PlaybackService.partStart(a),
                Media3PlaybackService.partStart(b)));
        for (FeedItem part : parts) {
            if (take(part, byItself, questions)) {
                return part;
            }
        }
        return null;
    }

    @Nullable
    private static FeedItem afterDetour(FeedItem finished, List<FeedItem> queue, boolean byItself,
                                        int[] questions) {
        FeedItem part = nextKeptPart(finished, byItself, questions);
        if (part != null) {
            return part;
        }
        long resumeId = NextUpPreferences.getDetourResume();
        if (resumeId > 0) {
            FeedMedia resume = DBReader.getFeedMedia(resumeId);
            if (resume != null && resume.getItem() != null && !resume.getItem().isPlayed()
                    && !resume.isLiveRadio() && !cantPlayOffline(resume.getItem())) {
                return resume.getItem();
            }
        }
        return firstInQueue(queue, -1, byItself, questions);
    }

    private static boolean contains(List<FeedItem> queue, long itemId) {
        for (FeedItem item : queue) {
            if (item.getId() == itemId) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static FeedItem afterInQueue(List<FeedItem> queue, FeedItem finished, boolean byItself,
                                         int[] questions) {
        boolean passed = false;
        for (FeedItem item : queue) {
            if (item.getId() == finished.getId()) {
                passed = true;
                continue;
            }
            if (passed && take(item, byItself, questions)) {
                return item;
            }
        }
        return null;
    }

    @Nullable
    private static FeedItem firstInQueue(List<FeedItem> queue, long except, boolean byItself,
                                         @Nullable int[] questions) {
        for (FeedItem item : queue) {
            if (item.getId() != except && take(item, byItself, questions)) {
                return item;
            }
        }
        return null;
    }

    private static boolean take(FeedItem item, boolean byItself, @Nullable int[] questions) {
        FeedMedia media = item.getMedia();
        if (media == null || media.isLiveRadio()) {
            return false;
        }
        if (cantPlayOffline(item)) {
            SKIPPED_OFFLINE.set(true);
            return false;
        }
        switch (halfPlayed(item, byItself)) {
            case LEAVE_OUT:
                return false;
            case TAKE_AND_ASK:
                if (questions != null) {
                    questions[0] |= NextUpPreferences.QUESTION_HALF_PLAYED;
                }
                return true;
            case TAKE:
            default:
                return true;
        }
    }

    private static int halfPlayed(FeedItem item, boolean byItself) {
        if (!item.isInProgress() || item.getMedia().getId() == NextUpPreferences.getDetourResume()) {
            return TAKE;
        }
        if (!NextUpPreferences.isHalfPlayedAsked()) {
            // The first time Yonder is about to move into a half-played episode by itself: stop there, ask.
            return byItself ? TAKE_AND_ASK : TAKE;
        }
        return NextUpPreferences.includeHalfPlayed() ? TAKE : LEAVE_OUT;
    }

    /** "I'll choose" when the Smart Play has nothing: from the show just finished. */
    @Nullable
    private static FeedItem fromShow(FeedItem finished) {
        Feed feed = DBReader.getFeed(finished.getFeedId(), false, 0, Integer.MAX_VALUE);
        if (feed == null || feed.getItems() == null) {
            return null;
        }
        boolean leaveOutHalf = NextUpPreferences.isHalfPlayedAsked() && !NextUpPreferences.includeHalfPlayed();
        List<NextInShow.Episode> episodes = new ArrayList<>();
        Map<Long, FeedItem> byId = new HashMap<>();
        for (FeedItem item : feed.getItems()) {
            if (item.getMedia() == null || item.getMedia().isLiveRadio()) {
                continue;
            }
            byId.put(item.getId(), item);
            episodes.add(new NextInShow.Episode(item.getId(), item.getTitle(), date(item), item.isPlayed(),
                    leaveOutHalf && item.isInProgress()));
        }
        NextInShow.Episode pick = NextInShow.choose(episodes, finished.getId(), date(finished));
        return pick != null ? byId.get(pick.id) : null;
    }

    private static long date(FeedItem item) {
        return item.getPubDate() != null ? item.getPubDate().getTime() : 0;
    }

    private static String showTitle(FeedItem item) {
        Feed feed = item.getFeed() != null ? item.getFeed() : DBReader.getFeed(item.getFeedId(), false, 0, 0);
        return feed != null && feed.getTitle() != null ? feed.getTitle() : "";
    }
}
