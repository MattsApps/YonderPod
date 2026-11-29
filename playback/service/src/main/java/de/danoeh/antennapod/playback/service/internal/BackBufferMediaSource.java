package de.danoeh.antennapod.playback.service.internal;

import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.StreamKey;
import androidx.media3.common.util.NullableType;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.LoadingInfo;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.source.MediaPeriod;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.SampleStream;
import androidx.media3.exoplayer.source.TrackGroupArray;
import androidx.media3.exoplayer.source.WrappingMediaSource;
import androidx.media3.exoplayer.trackselection.ExoTrackSelection;
import androidx.media3.exoplayer.upstream.Allocator;

import java.io.IOException;
import java.util.List;

/**
 * 1.0.12: a video episode keeps 1 minute behind the listener, audio keeps 5. The player reads the back buffer
 * length once, when it's built (YonderLoadControl.BACK_BUFFER_MS, audio's), and then asks each period to discard
 * what's older than that. For a video episode this moves that point forward, so only the last minute is kept.
 * Only the player's regular back buffer calls (toKeyframe true) are moved; its emergency "discard everything
 * behind" call (toKeyframe false, at the playing position) passes straight through.
 */
@OptIn(markerClass = UnstableApi.class)
public class BackBufferMediaSource extends WrappingMediaSource {
    private static final long TRIM_US = 1000L
            * (YonderLoadControl.BACK_BUFFER_MS - YonderLoadControl.VIDEO_BACK_BUFFER_MS);

    public BackBufferMediaSource(MediaSource mediaSource) {
        super(mediaSource);
    }

    @Override
    public MediaPeriod createPeriod(MediaPeriodId id, Allocator allocator, long startPositionUs) {
        return new Period(mediaSource.createPeriod(id, allocator, startPositionUs));
    }

    @Override
    public void releasePeriod(MediaPeriod mediaPeriod) {
        mediaSource.releasePeriod(((Period) mediaPeriod).mediaPeriod);
    }

    private static final class Period implements MediaPeriod, MediaPeriod.Callback {
        final MediaPeriod mediaPeriod;
        @Nullable private MediaPeriod.Callback callback;
        private volatile boolean picture = false;

        Period(MediaPeriod mediaPeriod) {
            this.mediaPeriod = mediaPeriod;
        }

        @Override
        public void prepare(MediaPeriod.Callback callback, long positionUs) {
            this.callback = callback;
            mediaPeriod.prepare(this, positionUs);
        }

        @Override
        public void maybeThrowPrepareError() throws IOException {
            mediaPeriod.maybeThrowPrepareError();
        }

        @Override
        public TrackGroupArray getTrackGroups() {
            return mediaPeriod.getTrackGroups();
        }

        @Override
        public List<StreamKey> getStreamKeys(List<ExoTrackSelection> trackSelections) {
            return mediaPeriod.getStreamKeys(trackSelections);
        }

        @Override
        public long selectTracks(@NullableType ExoTrackSelection[] selections, boolean[] mayRetainStreamFlags,
                @NullableType SampleStream[] streams, boolean[] streamResetFlags, long positionUs) {
            return mediaPeriod.selectTracks(selections, mayRetainStreamFlags, streams, streamResetFlags,
                    positionUs);
        }

        @Override
        public void discardBuffer(long positionUs, boolean toKeyframe) {
            // positionUs is the playing position minus audio's 5 minutes; for video, keep only the last minute.
            mediaPeriod.discardBuffer(picture && toKeyframe ? positionUs + TRIM_US : positionUs, toKeyframe);
        }

        @Override
        public long readDiscontinuity() {
            return mediaPeriod.readDiscontinuity();
        }

        @Override
        public long seekToUs(long positionUs) {
            return mediaPeriod.seekToUs(positionUs);
        }

        @Override
        public long getAdjustedSeekPositionUs(long positionUs, SeekParameters seekParameters) {
            return mediaPeriod.getAdjustedSeekPositionUs(positionUs, seekParameters);
        }

        @Override
        public long getBufferedPositionUs() {
            return mediaPeriod.getBufferedPositionUs();
        }

        @Override
        public long getNextLoadPositionUs() {
            return mediaPeriod.getNextLoadPositionUs();
        }

        @Override
        public boolean continueLoading(LoadingInfo loadingInfo) {
            return mediaPeriod.continueLoading(loadingInfo);
        }

        @Override
        public boolean isLoading() {
            return mediaPeriod.isLoading();
        }

        @Override
        public void reevaluateBuffer(long positionUs) {
            mediaPeriod.reevaluateBuffer(positionUs);
        }

        @Override
        public long setEndPositionUs(long endPositionUs) {
            return mediaPeriod.setEndPositionUs(endPositionUs);
        }

        @Override
        public void onPrepared(MediaPeriod source) {
            picture = YonderLoadControl.hasPicture(mediaPeriod.getTrackGroups());
            if (callback != null) {
                callback.onPrepared(this);
            }
        }

        @Override
        public void onContinueLoadingRequested(MediaPeriod source) {
            if (callback != null) {
                callback.onContinueLoadingRequested(this);
            }
        }
    }
}
