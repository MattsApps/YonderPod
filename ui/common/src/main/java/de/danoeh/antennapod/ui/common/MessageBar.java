package de.danoeh.antennapod.ui.common;

import android.content.Context;
import android.view.View;

import androidx.annotation.StringRes;

import com.google.android.material.snackbar.Snackbar;

/** 1.0.27: the message bar in a world's own colours (it used Android's standard ones). */
public final class MessageBar {
    private MessageBar() {
    }

    public static Snackbar make(View view, @StringRes int message, int duration) {
        return make(view, view.getContext().getString(message), duration);
    }

    /** In the colours of the page the view is on. */
    public static Snackbar make(View view, CharSequence message, int duration) {
        return make(view.getContext(), view, message, duration);
    }

    /** In the colours of the given (themed) context. */
    public static Snackbar make(Context colours, View view, CharSequence message, int duration) {
        Snackbar bar = Snackbar.make(colours, view, message, duration);
        bar.setBackgroundTint(ThemeUtils.getColorFromAttr(colours, R.attr.colorSurfaceContainer));
        bar.setTextColor(ThemeUtils.getColorFromAttr(colours, android.R.attr.textColorPrimary));
        bar.setActionTextColor(ThemeUtils.getColorFromAttr(colours, R.attr.colorPrimary));
        return bar;
    }
}
