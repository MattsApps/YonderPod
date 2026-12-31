package de.danoeh.antennapod.event;

public class StreamingConfirmationEvent {
    /** 1.0.17: the episode's size in bytes, for "stream now (about 48 MB)?"; 0 when it isn't known. */
    public final long size;

    /** 1.0.32: what it's asked about. */
    public final long mediaId;

    /** 1.0.33: it's a live station, so Radio's own tick decides. */
    public final boolean liveRadio;

    public StreamingConfirmationEvent(long size, long mediaId, boolean liveRadio) {
        this.size = size;
        this.mediaId = mediaId;
        this.liveRadio = liveRadio;
    }
}
