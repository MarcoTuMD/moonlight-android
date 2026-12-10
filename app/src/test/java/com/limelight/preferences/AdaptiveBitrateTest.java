package com.limelight.preferences;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class AdaptiveBitrateTest {
    private static final int CHOSEN = 80000;

    @Test
    public void shortStream_changesNothing() {
        AdaptiveBitrate.State s = AdaptiveBitrate.next(80000, CHOSEN, 1, 1000, 500);
        assertEquals(80000, s.kbps);
        assertEquals(1, s.cleanStreak);
    }

    @Test
    public void lossyStream_lowersByAFifth() {
        // 3% of the frames lost
        AdaptiveBitrate.State s = AdaptiveBitrate.next(80000, CHOSEN, 1, 10000, 300);
        assertEquals(64000, s.kbps);
        assertEquals(0, s.cleanStreak);
    }

    @Test
    public void lossyStream_roundsDownAndStopsAtTheMinimum() {
        assertEquals(41000, AdaptiveBitrate.next(52000, CHOSEN, 0, 10000, 300).kbps);
        assertEquals(AdaptiveBitrate.MIN_KBPS, AdaptiveBitrate.next(500, CHOSEN, 0, 10000, 300).kbps);
    }

    @Test
    public void someLoss_keepsTheBitrateAndResetsTheStreak() {
        // 1% lost: between clean and lossy
        AdaptiveBitrate.State s = AdaptiveBitrate.next(64000, CHOSEN, 1, 10000, 100);
        assertEquals(64000, s.kbps);
        assertEquals(0, s.cleanStreak);
    }

    @Test
    public void cleanStreams_raiseAfterTwoInARow() {
        AdaptiveBitrate.State first = AdaptiveBitrate.next(64000, CHOSEN, 0, 10000, 0);
        assertEquals(64000, first.kbps);
        assertEquals(1, first.cleanStreak);

        AdaptiveBitrate.State second = AdaptiveBitrate.next(64000, CHOSEN, first.cleanStreak, 10000, 10);
        assertEquals(73000, second.kbps);
        assertEquals(0, second.cleanStreak);
    }

    @Test
    public void raising_neverPassesTheChosenBitrate() {
        assertEquals(CHOSEN, AdaptiveBitrate.next(76000, CHOSEN, 1, 10000, 0).kbps);
        assertEquals(CHOSEN, AdaptiveBitrate.next(CHOSEN, CHOSEN, 5, 10000, 0).kbps);
    }

    @Test
    public void raising_alwaysMovesAtLeastOneMbps() {
        assertEquals(2000, AdaptiveBitrate.next(1000, CHOSEN, 1, 10000, 0).kbps);
    }
}
