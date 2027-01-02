package de.danoeh.antennapod.smartplay.find;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import de.danoeh.antennapod.smartplay.download.NewShowDownloads;
import de.danoeh.antennapod.smartplay.download.ShowDownloadSettings;

/**
 * 1.0.38: Matt's picks, in his order: each show's Apple number and how it downloads once followed. The words are in
 * find_picks_names, find_picks_descriptions and find_picks_tips, in the same order.
 */
public final class MattsPicks {
    public enum Start { NEWEST, BEGINNING, MANUAL }

    public static final class Pick {
        private final long appleNumber;
        private final Start start;
        private final int keepAtMost;

        private Pick(long appleNumber, Start start, int keepAtMost) {
            this.appleNumber = appleNumber;
            this.start = start;
            this.keepAtMost = keepAtMost;
        }

        public long getAppleNumber() {
            return appleNumber;
        }

        public Start getStart() {
            return start;
        }

        /** This show's own settings, downloading or streaming like the usual ones. */
        public ShowDownloadSettings settings(ShowDownloadSettings usual) {
            switch (start) {
                case NEWEST:
                    return NewShowDownloads.justTheNewest(usual, keepAtMost);
                case BEGINNING:
                    return NewShowDownloads.fromTheBeginning(usual);
                case MANUAL:
                default:
                    return NewShowDownloads.byHand(usual);
            }
        }
    }

    private static final List<Pick> ALL = Collections.unmodifiableList(Arrays.asList(
            new Pick(208516732L, Start.NEWEST, 0), // Answer Me This!
            new Pick(1615555767L, Start.BEGINNING, 0), // Crushed
            new Pick(265799883L, Start.NEWEST, 0), // The Bugle
            new Pick(1564066507L, Start.BEGINNING, 0), // Three Bean Salad
            new Pick(1479973402L, Start.MANUAL, 0), // You're Dead to Me
            new Pick(354668519L, Start.NEWEST, 0), // Freakonomics Radio
            new Pick(6806979595L, Start.BEGINNING, 0), // Bear Hunt
            new Pick(1611374685L, Start.NEWEST, 2), // The Rest Is Politics
            new Pick(1200016351L, Start.MANUAL, 0))); // Pod Save the World

    private MattsPicks() {
    }

    public static List<Pick> all() {
        return ALL;
    }

    public static List<Long> appleNumbers() {
        List<Long> numbers = new ArrayList<>();
        for (Pick pick : ALL) {
            numbers.add(pick.appleNumber);
        }
        return numbers;
    }
}
