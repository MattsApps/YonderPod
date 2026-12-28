package de.danoeh.antennapod.event.playback;

import androidx.annotation.Nullable;

import de.danoeh.antennapod.model.feed.FeedMedia;

/**
 * 1.0.30: sound has started (not just "about to play"). The media is null when the sound started before the player
 * had looked up what it is; the event is then posted again with it.
 */
public class PlaybackStartedEvent {
    @Nullable public final FeedMedia media;

    public PlaybackStartedEvent(@Nullable FeedMedia media) {
        this.media = media;
    }
}
