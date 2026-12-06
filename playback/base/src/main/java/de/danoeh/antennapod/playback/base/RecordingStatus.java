package de.danoeh.antennapod.playback.base;

import androidx.annotation.Nullable;

import de.danoeh.antennapod.model.playback.Playable;

/**
 * 1.0.16: a saved radio recording's status ("complete", "2 mins missed", "cut short") beside its name, for the
 * parts of Yonder outside the app module (the notification and Android Auto, through MediaItemAdapter). The app
 * sets the lookup at start (RecordingGaps.init); it answers from a cache in memory, so it's cheap to call for
 * every row. Anything that isn't a saved recording made since 1.0.15 keeps its name as it is.
 */
public final class RecordingStatus {
    public interface Lookup {
        /** "name · complete" for a saved recording with a status; otherwise name unchanged. */
        @Nullable
        String withStatus(@Nullable String name, @Nullable String localFile);
    }

    @Nullable
    private static volatile Lookup lookup;

    private RecordingStatus() {
    }

    public static void setLookup(Lookup newLookup) {
        lookup = newLookup;
    }

    @Nullable
    public static String withStatus(@Nullable String name, @Nullable Playable playable) {
        Lookup current = lookup;
        if (current == null || playable == null) {
            return name;
        }
        return current.withStatus(name, playable.getLocalFileUrl());
    }
}
