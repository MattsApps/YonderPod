package de.danoeh.antennapod.event;

public class PlayerErrorEvent {
    public static final long NO_MEDIA = -1;

    private final String message;
    private final long mediaId;
    private volatile boolean shown = false;

    public PlayerErrorEvent(String message, long mediaId) {
        this.message = message;
        this.mediaId = mediaId;
    }

    public String getMessage() {
        return message;
    }

    /** What failed to play, or NO_MEDIA. */
    public long getMediaId() {
        return mediaId;
    }

    /** True once a screen has taken it on. Until then (widget, Bluetooth, notification) nobody has been told. */
    public boolean isShown() {
        return shown;
    }

    public void setShown() {
        shown = true;
    }
}
