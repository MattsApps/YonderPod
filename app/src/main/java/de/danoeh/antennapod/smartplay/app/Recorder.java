package de.danoeh.antennapod.smartplay.app;

import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.util.Log;

import androidx.annotation.Nullable;

import org.apache.commons.io.FileUtils;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import de.danoeh.antennapod.smartplay.radio.AdtsFrames;
import de.danoeh.antennapod.smartplay.radio.AudioSniff;
import de.danoeh.antennapod.smartplay.radio.HlsSegments;
import de.danoeh.antennapod.smartplay.radio.Mp4AudioWriter;
import de.danoeh.antennapod.smartplay.radio.RecordingCipher;
import de.danoeh.antennapod.smartplay.radio.RecordingKeys;
import de.danoeh.antennapod.smartplay.radio.RecordingRules;
import de.danoeh.antennapod.smartplay.radio.RewindWindow;
import de.danoeh.antennapod.smartplay.radio.ShowTimes;
import de.danoeh.antennapod.smartplay.radio.StreamLinks;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public final class Recorder {
    private static final String TAG = "Recorder";
    private static final long LATE_START_TOLERANCE = 5 * 60_000L;
    private static final String PART = ".part";

    public static final class Saved {
        public final File file;
        public final String mimeType;

        Saved(File file, String mimeType) {
            this.file = file;
            this.mimeType = mimeType;
        }
    }

    /** What a recording did, for its summary line in the check log (1.0.14). */
    public static final class Stats {
        /** The media playlist actually recorded from. */
        public volatile String recordedFrom = "";
        public volatile int segments;
        public volatile int missed;
        public volatile int retried;
        public volatile int failed;
    }

    public static class NotYetException extends IOException {
        NotYetException() {
            super("The show isn't in the stream yet");
        }
    }

    public static class GoneException extends IOException {
        GoneException() {
            super("The show is no longer in the stream");
        }
    }

    public static class UnsupportedException extends IOException {
        UnsupportedException(String message) {
            super(message);
        }
    }

    public interface StopSignal {
        boolean shouldStop();
    }

    private Recorder() {
    }

    /** Where a recording is written while it's being made: encrypted from the first byte. */
    static File partFile(File folder, String name) {
        return new File(folder, name + PART + RecordingCipher.EXTENSION);
    }

    /** Where a finished recording goes. */
    static File finalFile(File folder, String name) {
        return new File(folder, name + RecordingCipher.EXTENSION);
    }

    /** The finished name for a part file, or null if it isn't one. */
    @Nullable
    static File finalFileFor(File part) {
        String suffix = PART + RecordingCipher.EXTENSION;
        String name = part.getName();
        if (!name.endsWith(suffix)) {
            return null;
        }
        return new File(part.getParentFile(), name.substring(0, name.length() - suffix.length())
                + RecordingCipher.EXTENSION);
    }

    static boolean isPartFile(File file) {
        return file.getName().endsWith(PART + RecordingCipher.EXTENSION);
    }

    /** Encrypts everything written to it. Unbuffered, so what has arrived is on disk if Yonder is closed. */
    private static OutputStream encryptedOutput(File file) throws IOException {
        FileOutputStream out = new FileOutputStream(file);
        try {
            return RecordingCipher.writer(out, RecordingKeys.get());
        } catch (IOException e) {
            out.close();
            throw e;
        }
    }

    public static Saved burst(String sourceUrl, int maxBitrate, ShowTimes.Airing airing, File part)
            throws IOException {
        return burst(sourceUrl, maxBitrate, airing, part, new Stats());
    }

    public static Saved burst(String sourceUrl, int maxBitrate, ShowTimes.Airing airing, File part, Stats stats)
            throws IOException {
        String mediaUrl = mediaPlaylistUrl(sourceUrl, maxBitrate);
        stats.recordedFrom = mediaUrl;
        HlsSegments.Playlist playlist = HlsSegments.parse(text(mediaUrl), System.currentTimeMillis());
        if (playlist.isEncrypted()) {
            throw new UnsupportedException("Encrypted stream");
        }
        if (!playlist.hasClockTimes()) {
            throw new UnsupportedException("No broadcast times in the stream");
        }
        long from = airing.getStart() - RecordingRules.LIVE_PADDING_MILLIS;
        long to = airing.getEnd() + RecordingRules.LIVE_PADDING_MILLIS;
        List<HlsSegments.Segment> segments = playlist.getSegments();
        if (segments.isEmpty() || segments.get(segments.size() - 1).getEnd() < airing.getEnd()) {
            throw new NotYetException();
        }
        if (segments.get(0).getStart() > airing.getStart() + LATE_START_TOLERANCE) {
            throw new GoneException();
        }
        try (OutputStream out = encryptedOutput(part)) {
            if (playlist.getInitUri() != null) {
                copy(StreamLinks.resolve(mediaUrl, playlist.getInitUri()), out);
            }
            List<HlsSegments.Segment> chosen = playlist.between(from, to);
            note(part, "Burst: " + chosen.size() + " segments");
            stats.segments = chosen.size();
            for (int i = 1; i < chosen.size(); i++) {
                long gap = chosen.get(i).getStart() - chosen.get(i - 1).getEnd();
                if (Math.abs(gap) > 100) {
                    note(part, "Burst: clock gap of " + gap + " ms before segment " + chosen.get(i).getSequence());
                }
            }
            for (HlsSegments.Segment segment : chosen) {
                copy(StreamLinks.resolve(mediaUrl, segment.getUri()), out);
            }
        }
        return finish(part);
    }

    /**
     * Records a live stream into part (encrypted as it's written) until stop says so, then finishes it.
     * If Yonder is closed part-way, the part file stays, encrypted, and is finished next time Yonder starts.
     */
    public static Saved recordLive(String url, String mimeType, File part, StopSignal stop) throws IOException {
        return recordLive(url, mimeType, part, stop, new Stats());
    }

    public static Saved recordLive(String url, String mimeType, File part, StopSignal stop, Stats stats)
            throws IOException {
        stats.recordedFrom = url;
        boolean hls = "application/x-mpegURL".equalsIgnoreCase(mimeType)
                || url.toLowerCase(Locale.ROOT).contains(".m3u8");
        if (hls) {
            return recordHls(url, part, stop, stats);
        }
        if ("application/dash+xml".equalsIgnoreCase(mimeType)) {
            throw new UnsupportedException("DASH streams can't be recorded yet");
        }
        return recordProgressive(url, part, stop);
    }

    /** Tries for a segment that failed: a couple more, a second apart, while it's surely still listed. */
    private static final int SEGMENT_RETRIES = 2;
    /** A playlist longer than this can rewind, so polling it less often loses nothing (and saves data). */
    private static final long LONG_PLAYLIST_MILLIS = 10 * 60_000L;
    private static final long LONG_PLAYLIST_POLL_MILLIS = 30_000L;

    private static Saved recordHls(String url, File part, StopSignal stop, Stats stats) throws IOException {
        String mediaUrl = mediaPlaylistUrl(url, Integer.MAX_VALUE);
        stats.recordedFrom = mediaUrl;
        Set<Long> done = new HashSet<>();
        long lastSequence = -1;
        note(part, "Live: recording HLS from " + mediaUrl.replaceAll("\\?.*", ""));
        boolean wroteInit = false;
        try (OutputStream out = encryptedOutput(part)) {
            while (!stop.shouldStop()) {
                HlsSegments.Playlist playlist;
                try {
                    playlist = HlsSegments.parse(text(mediaUrl), System.currentTimeMillis());
                } catch (IOException e) {
                    note(part, "Live: playlist fetch failed, retrying: " + e.getMessage());
                    RecordingGaps.Watch watch = RecordingGaps.current();
                    if (watch != null) {
                        watch.error(e);
                    }
                    sleep(5000, stop);
                    continue;
                }
                if (playlist.isEncrypted()) {
                    throw new UnsupportedException("Encrypted stream");
                }
                List<HlsSegments.Segment> all = playlist.getSegments();
                long listedMillis = all.isEmpty() ? 0 : all.get(all.size() - 1).getEnd() - all.get(0).getStart();
                if (lastSequence < 0 && !all.isEmpty()) {
                    note(part, "Live: the playlist holds " + all.size() + " segments, " + listedMillis / 1000 + " s");
                }
                if (!wroteInit && playlist.getInitUri() != null) {
                    copy(StreamLinks.resolve(mediaUrl, playlist.getInitUri()), out);
                    wroteInit = true;
                }
                for (HlsSegments.Segment segment : all) {
                    if (stop.shouldStop()) {
                        break;
                    }
                    if (done.isEmpty() && segment != all.get(all.size() - 1)) {
                        continue;
                    }
                    if (done.add(segment.getSequence())) {
                        if (lastSequence >= 0 && segment.getSequence() > lastSequence + 1) {
                            long gone = segment.getSequence() - lastSequence - 1;
                            stats.missed += (int) gone;
                            note(part, "Live: " + gone
                                    + " segments had left the playlist before segment " + segment.getSequence());
                            RecordingGaps.Watch watch = RecordingGaps.current();
                            if (watch != null) {
                                // Their own lengths are gone with them: the segments around them stand in.
                                watch.missingBetween(segment.getStart() - gone * segment.getDurationMillis(),
                                        segment.getStart());
                            }
                        }
                        lastSequence = Math.max(lastSequence, segment.getSequence());
                        byte[] audio = fetchSegment(StreamLinks.resolve(mediaUrl, segment.getUri()), part,
                                segment.getSequence(), stats);
                        RecordingGaps.Watch watch = RecordingGaps.current();
                        if (audio != null) {
                            out.write(audio);
                            stats.segments++;
                            if (watch != null) {
                                watch.received();
                            }
                        } else if (watch != null) {
                            watch.missingBetween(segment.getStart(), segment.getEnd());
                        }
                    }
                }
                long pause = listedMillis > LONG_PLAYLIST_MILLIS ? LONG_PLAYLIST_POLL_MILLIS
                        : Math.max(1000, playlist.getTargetDurationMillis() / 2);
                sleep(pause, stop);
            }
        } catch (UnsupportedException e) {
            FileUtils.deleteQuietly(part);
            throw e;
        }
        if (done.isEmpty()) {
            FileUtils.deleteQuietly(part);
            throw new IOException("Nothing was recorded");
        }
        return finish(part);
    }

    /**
     * Downloads one segment whole before any of it is written, so a dropped connection never leaves half a
     * segment in the recording. A failure is tried again a couple of times, a second apart; returns null if
     * it never came.
     */
    @Nullable
    private static byte[] fetchSegment(String url, File part, long sequence, Stats stats) {
        for (int attempt = 0; ; attempt++) {
            try {
                byte[] audio = bytes(url);
                if (attempt > 0) {
                    note(part, "Live: segment " + sequence + " came on try " + (attempt + 1));
                }
                return audio;
            } catch (IOException e) {
                RecordingGaps.Watch watch = RecordingGaps.current();
                if (watch != null) {
                    watch.error(e);
                }
                if (attempt >= SEGMENT_RETRIES) {
                    stats.failed++;
                    note(part, "Live: segment " + sequence + " failed after " + (attempt + 1) + " tries: "
                            + e.getMessage());
                    return null;
                }
                stats.retried++;
                note(part, "Live: segment " + sequence + " failed, trying again: " + e.getMessage());
                sleep(1000);
            }
        }
    }

    private static Saved recordProgressive(String url, File part, StopSignal stop) throws IOException {
        long written = 0;
        RecordingGaps.Watch watch = RecordingGaps.current();
        // 1.0.15: from the last audio before a drop (or stall) to the first audio after it is missed time.
        long lastAudio = 0;
        boolean dropped = false;
        try (OutputStream out = encryptedOutput(part)) {
            while (!stop.shouldStop()) {
                Request request = new Request.Builder().url(url).build();
                try (Response response = RecordingHttp.client().newBuilder()
                        .readTimeout(30, TimeUnit.SECONDS).build().newCall(request).execute()) {
                    ResponseBody body = response.body();
                    if (!response.isSuccessful() || body == null) {
                        throw new IOException("HTTP " + response.code());
                    }
                    InputStream in = body.byteStream();
                    byte[] buffer = new byte[16 * 1024];
                    int read;
                    while (!stop.shouldStop() && (read = in.read(buffer)) != -1) {
                        long now = System.currentTimeMillis();
                        if (dropped && watch != null) {
                            watch.missingBetween(lastAudio, now);
                        }
                        if (dropped || lastAudio == 0) {
                            if (watch != null) {
                                watch.received();
                            }
                        }
                        dropped = false;
                        lastAudio = now;
                        out.write(buffer, 0, read);
                        written += read;
                    }
                    if (!stop.shouldStop() && lastAudio > 0) {
                        dropped = true; // the station ended the stream; reconnecting
                    }
                } catch (IOException e) {
                    Log.d(TAG, "Stream dropped, reconnecting: " + e.getMessage());
                    if (lastAudio > 0) {
                        dropped = true;
                    }
                    if (watch != null) {
                        watch.error(e);
                    }
                    sleep(3000, stop);
                }
            }
        }
        if (dropped && watch != null) {
            // Still not back when the recording ended.
            watch.missingBetween(lastAudio, System.currentTimeMillis());
        }
        if (written == 0) {
            FileUtils.deleteQuietly(part);
            throw new IOException("Nothing was recorded");
        }
        return finish(part);
    }

    /**
     * Turns a part file into a finished recording, encrypted throughout. AAC (most HLS streams) becomes a
     * seekable .m4a; anything else (MP3, for example) is kept as it came. Used when a recording ends, and when
     * Yonder starts again after one was cut short.
     */
    static Saved finish(File part) throws IOException {
        File target = finalFileFor(part);
        if (target == null) {
            throw new IOException("Not a recording in progress: " + part.getName());
        }
        if (dataLength(part) <= 0) {
            FileUtils.deleteQuietly(part);
            throw new IOException("Nothing was recorded");
        }
        if (remux(part, target)) {
            FileUtils.deleteQuietly(part);
            return new Saved(target, "audio/mp4");
        }
        FileUtils.deleteQuietly(target);
        String mimeType = sniff(part);
        if (!part.renameTo(target)) {
            throw new IOException("Could not save recording");
        }
        return new Saved(target, mimeType);
    }

    /** How much audio an encrypted recording holds, or -1 if it can't be opened. */
    static long dataLength(File file) {
        try (RecordingCipher.Reader reader = RecordingCipher.open(file, RecordingKeys.get())) {
            return reader.length();
        } catch (IOException e) {
            return -1;
        }
    }

    static String sniff(File file) {
        try (RecordingCipher.Reader reader = RecordingCipher.open(file, RecordingKeys.get())) {
            byte[] start = new byte[AudioSniff.BYTES_NEEDED];
            int length = 0;
            while (length < start.length) {
                int read = reader.read(length, start, length, start.length - length);
                if (read <= 0) {
                    break;
                }
                length += read;
            }
            return AudioSniff.mimeType(start, length);
        } catch (IOException e) {
            return "audio/mpeg";
        }
    }

    /**
     * Rewrites an encrypted recording's AAC audio as an encrypted .m4a, reading and writing only through the
     * cipher: nothing unencrypted is written, not even for a moment. Two passes over the audio: the first
     * measures every frame for the index, the second copies the frames after it.
     */
    static boolean remux(File part, File target) {
        Mp4AudioWriter mp4;
        try {
            mp4 = measure(part);
        } catch (Exception e) {
            Log.d(TAG, "Not remuxing " + part.getName() + ": " + e.getMessage());
            return false;
        }
        if (mp4 == null) {
            return false;
        }
        Track track = null;
        try (OutputStream out = new BufferedOutputStream(encryptedOutput(target), 64 * 1024)) {
            track = Track.open(part);
            if (track == null) {
                return false;
            }
            out.write(mp4.header());
            byte[] frame = new byte[track.buffer.capacity()];
            int written = 0;
            while (written < mp4.getSampleCount()) {
                track.buffer.clear();
                int size = track.extractor.readSampleData(track.buffer, 0);
                if (size < 0) {
                    throw new IOException("The audio ended early the second time");
                }
                track.buffer.position(0);
                track.buffer.limit(size);
                track.buffer.get(frame, 0, size);
                for (int[] payload : AdtsFrames.payloads(frame, size)) {
                    if (written >= mp4.getSampleCount() || payload[1] != mp4.getSampleSize(written)) {
                        throw new IOException("The audio read differently the second time");
                    }
                    out.write(frame, payload[0], payload[1]);
                    written++;
                }
                track.extractor.advance();
            }
            return true;
        } catch (Exception e) {
            Log.d(TAG, "Remux failed: " + e.getMessage());
            return false;
        } finally {
            if (track != null) {
                track.close();
            }
        }
    }

    @Nullable
    private static Mp4AudioWriter measure(File part) throws IOException {
        Track track = Track.open(part);
        if (track == null) {
            return null;
        }
        try {
            ByteBuffer csd = track.format.getByteBuffer("csd-0");
            if (csd == null || !track.format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    || !track.format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                return null;
            }
            byte[] config = new byte[csd.remaining()];
            csd.duplicate().get(config);
            Mp4AudioWriter mp4 = new Mp4AudioWriter(track.format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                    track.format.getInteger(MediaFormat.KEY_CHANNEL_COUNT), config);
            byte[] frame = new byte[track.buffer.capacity()];
            long frameMicros = 1024L * 1_000_000L / track.format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            boolean logged = false;
            note(part, "Remux check for " + part.getName());
            boolean adts = false;
            int unsplit = 0;
            int jumps = 0;
            long first = -1;
            long expected = -1;
            while (true) {
                track.buffer.clear();
                int size = track.extractor.readSampleData(track.buffer, 0);
                if (size < 0) {
                    break;
                }
                track.buffer.position(0);
                track.buffer.limit(size);
                track.buffer.get(frame, 0, size);
                List<int[]> payloads = AdtsFrames.payloads(frame, size);
                if (!logged) {
                    Log.d(TAG, "Remux: first sample " + size + " bytes, " + payloads.size() + " frame(s), "
                            + (payloads.get(0)[0] > 0 ? "ADTS headers removed" : "bare AAC"));
                    logged = true;
                }
                long time = track.extractor.getSampleTime();
                if (first < 0) {
                    first = time;
                    adts = payloads.get(0)[0] > 0;
                }
                if (adts && payloads.size() == 1 && payloads.get(0)[0] == 0) {
                    unsplit++;
                    if (unsplit <= 20) {
                        note(part, "Remux check: sample at " + clock(time - first) + " (" + size
                                + " bytes) isn't clean ADTS, kept whole");
                    }
                }
                if (expected >= 0 && Math.abs(time - expected) > 3 * frameMicros) {
                    jumps++;
                    if (jumps <= 20) {
                        note(part, "Remux check: time jumps " + ((time - expected) / 1000) + " ms at "
                                + clock(expected - first));
                    }
                }
                expected = time + payloads.size() * frameMicros;
                for (int k = 0; k < payloads.size(); k++) {
                    mp4.addSample(payloads.get(k)[1], time + k * frameMicros);
                }
                track.extractor.advance();
            }
            note(part, "Remux check: " + mp4.getSampleCount() + " frames, " + unsplit + " samples kept whole, "
                    + jumps + " time jumps");
            return mp4.getSampleCount() > 0 ? mp4 : null;
        } finally {
            track.close();
        }
    }

    /** The AAC track of an encrypted recording, read through the cipher. */
    private static final class Track {
        final RecordingCipher.Reader reader;
        final MediaExtractor extractor;
        final MediaFormat format;
        final ByteBuffer buffer = ByteBuffer.allocate(256 * 1024);

        private Track(RecordingCipher.Reader reader, MediaExtractor extractor, MediaFormat format) {
            this.reader = reader;
            this.extractor = extractor;
            this.format = format;
        }

        @Nullable
        static Track open(File file) throws IOException {
            RecordingCipher.Reader reader = RecordingCipher.open(file, RecordingKeys.get());
            MediaExtractor extractor = new MediaExtractor();
            try {
                extractor.setDataSource(new RecordingSource(reader));
                for (int i = 0; i < extractor.getTrackCount(); i++) {
                    MediaFormat format = extractor.getTrackFormat(i);
                    String mime = format.getString(MediaFormat.KEY_MIME);
                    if (mime != null && mime.startsWith("audio/mp4a")) {
                        extractor.selectTrack(i);
                        return new Track(reader, extractor, format);
                    }
                }
            } catch (IOException | RuntimeException e) {
                Log.d(TAG, "Can't read the audio: " + e.getMessage());
            }
            extractor.release();
            reader.close();
            return null;
        }

        void close() {
            try {
                extractor.release();
            } catch (Exception ignored) {
                Log.d(TAG, "Could not release extractor");
            }
            try {
                reader.close();
            } catch (IOException ignored) {
                Log.d(TAG, "Could not close recording");
            }
        }
    }

    public static RewindWindow bestWindow(List<String> candidates, String[] chosenUrl) {
        RewindWindow best = null;
        for (String candidate : candidates) {
            try {
                RewindWindow window = StreamCheck.check(candidate).rewind;
                if (best == null || window.getSeconds() > best.getSeconds()
                        || (best.getKind() != RewindWindow.Kind.REWIND
                        && window.getKind() == RewindWindow.Kind.REWIND)) {
                    best = window;
                    chosenUrl[0] = candidate;
                }
            } catch (IOException e) {
                Log.d(TAG, "Could not check " + candidate);
            }
        }
        return best;
    }

    /**
     * Every address worth checking for rewind: the station's own, its rewindable version (BBC ".norewind"
     * addresses), and, when the station's address is a master playlist, the rewindable version of the stream
     * inside it (1.0.14: stations from the directory hide the ".norewind" address inside a master playlist,
     * so before this Yonder never tried their rewindable version).
     */
    static List<String> rewindCandidates(String url, int maxBitrate) {
        List<String> candidates = new ArrayList<>();
        candidates.add(url);
        addNew(candidates, RecordingRules.rewindableVersions(url));
        try {
            String body = playlistText(url);
            if (body != null && RewindWindow.isHlsMaster(body)) {
                String variant = HlsSegments.chooseVariant(body, maxBitrate);
                if (variant != null) {
                    addNew(candidates, RecordingRules.rewindableVersions(StreamLinks.resolve(url, variant)));
                }
            }
        } catch (IOException e) {
            Log.d(TAG, "Could not look inside " + url + ": " + e.getMessage());
        }
        return candidates;
    }

    /** Most a playlist can be: anything bigger is audio, not a playlist. */
    private static final int MAX_PLAYLIST_BYTES = 512 * 1024;

    /**
     * A playlist's text, or null if the address is audio (an Icecast stream like George FM's never ends, so it
     * must never be read whole). Gives up after 15 seconds and reads at most 512 KB.
     */
    @Nullable
    static String playlistText(String url) throws IOException {
        Request request = new Request.Builder().url(url).build();
        try (Response response = RecordingHttp.client().newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
                .newCall(request).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) {
                throw new IOException("HTTP " + response.code());
            }
            String type = body.contentType() != null
                    ? (body.contentType().type() + "/" + body.contentType().subtype()).toLowerCase(Locale.ROOT) : "";
            if (type.startsWith("audio/") && !type.contains("mpegurl")) {
                return null;
            }
            okio.BufferedSource source = body.source();
            okio.Buffer buffer = new okio.Buffer();
            while (buffer.size() < MAX_PLAYLIST_BYTES && source.read(buffer, 8192) != -1) {
                continue;
            }
            String text = buffer.readString(StandardCharsets.UTF_8);
            return text.contains("#EXTM3U") ? text : null;
        }
    }

    private static void addNew(List<String> list, List<String> more) {
        for (String item : more) {
            if (!list.contains(item)) {
                list.add(item);
            }
        }
    }

    private static String mediaPlaylistUrl(String url, int maxBitrate) throws IOException {
        String body = text(url);
        if (RewindWindow.isHlsMaster(body)) {
            String variant = HlsSegments.chooseVariant(body, maxBitrate);
            if (variant == null) {
                throw new UnsupportedException("No stream in playlist");
            }
            return StreamLinks.resolve(url, variant);
        }
        if (!body.contains("#EXTM3U")) {
            throw new UnsupportedException("Not an HLS stream");
        }
        return url;
    }

    private static String text(String url) throws IOException {
        Request request = new Request.Builder().url(url).build();
        try (Response response = RecordingHttp.client().newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("HTTP " + response.code());
            }
            return new String(response.body().bytes(), StandardCharsets.UTF_8);
        }
    }

    private static byte[] bytes(String url) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(128 * 1024);
        copy(url, buffer);
        return buffer.toByteArray();
    }

    private static void copy(String url, OutputStream out) throws IOException {
        Request request = new Request.Builder().url(url).build();
        try (Response response = RecordingHttp.client().newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("HTTP " + response.code() + " for " + url);
            }
            try (InputStream in = response.body().byteStream()) {
                byte[] buffer = new byte[32 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
        }
    }

    /** A recording check line, to logcat and to no_backup/recording-check-log.txt (kept under 200 KB). */
    static void note(File part, String line) {
        File folder = part != null && part.getParentFile() != null && part.getParentFile().getParentFile() != null
                ? part.getParentFile().getParentFile().getParentFile() : null;
        noteIn(folder, line);
    }

    /** The same, given the app's no_backup folder (for lines with no recording file yet). */
    static void noteIn(@Nullable File folder, String line) {
        Log.d(TAG, line);
        if (folder == null) {
            return;
        }
        File log = new File(folder, "recording-check-log.txt");
        boolean append = log.length() < 200 * 1024;
        try (OutputStream out = new FileOutputStream(log, append)) {
            String stamp = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(new Date());
            out.write((stamp + " " + line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.d(TAG, "Could not write the check log");
        }
    }

    private static String clock(long micros) {
        long seconds = Math.max(0, micros / 1_000_000L);
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    /** Sleeps in one-second steps, so a stopped or deleted recording ends within a second. */
    private static void sleep(long millis, StopSignal stop) {
        long until = System.currentTimeMillis() + millis;
        RecordingGaps.Watch watch = RecordingGaps.current();
        while (!stop.shouldStop() && System.currentTimeMillis() < until) {
            long asked = Math.min(1000, until - System.currentTimeMillis());
            long elapsed = android.os.SystemClock.elapsedRealtime();
            long uptime = android.os.SystemClock.uptimeMillis();
            sleep(asked);
            if (watch != null) {
                // 1.0.15: a phone that slept with the wake lock held, or a Yonder paused while it was awake.
                watch.slept(asked, android.os.SystemClock.elapsedRealtime() - elapsed,
                        android.os.SystemClock.uptimeMillis() - uptime);
            }
        }
    }

    private static void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
