package de.danoeh.antennapod.smartplay.app;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.util.Log;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.greenrobot.eventbus.EventBus;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.event.FeedListUpdateEvent;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.net.download.service.feed.local.FastDocumentFile;
import de.danoeh.antennapod.smartplay.support.FolderMatch;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.database.DBWriter;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * 1.0.31: "Reconnect folder": opens the picker at the folder, refuses a different one, and gives Zennor permission
 * again. On another phone or SD card the same folder has another address, so its tracks are pointed at their files
 * there (matched by file name), keeping their places and played status.
 */
public final class FolderReconnect {
    private static final String TAG = "FolderReconnect";
    private static final String KEY_FEED = "reconnectFolder";

    private final MainActivity activity;
    private final ActivityResultLauncher<Uri> picker;
    private long feedId = -1;

    private static final class Picked {
        Feed feed;
        boolean right;
        boolean moved;
        final Map<String, FastDocumentFile> files = new HashMap<>();
    }

    /** Made with the activity: a picker has to be registered before the activity starts. */
    public FolderReconnect(MainActivity activity) {
        this.activity = activity;
        picker = activity.registerForActivityResult(new BooksTendFragment.PickFolder(), this::picked);
    }

    /** The picker is another app, so Android may close Zennor behind it. */
    public void save(Bundle state) {
        state.putLong(KEY_FEED, feedId);
    }

    public void restore(Bundle state) {
        feedId = state.getLong(KEY_FEED, -1);
    }

    public void start(Feed feed) {
        feedId = feed.getId();
        Uri tree = FolderAccess.treeOf(feed);
        try {
            picker.launch(tree == null ? null
                    : DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)));
        } catch (ActivityNotFoundException e) {
            EventBus.getDefault().post(new MessageEvent(
                    activity.getString(R.string.unable_to_start_system_file_manager)));
        }
    }

    private void picked(@Nullable Uri uri) {
        if (uri == null || feedId < 0) {
            return;
        }
        Context app = activity.getApplicationContext();
        long id = feedId;
        Disposable ignored = Single.fromCallable(() -> check(app, id, uri))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(picked -> {
                    if (!picked.right) {
                        refuse(picked.feed);
                    } else if (picked.moved) {
                        // The player still has the old address if one of its tracks is loaded.
                        StopNow.ifLoadedThen(app, media -> media.getItem() != null
                                && media.getItem().getFeedId() == id, () -> connect(app, uri, picked));
                    } else {
                        connect(app, uri, picked);
                    }
                }, this::failed);
    }

    private static Picked check(Context app, long feedId, Uri uri) {
        Picked picked = new Picked();
        picked.feed = DBReader.getFeed(feedId, false, 0, Integer.MAX_VALUE);
        if (picked.feed == null) {
            throw new IllegalStateException("The folder is no longer in Zennor");
        }
        picked.moved = !uri.equals(FolderAccess.treeOf(picked.feed));
        if (!picked.moved) {
            keepPermission(app, uri);
        }
        List<FastDocumentFile> files = FastDocumentFile.list(app, DocumentsContract.buildDocumentUriUsingTree(uri,
                DocumentsContract.getTreeDocumentId(uri)));
        Map<String, Long> found = new HashMap<>();
        for (FastDocumentFile file : files) {
            if (file.getName() != null) {
                picked.files.put(file.getName(), file);
                found.put(file.getName(), file.getLength());
            }
        }
        picked.right = !picked.moved || (!isAnotherOfOurs(feedId, uri) && isSame(picked.feed, uri, found));
        if (picked.moved && picked.right) {
            keepPermission(app, uri);
        }
        return picked;
    }

    private static boolean isSame(Feed feed, Uri uri, Map<String, Long> found) {
        Map<String, Long> known = known(feed);
        return known.isEmpty() ? FolderAccess.nameOf(uri).equals(FolderAccess.folderName(feed))
                : FolderMatch.isSame(known, found);
    }

    private static boolean isAnotherOfOurs(long feedId, Uri uri) {
        for (Feed other : DBReader.getFeedList()) {
            if (other.getId() != feedId && uri.equals(FolderAccess.treeOf(other))) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, Long> known(Feed feed) {
        Map<String, Long> known = new HashMap<>();
        for (FeedItem item : feed.getItems()) {
            if (item.getMedia() != null && item.getLink() != null) {
                known.put(item.getLink(), item.getMedia().getSize());
            }
        }
        return known;
    }

    private static void keepPermission(Context app, Uri uri) {
        try {
            app.getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException e) {
            app.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
    }

    private void connect(Context app, Uri uri, Picked picked) {
        Disposable ignored = Single.fromCallable(() -> {
            // Read again: a track of it may have been playing until a moment ago.
            Feed feed = DBReader.getFeed(picked.feed.getId(), false, 0, Integer.MAX_VALUE);
            for (FeedItem item : feed.getItems()) {
                FeedMedia media = item.getMedia();
                FastDocumentFile file = picked.files.get(item.getLink());
                if (media == null || file == null || file.getUri().toString().equals(media.getLocalFileUrl())) {
                    continue;
                }
                media.setStreamUrl(file.getUri().toString(), media.getMimeType());
                media.setLocalFileUrl(file.getUri().toString());
                DBWriter.setFeedMedia(media).get();
            }
            if (picked.moved) {
                DBWriter.updateFeedDownloadURL(feed.getDownloadUrl(),
                        Feed.PREFIX_LOCAL_FOLDER + uri).get();
            }
            return DBReader.getFeed(feed.getId(), false, 0, 0);
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(feed -> {
                    FolderAccess.forgetWaiting(app);
                    EventBus.getDefault().post(new FeedListUpdateEvent(feed));
                    ShowActions.refresh(activity, feed);
                }, this::failed);
    }

    private void refuse(Feed feed) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        new MaterialAlertDialogBuilder(FolderAccess.filesColours(activity))
                .setMessage(activity.getString(R.string.folder_different, FolderAccess.folderName(feed)))
                .setPositiveButton(R.string.folder_reconnect, (dialog, which) -> start(feed))
                .setNegativeButton(R.string.yonder_button_cancel, null)
                .show();
    }

    private void failed(Throwable error) {
        Log.e(TAG, Log.getStackTraceString(error));
        EventBus.getDefault().post(new MessageEvent(error.getLocalizedMessage()));
    }
}
