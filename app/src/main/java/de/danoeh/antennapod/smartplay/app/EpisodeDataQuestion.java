package de.danoeh.antennapod.smartplay.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.core.util.Consumer;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import de.danoeh.antennapod.R;
import de.danoeh.antennapod.smartplay.download.MobileDataAnswer;
import de.danoeh.antennapod.storage.preferences.UserPreferences;
import de.danoeh.antennapod.ui.common.ThemeSwitcher;

/**
 * 1.0.38: may the episodes of a show just followed use mobile data? Asked when a show is followed on mobile data, once
 * for downloading and once for streaming, until it's answered with "Yes" or "Wait for Wi-Fi". Tune's "Use mobile data
 * for" can change it later and always wins. Nothing to do with the radio question.
 */
public final class EpisodeDataQuestion {
    private static final String PREFS = "ZennorEpisodeData";
    private static final String KEY_DOWNLOAD_ANSWERED = "downloadAnswered";
    private static final String KEY_STREAM_ANSWERED = "streamAnswered";

    private EpisodeDataQuestion() {
    }

    /** On a connection that isn't Wi-Fi or a cable. No connection at all isn't mobile data. */
    public static boolean onMobileData(Context context) {
        NetworkCapabilities network = network(context);
        return network != null && !isWifi(network);
    }

    public static boolean onWifi(Context context) {
        NetworkCapabilities network = network(context);
        return network != null && isWifi(network);
    }

    private static NetworkCapabilities network(Context context) {
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        return manager == null ? null : manager.getNetworkCapabilities(manager.getActiveNetwork());
    }

    private static boolean isWifi(NetworkCapabilities network) {
        return network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || network.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
    }

    public static boolean shouldAsk(Context context, boolean stream) {
        return MobileDataAnswer.shouldAsk(onMobileData(context),
                stream ? UserPreferences.isAllowMobileStreaming() : UserPreferences.isAllowMobileEpisodeDownload(),
                prefs(context).getBoolean(stream ? KEY_STREAM_ANSWERED : KEY_DOWNLOAD_ANSWERED, false));
    }

    /**
     * streaming is how many of the shows just followed stream. onAnswer runs once the question has gone, whichever
     * way, but not if the screen it's on goes first.
     */
    public static void ask(Activity activity, boolean stream, int streaming, Consumer<MobileDataAnswer> onAnswer) {
        Context context = new ContextThemeWrapper(activity,
                ThemeSwitcher.getWorldTheme(activity, WorldSurface.PODCASTS));
        View view = LayoutInflater.from(context).inflate(R.layout.episode_data_question, null);
        ((TextView) view.findViewById(R.id.episodeDataText)).setText(stream
                ? activity.getResources().getQuantityString(R.plurals.episode_data_stream, streaming)
                : activity.getString(R.string.episode_data_download));
        ((TextView) view.findViewById(R.id.episodeDataNote)).setText(stream ? R.string.episode_data_stream_note
                : R.string.episode_data_download_note);
        MobileDataAnswer[] answer = {MobileDataAnswer.NONE};
        AlertDialog dialog = new MaterialAlertDialogBuilder(context).setView(view).create();
        int[] buttons = {R.id.episodeDataYes, R.id.episodeDataThisTime, R.id.episodeDataWait};
        MobileDataAnswer[] answers = {MobileDataAnswer.YES, MobileDataAnswer.THIS_TIME, MobileDataAnswer.WAIT};
        for (int i = 0; i < buttons.length; i++) {
            MobileDataAnswer chosen = answers[i];
            view.findViewById(buttons[i]).setOnClickListener(v -> {
                answer[0] = chosen;
                dialog.dismiss();
            });
        }
        dialog.setOnDismissListener(d -> {
            remember(activity, stream, answer[0]);
            if (!activity.isFinishing() && !activity.isDestroyed()) {
                onAnswer.accept(answer[0]);
            }
        });
        dialog.show();
        LinearLayout row = view.findViewById(R.id.episodeDataButtons);
        row.post(() -> sideBySideIfTheyFit(row));
    }

    /** The buttons are stacked, unless the words of all three fit in an equal share of the width. */
    private static void sideBySideIfTheyFit(LinearLayout row) {
        int unlimited = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        int widest = 0;
        for (int i = 0; i < row.getChildCount(); i++) {
            row.getChildAt(i).measure(unlimited, unlimited);
            widest = Math.max(widest, row.getChildAt(i).getMeasuredWidth());
        }
        int gap = ((LinearLayout.LayoutParams) row.getChildAt(0).getLayoutParams()).topMargin;
        if (row.getWidth() == 0 || (widest + gap) * row.getChildCount() > row.getWidth()) {
            row.requestLayout();
            return;
        }
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < row.getChildCount(); i++) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            params.topMargin = gap;
            params.setMarginEnd(i < row.getChildCount() - 1 ? gap : 0);
            row.getChildAt(i).setLayoutParams(params);
        }
    }

    private static void remember(Context context, boolean stream, MobileDataAnswer answer) {
        if (answer.ticksTune()) {
            if (stream) {
                UserPreferences.setAllowMobileStreaming(true);
            } else {
                UserPreferences.setAllowMobileEpisodeDownload(true);
            }
        }
        if (answer.isForGood()) {
            prefs(context).edit().putBoolean(stream ? KEY_STREAM_ANSWERED : KEY_DOWNLOAD_ANSWERED, true).apply();
        }
    }

    /** Matt's own phone only (-PownPhone): both questions as if they'd never been asked. */
    static void testAskAgain(Context context) {
        prefs(context).edit().clear().apply();
        UserPreferences.setAllowMobileEpisodeDownload(false);
        UserPreferences.setAllowMobileStreaming(false);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
