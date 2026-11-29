package de.danoeh.antennapod.playback.service.internal;

import android.util.Log;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.util.NullableType;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.source.TrackGroupArray;
import androidx.media3.exoplayer.trackselection.ExoTrackSelection;
import androidx.media3.exoplayer.upstream.DefaultAllocator;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * 1.0.12: how much streamed media is held in memory, by kind of episode.
 *
 * <p>Audio (anything without a picture track) buffers exactly as before 1.0.11: up to 1 to 3 hours, stopped by
 * Media3's own byte target worked out from the tracks (about 13 MB for sound), with 5 minutes kept behind for a
 * quick rewind.
 *
 * <p>A video episode (it has a picture track, whether the video screen is open or not) keeps 1.0.11's settings:
 * a 48 MB target, with 1 minute kept behind (BackBufferMediaSource trims the rest, as the player reads the back
 * buffer length only once). A video played as sound still holds its picture data, as picture and sound come in
 * one file, so audio's 13 MB and 5 minutes would leave nothing for the time ahead.
 *
 * <p>The target is worked out again at every track selection (a new episode, the picture switched on or off),
 * so changing never interrupts playback; whatever is already buffered plays out.
 */
@OptIn(markerClass = UnstableApi.class)
public class YonderLoadControl extends DefaultLoadControl {
    private static final String TAG = "YonderBuffer";
    private static final int MIN_BUFFER_MS = (int) TimeUnit.HOURS.toMillis(1);
    private static final int MAX_BUFFER_MS = (int) TimeUnit.HOURS.toMillis(3);
    private static final int STREAM_START_BUFFER_MS = 1000;
    /** Kept behind the listener: audio's length (as before 1.0.11), and what the player is told. */
    public static final int BACK_BUFFER_MS = (int) TimeUnit.MINUTES.toMillis(5);
    /** Kept behind while a video episode plays: it counts towards the 48 MB. */
    public static final int VIDEO_BACK_BUFFER_MS = 60_000;
    /** A video episode's byte target: a couple of minutes ahead of a 720p video podcast. */
    public static final int VIDEO_TARGET_BUFFER_BYTES = 48 * 1024 * 1024;

    private volatile boolean picture = false;
    private Boolean loggedPicture = null;
    private int loggedTarget = C.LENGTH_UNSET;

    public YonderLoadControl() {
        super(new DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
                MIN_BUFFER_MS, MIN_BUFFER_MS,
                MAX_BUFFER_MS, MAX_BUFFER_MS,
                STREAM_START_BUFFER_MS, STREAM_START_BUFFER_MS,
                DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS, DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
                C.LENGTH_UNSET,
                false, false,
                BACK_BUFFER_MS, true);
    }

    /** Whether these tracks include a picture (a video episode). Chapter images (MJPEG) don't count. */
    public static boolean hasPicture(TrackGroupArray groups) {
        for (int i = 0; i < groups.length; i++) {
            TrackGroup group = groups.get(i);
            if (group.type != C.TRACK_TYPE_VIDEO || group.length == 0) {
                continue;
            }
            Format format = group.getFormat(0);
            if (!MimeTypes.VIDEO_MJPEG.equals(format.sampleMimeType)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void onTracksSelected(LoadControl.Parameters parameters, TrackGroupArray trackGroups,
            @NullableType ExoTrackSelection[] trackSelections) {
        picture = hasPicture(trackGroups);
        super.onTracksSelected(parameters, trackGroups, trackSelections);
    }

    @Override
    protected int calculateTargetBufferBytes(LoadControl.Parameters parameters,
            @NullableType ExoTrackSelection[] trackSelectionArray) {
        boolean video = picture;
        int target = video ? VIDEO_TARGET_BUFFER_BYTES
                : super.calculateTargetBufferBytes(parameters, trackSelectionArray);
        if (loggedPicture == null || loggedPicture != video || loggedTarget != target) {
            loggedPicture = video;
            loggedTarget = target;
            Log.i(TAG, String.format(Locale.US, "Buffer mode: %s, target %.1f MB, %d s kept behind",
                    video ? "video" : "audio", target / (1024.0 * 1024.0),
                    (video ? VIDEO_BACK_BUFFER_MS : BACK_BUFFER_MS) / 1000));
        }
        return target;
    }
}
