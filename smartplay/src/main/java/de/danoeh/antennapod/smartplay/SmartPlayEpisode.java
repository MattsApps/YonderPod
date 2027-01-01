package de.danoeh.antennapod.smartplay;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public final class SmartPlayEpisode {
    private final long id;
    private final long feedId;
    private final Set<String> categories;
    private final long pubDate;
    private final boolean downloaded;
    private final boolean streamableOnMobile;
    private final boolean played;
    private final int position;
    private final long lastPlayedTime;
    private final boolean book;
    private final boolean podcast;
    private final long showLastPlayed;
    private final long onPhoneSince;
    private final long showLastHeard;

    private SmartPlayEpisode(Builder builder) {
        this.id = builder.id;
        this.feedId = builder.feedId;
        this.categories = Collections.unmodifiableSet(new HashSet<>(builder.categories));
        this.pubDate = builder.pubDate;
        this.downloaded = builder.downloaded;
        this.streamableOnMobile = builder.streamableOnMobile;
        this.played = builder.played;
        this.position = builder.position;
        this.lastPlayedTime = builder.lastPlayedTime;
        this.book = builder.book;
        this.podcast = builder.podcast;
        this.showLastPlayed = builder.showLastPlayed;
        this.onPhoneSince = builder.onPhoneSince;
        this.showLastHeard = builder.showLastHeard;
    }

    public long getId() {
        return id;
    }

    public long getFeedId() {
        return feedId;
    }

    public Set<String> getCategories() {
        return categories;
    }

    public long getPubDate() {
        return pubDate;
    }

    public boolean isDownloaded() {
        return downloaded;
    }

    public boolean isStreamableOnMobile() {
        return streamableOnMobile;
    }

    public boolean isPlayed() {
        return played;
    }

    public int getPosition() {
        return position;
    }

    public long getLastPlayedTime() {
        return lastPlayedTime;
    }

    public boolean isBook() {
        return book;
    }

    /** 1.0.24: false for a folder track, an added file, a book chapter or a radio recording. */
    public boolean isPodcast() {
        return podcast && !book;
    }

    public long getShowLastPlayed() {
        return showLastPlayed;
    }

    /** 1.0.37: when it was downloaded; 0 if that isn't known, which counts as on the phone longest. */
    public long getOnPhoneSince() {
        return onPhoneSince;
    }

    /** 1.0.37: when anything from its show was last played, for streamed shows taking turns; 0 for never. */
    public long getShowLastHeard() {
        return showLastHeard;
    }

    public boolean isHalfPlayed() {
        return !played && position > 0;
    }

    public boolean isAvailable() {
        return !played && (downloaded || streamableOnMobile);
    }

    @Override
    public String toString() {
        return "Episode" + id;
    }

    public static Builder builder(long id, long feedId) {
        return new Builder(id, feedId);
    }

    public static final class Builder {
        private final long id;
        private final long feedId;
        private final Set<String> categories = new HashSet<>();
        private long pubDate;
        private boolean downloaded;
        private boolean streamableOnMobile;
        private boolean played;
        private int position;
        private long lastPlayedTime;
        private boolean book;
        private boolean podcast = true;
        private long showLastPlayed;
        private long onPhoneSince;
        private long showLastHeard;

        private Builder(long id, long feedId) {
            this.id = id;
            this.feedId = feedId;
        }

        public Builder category(String category) {
            categories.add(category);
            return this;
        }

        public Builder pubDate(long pubDate) {
            this.pubDate = pubDate;
            return this;
        }

        public Builder downloaded(boolean downloaded) {
            this.downloaded = downloaded;
            return this;
        }

        public Builder streamableOnMobile(boolean streamableOnMobile) {
            this.streamableOnMobile = streamableOnMobile;
            return this;
        }

        public Builder played(boolean played) {
            this.played = played;
            return this;
        }

        public Builder position(int position) {
            this.position = position;
            return this;
        }

        public Builder lastPlayedTime(long lastPlayedTime) {
            this.lastPlayedTime = lastPlayedTime;
            return this;
        }

        public Builder book(boolean book) {
            this.book = book;
            return this;
        }

        public Builder podcast(boolean podcast) {
            this.podcast = podcast;
            return this;
        }

        public Builder showLastPlayed(long showLastPlayed) {
            this.showLastPlayed = showLastPlayed;
            return this;
        }

        public Builder onPhoneSince(long onPhoneSince) {
            this.onPhoneSince = onPhoneSince;
            return this;
        }

        public Builder showLastHeard(long showLastHeard) {
            this.showLastHeard = showLastHeard;
            return this;
        }

        public SmartPlayEpisode build() {
            return new SmartPlayEpisode(this);
        }
    }
}
