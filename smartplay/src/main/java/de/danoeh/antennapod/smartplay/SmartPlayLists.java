package de.danoeh.antennapod.smartplay;

public final class SmartPlayLists {
    private static final int STUFF_RULE_COUNT = 20;

    private SmartPlayLists() {
    }

    public static SmartPlayDefinition stuff() {
        SmartPlayDefinition.Builder builder = SmartPlayDefinition.builder("Stuff");
        for (int i = 0; i < STUFF_RULE_COUNT; i++) {
            builder.rule(SmartPlayRule.of(SmartPlayRule.Order.OLDEST, 1, EpisodeSource.allFeeds()));
        }
        return builder.build();
    }
}
