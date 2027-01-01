package de.danoeh.antennapod.smartplay;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class LongestOnPhoneTest {
    private static final long DAY = 24L * 60 * 60 * 1000;
    private static final long OLD_SHOW = 1;
    private static final long NEWS = 2;
    private static final long DRAMA = 3;
    private static final long STREAMED = 4;
    private static final long STREAMED_TOO = 5;
    private static final long FOLDER = 6;
    private static final long BOOK = 7;

    private final SmartPlayEngine engine = new SmartPlayEngine();

    private static SmartPlayEpisode.Builder episode(long id, long feedId, int released, int downloaded) {
        return SmartPlayEpisode.builder(id, feedId).pubDate(released * DAY).downloaded(true)
                .onPhoneSince(downloaded * DAY);
    }

    private static SmartPlayEpisode downloaded(long id, long feedId, int released, int downloaded) {
        return episode(id, feedId, released, downloaded).build();
    }

    private static SmartPlayEpisode streamed(long id, long feedId, int released, int lastHeard) {
        return SmartPlayEpisode.builder(id, feedId).pubDate(released * DAY).streamableOnMobile(true)
                .showLastHeard(lastHeard * DAY).build();
    }

    private static List<Long> ids(List<SmartPlayEpisode> episodes) {
        List<Long> result = new ArrayList<>();
        for (SmartPlayEpisode episode : episodes) {
            result.add(episode.getId());
        }
        return result;
    }

    private static SmartPlayDefinition oldest(int rules, int count) {
        SmartPlayDefinition.Builder builder = SmartPlayDefinition.builder("Oldest");
        for (int i = 0; i < rules; i++) {
            builder.rule(SmartPlayRule.of(SmartPlayRule.Order.OLDEST, count, EpisodeSource.allFeeds()));
        }
        return builder.build();
    }

    private void assertOrder(List<SmartPlayEpisode> candidates, Long... expected) {
        int size = candidates.size();
        assertEquals(Arrays.asList(expected), ids(engine.rebuild(oldest(1, size), candidates)));
        assertEquals(Arrays.asList(expected), ids(engine.rebuild(oldest(size, 1), candidates)));
        List<SmartPlayEpisode> reversed = new ArrayList<>(candidates);
        Collections.reverse(reversed);
        assertEquals(Arrays.asList(expected), ids(engine.rebuild(oldest(size, 1), reversed)));
    }

    @Test
    public void oldReleaseDownloadedTodayGoesBelowNewerReleaseDownloadedLastWeek() {
        assertOrder(Arrays.asList(
                downloaded(1, OLD_SHOW, 10, 1007), downloaded(2, NEWS, 1000, 1000)), 2L, 1L);
    }

    @Test
    public void oneShowStaysInReleaseOrderWhenDownloadsFinishInTheWrongOrder() {
        assertOrder(Arrays.asList(
                downloaded(1, OLD_SHOW, 1, 105), downloaded(2, OLD_SHOW, 2, 101),
                downloaded(3, NEWS, 90, 103)), 3L, 1L, 2L);
    }

    @Test
    public void newDownloadNeverTakesTheEarlierPlaceOfItsShowsNewerEpisode() {
        assertOrder(Arrays.asList(
                downloaded(1, OLD_SHOW, 10, 105), downloaded(2, OLD_SHOW, 90, 101),
                downloaded(3, NEWS, 91, 102), downloaded(4, DRAMA, 92, 103)), 3L, 4L, 1L, 2L);
    }

    @Test
    public void sameShowDoesNotPlayTwiceInARowWhileAnotherIsWaiting() {
        assertOrder(Arrays.asList(
                downloaded(1, OLD_SHOW, 1, 10), downloaded(2, OLD_SHOW, 2, 10), downloaded(3, OLD_SHOW, 3, 10),
                downloaded(4, NEWS, 90, 11), downloaded(5, DRAMA, 80, 12)), 1L, 4L, 2L, 5L, 3L);
    }

    @Test
    public void oneShowOnItsOwnStillPlaysInOrder() {
        assertOrder(Arrays.asList(
                downloaded(1, OLD_SHOW, 1, 10), downloaded(2, OLD_SHOW, 2, 10),
                downloaded(3, OLD_SHOW, 3, 10)), 1L, 2L, 3L);
    }

    @Test
    public void ruleForOneNamedShowKeepsItsEpisodesTogether() {
        SmartPlayDefinition definition = SmartPlayDefinition.builder("Named")
                .rule(SmartPlayRule.of(SmartPlayRule.Order.OLDEST, 2, EpisodeSource.feed(NEWS)))
                .rule(SmartPlayRule.of(SmartPlayRule.Order.OLDEST, 2, EpisodeSource.allFeeds()))
                .build();
        assertEquals(Arrays.asList(1L, 2L, 4L, 5L), ids(engine.rebuild(definition, Arrays.asList(
                downloaded(1, NEWS, 1, 10), downloaded(2, NEWS, 2, 11),
                downloaded(4, DRAMA, 1, 1), downloaded(5, OLD_SHOW, 1, 2)))));
    }

    @Test
    public void folderTracksStayTogether() {
        SmartPlayDefinition mixed = SmartPlayDefinition.builder("Mixed")
                .rule(SmartPlayRule.of(SmartPlayRule.Order.OLDEST, 3, EpisodeSource.category("Mix"))).build();
        assertEquals(Arrays.asList(1L, 2L, 3L), ids(engine.rebuild(mixed, Arrays.asList(
                episode(1, FOLDER, 1, 1).podcast(false).category("Mix").build(),
                episode(2, FOLDER, 2, 2).podcast(false).category("Mix").build(),
                episode(3, NEWS, 3, 3).category("Mix").build()))));
    }

    @Test
    public void everyShowKeepsItsOwnReleaseOrderAtOnce() {
        assertOrder(Arrays.asList(
                downloaded(1, OLD_SHOW, 1, 6), downloaded(2, OLD_SHOW, 2, 1),
                downloaded(3, NEWS, 1, 5), downloaded(4, NEWS, 2, 2),
                downloaded(5, DRAMA, 1, 4), downloaded(6, DRAMA, 2, 3)), 5L, 3L, 6L, 4L, 1L, 2L);
    }

    @Test
    public void missingDownloadDatesCountAsOnThePhoneLongest() {
        SmartPlayEpisode noDate = downloaded(1, OLD_SHOW, 50, 0);
        SmartPlayEpisode oldDatabase = SmartPlayEpisode.builder(2, DRAMA).pubDate(60 * DAY).downloaded(true)
                .onPhoneSince(1).build();
        assertOrder(Arrays.asList(downloaded(3, NEWS, 10, 20), oldDatabase, noDate), 1L, 2L, 3L);
    }

    @Test
    public void streamedShowsTakeTurnsLongestUnheardFirst() {
        assertOrder(Arrays.asList(
                streamed(1, STREAMED, 1, 50), streamed(2, STREAMED, 2, 50), streamed(3, STREAMED, 3, 50),
                streamed(11, STREAMED_TOO, 900, 40), streamed(12, STREAMED_TOO, 901, 40)), 11L, 1L, 12L, 2L, 3L);
    }

    @Test
    public void streamedEpisodesAreSpreadEvenlyAmongDownloads() {
        List<SmartPlayEpisode> candidates = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            candidates.add(downloaded(i, 100 + i, 500, i));
        }
        candidates.add(streamed(11, STREAMED, 1, 0));
        candidates.add(streamed(12, STREAMED, 2, 0));
        candidates.add(streamed(13, STREAMED, 3, 0));
        candidates.add(streamed(21, STREAMED_TOO, 900, 0));
        assertOrder(candidates, 1L, 11L, 2L, 21L, 3L, 4L, 12L, 5L, 13L, 6L);
    }

    @Test
    public void streamingShowWithAnEpisodeOnThePhoneStaysInReleaseOrder() {
        assertOrder(Arrays.asList(
                downloaded(9, STREAMED, 9, 1), streamed(8, STREAMED, 8, 0),
                downloaded(1, NEWS, 1, 2), downloaded(2, DRAMA, 1, 3)), 1L, 8L, 2L, 9L);
    }

    @Test
    public void streamedEpisodesOfflineAreLeftOut() {
        SmartPlayEpisode offline = SmartPlayEpisode.builder(1, STREAMED).pubDate(1).build();
        assertOrder(Arrays.asList(offline, downloaded(2, NEWS, 2, 2)), 2L);
    }

    @Test
    public void rulesTakingTurnsAndMaxPerShowStillWork() {
        SmartPlayDefinition definition = SmartPlayDefinition.builder("Turns")
                .rule(SmartPlayRule.builder().order(SmartPlayRule.Order.OLDEST).count(3).maxPerShow(1).build())
                .rule(SmartPlayRule.of(SmartPlayRule.Order.LATEST, 1, EpisodeSource.feed(NEWS)))
                .build();
        List<SmartPlayEpisode> candidates = Arrays.asList(
                downloaded(1, OLD_SHOW, 1, 1), downloaded(2, OLD_SHOW, 2, 2),
                downloaded(3, NEWS, 10, 3), downloaded(4, NEWS, 11, 4), downloaded(5, NEWS, 12, 5));
        assertEquals(Arrays.asList(1L, 3L, 5L, 4L), ids(engine.rebuild(definition, candidates)));
    }

    @Test
    public void latestStillMeansNewestRelease() {
        SmartPlayDefinition latest = SmartPlayDefinition.builder("Latest")
                .rule(SmartPlayRule.of(SmartPlayRule.Order.LATEST, 2, EpisodeSource.allFeeds())).build();
        assertEquals(Arrays.asList(2L, 1L), ids(engine.rebuild(latest, Arrays.asList(
                downloaded(1, OLD_SHOW, 10, 1007), downloaded(2, NEWS, 1000, 1000)))));
    }

    @Test
    public void folderStillPlaysInItsOwnOrder() {
        List<SmartPlayEpisode> tracks = new ArrayList<>();
        for (int i = 3; i >= 1; i--) {
            tracks.add(episode(i, FOLDER, i, i).podcast(false).build());
        }
        SmartPlayDefinition folder = SmartPlayDefinition.builder("Folder")
                .rule(SmartPlayRule.of(SmartPlayRule.Order.OLDEST, 3, EpisodeSource.feed(FOLDER))).build();
        assertEquals(Arrays.asList(1L, 2L, 3L), ids(engine.rebuild(folder, tracks)));
    }

    @Test
    public void nextChapterIgnoresDownloadDates() {
        List<SmartPlayEpisode> chapters = Arrays.asList(
                episode(1, BOOK, 1, 9).book(true).build(), episode(2, BOOK, 2, 1).book(true).build());
        SmartPlayDefinition book = SmartPlayDefinition.builder("Book")
                .rule(SmartPlayRule.of(SmartPlayRule.Order.NEXT_CHAPTER, 2, EpisodeSource.feed(BOOK))).build();
        assertEquals(Arrays.asList(1L, 2L), ids(engine.rebuild(book, chapters)));
    }

    @Test
    public void priorityShowsIgnoreDownloadDates() {
        List<SmartPlayEpisode> candidates = Arrays.asList(
                downloaded(1, NEWS, 1, 9), downloaded(2, NEWS, 2, 1));
        SmartPlayDefinition oldestFirst = SmartPlayDefinition.builder("Priority").priorityFeed(NEWS).build();
        SmartPlayDefinition newestFirst = SmartPlayDefinition.builder("Priority")
                .priorityFeed(NEWS, SmartPlayDefinition.PriorityOrder.LATEST_FIRST).build();
        assertEquals(Arrays.asList(1L, 2L), ids(engine.rebuild(oldestFirst, candidates)));
        assertEquals(Arrays.asList(2L, 1L), ids(engine.rebuild(newestFirst, candidates)));
    }

    @Test
    public void starterSmartPlayUsesOldest() {
        SmartPlayDefinition starter = SmartPlayLists.stuff();
        assertEquals(20, starter.getRules().size());
        assertEquals(20, starter.getTargetLength());
        for (SmartPlayRule rule : starter.getRules()) {
            assertEquals(SmartPlayRule.Order.OLDEST, rule.getOrder());
            assertEquals(EpisodeSource.Type.ALL_FEEDS, rule.getSource().getType());
        }
    }
}
