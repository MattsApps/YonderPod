package de.danoeh.antennapod.smartplay.app;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.net.Uri;
import android.util.Log;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.Nullable;
import androidx.core.app.ShareCompat;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;

import org.greenrobot.eventbus.EventBus;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItemFilter;
import de.danoeh.antennapod.model.feed.SortOrder;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.importexport.FavoritesWriter;
import de.danoeh.antennapod.storage.importexport.HtmlWriter;
import de.danoeh.antennapod.storage.importexport.OpmlWriter;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/** 1.0.36: the OPML, HTML and Favourites exports, moved here from AntennaPod's Import/export page. */
final class ShowExports {
    private static final String TAG = "ShowExports";
    static final String MIME_OPML = "text/x-opml";
    static final String MIME_HTML = "text/html";

    enum Kind {
        OPML(MIME_OPML, "zennor-shows-%s.opml"),
        HTML(MIME_HTML, "zennor-shows-%s.html"),
        FAVOURITES(MIME_HTML, "zennor-favourites-%s.html");

        final String mimeType;
        final String fileName;

        Kind(String mimeType, String fileName) {
            this.mimeType = mimeType;
            this.fileName = fileName;
        }
    }

    private ShowExports() {
    }

    /** Asks where to save it. A phone with no file picker gets the file in Zennor's own folder, ready to share. */
    static void choose(Fragment fragment, ActivityResultLauncher<String> picker, Kind kind) {
        String name = String.format(kind.fileName, new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()));
        try {
            picker.launch(name);
        } catch (ActivityNotFoundException e) {
            Context app = fragment.requireContext().getApplicationContext();
            export(app, kind, () -> {
                File file = new File(UserPreferences.getDataFolder("export/"), name);
                try (OutputStream out = new FileOutputStream(file)) {
                    write(app, kind, out);
                }
                return FileProvider.getUriForFile(app, app.getString(R.string.provider_authority), file);
            });
        }
    }

    static void save(Fragment fragment, @Nullable Uri uri, Kind kind) {
        if (uri == null) {
            return;
        }
        Context app = fragment.requireContext().getApplicationContext();
        export(app, kind, () -> {
            try (OutputStream out = app.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) {
                    throw new IOException("Can't write to this file");
                }
                write(app, kind, out);
            }
            return uri;
        });
    }

    private static void export(Context app, Kind kind, Callable<Uri> work) {
        Disposable ignored = Single.fromCallable(work)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(uri -> EventBus.getDefault().post(new MessageEvent(
                        app.getString(R.string.export_success_title), context -> share(context, uri, kind),
                        app.getString(R.string.share_label))), error -> {
                    Log.e(TAG, "Export failed", error);
                    EventBus.getDefault().post(new MessageEvent(
                            app.getString(R.string.import_failed, String.valueOf(error.getMessage()))));
                });
    }

    private static void share(Context context, Uri uri, Kind kind) {
        new ShareCompat.IntentBuilder(context)
                .setType(kind.mimeType)
                .addStream(uri)
                .setChooserTitle(R.string.share_label)
                .startChooser();
    }

    private static void write(Context app, Kind kind, OutputStream out) throws IOException {
        try (OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8)) {
            switch (kind) {
                case OPML:
                    OpmlWriter.writeDocument(shows(), writer);
                    break;
                case HTML:
                    HtmlWriter.writeDocument(shows(), writer, app);
                    break;
                case FAVOURITES:
                default:
                    FavoritesWriter.writeDocument(DBReader.getEpisodes(0, Integer.MAX_VALUE,
                            new FeedItemFilter(FeedItemFilter.IS_FAVORITE), SortOrder.DATE_NEW_OLD), writer, app);
                    break;
            }
        }
    }

    /** Only shows with an address other apps can open: not stations, recorded shows or folders. */
    private static List<Feed> shows() {
        List<Feed> shows = new ArrayList<>();
        for (Feed feed : DBReader.getFeedList()) {
            if (!feed.isLocalFeed() && !Feed.RADIO_DOWNLOAD_URL.equals(feed.getDownloadUrl())) {
                shows.add(feed);
            }
        }
        return shows;
    }
}
