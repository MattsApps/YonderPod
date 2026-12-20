package de.danoeh.antennapod.playback.service;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.util.Log;
import android.view.KeyEvent;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.session.MediaButtonReceiver;
import de.danoeh.antennapod.playback.service.internal.AudioFocusPolicy;
import de.danoeh.antennapod.storage.preferences.PlaybackPreferences;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.schedulers.Schedulers;

@OptIn(markerClass = UnstableApi.class)
public class Media3MediaButtonReceiver extends MediaButtonReceiver {
    private static final String TAG = "Media3MediaButtonRecv";

    @Override
    public void onReceive(Context context, @Nullable Intent intent) {
        KeyEvent keyEvent = intent != null ? intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT) : null;
        if (keyEvent == null || !Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())
                || keyEvent.getAction() != KeyEvent.ACTION_DOWN || keyEvent.getRepeatCount() != 0) {
            super.onReceive(context, intent);
            return;
        }
        Log.d(TAG, "onReceive: " + KeyEvent.keyCodeToString(keyEvent.getKeyCode())
                + ", isRunning=" + Media3PlaybackService.isRunning);

        if (Media3PlaybackService.isRunning) {
            Intent serviceIntent = new Intent(intent);
            serviceIntent.setComponent(new ComponentName(context, Media3PlaybackService.class));
            try {
                context.startService(serviceIntent);
            } catch (IllegalStateException e) {
                Log.e(TAG, "Unable to start service", e);
            }
            return;
        }

        AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager != null && !AudioFocusPolicy.resumesFromStopped(audioManager.isMusicActive())) {
            Log.d(TAG, "Media button ignored, another app is playing");
            return;
        }

        if (!isPlayKey(keyEvent.getKeyCode())
                || PlaybackPreferences.getCurrentlyPlayingFeedMediaId() != PlaybackPreferences.NO_MEDIA_PLAYING) {
            super.onReceive(context, intent);
            return;
        }

        PendingResult pendingResult = goAsync();
        Single.fromCallable(NextUpRule::whenNothingLoaded)
                .subscribeOn(Schedulers.io())
                .doFinally(pendingResult::finish)
                .subscribe(choice -> {
                    Log.d(TAG, "Next up: " + (choice.item != null ? choice.item.getTitle() : "nothing"));
                    if (choice.item != null) {
                        handleIntentAndMaybeStartTheService(context, intent);
                    } else if (choice.offline) {
                        NextUpRule.sayOffline(context);
                    } else if (choice.nothingNewShow != null) {
                        NextUpRule.sayNothingNew(context, choice.nothingNewShow);
                    }
                }, error -> Log.e(TAG, "Unable to load media for resumption", error));
    }

    private static boolean isPlayKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_MEDIA_PLAY
                || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || keyCode == KeyEvent.KEYCODE_HEADSETHOOK;
    }
}
