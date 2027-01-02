package de.danoeh.antennapod.smartplay.find;

import static org.junit.Assert.assertEquals;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.Test;

import de.danoeh.antennapod.smartplay.download.DownloadMode;
import de.danoeh.antennapod.smartplay.download.ShowDownloadSettings;

public class FindShowsTest {
    private static final ShowDownloadSettings DOWNLOAD = ShowDownloadSettings.beyondPodDefaults();
    private static final ShowDownloadSettings STREAM = DOWNLOAD.withMode(DownloadMode.STREAM_LATEST);

    @Test
    public void everyTopicHasItsOwnNumber() {
        Set<Integer> numbers = new HashSet<>();
        for (int i = 0; i < Topics.count(); i++) {
            numbers.add(Topics.appleNumber(i));
        }
        assertEquals(18, Topics.count());
        assertEquals(18, numbers.size());
    }

    @Test
    public void topicNumbersFollowTheList() {
        assertEquals(1303, Topics.appleNumber(0)); // Comedy
        assertEquals(1488, Topics.appleNumber(3)); // True crime
        assertEquals(1324, Topics.appleNumber(7)); // Society and culture
        assertEquals(1483, Topics.appleNumber(14)); // Fiction
        assertEquals(1309, Topics.appleNumber(17)); // TV and film
    }

    @Test
    public void picksDownloadTheirOwnWay() {
        DownloadMode newest = DownloadMode.LATEST;
        DownloadMode beginning = DownloadMode.IN_ORDER;
        DownloadMode manual = DownloadMode.MANUAL;
        check(DOWNLOAD, newest, beginning, newest, beginning, manual, newest, beginning, newest, manual);
    }

    @Test
    public void picksStreamWhenTheUsualIsStream() {
        DownloadMode newest = DownloadMode.STREAM_LATEST;
        DownloadMode beginning = DownloadMode.STREAM_IN_ORDER;
        DownloadMode manual = DownloadMode.MANUAL;
        check(STREAM, newest, beginning, newest, beginning, manual, newest, beginning, newest, manual);
    }

    @Test
    public void theRestIsPoliticsKeepsTwoAndSerialsComeThreeAtATime() {
        List<MattsPicks.Pick> picks = MattsPicks.all();
        assertEquals(1611374685L, picks.get(7).getAppleNumber());
        assertEquals(2, picks.get(7).settings(DOWNLOAD).getKeepAtMost());
        assertEquals(1, picks.get(7).settings(DOWNLOAD).getEpisodeCount());
        assertEquals(5, picks.get(0).settings(DOWNLOAD).getKeepAtMost());
        assertEquals(3, picks.get(6).settings(DOWNLOAD).getEpisodeCount());
        assertEquals(3, picks.get(6).settings(DOWNLOAD).getKeepAtMost());
    }

    private static void check(ShowDownloadSettings usual, DownloadMode... expected) {
        List<MattsPicks.Pick> picks = MattsPicks.all();
        assertEquals(expected.length, picks.size());
        for (int i = 0; i < expected.length; i++) {
            assertEquals("pick " + i, expected[i], picks.get(i).settings(usual).getMode());
        }
    }
}
