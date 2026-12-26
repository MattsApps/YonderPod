package de.danoeh.antennapod.smartplay;

import java.util.HashSet;
import java.util.Set;

/** 1.0.26: what renaming or deleting a category does to a Smart Play. Plain Java, so it can be unit tested. */
public final class CategoryEdits {
    private CategoryEdits() {
    }

    /** How many of its rules pick from this category. */
    public static int rulesUsing(SmartPlayDefinition definition, String category) {
        int count = 0;
        for (SmartPlayRule rule : definition.getRules()) {
            if (picksFrom(rule, category)) {
                count++;
            }
        }
        return count;
    }

    /** Whether "Never include", or the "Except" of a rule that isn't about this category, leaves it out. */
    public static boolean leavesOut(SmartPlayDefinition definition, String category) {
        if (contains(definition.getNeverInclude(), category)) {
            return true;
        }
        for (SmartPlayRule rule : definition.getRules()) {
            if (!picksFrom(rule, category) && contains(rule.getExclusions(), category)) {
                return true;
            }
        }
        return false;
    }

    public static boolean mentions(SmartPlayDefinition definition, String category) {
        return rulesUsing(definition, category) > 0 || leavesOut(definition, category);
    }

    /** Nothing left to pick from: no rules and no priority shows. */
    public static boolean isEmpty(SmartPlayDefinition definition) {
        return definition.getRules().isEmpty() && definition.getPriorityFeeds().isEmpty();
    }

    public static SmartPlayDefinition rename(SmartPlayDefinition definition, String from, String to) {
        return edit(definition, from, to);
    }

    /** Its rules go, and it's no longer left out anywhere. */
    public static SmartPlayDefinition delete(SmartPlayDefinition definition, String category) {
        return edit(definition, category, null);
    }

    private static SmartPlayDefinition edit(SmartPlayDefinition definition, String from, String to) {
        SmartPlayDefinition.Builder builder = SmartPlayDefinition.builder(definition.getName());
        for (SmartPlayDefinition.PriorityFeed feed : definition.getPriorityFeeds()) {
            builder.priorityFeed(feed.getFeedId(), feed.getOrder());
        }
        for (SmartPlayRule rule : definition.getRules()) {
            boolean picks = picksFrom(rule, from);
            if (picks && to == null) {
                continue;
            }
            builder.rule(SmartPlayRule.builder().order(rule.getOrder()).count(rule.getCount())
                    .source(picks ? EpisodeSource.category(to) : rule.getSource())
                    .exclusions(picks ? without(edit(rule.getExclusions(), from, to), to)
                            : edit(rule.getExclusions(), from, to))
                    .maxPerShow(rule.getMaxPerShow()).build());
        }
        return builder.neverInclude(edit(definition.getNeverInclude(), from, to)).build();
    }

    /** Joining a category this rule left out: a rule can't leave out what it picks from. */
    private static Exclusions without(Exclusions exclusions, String category) {
        return edit(exclusions, category, null);
    }

    /** to: null when the category is deleted. */
    private static Exclusions edit(Exclusions exclusions, String from, String to) {
        if (!contains(exclusions, from)) {
            return exclusions;
        }
        Set<String> categories = new HashSet<>();
        for (String category : exclusions.getCategories()) {
            if (!category.equalsIgnoreCase(from)) {
                categories.add(category);
            } else if (to != null) {
                categories.add(to);
            }
        }
        return new Exclusions(categories, exclusions.getFeedIds());
    }

    private static boolean picksFrom(SmartPlayRule rule, String category) {
        return rule.getSource().getType() == EpisodeSource.Type.CATEGORY
                && category.equalsIgnoreCase(rule.getSource().getCategory());
    }

    private static boolean contains(Exclusions exclusions, String category) {
        for (String excluded : exclusions.getCategories()) {
            if (excluded.equalsIgnoreCase(category)) {
                return true;
            }
        }
        return false;
    }
}
