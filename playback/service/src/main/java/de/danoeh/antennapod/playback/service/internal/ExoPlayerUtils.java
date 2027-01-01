package de.danoeh.antennapod.playback.service.internal;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.common.util.Util;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import de.danoeh.antennapod.net.common.RedirectChecker;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.util.EventLogger;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.mp3.Mp3Extractor;
import de.danoeh.antennapod.net.common.NetworkUtils;
import de.danoeh.antennapod.net.common.UserAgentInterceptor;
import de.danoeh.antennapod.playback.base.MediaItemAdapter;
import de.danoeh.antennapod.playback.base.RadioStarts;
import de.danoeh.antennapod.playback.service.BuildConfig;
import de.danoeh.antennapod.playback.service.LiveBufferDataSource;
import de.danoeh.antennapod.playback.service.R;
import de.danoeh.antennapod.smartplay.radio.RecordingCipher;
import de.danoeh.antennapod.storage.preferences.RadioPreferences;
import de.danoeh.antennapod.storage.preferences.UserPreferences;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;

@OptIn(markerClass = UnstableApi.class)
public class ExoPlayerUtils {
    private static volatile SimpleCache simpleCache;

    @OptIn(markerClass = UnstableApi.class)
    public static ExoPlayer buildPlayer(Context context) {
        if (simpleCache == null) {
            simpleCache = new SimpleCache(new File(context.getCacheDir(), "streaming"),
                    new LeastRecentlyUsedCacheEvictor(100 * 1024 * 1024),
                    new StandaloneDatabaseProvider(context));
        }
        ExoPlayer player = new ExoPlayer.Builder(context)
                // 1.0.12: audio buffers as before 1.0.11; a video episode keeps 48 MB and 1 minute behind.
                .setLoadControl(new YonderLoadControl())
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                        .build(), true)
                .setMediaSourceFactory(new ApMediaSourceFactory(context, simpleCache))
                .setSeekParameters(SeekParameters.EXACT)
                .setHandleAudioBecomingNoisy(UserPreferences.isPauseOnHeadsetDisconnect())
                .build();
        if (BuildConfig.DEBUG) {
            player.addAnalyticsListener(new EventLogger());
        }
        return player;
    }

    public static void releaseCache() {
        if (simpleCache != null) {
            simpleCache.release();
            simpleCache = null;
        }
    }

    public static String translateErrorReason(@NonNull PlaybackException error, Context context) {
        if (NetworkUtils.wasDownloadBlocked(error)) {
            return context.getString(R.string.download_error_blocked);
        }

        Throwable cause = error.getCause();
        if (cause instanceof HttpDataSource.HttpDataSourceException) {
            if (cause.getCause() != null) {
                cause = cause.getCause();
            }
        }
        if (cause != null && "Source error".equals(cause.getMessage())) {
            cause = cause.getCause();
        }
        if (cause != null && cause.getMessage() != null) {
            return cause.getMessage();
        } else if (error.getMessage() != null && cause != null) {
            return error.getMessage() + ": " + cause.getClass().getSimpleName();
        } else {
            return "Unknown error";
        }
    }

    @OptIn(markerClass = UnstableApi.class)
    public static class ApMediaSourceFactory implements MediaSource.Factory {
        private LoadErrorHandlingPolicy loadErrorHandlingPolicy;
        private DrmSessionManagerProvider drmSessionManagerProvider;
        private final DefaultExtractorsFactory extractorsFactory;
        private final DefaultMediaSourceFactory defaultFactory;
        private final Context context;
        private final SimpleCache simpleCache;
        private final ConcurrentHashMap<String, String> redirectCache = new ConcurrentHashMap<>();

        public ApMediaSourceFactory(Context context, SimpleCache simpleCache) {
            super();
            this.context = context;
            this.simpleCache = simpleCache;
            this.extractorsFactory = new DefaultExtractorsFactory();
            this.extractorsFactory.setConstantBitrateSeekingEnabled(true);
            this.extractorsFactory.setMp3ExtractorFlags(Mp3Extractor.FLAG_DISABLE_ID3_METADATA);
            this.defaultFactory = new DefaultMediaSourceFactory(context, extractorsFactory);
        }

        @NonNull
        @Override
        public MediaSource.Factory setDrmSessionManagerProvider(
                @NonNull DrmSessionManagerProvider drmSessionManagerProvider) {
            this.drmSessionManagerProvider = drmSessionManagerProvider;
            return this;
        }

        @NonNull
        @Override
        public MediaSource.Factory setLoadErrorHandlingPolicy(@NonNull LoadErrorHandlingPolicy policy) {
            this.loadErrorHandlingPolicy = policy;
            return this;
        }

        @NonNull
        @Override
        public MediaSource createMediaSource(@NonNull MediaItem mediaItem) {
            noteStart(mediaItem);
            defaultFactory.setDataSourceFactory(buildDataSourceFactory(mediaItem));
            boolean stream = mediaItem.localConfiguration != null
                    && String.valueOf(mediaItem.localConfiguration.uri).startsWith("http");
            defaultFactory.setLoadErrorHandlingPolicy(stream ? new StreamRetryPolicy(isLive(mediaItem))
                    : new DefaultLoadErrorHandlingPolicy());
            if (loadErrorHandlingPolicy != null) {
                defaultFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy);
            }
            if (drmSessionManagerProvider != null) {
                defaultFactory.setDrmSessionManagerProvider(drmSessionManagerProvider);
            }
            MediaSource source = defaultFactory.createMediaSource(mediaItem);
            // 1.0.12: episodes and files may be video, which keeps less behind; live radio and recordings are sound.
            return isLiveOrRecording(mediaItem) ? source : new BackBufferMediaSource(source);
        }

        private static boolean isLiveOrRecording(MediaItem mediaItem) {
            if (mediaItem.localConfiguration == null) {
                return false;
            }
            return LiveBufferDataSource.isBuffer(mediaItem.localConfiguration.uri)
                    || RecordingCipher.isEncrypted(mediaItem.localConfiguration.uri.getPath())
                    || (mediaItem.requestMetadata.extras != null
                        && mediaItem.requestMetadata.extras.getBoolean(MediaItemAdapter.KEY_LIVE, false));
        }

        /** 1.0.35: the diary of live radio starts (debug builds). Live pause's buffer isn't a start. */
        private static void noteStart(MediaItem mediaItem) {
            if (mediaItem.localConfiguration == null || !isLive(mediaItem)
                    || LiveBufferDataSource.isBuffer(mediaItem.localConfiguration.uri)) {
                RadioStarts.somethingElse();
                return;
            }
            int type = Util.inferContentTypeForUriAndMimeType(mediaItem.localConfiguration.uri,
                    mediaItem.localConfiguration.mimeType);
            RadioStarts.loaded(String.valueOf(mediaItem.mediaMetadata.title),
                    mediaItem.localConfiguration.uri.toString(),
                    type == C.CONTENT_TYPE_HLS ? "HLS" : type == C.CONTENT_TYPE_DASH ? "DASH" : "continuous stream");
        }

        private static boolean isLive(MediaItem mediaItem) {
            return mediaItem.requestMetadata.extras != null
                    && mediaItem.requestMetadata.extras.getBoolean(MediaItemAdapter.KEY_LIVE, false);
        }

        /** 1.0.32: checked at every request, so leaving Wi-Fi never moves on to mobile data by itself. */
        private static void checkAllowed(MediaItem mediaItem, Uri uri) throws IOException {
            if (String.valueOf(uri).startsWith("http")
                    && !StreamPermission.mayStream(mediaItem.mediaId, isLive(mediaItem))) {
                throw new IOException("Streaming isn't allowed on this connection");
            }
        }

        private static String stationListenerTag(MediaItem mediaItem) {
            long station = mediaItem.requestMetadata.extras != null
                    ? mediaItem.requestMetadata.extras.getLong(MediaItemAdapter.KEY_STATION, -1) : -1;
            return station > 0 ? RadioPreferences.listenerTag(station) : null;
        }

        private DataSource.Factory buildDataSourceFactory(MediaItem mediaItem) {
            if (mediaItem.localConfiguration != null
                    && LiveBufferDataSource.isBuffer(mediaItem.localConfiguration.uri)) {
                return LiveBufferDataSource::new;
            }
            if (mediaItem.localConfiguration != null
                    && RecordingCipher.isEncrypted(mediaItem.localConfiguration.uri.getPath())) {
                return RecordingDataSource::new;
            }
            DefaultHttpDataSource.Factory httpDataSourceFactory =
                    new DefaultHttpDataSource.Factory();
            boolean live = mediaItem.requestMetadata.extras != null
                    && mediaItem.requestMetadata.extras.getBoolean(MediaItemAdapter.KEY_LIVE, false);
            String userAgent = live ? UserAgentInterceptor.liveRadioUserAgent(stationListenerTag(mediaItem))
                    : UserAgentInterceptor.USER_AGENT;
            if (live) {
                Log.d("YonderListener", "Live radio requests send User-Agent: " + userAgent);
            }
            httpDataSourceFactory.setUserAgent(userAgent);
            httpDataSourceFactory.setAllowCrossProtocolRedirects(true);
            httpDataSourceFactory.setKeepPostFor302Redirects(true);
            String authHeader = mediaItem.requestMetadata.extras != null
                    ? mediaItem.requestMetadata.extras.getString(
                            MediaItemAdapter.KEY_AUTHORIZATION_HEADER)
                    : null;
            if (authHeader != null) {
                httpDataSourceFactory.setDefaultRequestProperties(
                        Collections.singletonMap("Authorization", authHeader));
            }
            DataSource.Factory dataSourceFactory = new ResolvingDataSource.Factory(
                    new DefaultDataSource.Factory(context, live
                            ? new LiveRadioDataSource.Factory(httpDataSourceFactory) : httpDataSourceFactory),
                    dataSpec -> {
                checkAllowed(mediaItem, dataSpec.uri);
                return dataSpec;
            });
            if (mediaItem.requestMetadata.extras != null
                    && mediaItem.requestMetadata.extras.getBoolean(MediaItemAdapter.KEY_LIVE, false)) {
                return dataSourceFactory;
            }
            DataSource.Factory resolvingFactory = new ResolvingDataSource.Factory(dataSourceFactory, dataSpec -> {
                String originalUrl = dataSpec.uri.toString();
                if (!originalUrl.startsWith("http")) {
                    return dataSpec;
                }
                checkAllowed(mediaItem, dataSpec.uri);
                String resolvedUrl = redirectCache.get(originalUrl);
                if (resolvedUrl == null) {
                    resolvedUrl = RedirectChecker.getFinalUrl(originalUrl);
                    redirectCache.putIfAbsent(originalUrl, resolvedUrl);
                }
                if (resolvedUrl.equals(originalUrl)) {
                    return dataSpec;
                }
                return dataSpec.withUri(Uri.parse(resolvedUrl));
            });
            String uri = mediaItem.localConfiguration != null
                    ? mediaItem.localConfiguration.uri.toString() : "";
            if (uri.startsWith("http")) {
                return new CacheDataSource.Factory()
                        .setCache(simpleCache)
                        .setUpstreamDataSourceFactory(resolvingFactory);
            }
            return resolvingFactory;
        }

        @NonNull
        @Override
        public int[] getSupportedTypes() {
            return defaultFactory.getSupportedTypes();
        }
    }
}
