package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.PowerManager;
import android.util.Log;

import java.io.File;
import java.util.Locale;

/**
 * A partial wake lock and a Wi-Fi lock held while a radio recording is being made (1.0.14), so the
 * processor and Wi-Fi stay awake with the screen off. Held only while a recording runs: released when it
 * ends, however it ends. The wake lock also has a timeout as a safety net, which should never be what
 * releases it. Each acquire, renewal and release is logged (tag Recorder and recording-check-log.txt).
 */
final class RecordingLocks {
    static final String LIVE = "yonder:liveRecording";
    static final String QUICK = "yonder:quickRecording";
    private static final long SAFETY_MARGIN_MILLIS = 5 * 60_000L;

    private final String name;
    private final File part;
    private final PowerManager.WakeLock wakeLock;
    private final WifiManager.WifiLock wifiLock;
    private long acquiredAt;
    private long heldMillis;
    private boolean held;

    private RecordingLocks(Context context, String name, File part) {
        this.name = name;
        this.part = part;
        PowerManager power = (PowerManager) context.getApplicationContext().getSystemService(Context.POWER_SERVICE);
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        wakeLock = power != null ? power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, name) : null;
        wifiLock = wifi != null ? newWifiLock(wifi, name) : null;
        if (wakeLock != null) {
            wakeLock.setReferenceCounted(false);
        }
        if (wifiLock != null) {
            wifiLock.setReferenceCounted(false);
        }
    }

    /** High-performance mode is the one that stays on with the screen off (Media3 uses it too). */
    @SuppressWarnings("deprecation")
    private static WifiManager.WifiLock newWifiLock(WifiManager wifi, String name) {
        try {
            return wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, name);
        } catch (Exception e) {
            return null;
        }
    }

    /** Acquires both locks; the wake lock times out after runMillis plus 5 minutes. */
    static RecordingLocks acquire(Context context, String name, File part, long runMillis) {
        RecordingLocks locks = new RecordingLocks(context, name, part);
        locks.take(runMillis);
        return locks;
    }

    private synchronized void take(long runMillis) {
        long timeout = Math.max(0, runMillis) + SAFETY_MARGIN_MILLIS;
        try {
            if (wakeLock != null) {
                wakeLock.acquire(timeout);
            }
            if (wifiLock != null) {
                wifiLock.acquire();
            }
            held = true;
            acquiredAt = System.currentTimeMillis();
            Recorder.note(part, "Locks: " + name + " acquired (wake lock "
                    + (wakeLock != null ? "yes" : "unavailable") + ", Wi-Fi lock "
                    + (wifiLock != null ? "yes" : "unavailable") + "), timeout " + duration(timeout));
        } catch (Exception e) {
            Log.w("Recorder", "Could not acquire " + name + ": " + e.getMessage());
        }
    }

    /** The recording was lengthened (or shortened): the wake lock's timeout follows the new end. */
    synchronized void renew(long runMillis) {
        if (!held || wakeLock == null) {
            return;
        }
        long timeout = Math.max(0, runMillis) + SAFETY_MARGIN_MILLIS;
        try {
            wakeLock.acquire(timeout);
            Recorder.note(part, "Locks: " + name + " renewed after " + duration(System.currentTimeMillis()
                    - acquiredAt) + ", new timeout " + duration(timeout));
        } catch (Exception e) {
            Log.w("Recorder", "Could not renew " + name + ": " + e.getMessage());
        }
    }

    /** Releases both locks (safe to call more than once) and returns how long they were held. */
    synchronized long release() {
        if (!held) {
            return heldMillis;
        }
        held = false;
        heldMillis = System.currentTimeMillis() - acquiredAt;
        boolean timedOut = wakeLock != null && !wakeLock.isHeld();
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception e) {
            Log.w("Recorder", "Wake lock release: " + e.getMessage());
        }
        try {
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
            }
        } catch (Exception e) {
            Log.w("Recorder", "Wi-Fi lock release: " + e.getMessage());
        }
        Recorder.note(part, "Locks: " + name + " released after " + duration(heldMillis)
                + (timedOut ? " (the wake lock had already timed out)" : ""));
        return heldMillis;
    }

    synchronized long heldMillis() {
        return held ? System.currentTimeMillis() - acquiredAt : heldMillis;
    }

    static String duration(long millis) {
        long seconds = Math.max(0, millis / 1000);
        return String.format(Locale.ROOT, "%dh %02dm %02ds", seconds / 3600, (seconds / 60) % 60, seconds % 60);
    }
}
