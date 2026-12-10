package de.danoeh.antennapod.smartplay.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * A live show's alarm (1.0.20): a try at starting its recording, or the last check after it ended. A try sets the
 * next try first, then starts the recording service at once, here on the main thread: the window Android gives
 * after an exact alarm is short, so nothing (no thread, no database read) comes before the start. The service
 * checks the show itself once it's in the foreground.
 */
public class RecordingAlarmReceiver extends BroadcastReceiver {
    private static final String TAG = "RecordingAlarm";

    @Override
    public void onReceive(Context context, Intent intent) {
        Context app = context.getApplicationContext();
        long showId = intent.getLongExtra(Recordings.KEY_SHOW, -1);
        long start = intent.getLongExtra(Recordings.KEY_START, 0);
        long end = intent.getLongExtra(Recordings.KEY_END, 0);
        String name = intent.getStringExtra(Recordings.KEY_NAME);
        if (showId < 0) {
            return;
        }
        long now = System.currentTimeMillis();
        if (RecordingStarts.isLastCheck(end, now)) {
            PendingResult result = goAsync();
            new Thread(() -> {
                try {
                    RecordingStarts.lastCheck(app, showId, start, end);
                } catch (Exception e) {
                    Log.e(TAG, "Could not check the recording", e);
                } finally {
                    result.finish();
                }
            }).start();
            return;
        }
        RecordingStarts.armNext(app, showId, name, start, end, now);
        if (RecordingService.isRunning(showId)) {
            return; // recording (or starting) in this process already
        }
        RecordingService.startPlanned(app, showId, name, start, end);
    }
}
