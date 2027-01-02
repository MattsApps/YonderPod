package de.danoeh.antennapod.smartplay.download;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MobileDataAnswerTest {
    @Test
    public void asksOnlyOnMobileDataUntilAnswered() {
        assertTrue(MobileDataAnswer.shouldAsk(true, false, false));
        assertFalse(MobileDataAnswer.shouldAsk(false, false, false));
        assertFalse(MobileDataAnswer.shouldAsk(true, false, true));
    }

    @Test
    public void tuneWins() {
        assertFalse(MobileDataAnswer.shouldAsk(true, true, false));
        assertFalse(MobileDataAnswer.shouldAsk(true, true, true));
    }

    @Test
    public void yesIsForGoodAndTicksTune() {
        assertTrue(MobileDataAnswer.YES.isForGood());
        assertTrue(MobileDataAnswer.YES.ticksTune());
        assertTrue(MobileDataAnswer.YES.usesMobileDataNow());
    }

    @Test
    public void thisTimeChangesNothingForNextTime() {
        assertFalse(MobileDataAnswer.THIS_TIME.isForGood());
        assertFalse(MobileDataAnswer.THIS_TIME.ticksTune());
        assertTrue(MobileDataAnswer.THIS_TIME.usesMobileDataNow());
    }

    @Test
    public void waitIsForGoodAndUsesNoMobileData() {
        assertTrue(MobileDataAnswer.WAIT.isForGood());
        assertFalse(MobileDataAnswer.WAIT.ticksTune());
        assertFalse(MobileDataAnswer.WAIT.usesMobileDataNow());
    }

    @Test
    public void closedWithoutAnAnswerUsesNothingAndAsksAgain() {
        assertFalse(MobileDataAnswer.NONE.isForGood());
        assertFalse(MobileDataAnswer.NONE.ticksTune());
        assertFalse(MobileDataAnswer.NONE.usesMobileDataNow());
    }
}
