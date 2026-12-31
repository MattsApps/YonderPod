package de.danoeh.antennapod.storage.preferences;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import org.json.JSONException;
import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.Locale;

import de.danoeh.antennapod.model.feed.VolumeAdaptionSetting;

public final class RadioPreferences {
    public static final String PREFS = "YonderRadio";
    private static final String KEY_STATION = "station_";
    /** A station's own volume boost (1.0.1), as a VolumeAdaptionSetting code. Absent or 0 means usual. */
    private static final String KEY_BOOST = "boost_";
    /** The station's listener tag (1.0.13): one random code per station, sent on every connection to it. */
    private static final String KEY_TAG = "tag_";
    /** 1.0.33: the question about radio and mobile data: answered, and waiting for Zennor to be opened. */
    private static final String KEY_DATA_ANSWERED = "mobileDataAnswered";
    private static final String KEY_DATA_WAITING = "mobileDataWaiting";

    public enum Quality {
        LOW(80_000),
        STANDARD(160_000),
        HIGH(Integer.MAX_VALUE);

        public final int maxBitrate;

        Quality(int maxBitrate) {
            this.maxBitrate = maxBitrate;
        }
    }

    public static final class Station {
        public final String country;
        public final String countryCode;
        public final String codec;
        public final int bitrate;
        public final String directoryId;
        public final Quality quality;

        public Station(String country, String countryCode, String codec, int bitrate, String directoryId,
                       Quality quality) {
            this.country = country != null ? country : "";
            this.countryCode = countryCode != null ? countryCode : "";
            this.codec = codec != null ? codec : "";
            this.bitrate = bitrate;
            this.directoryId = directoryId != null ? directoryId : "";
            this.quality = quality != null ? quality : Quality.STANDARD;
        }

        public Station withQuality(Quality newQuality) {
            return new Station(country, countryCode, codec, bitrate, directoryId, newQuality);
        }
    }

    private static SharedPreferences prefs;

    private RadioPreferences() {
    }

    public static void init(@NonNull Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @NonNull
    public static Station get(long itemId) {
        String json = prefs != null ? prefs.getString(KEY_STATION + itemId, null) : null;
        if (json == null) {
            return new Station("", "", "", 0, "", Quality.STANDARD);
        }
        try {
            JSONObject object = new JSONObject(json);
            Quality quality;
            try {
                quality = Quality.valueOf(object.optString("quality", Quality.STANDARD.name()));
            } catch (IllegalArgumentException e) {
                quality = Quality.STANDARD;
            }
            return new Station(object.optString("country"), object.optString("countryCode"),
                    object.optString("codec"), object.optInt("bitrate"), object.optString("directoryId"), quality);
        } catch (JSONException e) {
            return new Station("", "", "", 0, "", Quality.STANDARD);
        }
    }

    public static void set(long itemId, Station station) {
        try {
            JSONObject object = new JSONObject();
            object.put("country", station.country);
            object.put("countryCode", station.countryCode);
            object.put("codec", station.codec);
            object.put("bitrate", station.bitrate);
            object.put("directoryId", station.directoryId);
            object.put("quality", station.quality.name());
            prefs.edit().putString(KEY_STATION + itemId, object.toString()).apply();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void remove(long itemId) {
        prefs.edit().remove(KEY_STATION + itemId).remove(KEY_BOOST + itemId).remove(KEY_TAG + itemId).apply();
    }

    /**
     * The station's own volume boost for live radio and live pause (1.0.1). OFF means usual (Tune's usual
     * boost), as it does for a show.
     */
    @NonNull
    public static VolumeAdaptionSetting boost(long itemId) {
        if (prefs == null) {
            return VolumeAdaptionSetting.OFF;
        }
        try {
            return VolumeAdaptionSetting.fromInteger(prefs.getInt(KEY_BOOST + itemId,
                    VolumeAdaptionSetting.OFF.toInteger()));
        } catch (RuntimeException e) {
            return VolumeAdaptionSetting.OFF;
        }
    }

    public static void setBoost(long itemId, @NonNull VolumeAdaptionSetting setting) {
        if (setting == VolumeAdaptionSetting.OFF) {
            prefs.edit().remove(KEY_BOOST + itemId).apply();
        } else {
            prefs.edit().putInt(KEY_BOOST + itemId, setting.toInteger()).apply();
        }
    }

    public static int maxBitrate(long itemId) {
        return get(itemId).quality.maxBitrate;
    }

    /** The station's listener tag, made the first time it's needed (normally when the station is saved). */
    @NonNull
    public static synchronized String listenerTag(long itemId) {
        String tag = prefs.getString(KEY_TAG + itemId, null);
        if (tag == null || tag.isEmpty()) {
            tag = newListenerTag();
            prefs.edit().putString(KEY_TAG + itemId, tag).apply();
        }
        return tag;
    }

    /**
     * 1.0.33: never asked again once it's true. Allowing both listening and recording in Tune answers it too, and
     * is remembered, so unticking one later doesn't bring the question.
     */
    public static boolean isDataAnswered() {
        if (prefs == null || prefs.getBoolean(KEY_DATA_ANSWERED, false)) {
            return true;
        }
        if (UserPreferences.isAllowMobileRadio() && UserPreferences.isAllowMobileRecording()) {
            setDataAnswered();
            return true;
        }
        return false;
    }

    public static void setDataAnswered() {
        prefs.edit().putBoolean(KEY_DATA_ANSWERED, true).remove(KEY_DATA_WAITING).apply();
    }

    /** Live radio was played and the question hasn't been seen yet. */
    public static boolean isDataWaiting() {
        return prefs != null && prefs.getBoolean(KEY_DATA_WAITING, false);
    }

    public static void setDataWaiting(boolean waiting) {
        prefs.edit().putBoolean(KEY_DATA_WAITING, waiting).apply();
    }

    /** Testing only. */
    public static void forgetDataAnswer() {
        prefs.edit().remove(KEY_DATA_ANSWERED).remove(KEY_DATA_WAITING).apply();
    }

    private static String newListenerTag() {
        byte[] bytes = new byte[4];
        new SecureRandom().nextBytes(bytes);
        StringBuilder tag = new StringBuilder();
        for (byte b : bytes) {
            tag.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return tag.toString();
    }
}
