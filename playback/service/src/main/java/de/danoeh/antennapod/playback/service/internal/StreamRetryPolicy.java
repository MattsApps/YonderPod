package de.danoeh.antennapod.playback.service.internal;

import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;

import java.io.EOFException;

/**
 * 1.0.32: how a stream being played is tried again. Media3's own limits gave up within seconds when the signal
 * dropped, and after about 35 seconds on a station that never answered. A stream now keeps trying, at most 5
 * seconds apart, until the player service gives up on it. An answer that won't change (not there, or an episode's
 * file that ends early) still ends it after the usual 4 tries. Recording has its own retries, not these.
 */
@OptIn(markerClass = UnstableApi.class)
public class StreamRetryPolicy extends DefaultLoadErrorHandlingPolicy {
    private static final int USUAL_TRIES = 3;
    private final boolean live;

    public StreamRetryPolicy(boolean live) {
        super(Integer.MAX_VALUE);
        this.live = live;
    }

    @Override
    public long getRetryDelayMsFor(@NonNull LoadErrorInfo loadErrorInfo) {
        if (loadErrorInfo.errorCount > USUAL_TRIES && wontChange(loadErrorInfo.exception)) {
            return C.TIME_UNSET;
        }
        return super.getRetryDelayMsFor(loadErrorInfo);
    }

    private boolean wontChange(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpDataSource.InvalidResponseCodeException) {
                int code = ((HttpDataSource.InvalidResponseCodeException) cause).responseCode;
                return code >= 400 && code < 500 && code != 408 && code != 429;
            }
            if (!live && cause instanceof EOFException) {
                return true;
            }
        }
        return false;
    }
}
