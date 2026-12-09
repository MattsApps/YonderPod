package de.danoeh.antennapod.net.common;

import okhttp3.Interceptor;
import okhttp3.Response;

import java.io.IOException;

public class UserAgentInterceptor implements Interceptor {
    public static String USER_AGENT = "AntennaPod/0.0.0";
    public static String YONDER_VERSION = "0.0.0";

    public static String liveRadioUserAgent(String listenerTag) {
        if (listenerTag == null || listenerTag.isEmpty()) {
            return "Zennor/" + YONDER_VERSION + " (+https://mattsapps.github.io/zennor/)";
        }
        return "Zennor/" + YONDER_VERSION + " (+https://mattsapps.github.io/zennor/; listener " + listenerTag + ")";
    }

    @Override
    public Response intercept(Chain chain) throws IOException {
        return chain.proceed(chain.request().newBuilder()
                .header("User-Agent", USER_AGENT)
                .build());
    }
}
