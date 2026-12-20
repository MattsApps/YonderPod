package de.danoeh.antennapod.smartplay.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class ScheduleAlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        boolean restarted = Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction());
        PendingResult result = goAsync();
        Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                if (restarted) {
                    startRecordings(app);
                }
                UpdateScheduler.reschedule(app);
                Recordings.rescheduleAll(app);
                SmartPlayHours.reschedule(app);
            } finally {
                result.finish();
            }
        }).start();
    }

    private static void startRecordings(Context app) {
        try {
            Recordings.startAfterBoot(app);
        } catch (Exception e) {
            Log.e("ScheduleAlarm", "Could not start recordings after the restart", e);
        }
    }
}
