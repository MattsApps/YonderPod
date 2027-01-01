package de.danoeh.antennapod.playback.service.internal;

import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.TransferListener;
import de.danoeh.antennapod.playback.base.RadioStarts;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 1.0.35: live radio's requests. A first connection is sometimes lost, and Media3 waited 8 seconds for each of a
 * station's addresses before it tried again. The first two tries of a request now wait 3 seconds for each address;
 * after that it's the usual 8, so a truly slow connection still gets through. How long to wait for an answer once
 * connected hasn't changed, and StreamRetryPolicy still decides when to try again. Each request is noted in the
 * diary of starts (debug builds).
 */
@OptIn(markerClass = UnstableApi.class)
public final class LiveRadioDataSource implements DataSource {
    private static final int QUICK_CONNECT_MS = 3000;
    private static final int QUICK_TRIES = 2;
    private static final int MAX_NOTED = 50;
    private static final Map<String, Integer> FAILED_TRIES = new HashMap<>();
    private static int listen = 0;

    private final DefaultHttpDataSource.Factory http;
    private final List<TransferListener> listeners = new ArrayList<>();
    @Nullable
    private DataSource source;
    @Nullable
    private RadioStarts.Request noted;

    public static final class Factory implements DataSource.Factory {
        private final DefaultHttpDataSource.Factory http;

        public Factory(DefaultHttpDataSource.Factory http) {
            this.http = http;
        }

        @NonNull
        @Override
        public DataSource createDataSource() {
            return new LiveRadioDataSource(http);
        }
    }

    private LiveRadioDataSource(DefaultHttpDataSource.Factory http) {
        this.http = http;
    }

    /** Play was pressed, or the sound dropped out: every request has its two quick tries again. */
    public static void newWait() {
        synchronized (FAILED_TRIES) {
            listen++;
            FAILED_TRIES.clear();
        }
    }

    @Override
    public void addTransferListener(@NonNull TransferListener transferListener) {
        listeners.add(transferListener);
    }

    @Override
    public long open(@NonNull DataSpec dataSpec) throws IOException {
        String address = dataSpec.uri.toString();
        int failed;
        int thisListen;
        synchronized (FAILED_TRIES) {
            Integer before = FAILED_TRIES.get(address);
            failed = before != null ? before : 0;
            thisListen = listen;
        }
        int connectLimit = failed < QUICK_TRIES ? QUICK_CONNECT_MS
                : DefaultHttpDataSource.DEFAULT_CONNECT_TIMEOUT_MILLIS;
        DataSource opening;
        synchronized (http) {
            opening = http.setConnectTimeoutMs(connectLimit).createDataSource();
        }
        for (TransferListener listener : listeners) {
            opening.addTransferListener(listener);
        }
        source = opening;
        noted = RadioStarts.request(address, failed + 1, connectLimit);
        try {
            long length = opening.open(dataSpec);
            synchronized (FAILED_TRIES) {
                FAILED_TRIES.remove(address);
            }
            if (noted != null) {
                noted.answered(String.valueOf(opening.getUri()));
            }
            return length;
        } catch (IOException | RuntimeException e) {
            synchronized (FAILED_TRIES) {
                // A request left over from before can still fail after play was pressed again.
                if (thisListen == listen) {
                    if (FAILED_TRIES.size() >= MAX_NOTED) {
                        FAILED_TRIES.clear();
                    }
                    FAILED_TRIES.put(address, failed + 1);
                }
            }
            if (noted != null) {
                noted.failed(e);
            }
            throw e;
        }
    }

    @Override
    public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
        if (source == null) {
            throw new IOException("Not open");
        }
        try {
            int read = source.read(buffer, offset, length);
            if (read == C.RESULT_END_OF_INPUT && noted != null) {
                noted.finished();
            }
            return read;
        } catch (IOException e) {
            if (noted != null) {
                noted.failed(e);
            }
            throw e;
        }
    }

    @Nullable
    @Override
    public Uri getUri() {
        return source != null ? source.getUri() : null;
    }

    @NonNull
    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return source != null ? source.getResponseHeaders() : Collections.emptyMap();
    }

    @Override
    public void close() throws IOException {
        DataSource closing = source;
        source = null;
        if (noted != null) {
            noted.finished();
            noted = null;
        }
        if (closing != null) {
            closing.close();
        }
    }
}
