package de.danoeh.antennapod.playback.service;

import android.content.ComponentName;
import android.content.Context;
import android.util.Log;
import androidx.core.content.ContextCompat;
import androidx.core.util.Consumer;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;

import java.util.concurrent.ExecutionException;

/**
 * Reaches the Media3 player from the app. Since 1.0.10 the older half (AntennaPod's binding to its old
 * PlaybackService) is gone; only these two helpers remain.
 */
public final class PlaybackController {

    private static final String TAG = "PlaybackController";

    private PlaybackController() {
    }

    public static void bindToMedia3Service(Context context, Consumer<MediaController> consumer) {
        SessionToken sessionToken = new SessionToken(context,
                new ComponentName(context, Media3PlaybackService.class));
        ListenableFuture<MediaController> controllerFuture =
                new MediaController.Builder(context, sessionToken).buildAsync();
        controllerFuture.addListener(() -> {
            MediaController controller = null;
            try {
                controller = controllerFuture.get();
                consumer.accept(controller);
            } catch (ExecutionException | InterruptedException e) {
                e.printStackTrace();
            } finally {
                if (controller != null) {
                    controller.release();
                }
            }
        }, MoreExecutors.directExecutor());

    }

    /** 1.0.32: see Media3PlaybackService.tapMovesOn. */
    public static void playInstead(Context context) {
        bindToMedia3Service(context, controller -> controller.sendCustomCommand(
                de.danoeh.antennapod.playback.service.internal.MediaLibrarySessionCallback
                        .SESSION_COMMAND_PLAY_INSTEAD, android.os.Bundle.EMPTY));
    }

    /**
     * Deleting a show or station while something of it is loaded (0.9.34): tells the player to stop at once and
     * unload it with nothing next, then runs {@code then} on the main thread. {@code then} always runs, once:
     * after the player has answered, or after 3 seconds if it doesn't (deleting also stops it as a backup).
     * Call on the main thread.
     */
    public static void unloadThen(Context context, Runnable then) {
        Context app = context.getApplicationContext();
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        boolean[] done = {false};
        Runnable finish = () -> {
            if (!done[0]) {
                done[0] = true;
                then.run();
            }
        };
        main.postDelayed(finish, 3000);
        SessionToken sessionToken = new SessionToken(app, new ComponentName(app, Media3PlaybackService.class));
        ListenableFuture<MediaController> controllerFuture = new MediaController.Builder(app, sessionToken)
                .buildAsync();
        controllerFuture.addListener(() -> {
            MediaController connected = null;
            try {
                connected = controllerFuture.get();
            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Unload: couldn't reach the player", e);
            }
            if (connected == null) {
                finish.run();
                return;
            }
            final MediaController controller = connected;
            ListenableFuture<androidx.media3.session.SessionResult> result = controller.sendCustomCommand(
                    de.danoeh.antennapod.playback.service.internal.MediaLibrarySessionCallback
                            .SESSION_COMMAND_UNLOAD, android.os.Bundle.EMPTY);
            result.addListener(() -> {
                controller.release();
                finish.run();
            }, ContextCompat.getMainExecutor(app));
        }, ContextCompat.getMainExecutor(app));
    }
}
