package de.danoeh.antennapod.event;

import android.content.Context;
import androidx.annotation.Nullable;

import androidx.core.util.Consumer;

public class MessageEvent {

    public final String message;

    @Nullable
    public final Consumer<Context> action;

    @Nullable
    public final String actionText;

    public MessageEvent(String message) {
        this(message, null, null);
    }

    /** 1.0.18: runs once the message has gone without its action being tapped (or never shows). */
    @Nullable
    public final Runnable onGone;

    public MessageEvent(String message, Consumer<Context> action, String actionText) {
        this(message, action, actionText, null);
    }

    public MessageEvent(String message, Consumer<Context> action, String actionText, @Nullable Runnable onGone) {
        this.message = message;
        this.action = action;
        this.actionText = actionText;
        this.onGone = onGone;
    }
}
