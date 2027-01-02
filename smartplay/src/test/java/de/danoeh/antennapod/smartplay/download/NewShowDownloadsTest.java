package de.danoeh.antennapod.smartplay.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NewShowDownloadsTest {
    private static final ShowDownloadSettings DOWNLOAD = new ShowDownloadSettings(DownloadMode.LATEST, 2, 5, 30, true);
    private static final ShowDownloadSettings STREAM = DOWNLOAD.withMode(DownloadMode.STREAM_LATEST);

    @Test
    public void serialStartsFromTheBeginningThreeAtATime() {
        ShowDownloadSettings settings = NewShowDownloads.forFeed(true, DOWNLOAD);
        assertEquals(DownloadMode.IN_ORDER, settings.getMode());
        assertEquals(3, settings.getEpisodeCount());
        assertEquals(3, settings.getKeepAtMost());
        assertEquals(ShowDownloadSettings.NO_LIMIT, settings.getDeleteOlderThanDays());
    }

    @Test
    public void serialStreamsWhenTheUsualIsStream() {
        ShowDownloadSettings settings = NewShowDownloads.forFeed(true, STREAM);
        assertEquals(DownloadMode.STREAM_IN_ORDER, settings.getMode());
        assertEquals(3, settings.getEpisodeCount());
    }

    @Test
    public void otherShowsFollowTheUsual() {
        assertNull(NewShowDownloads.forFeed(false, DOWNLOAD));
        assertNull(NewShowDownloads.forFeed(false, STREAM));
    }

    @Test
    public void protectedShowsStayProtected() {
        ShowDownloadSettings usual = new ShowDownloadSettings(DownloadMode.LATEST, 1, 5, 0, false);
        assertTrue(!NewShowDownloads.fromTheBeginning(usual).isAllowDeletions());
    }
}
