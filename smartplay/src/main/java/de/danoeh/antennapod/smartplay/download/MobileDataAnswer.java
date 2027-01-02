package de.danoeh.antennapod.smartplay.download;

/**
 * 1.0.38: the answers to "Should Zennor use mobile data to download (or stream) episodes?", asked when a show is
 * followed on mobile data.
 */
public enum MobileDataAnswer {
    YES,
    THIS_TIME,
    WAIT,
    /** Closed without an answer. */
    NONE;

    /** Tune wins: ticked there, nothing is asked. Once answered for good, it isn't asked again either. */
    public static boolean shouldAsk(boolean onMobileData, boolean tickedInTune, boolean answeredForGood) {
        return onMobileData && !tickedInTune && !answeredForGood;
    }

    public boolean isForGood() {
        return this == YES || this == WAIT;
    }

    public boolean ticksTune() {
        return this == YES;
    }

    public boolean usesMobileDataNow() {
        return this == YES || this == THIS_TIME;
    }
}
