package de.danoeh.antennapod.smartplay.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.drawable.IconCompat;

import com.bumptech.glide.Glide;

import org.greenrobot.eventbus.EventBus;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.activity.MainActivity;
import de.danoeh.antennapod.event.MessageEvent;
import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.playback.base.LiveBehind;
import de.danoeh.antennapod.playback.base.RadioStarts;
import de.danoeh.antennapod.playback.service.Media3PlaybackService;
import de.danoeh.antennapod.playback.service.PlaybackController;
import de.danoeh.antennapod.storage.database.DBReader;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.common.Palette;
import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

/**
 * 1.0.31: "Add to home screen": a show's shortcut opens its page, a station's plays it live.
 *
 * <p>A shortcut holds an id, never a database number (they can change) or a feed address (some are private). A
 * station's and a recorded show's are the random ids they were made with. A podcast's is a one-way hash of its feed
 * address; the show's number is also kept on this phone, in case the show moves to another address, and forgotten at
 * a restore.
 *
 * <p>Shortcuts stay on home screens for years: EXTRA_SHORTCUT, the ids, MainActivity's name and
 * drawable/ic_shortcut_subscriptions (AntennaPod's old shortcuts) must never be renamed.
 */
public final class HomeShortcuts {
    private static final String TAG = "HomeShortcuts";
    public static final String EXTRA_SHORTCUT = "home_shortcut";
    private static final String PREFS = "HomeShortcuts";
    private static final String SHOW = "show-";
    private static final String RECORDED = "recorded-";
    private static final String STATION = "station-";
    private static final String OLD_SHOW = "subscription-";
    private static final int ICON_DP = 108;
    private static final int VISIBLE_DP = 72;
    private static final int ARTWORK_WAIT_SECONDS = 5;

    private static final class Target {
        Feed show;
        FeedItem station;
    }

    private HomeShortcuts() {
    }

    public static boolean isSupported(Context context) {
        return ShortcutManagerCompat.isRequestPinShortcutSupported(context);
    }

    /** Podcasts and recorded radio shows; not folders, books or added files. */
    public static boolean canAdd(Context context, @Nullable Feed feed) {
        return idOf(feed) != null && feed.getState() == Feed.STATE_SUBSCRIBED && isSupported(context)
                && !Books.isBook(context, feed.getId());
    }

    @Nullable
    private static String idOf(@Nullable Feed feed) {
        if (feed == null || feed.getDownloadUrl() == null || Radio.isRadioFeed(feed)) {
            return null;
        }
        if (Recordings.isRecordingsFeed(feed)) {
            return RECORDED + feed.getDownloadUrl().substring(Feed.RECORDINGS_URL_PREFIX.length());
        }
        return feed.isLocalFeed() ? null : SHOW + hash(feed.getDownloadUrl());
    }

    @Nullable
    private static String idOf(FeedItem station) {
        String guid = station.getItemIdentifier();
        return guid != null && guid.startsWith(Feed.RADIO_GUID_PREFIX)
                ? STATION + guid.substring(Feed.RADIO_GUID_PREFIX.length()) : null;
    }

    private static String hash(String address) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(address.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                result.append(Character.forDigit((digest[i] >> 4) & 0xf, 16))
                        .append(Character.forDigit(digest[i] & 0xf, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** A restore can give the same number to another show. */
    public static void forgetNumbers(Context context) {
        prefs(context).edit().clear().commit();
    }

    public static void addShow(Context context, Feed feed) {
        String id = idOf(feed);
        if (id == null) {
            return;
        }
        prefs(context).edit().putLong(id, feed.getId()).apply();
        add(context, id, feed.getTitle(), feed.getImageUrl(),
                Recordings.isRecordingsFeed(feed) ? WorldSurface.RADIO : WorldSurface.PODCASTS);
    }

    static void addShow(Context context, long feedId) {
        Context app = context.getApplicationContext();
        Disposable ignored = Single.fromCallable(() -> DBReader.getFeed(feedId, false, 0, 0))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(feed -> addShow(app, feed), error -> Log.e(TAG, "Couldn't read the show"));
    }

    static void addStation(Context context, FeedItem station) {
        String id = idOf(station);
        if (id != null) {
            add(context, id, Radio.shortName(context, station), station.getImageUrl(), WorldSurface.RADIO);
        }
    }

    private static void add(Context context, String id, @Nullable String name, @Nullable String artwork, int world) {
        Context app = context.getApplicationContext();
        String label = name == null || name.trim().isEmpty() ? app.getString(R.string.app_name) : name.trim();
        Disposable ignored = Single.fromCallable(() -> icon(app, label, artwork, world))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(icon -> pin(app, id, label, icon), error -> Log.e(TAG, "Couldn't draw the shortcut"));
    }

    private static void pin(Context app, String id, String label, Bitmap icon) {
        Intent intent = new Intent(app, MainActivity.class)
                .setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_SHORTCUT, id);
        ShortcutInfoCompat shortcut = new ShortcutInfoCompat.Builder(app, id)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(IconCompat.createWithAdaptiveBitmap(icon))
                .setIntent(intent)
                .build();
        try {
            // Android refuses one it has disabled, and keeps an earlier copy's name and picture unless updated.
            ShortcutManagerCompat.enableShortcuts(app, Collections.singletonList(shortcut));
            ShortcutManagerCompat.updateShortcuts(app, Collections.singletonList(shortcut));
            ShortcutManagerCompat.requestPinShortcut(app, shortcut, null);
        } catch (IllegalArgumentException | IllegalStateException e) {
            Log.e(TAG, "Couldn't add the shortcut: " + e.getClass().getSimpleName());
        }
    }

    /**
     * The home screen cuts its shape from the middle 72 dp of a 108 dp picture, so the artwork fills that; a larger
     * copy behind it covers the rim some home screens show as icons move.
     */
    private static Bitmap icon(Context app, String name, @Nullable String artwork, int world) {
        float density = app.getResources().getDisplayMetrics().density;
        int size = (int) (ICON_DP * density);
        int shown = (int) (VISIBLE_DP * density);
        int edge = (size - shown) / 2;
        Palette palette = Palette.forWorld(app, world);
        Bitmap icon = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(icon);
        canvas.drawColor(palette.raised);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        Bitmap art = artwork(app, artwork, size);
        if (art == null) {
            paint.setColor(palette.secondary);
            paint.setTypeface(ResourcesCompat.getFont(app, R.font.bricolage_extrabold));
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(shown * 13f / 40f);
            canvas.drawText(TendRows.initials(name), size / 2f,
                    size / 2f - (paint.ascent() + paint.descent()) / 2f, paint);
            return icon;
        }
        int side = Math.min(art.getWidth(), art.getHeight());
        int left = (art.getWidth() - side) / 2;
        int top = (art.getHeight() - side) / 2;
        Rect middle = new Rect(left, top, left + side, top + side);
        if (!art.hasAlpha()) {
            canvas.drawBitmap(art, middle, new Rect(0, 0, size, size), paint);
        }
        canvas.drawBitmap(art, middle, new Rect(edge, edge, edge + shown, edge + shown), paint);
        return icon;
    }

    @Nullable
    private static Bitmap artwork(Context app, @Nullable String address, int size) {
        if (address == null || address.isEmpty()) {
            return null;
        }
        try {
            return Glide.with(app)
                    .asBitmap()
                    .load(address)
                    .disallowHardwareConfig()
                    .submit(size, size)
                    .get(ARTWORK_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.d(TAG, "No artwork: " + e.getClass().getSimpleName());
            return null;
        }
    }

    static void showDeleted(Context context, Feed feed) {
        prefs(context).edit().remove(String.valueOf(idOf(feed))).apply();
        disable(context, R.string.shortcut_show_gone, idOf(feed), OLD_SHOW + feed.getId());
    }

    static void stationDeleted(Context context, FeedItem station) {
        disable(context, R.string.shortcut_station_gone, idOf(station), null);
    }

    private static void disable(Context context, int message, @Nullable String id, @Nullable String oldId) {
        try {
            for (String gone : Arrays.asList(id, oldId)) {
                if (gone != null) {
                    ShortcutManagerCompat.disableShortcuts(context, Collections.singletonList(gone),
                            context.getString(message));
                }
            }
        } catch (IllegalArgumentException | IllegalStateException e) {
            Log.e(TAG, "Couldn't disable the shortcut: " + e.getClass().getSimpleName());
        }
    }

    /** The world to start in when Zennor is opened from this shortcut. */
    public static int worldOf(@Nullable String id) {
        return id != null && !id.startsWith(SHOW) && UserPreferences.isWorldShown(WorldSurface.RADIO)
                ? WorldSurface.RADIO : WorldSurface.PODCASTS;
    }

    /** A shortcut was tapped. fresh: Zennor wasn't open. */
    public static void open(MainActivity activity, @Nullable String id, boolean fresh) {
        if (id == null) {
            return;
        }
        RadioStarts.tapOutside("home screen shortcut");
        Context app = activity.getApplicationContext();
        Disposable ignored = Single.fromCallable(() -> find(app, id))
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(target -> {
                    if (activity.isFinishing() || activity.isDestroyed()
                            || activity.getSupportFragmentManager().isStateSaved()) {
                        return;
                    }
                    if (target.station != null) {
                        activity.showWorld(worldOf(id));
                        playLive(app, target.station);
                    } else if (target.show != null) {
                        activity.openShow(worldOf(id), target.show.getId());
                    } else {
                        disable(app, goneMessage(id), id, null);
                        sayGone(activity, goneMessage(id), fresh);
                    }
                }, error -> Log.e(TAG, "Couldn't open the shortcut: " + error.getClass().getSimpleName()));
    }

    /** One of AntennaPod's shortcuts, which only hold the show's number. */
    public static void openOld(MainActivity activity, long feedId, boolean fresh) {
        Context app = activity.getApplicationContext();
        Disposable ignored = Single.fromCallable(() -> {
            Feed feed = DBReader.getFeed(feedId, false, 0, 0);
            return followed(feed) ? worldOf(app, feed) : WorldOf.NONE;
        })
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(world -> {
                    if (activity.isFinishing() || activity.isDestroyed()
                            || activity.getSupportFragmentManager().isStateSaved()) {
                        return;
                    }
                    if (world != WorldOf.NONE) {
                        activity.openShow(world, feedId);
                    } else {
                        sayGone(activity, R.string.shortcut_show_gone, fresh);
                    }
                }, error -> Log.e(TAG, "Couldn't open the shortcut: " + error.getClass().getSimpleName()));
    }

    private static int worldOf(Context context, Feed feed) {
        int world = Recordings.isRecordingsFeed(feed) ? WorldSurface.RADIO
                : feed.isLocalFeed() || Books.isBook(context, feed.getId()) ? WorldSurface.BOOKS
                : WorldSurface.PODCASTS;
        return UserPreferences.isWorldShown(world) ? world : WorldSurface.PODCASTS;
    }

    private static int goneMessage(String id) {
        return id.startsWith(STATION) ? R.string.shortcut_station_gone : R.string.shortcut_show_gone;
    }

    private static void sayGone(MainActivity activity, int message, boolean fresh) {
        if (fresh) {
            activity.showWorld(PlayingWorld.toOpen(activity));
        }
        EventBus.getDefault().post(new MessageEvent(activity.getString(message)));
    }

    private static boolean followed(@Nullable Feed feed) {
        return feed != null && feed.getState() != Feed.STATE_NOT_SUBSCRIBED;
    }

    private static Target find(Context app, String id) {
        Target target = new Target();
        if (id.startsWith(STATION)) {
            for (FeedItem station : Radio.stations(app)) {
                if (id.equals(idOf(station))) {
                    target.station = station;
                }
            }
            return target;
        }
        for (Feed feed : DBReader.getFeedList()) {
            if (followed(feed) && id.equals(idOf(feed))) {
                target.show = feed;
                return target;
            }
        }
        long number = prefs(app).getLong(id, -1);
        Feed moved = id.startsWith(SHOW) && number > 0 ? DBReader.getFeed(number, false, 0, 0) : null;
        if (followed(moved) && !moved.isLocalFeed() && !Radio.isRadioFeed(moved)) {
            target.show = moved;
        }
        return target;
    }

    /** Already playing live: left alone. Paused or playing behind live: back to live. */
    private static void playLive(Context app, FeedItem station) {
        if (LiveBehind.isActive() && Radio.isPlaying(station)) {
            PlaybackController.bindToMedia3Service(app, controller -> controller.seekToNext());
        } else if (!WorldSurface.isPlaying(station.getMedia())) {
            Media3PlaybackService.allowStart();
            RadioFragment.play(app, station);
        }
    }
}
