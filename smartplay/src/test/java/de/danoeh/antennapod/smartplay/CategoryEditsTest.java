package de.danoeh.antennapod.smartplay;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

import org.junit.Test;

public class CategoryEditsTest {

    private static SmartPlayDefinition favourites() {
        return SmartPlayDefinition.builder("Favourites")
                .priorityFeed(7, SmartPlayDefinition.PriorityOrder.LATEST_FIRST)
                .rule(SmartPlayRule.builder().order(SmartPlayRule.Order.OLDEST).count(3).maxPerShow(2)
                        .source(EpisodeSource.category("Comedy")).build())
                .rule(SmartPlayRule.builder().count(1).source(EpisodeSource.allFeeds())
                        .exclusions(new Exclusions(Arrays.asList("News", "Drama"), Collections.singletonList(9L)))
                        .build())
                .neverInclude(new Exclusions(Collections.singletonList("Saved"), Collections.singletonList(5L)))
                .build();
    }

    @Test
    public void findsEveryUse() {
        assertEquals(1, CategoryEdits.rulesUsing(favourites(), "comedy"));
        assertFalse(CategoryEdits.leavesOut(favourites(), "Comedy"));
        assertTrue(CategoryEdits.leavesOut(favourites(), "News"));
        assertTrue(CategoryEdits.leavesOut(favourites(), "Saved"));
        assertFalse(CategoryEdits.mentions(favourites(), "Science"));
    }

    @Test
    public void renameCarriesThroughAndKeepsTheRest() {
        SmartPlayDefinition renamed = CategoryEdits.rename(CategoryEdits.rename(CategoryEdits.rename(favourites(),
                "Comedy", "Funny"), "News", "Headlines"), "Saved", "Later");
        SmartPlayRule first = renamed.getRules().get(0);
        assertEquals("Funny", first.getSource().getCategory());
        assertEquals(SmartPlayRule.Order.OLDEST, first.getOrder());
        assertEquals(3, first.getCount());
        assertEquals(2, first.getMaxPerShow());
        assertEquals(new HashSet<>(Arrays.asList("Headlines", "Drama")),
                renamed.getRules().get(1).getExclusions().getCategories());
        assertEquals(Collections.singleton(9L), renamed.getRules().get(1).getExclusions().getFeedIds());
        assertEquals(Collections.singleton("Later"), renamed.getNeverInclude().getCategories());
        assertEquals(Collections.singleton(5L), renamed.getNeverInclude().getFeedIds());
        assertEquals(7, renamed.getPriorityFeeds().get(0).getFeedId());
        assertEquals("Favourites", renamed.getName());
    }

    @Test
    public void deleteRemovesRulesAndExclusions() {
        SmartPlayDefinition left = CategoryEdits.delete(CategoryEdits.delete(CategoryEdits.delete(favourites(),
                "Comedy"), "News"), "Saved");
        assertEquals(1, left.getRules().size());
        assertEquals(Collections.singleton("Drama"), left.getRules().get(0).getExclusions().getCategories());
        assertTrue(left.getNeverInclude().getCategories().isEmpty());
        assertFalse(CategoryEdits.isEmpty(left));
    }

    @Test
    public void joiningACategoryItsRuleLeftOut() {
        SmartPlayDefinition mixed = SmartPlayDefinition.builder("Mixed")
                .rule(SmartPlayRule.builder().source(EpisodeSource.category("Comedy"))
                        .exclusions(new Exclusions(Collections.singletonList("News"), Collections.emptyList()))
                        .build()).build();
        SmartPlayRule joined = CategoryEdits.rename(mixed, "Comedy", "News").getRules().get(0);
        assertEquals("News", joined.getSource().getCategory());
        assertTrue(joined.getExclusions().isEmpty());
    }

    @Test
    public void onlyRuleGoneLeavesItEmpty() {
        SmartPlayDefinition only = SmartPlayDefinition.builder("Laughs")
                .rule(SmartPlayRule.of(SmartPlayRule.Order.LATEST, 2, EpisodeSource.category("Comedy"))).build();
        assertTrue(CategoryEdits.isEmpty(CategoryEdits.delete(only, "Comedy")));
        assertFalse(CategoryEdits.isEmpty(CategoryEdits.rename(only, "Comedy", "Funny")));
    }
}
