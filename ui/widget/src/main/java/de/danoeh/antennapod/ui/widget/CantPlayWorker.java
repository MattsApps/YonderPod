package de.danoeh.antennapod.ui.widget;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.util.concurrent.TimeUnit;

import de.danoeh.antennapod.playback.base.CantPlay;

/**
 * 1.0.32: takes "Can't play right now" off the widgets and the notification once the connection it was waiting for
 * is back, even if Android has stopped Zennor meanwhile. When the connection wasn't the trouble (the station itself
 * didn't answer), it's worth another try after 10 minutes.
 */
public class CantPlayWorker extends Worker {
    private static final String TAG = "CantPlayWorker";
    private static final long TRY_AGAIN_MINUTES = 10;

    public CantPlayWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    /** waitFor: the connection it needs, or NOT_REQUIRED if there already is one. */
    public static void enqueue(Context context, NetworkType waitFor) {
        OneTimeWorkRequest.Builder request = new OneTimeWorkRequest.Builder(CantPlayWorker.class);
        if (waitFor == NetworkType.NOT_REQUIRED) {
            request.setInitialDelay(TRY_AGAIN_MINUTES, TimeUnit.MINUTES);
        } else {
            request.setConstraints(new Constraints.Builder().setRequiredNetworkType(waitFor).build());
        }
        WorkManager.getInstance(context).enqueueUniqueWork(TAG, ExistingWorkPolicy.REPLACE, request.build());
    }

    public static void cancel(Context context) {
        WorkManager.getInstance(context).cancelUniqueWork(TAG);
    }

    @NonNull
    @Override
    public Result doWork() {
        if (CantPlay.clear(getApplicationContext())) {
            WidgetUpdaterWorker.enqueueWork(getApplicationContext());
        }
        return Result.success();
    }
}
