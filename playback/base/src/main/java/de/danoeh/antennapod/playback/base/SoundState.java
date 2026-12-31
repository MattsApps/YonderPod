package de.danoeh.antennapod.playback.base;

/**
 * 1.0.32: the one answer to "is there sound, is it starting, or has it dropped out?". Set only by the player
 * service; every play button, both widgets and the button presses ask it. Whether the player has been asked to
 * play at all is still Media3PlaybackService.isRunning. Nothing here is saved.
 */
public final class SoundState {
    public static final int NOT_PLAYING = 0;
    /** Play was pressed and nothing has been heard yet: the hourglass, and a tap does nothing. */
    public static final int STARTING = 1;
    /** Sound, or a gap in it too short to show. */
    public static final int SOUNDING = 2;
    /** It was playing and the sound stopped by itself: the hourglass, and a tap pauses. */
    public static final int DROPPED_OUT = 3;

    private static volatile int state = NOT_PLAYING;

    private SoundState() {
    }

    public static int get() {
        return state;
    }

    /** The hourglass shows instead of play or pause. */
    public static boolean isWaiting() {
        int now = state;
        return now == STARTING || now == DROPPED_OUT;
    }

    public static boolean isStarting() {
        return state == STARTING;
    }

    public static boolean isSounding() {
        return state == SOUNDING;
    }

    /** The player service only. */
    public static void set(int newState) {
        state = newState;
    }
}
