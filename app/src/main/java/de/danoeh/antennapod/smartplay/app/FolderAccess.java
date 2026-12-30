package de.danoeh.antennapod.smartplay.app;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.DocumentsContract;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.appcompat.view.ContextThemeWrapper;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.IOException;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.event.PlayerErrorEvent;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * 1.0.31: Android drops Zennor's permission to read folders and added files when it's uninstalled, its data is
 * cleared or a backup is restored on another phone. A folder that Zennor may read but isn't there (deleted, SD card
 * out) isn't "lost": it doesn't need permission.
 */
public final class FolderAccess {
    private static final String TAG = "FolderAccess";
    private static final String PREFS = "FolderAccess";
    private static final String KEY_WAITING_MEDIA = "waitingMedia";
    private static final String AFTER_RESTORE = "folders-after-restore";
    private static final String STORAGE_AUTHORITY = "com.android.externalstorage.documents";

    private FolderAccess() {
    }

    @Nullable
    static Uri treeOf(@Nullable Feed feed) {
        if (!FilesOrder.isFolder(feed)) {
            return null;
        }
        Uri tree = Uri.parse(feed.getDownloadUrl().substring(Feed.PREFIX_LOCAL_FOLDER.length()));
        return ContentResolver.SCHEME_CONTENT.equals(tree.getScheme()) && DocumentsContract.isTreeUri(tree)
                ? tree : null;
    }

    private static boolean mayRead(Context context, Uri uri) {
        return context.checkUriPermission(uri, Process.myPid(), Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    /** A folder of the listener's own audio that Zennor no longer has permission to read. */
    public static boolean isLost(Context context, @Nullable Feed feed) {
        Uri tree = treeOf(feed);
        return tree != null && !mayRead(context, tree);
    }

    /** A single added file, played from where it is, that Zennor no longer has permission to read. */
    static boolean isFileLost(Context context, @Nullable FeedMedia media) {
        return media != null && media.getItem() != null && LocalFolders.isAddedFiles(media.getItem().getFeed())
                && media.getLocalFileUrl() != null
                && media.getLocalFileUrl().startsWith(ContentResolver.SCHEME_CONTENT)
                && !mayRead(context, Uri.parse(media.getLocalFileUrl()));
    }

    /** The folder's own name, not one it was given in Zennor. */
    static String folderName(Feed feed) {
        Uri tree = treeOf(feed);
        String name = tree != null ? nameOf(tree) : "";
        if (!name.isEmpty()) {
            return name;
        }
        return feed.getFeedTitle() != null ? feed.getFeedTitle() : "";
    }

    /** Empty if the address doesn't say (only the phone's own storage and SD cards do). */
    static String nameOf(Uri tree) {
        if (!STORAGE_AUTHORITY.equals(tree.getAuthority())) {
            return "";
        }
        String id = DocumentsContract.getTreeDocumentId(tree);
        return id.substring(Math.max(id.lastIndexOf('/'), id.lastIndexOf(':')) + 1);
    }

    @Nullable
    private static MainActivity mainActivity(Context context) {
        for (Context c = context; c instanceof ContextWrapper; c = ((ContextWrapper) c).getBaseContext()) {
            if (c instanceof MainActivity) {
                return (MainActivity) c;
            }
        }
        return null;
    }

    static Context filesColours(Activity activity) {
        return new ContextThemeWrapper(activity, ThemeSwitcher.getWorldTheme(activity, WorldSurface.BOOKS));
    }

    /** Says the folder needs permission again, with the button that opens the picker at it. */
    public static void ask(Context context, Feed feed) {
        MainActivity activity = mainActivity(context);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        forgetWaiting(activity);
        new MaterialAlertDialogBuilder(filesColours(activity))
                .setTitle(feed.getTitle())
                .setMessage(R.string.folder_needs_permission)
                .setPositiveButton(R.string.folder_reconnect, (dialog, which) -> activity.reconnectFolder(feed))
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .show();
    }

    private static void sayFileLost(Activity activity, FeedItem item) {
        forgetWaiting(activity);
        new MaterialAlertDialogBuilder(filesColours(activity))
                .setTitle(item.getTitle())
                .setMessage(R.string.added_file_needs_permission)
                .setPositiveButton(R.string.yonder_button_ok, null)
                .show();
    }

    /** Something didn't play: says so if it needs permission again, otherwise runs {@code otherwise}. */
    public static void explain(Activity activity, PlayerErrorEvent event, Runnable otherwise) {
        event.setShown();
        Context app = activity.getApplicationContext();
        Disposable ignored = Single.fromCallable(() -> lostMedia(app, event.getMediaId()))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(lost -> {
                    if (activity.isFinishing() || activity.isDestroyed()) {
                        return;
                    }
                    if (lost.length == 0) {
                        otherwise.run();
                    } else {
                        say(activity, lost[0]);
                    }
                }, error -> {
                    Log.e(TAG, Log.getStackTraceString(error));
                    otherwise.run();
                });
    }

    /** What failed, if it's because permission was lost; otherwise empty. */
    private static FeedMedia[] lostMedia(Context app, long mediaId) {
        FeedMedia media = mediaId > 0 ? DBReader.getFeedMedia(mediaId) : null;
        if (media != null && media.getItem() != null
                && (isLost(app, media.getItem().getFeed()) || isFileLost(app, media))) {
            return new FeedMedia[] {media};
        }
        return new FeedMedia[0];
    }

    /** A play from the widget, Bluetooth or the notification failed with no screen to say so: it's said later. */
    static void noteIfUnseen(Context context, PlayerErrorEvent event) {
        Context app = context.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> {
            if (event.isShown()) {
                return;
            }
            Schedulers.io().scheduleDirect(() -> {
                FeedMedia[] lost = lostMedia(app, event.getMediaId());
                if (lost.length > 0) {
                    prefs(app).edit().putLong(KEY_WAITING_MEDIA, lost[0].getId()).apply();
                }
            });
        });
    }

    static void forgetWaiting(Context context) {
        if (prefs(context).contains(KEY_WAITING_MEDIA)) {
            prefs(context).edit().remove(KEY_WAITING_MEDIA).apply();
        }
    }

    /** Files is open: says now what couldn't be said when it failed, whatever its circle offers. */
    static void askIfWaiting(Activity activity) {
        long mediaId = prefs(activity).getLong(KEY_WAITING_MEDIA, -1);
        if (mediaId < 0) {
            return;
        }
        forgetWaiting(activity); // before the look-up, so it's never said twice
        Context app = activity.getApplicationContext();
        Disposable ignored = Single.fromCallable(() -> lostMedia(app, mediaId))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(lost -> {
                    if (lost.length == 0) {
                        return; // reconnected since
                    }
                    if (activity.isFinishing() || activity.isDestroyed()) {
                        prefs(app).edit().putLong(KEY_WAITING_MEDIA, mediaId).apply();
                    } else {
                        say(activity, lost[0]);
                    }
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }

    private static void say(Activity activity, FeedMedia lost) {
        if (LocalFolders.isAddedFiles(lost.getItem().getFeed())) {
            sayFileLost(activity, lost.getItem());
        } else {
            ask(activity, lost.getItem().getFeed());
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** A backup has just been restored (Zennor restarts next). */
    public static void noteRestored(Context context) {
        try {
            File marker = new File(context.getFilesDir(), AFTER_RESTORE);
            if (!marker.createNewFile()) {
                Log.d(TAG, "Already noted");
            }
        } catch (IOException e) {
            Log.e(TAG, "Could not note the restore", e);
        }
    }

    /** The first time Zennor opens after a restore: says so if the folders it brought back need reconnecting. */
    public static void showAfterRestore(Activity activity) {
        File marker = new File(activity.getFilesDir(), AFTER_RESTORE);
        if (!marker.exists() || !marker.delete()) {
            return;
        }
        Context app = activity.getApplicationContext();
        Disposable ignored = Single.fromCallable(() -> {
            for (Feed feed : DBReader.getFeedList()) {
                if (feed.getState() == Feed.STATE_SUBSCRIBED && isLost(app, feed)) {
                    return true;
                }
            }
            return false;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(lost -> {
                    if (lost && !activity.isFinishing() && !activity.isDestroyed()) {
                        new MaterialAlertDialogBuilder(filesColours(activity))
                                .setMessage(R.string.folders_need_reconnecting)
                                .setPositiveButton(R.string.yonder_button_ok, null)
                                .show();
                    }
                }, error -> Log.e(TAG, Log.getStackTraceString(error)));
    }
}
