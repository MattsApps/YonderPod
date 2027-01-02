package de.danoeh.antennapod.smartplay.find;

/** 1.0.38: Apple's number for each topic in Find, in the order of find_podcast_categories. */
public final class Topics {
    private static final int[] APPLE_NUMBERS = {
        1303, // Comedy
        1489, // News
        1527, // Politics
        1488, // True crime
        1487, // History
        1533, // Science
        1545, // Sport
        1324, // Society and culture
        1321, // Business
        1318, // Technology
        1301, // Arts
        1512, // Health
        1304, // Education
        1310, // Music
        1483, // Fiction
        1305, // Kids and family
        1314, // Religion
        1309  // TV and film
    };

    private Topics() {
    }

    public static int count() {
        return APPLE_NUMBERS.length;
    }

    public static int appleNumber(int position) {
        return APPLE_NUMBERS[position];
    }
}
