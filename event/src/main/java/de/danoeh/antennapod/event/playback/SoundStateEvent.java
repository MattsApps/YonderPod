package de.danoeh.antennapod.event.playback;

/** 1.0.32: SoundState changed, so every play button looks again. */
public class SoundStateEvent {
    /** Zennor stopped trying to play something. */
    public final boolean gaveUp;

    public SoundStateEvent(boolean gaveUp) {
        this.gaveUp = gaveUp;
    }
}
