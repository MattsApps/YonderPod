package de.danoeh.antennapod.playback.base;

import android.content.Context;
import android.os.Process;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.AtomicFile;
import android.util.Log;
import androidx.annotation.Nullable;
import de.danoeh.antennapod.net.common.NetworkUtils;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ConnectException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1.0.35: a diary of every live radio start, for finding out where a slow one spent its time. Debug builds only:
 * until enable() is called everything here returns at once. Times are milliseconds since the tap. What's noted while
 * a station starts is only kept in memory; it's put into words and written on a thread of its own once the start is
 * over, so playback never waits for it. No full addresses, listener tags or passwords: host names only.
 * Read with radio-starts.command.
 */
public final class RadioStarts {
    private static final String TAG = "RadioStarts";
    private static final String FILE = "radio-starts.txt";
    private static final int KEEP = 100;
    private static final int MAX_STEPS = 60;
    private static final long TAP_MAX_MS = 20_000;
    private static final long SAME_TAP_MS = 5000;
    private static final long JUST_STARTED_MS = 4000;
    private static final long LEFT_WAITING_MS = 15_000;
    private static final Pattern FAILED_HOST = Pattern.compile("^failed to connect to ([^/\\s]+)/");
    private static final Object LOCK = new Object();

    private static volatile boolean enabled = false;
    private static Context context;
    private static String version;
    private static ExecutorService writer;
    private static ExecutorService lookups;

    private static String tapRoute;
    private static long tapAt;
    private static boolean tapCold;
    private static long tapNotedAt;
    @Nullable
    private static Station station;
    @Nullable
    private static Start current;

    private RadioStarts() {
    }

    public static void enable(Context app, String versionName) {
        context = app;
        version = versionName;
        writer = Executors.newSingleThreadExecutor(background("RadioStartsWriter"));
        lookups = Executors.newCachedThreadPool(background("RadioStartsLookup"));
        enabled = true;
    }

    private static ThreadFactory background(String name) {
        return task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        };
    }

    // What was pressed --------------------------------------------------------------------------------------

    /** Play was tapped in Zennor. */
    public static void tap(String route) {
        if (enabled) {
            synchronized (LOCK) {
                noteTap(route, false);
            }
        }
    }

    /** Play was pressed outside Zennor. Ignored if a tap has just been noted: that's the same one arriving. */
    public static void tapOutside(String route) {
        if (enabled) {
            synchronized (LOCK) {
                if (tapNotedAt == 0 || now() - tapNotedAt > SAME_TAP_MS) {
                    noteTap(route, true);
                }
            }
        }
    }

    private static void noteTap(String route, boolean outside) {
        long processStart = Process.getStartElapsedRealtime();
        tapNotedAt = now();
        tapRoute = route;
        tapCold = outside && now() - processStart < JUST_STARTED_MS;
        tapAt = tapCold ? processStart : now();
    }

    // The player --------------------------------------------------------------------------------------------

    /** A station was given to the player, which starts on it at once unless it was stopped. */
    public static void loaded(String name, String uri, String type) {
        if (!enabled) {
            return;
        }
        synchronized (LOCK) {
            finish("another start");
            station = new Station(name, uri, type);
            current = new Start(station, false);
        }
    }

    /** Something other than a live station was given to the player. */
    public static void somethingElse() {
        if (enabled) {
            synchronized (LOCK) {
                finish("something else was played");
                station = null;
                tapRoute = null;
            }
        }
    }

    /** Play was pressed for a station that's already in the player. */
    public static void again() {
        if (enabled) {
            synchronized (LOCK) {
                startAfresh();
                if (current == null && station != null) {
                    current = new Start(station, true);
                }
            }
        }
    }

    /** The station was left in the player, stopped, until now: this press is the start, not an earlier one. */
    private static void startAfresh() {
        if (current != null && !current.wanted
                && (tapRoute != null || now() - current.beganAt > LEFT_WAITING_MS)) {
            current = new Start(station, true);
        }
    }

    public static void prepare() {
        if (enabled) {
            synchronized (LOCK) {
                startAfresh();
                if (current != null && current.prepareAt == 0) {
                    current.prepareAt = now();
                }
            }
        }
    }

    /** The player has been asked for sound and there's none yet. Only these starts are kept. */
    public static void waiting() {
        if (enabled) {
            synchronized (LOCK) {
                if (current != null) {
                    current.wanted = true;
                }
            }
        }
    }

    public static void ready() {
        if (enabled) {
            synchronized (LOCK) {
                if (current != null && current.readyAt == 0) {
                    current.readyAt = now();
                }
            }
        }
    }

    public static void playerError(String what) {
        if (enabled) {
            synchronized (LOCK) {
                if (current != null) {
                    current.playerError = what;
                }
            }
        }
    }

    /** startedAt: when the sound began (clock time). The player can say so a second or two afterwards. */
    public static void sound(long startedAt) {
        if (enabled) {
            synchronized (LOCK) {
                // What was playing before can still report its sound just after the station was loaded.
                if (current != null && (current.again || current.anyAnswer())) {
                    current.sounded = true;
                    current.wanted = true;
                    Start start = current;
                    finish("");
                    long late = Math.max(0, System.currentTimeMillis() - startedAt);
                    start.endAt = Math.max(Math.max(start.beganAt, start.readyAt), start.endAt - late);
                }
            }
        }
    }

    public static void gaveUp() {
        if (enabled) {
            synchronized (LOCK) {
                finish("GAVE UP");
            }
        }
    }

    /** Nothing is asked to play any more. */
    public static void stopped() {
        if (enabled) {
            synchronized (LOCK) {
                if (current != null && current.wanted) {
                    finish("stopped before any sound");
                }
            }
        }
    }

    private static void finish(String how) {
        Start start = current;
        current = null;
        if (start == null) {
            return;
        }
        start.done = true;
        start.endAt = now();
        start.how = how;
        if (start.wanted) {
            writer.execute(() -> {
                synchronized (LOCK) {
                    start.steps.removeIf(step -> startOf(step) > start.endAt);
                }
                write(start);
            });
        }
    }

    // The requests, on the player's loading threads ---------------------------------------------------------

    /** A request is starting. Null if no start is being noted. */
    @Nullable
    public static Request request(String uri, int tryNumber, int connectLimitMs) {
        if (!enabled) {
            return null;
        }
        synchronized (LOCK) {
            if (current == null || current.steps.size() >= MAX_STEPS) {
                return null;
            }
            Request request = new Request(current, uri, tryNumber, connectLimitMs);
            current.steps.add(request);
            lookUp(current, request.host);
            return request;
        }
    }

    /**
     * The player's own lookup can't be timed from outside, so the same one is asked for at the same moment on a
     * thread of the diary's. Android answers both together, and a stuck one shows here without holding anything up.
     */
    private static void lookUp(Start start, String host) {
        for (Object step : start.steps) {
            if (step instanceof Lookup && ((Lookup) step).host.equals(host)) {
                return;
            }
        }
        Lookup lookup = new Lookup(host);
        start.steps.add(lookup);
        lookups.execute(() -> {
            int six = 0;
            int four = 0;
            String error = null;
            try {
                for (InetAddress address : InetAddress.getAllByName(host)) {
                    if (address instanceof Inet6Address) {
                        six++;
                    } else {
                        four++;
                    }
                }
            } catch (UnknownHostException | RuntimeException e) {
                error = e.getClass().getSimpleName();
            }
            synchronized (LOCK) {
                if (!start.done) {
                    lookup.six = six;
                    lookup.four = four;
                    lookup.error = error;
                    lookup.endAt = now();
                }
            }
        });
    }

    private static final class Station {
        final String name;
        final String uri;
        final String type;

        Station(String name, String uri, String type) {
            this.name = clean(name);
            this.uri = uri;
            this.type = type;
        }
    }

    private static final class Lookup {
        final String host;
        final long startAt = now();
        long endAt;
        int six;
        int four;
        String error;

        Lookup(String host) {
            this.host = host;
        }
    }

    public static final class Request {
        private final Start start;
        private final String uri;
        private final String kind;
        private final String host;
        private final int tryNumber;
        private final int limitMs;
        private final long startAt = now();
        private long answerAt;
        private long endAt;
        private String otherHost;
        private String error;

        private Request(Start start, String uri, int tryNumber, int limitMs) {
            this.start = start;
            this.uri = uri;
            this.kind = kind(start.station, uri);
            this.host = host(uri);
            this.tryNumber = tryNumber;
            this.limitMs = limitMs;
        }

        /** The first answer. answeredBy is the address in the end, after any redirects. */
        public void answered(@Nullable String answeredBy) {
            synchronized (LOCK) {
                if (!start.done) {
                    answerAt = now();
                    String by = answeredBy != null ? host(answeredBy) : host;
                    otherHost = by.equals(host) ? null : by;
                }
            }
        }

        public void finished() {
            synchronized (LOCK) {
                if (!start.done && endAt == 0) {
                    endAt = now();
                }
            }
        }

        public void failed(Throwable failure) {
            synchronized (LOCK) {
                if (!start.done && endAt == 0) {
                    endAt = now();
                    Throwable cause = failure;
                    while (cause.getCause() instanceof IOException) {
                        cause = cause.getCause();
                    }
                    error = describe(cause);
                    Matcher matcher = FAILED_HOST.matcher(String.valueOf(cause.getMessage()));
                    if (matcher.find() && !host.equals(matcher.group(1))) {
                        otherHost = matcher.group(1);
                    }
                }
            }
        }
    }

    private static final class Start {
        final Station station;
        final boolean again;
        final long beganAt = now();
        final long wallClock = System.currentTimeMillis();
        final String route;
        final boolean cold;
        final long tap;
        final List<Object> steps = new ArrayList<>();
        boolean wanted;
        boolean sounded;
        boolean done;
        long prepareAt;
        long readyAt;
        long endAt;
        String how;
        String playerError;
        volatile String network = "";

        Start(Station station, boolean again) {
            this.station = station;
            this.again = again;
            boolean known = tapRoute != null && beganAt - tapAt <= TAP_MAX_MS;
            route = known ? tapRoute : "not known";
            cold = known && tapCold;
            tap = known ? tapAt : beganAt;
            tapRoute = null;
            writer.execute(() -> network = network());
        }

        boolean anyAnswer() {
            for (Object step : steps) {
                if (step instanceof Request && ((Request) step).answerAt != 0) {
                    return true;
                }
            }
            return false;
        }
    }

    // Putting it into words, on the writer's thread ----------------------------------------------------------

    private static String network() {
        String seen = NetworkUtils.describeNetwork();
        String vpn = seen.contains("vpn true") ? " and a VPN" : "";
        return seen.contains("wifi true") ? "Wi-Fi" + vpn
                : seen.contains("cellular true") ? "mobile data" + vpn
                : seen.contains("no active network") ? "no connection" : "other connection" + vpn;
    }

    private static String describe(Throwable cause) {
        String type = cause.getClass().getSimpleName();
        String message = String.valueOf(cause.getMessage());
        if (cause instanceof SocketTimeoutException || cause instanceof ConnectException) {
            return type + (message.startsWith("failed to connect") || message.startsWith("Failed to connect")
                    ? ", while connecting" : ", while waiting for an answer");
        }
        // Media3's "Response code: 404"; any other message could hold an address, so it's left out.
        return type + (message.matches("Response code: \\d+") ? ", " + message.toLowerCase(Locale.ROOT) : "");
    }

    private static String kind(Station station, String uri) {
        if ("continuous stream".equals(station.type)) {
            return "continuous stream";
        }
        String path = uri.split("[?#]", 2)[0].toLowerCase(Locale.ROOT);
        return uri.equals(station.uri) || path.endsWith(".m3u8") || path.endsWith(".mpd") ? "playlist"
                : "piece of audio";
    }

    /** The host name alone, whatever the address looks like: no login, port, path or anything after it. */
    static String host(String uri) {
        int from = uri.indexOf("://");
        String rest = (from >= 0 ? uri.substring(from + 3) : uri).split("[/?#\\\\]", 2)[0];
        rest = rest.substring(rest.lastIndexOf('@') + 1);
        if (rest.startsWith("[")) {
            return rest.substring(0, rest.indexOf(']') + 1);
        }
        int port = rest.indexOf(':');
        return port >= 0 ? rest.substring(0, port) : rest;
    }

    private static String clean(String text) {
        return text == null ? "Unnamed station" : text.replaceAll("\\s+", " ").trim();
    }

    /** One start on one line: its length, its summary, then its steps, split by tabs. */
    static String words(Start start) {
        List<String> lines = new ArrayList<>();
        lines.add("tapped: " + start.route + (start.cold
                ? " (Zennor was closed, so this is counted from when Android started it)" : ""));
        lines.add(at(start, start.beganAt) + (start.again ? "play reached the player, station already in it"
                : "station given to the player"));
        if (start.prepareAt != 0) {
            lines.add(at(start, start.prepareAt) + "player asked to prepare");
        }
        String slowest = "before the player was asked";
        long longest = start.beganAt - start.tap;
        long lastEnd = start.beganAt;
        for (Object step : start.steps) {
            if (step instanceof Lookup) {
                Lookup lookup = (Lookup) step;
                long took = (lookup.endAt != 0 ? lookup.endAt : start.endAt) - lookup.startAt;
                lines.add(at(start, lookup.startAt) + "address lookup for " + lookup.host + ": "
                        + (lookup.endAt == 0 ? "STILL WAITING after " + took + " ms"
                        : took + " ms, " + (lookup.error != null ? "failed, " + lookup.error
                        : lookup.six + " IPv6 and " + lookup.four + " IPv4")));
                continue;
            }
            Request request = (Request) step;
            long retryWait = 0;
            for (Object before : start.steps) {
                if (before == step) {
                    break;
                }
                if (before instanceof Request && ((Request) before).error != null
                        && ((Request) before).uri.equals(request.uri)) {
                    retryWait = request.startAt - ((Request) before).endAt;
                }
            }
            String name = request.kind + " from " + request.host
                    + (request.otherHost != null ? " (sent on to " + request.otherHost + ")" : "");
            StringBuilder line = new StringBuilder(at(start, request.startAt)).append(name);
            if (request.tryNumber > 1) {
                line.append(", try ").append(request.tryNumber).append(" after waiting ").append(retryWait)
                        .append(" ms");
            }
            line.append(", connect limit ").append(request.limitMs).append(" ms: ");
            long ended = request.endAt != 0 ? request.endAt : start.endAt;
            if (request.error != null) {
                line.append("FAILED after ").append(ended - request.startAt).append(" ms, ").append(request.error);
            } else if (request.answerAt == 0) {
                line.append(request.endAt == 0 ? "STILL WAITING after " : "closed without an answer after ")
                        .append(ended - request.startAt).append(" ms");
            } else {
                line.append("first answer after ").append(request.answerAt - request.startAt).append(" ms, ")
                        .append(request.endAt == 0 ? "still arriving"
                                : "finished after " + (request.endAt - request.startAt) + " ms");
            }
            lines.add(line.toString());
            boolean answeredStream = request.answerAt != 0 && "continuous stream".equals(request.kind);
            long took = (answeredStream ? request.answerAt : ended) - request.startAt;
            if (took > longest) {
                longest = took;
                slowest = request.kind + (request.error != null ? " (failed)"
                        : request.answerAt == 0 && request.endAt == 0 ? " (still waiting)" : "");
                Lookup lookup = lookupFor(start, request.host);
                if (lookup != null && lookup.startAt >= request.startAt
                        && (lookup.endAt != 0 ? lookup.endAt : start.endAt) - lookup.startAt > took / 2) {
                    slowest = "address lookup" + (lookup.endAt == 0 ? " (still waiting)" : "");
                }
            }
            if (retryWait > longest) {
                longest = retryWait;
                slowest = "waiting to try again";
            }
            lastEnd = Math.max(lastEnd, answeredStream ? request.answerAt : ended);
        }
        if (start.readyAt != 0) {
            lines.add(at(start, start.readyAt) + "player ready");
        }
        if (start.endAt - lastEnd > longest) {
            longest = start.endAt - lastEnd;
            slowest = "from the last answer to the sound";
        }
        if (start.playerError != null) {
            lines.add("player error: " + start.playerError);
        }
        lines.add(at(start, start.endAt) + (start.sounded ? "first sound" : start.how));
        long total = start.endAt - start.tap;
        String endNetwork = network();
        String summary = String.format(Locale.US, "%.1f s", total / 1000.0)
                + (start.sounded ? "" : ", " + start.how) + " | " + start.station.name + " | "
                + host(start.station.uri) + " | " + start.station.type + " | " + start.network
                + (endNetwork.equals(start.network) ? "" : ", then " + endNetwork) + " | " + start.route + " | "
                + new SimpleDateFormat("d MMM HH:mm:ss", Locale.US).format(new Date(start.wallClock)) + " | "
                + version + " | longest: " + slowest + ", " + longest + " ms";
        return total + "\t" + summary + "\t" + TextUtils.join("\t", lines);
    }

    @Nullable
    private static Lookup lookupFor(Start start, String host) {
        for (Object step : start.steps) {
            if (step instanceof Lookup && ((Lookup) step).host.equals(host)) {
                return (Lookup) step;
            }
        }
        return null;
    }

    private static long startOf(Object step) {
        return step instanceof Lookup ? ((Lookup) step).startAt : ((Request) step).startAt;
    }

    private static String at(Start start, long time) {
        return (time - start.tap) + " ms: ";
    }

    private static void write(Start start) {
        try {
            String line = words(start);
            Log.d(TAG, line.replace("\t", "\n"));
            AtomicFile file = new AtomicFile(new File(context.getNoBackupFilesDir(), FILE));
            List<String> starts = new ArrayList<>();
            if (file.getBaseFile().exists()) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        new FileInputStream(file.getBaseFile()), StandardCharsets.UTF_8))) {
                    String old;
                    while ((old = reader.readLine()) != null) {
                        starts.add(old);
                    }
                }
            }
            starts.add(line);
            starts = starts.subList(Math.max(0, starts.size() - KEEP), starts.size());
            FileOutputStream out = file.startWrite();
            try {
                out.write((TextUtils.join("\n", starts) + "\n").getBytes(StandardCharsets.UTF_8));
                file.finishWrite(out);
            } catch (IOException e) {
                file.failWrite(out);
                throw e;
            }
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Couldn't write the diary: " + e.getClass().getSimpleName());
        }
    }

    private static long now() {
        return SystemClock.elapsedRealtime();
    }
}
