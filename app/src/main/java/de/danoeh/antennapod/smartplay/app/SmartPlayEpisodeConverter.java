package de.danoeh.antennapod.smartplay.app;

import androidx.annotation.Nullable;

import java.util.Date;

import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.model.feed.FeedPreferences;
import de.danoeh.antennapod.smartplay.SmartPlayEpisode;

public final class SmartPlayEpisodeConverter {

    private SmartPlayEpisodeConverter() {
    }

    @Nullable
    public static SmartPlayEpisode convert(FeedItem item, boolean feedMayStream, boolean mobileStreamingAllowed) {
        return convert(item, feedMayStream, mobileStreamingAllowed, null);
    }

    @Nullable
    public static SmartPlayEpisode convert(FeedItem item, boolean feedMayStream, boolean mobileStreamingAllowed,
                                           @Nullable Long playOrderDate) {
        return convert(item, feedMayStream, mobileStreamingAllowed, playOrderDate, false, true, 0, 0);
    }

    @Nullable
    public static SmartPlayEpisode convert(FeedItem item, boolean feedMayStream, boolean mobileStreamingAllowed,
                                           @Nullable Long playOrderDate, boolean book, boolean podcast,
                                           long showLastPlayed, long showLastHeard) {
        FeedMedia media = item.getMedia();
        if (media == null) {
            return null;
        }
        Date pubDate = playOrderDate != null ? new Date(playOrderDate) : item.getPubDate();
        Feed feed = item.getFeed();
        Date lastPlayed = media.getLastPlayedTimeHistory();
        SmartPlayEpisode.Builder builder = SmartPlayEpisode.builder(item.getId(), item.getFeedId())
                .pubDate(pubDate != null ? pubDate.getTime() : 0)
                .downloaded(media.isDownloaded())
                .streamableOnMobile(feedMayStream && mobileStreamingAllowed)
                .played(item.isPlayed())
                .position(media.getPosition())
                .lastPlayedTime(lastPlayed != null ? lastPlayed.getTime() : media.getLastPlayedTimeStatistics())
                .book(book)
                .podcast(podcast)
                .showLastPlayed(showLastPlayed)
                .onPhoneSince(onPhoneSince(media, feed, pubDate))
                .showLastHeard(showLastHeard);
        FeedPreferences preferences = feed != null ? feed.getPreferences() : null;
        if (preferences != null) {
            for (String tag : preferences.getTags()) {
                if (!FeedPreferences.TAG_ROOT.equals(tag)) {
                    builder.category(tag);
                }
            }
        }
        return builder.build();
    }

    /**
     * 1.0.37: folder tracks and added files have no download date and keep their own play order. A date in the
     * future (the phone's clock was wrong) counts as not known, so the episode can't get stuck at the bottom.
     */
    private static long onPhoneSince(FeedMedia media, @Nullable Feed feed, @Nullable Date pubDate) {
        if (feed != null && feed.isLocalFeed() && media.getDownloadDate() <= 0) {
            return pubDate != null ? pubDate.getTime() : 0;
        }
        return media.getDownloadDate() > System.currentTimeMillis() ? 0 : media.getDownloadDate();
    }
}
