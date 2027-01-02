package de.danoeh.antennapod.net.discovery;

import androidx.annotation.Nullable;

public class PodcastSearchResult {

    /**
     * The name of the podcast
     */
    public final String title;

    /**
     * URL of the podcast image
     */
    @Nullable
    public final String imageUrl;
    /**
     * URL of the podcast feed
     */
    @Nullable
    public final String feedUrl;

    /**
     * artistName of the podcast feed
     */
    @Nullable
    public final String author;

    /**
     * 1.0.38: the show's own description (only Apple's charts give one)
     */
    @Nullable
    public final String description;

    public PodcastSearchResult(String title, @Nullable String imageUrl, @Nullable String feedUrl, @Nullable String author) {
        this(title, imageUrl, feedUrl, author, null);
    }

    public PodcastSearchResult(String title, @Nullable String imageUrl, @Nullable String feedUrl,
                               @Nullable String author, @Nullable String description) {
        this.title = title;
        this.imageUrl = imageUrl;
        this.feedUrl = feedUrl;
        this.author = author;
        this.description = description;
    }

    public static PodcastSearchResult dummy() {
        return new PodcastSearchResult("", "", "", "");
    }
}
