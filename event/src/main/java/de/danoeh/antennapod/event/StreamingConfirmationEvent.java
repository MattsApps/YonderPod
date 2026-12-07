package de.danoeh.antennapod.event;

public class StreamingConfirmationEvent {
    /** 1.0.17: the episode's size in bytes, for "stream now (about 48 MB)?"; 0 when it isn't known. */
    public final long size;

    public StreamingConfirmationEvent() {
        this(0);
    }

    public StreamingConfirmationEvent(long size) {
        this.size = size;
    }
}
