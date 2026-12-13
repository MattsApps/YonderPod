package de.danoeh.antennapod.actionbutton;

import de.danoeh.antennapod.model.feed.Feed;
import de.danoeh.antennapod.model.feed.FeedItem;
import de.danoeh.antennapod.model.feed.FeedMedia;
import de.danoeh.antennapod.smartplay.app.Books;
import de.danoeh.antennapod.smartplay.app.FilesOrder;
import de.danoeh.antennapod.storage.preferences.NextUpPreferences;

/**
 * 1.0.22: pressing play on a folder track or a book chapter starts the Files world. It isn't a detour: the folder
 * or book plays on from there (FilesOrder), and the podcast that was playing keeps its place in Podcasts.
 */
public final class FilesRoute {
    private FilesRoute() {
    }

    /** Starts the Files world if this is a folder track or book chapter; anything else is left alone. */
    public static void beforePlay(FeedItem item) {
        FeedMedia media = item.getMedia();
        Feed feed = item.getFeed();
        if (media == null || feed == null) {
            return;
        }
        boolean book = feed.getPreferences() != null && feed.getPreferences().getTags().contains(Books.CATEGORY);
        if (FilesOrder.isFolder(feed) || book) {
            NextUpPreferences.startWorld(media.getId(), NextUpPreferences.WORLD_FILES);
        }
    }
}
