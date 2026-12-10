package com.limelight.preferences;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class AdaptiveBitrateTest {
    private static final int CHOSEN = 80000;
    private static final long LONG = 60000;

    @Test
    public void shortStream_changesNothing() {
        AdaptiveBitrate.State s = AdaptiveBitrate.next(80000, CHOSEN, 1, 20000, 5000, 500);
        assertEquals(80000, s.kbps);
        assertEquals(1, s.cleanStreak);
    }

    @Test
    public void stillScreen_withFewFramesChangesNothing() {
        // A minute of a still desktop: the host sent few frames
        AdaptiveBitrate.State s = AdaptiveBitrate.next(80000, CHOSEN, 1, LONG, 200, 3);
        assertEquals(80000, s.kbps);
        assertEquals(1, s.cleanStreak);
    }

    @Test
    public void slowFrameRate_countsWhenLongEnough() {
        // About 10 frames per second for a minute, none lost
        AdaptiveBitrate.State s = AdaptiveBitrate.next(80000, CHOSEN, 0, LONG, 600, 0);
        assertEquals(1, s.cleanStreak);
    }

    @Test
    public void lossyStream_lowersByAFifth() {
        // 3% of the frames lost
        AdaptiveBitrate.State s = AdaptiveBitrate.next(80000, CHOSEN, 1, LONG, 10000, 300);
        assertEquals(64000, s.kbps);
        assertEquals(0, s.cleanStreak);
    }

    @Test
    public void lossyStream_roundsDownAndStopsAtTheMinimum() {
        assertEquals(41000, AdaptiveBitrate.next(52000, CHOSEN, 0, LONG, 10000, 300).kbps);
        assertEquals(AdaptiveBitrate.MIN_KBPS, AdaptiveBitrate.next(500, CHOSEN, 0, LONG, 10000, 300).kbps);
    }

    @Test
    public void someLoss_keepsTheBitrateAndResetsTheStreak() {
        // 1% lost: between clean and lossy
        AdaptiveBitrate.State s = AdaptiveBitrate.next(64000, CHOSEN, 1, LONG, 10000, 100);
        assertEquals(64000, s.kbps);
        assertEquals(0, s.cleanStreak);
    }

    @Test
    public void cleanStreams_raiseAfterTwoInARow() {
        AdaptiveBitrate.State first = AdaptiveBitrate.next(64000, CHOSEN, 0, LONG, 10000, 0);
        assertEquals(64000, first.kbps);
        assertEquals(1, first.cleanStreak);

        AdaptiveBitrate.State second = AdaptiveBitrate.next(64000, CHOSEN, first.cleanStreak, LONG, 10000, 10);
        assertEquals(73000, second.kbps);
        assertEquals(0, second.cleanStreak);
    }

    @Test
    public void raising_goesPastTheChosenBitrate() {
        assertEquals(92000, AdaptiveBitrate.next(CHOSEN, CHOSEN, 1, LONG, 10000, 0).kbps);
    }

    @Test
    public void raising_stopsAtTwiceTheChosenBitrate() {
        assertEquals(2 * CHOSEN, AdaptiveBitrate.next(150000, CHOSEN, 1, LONG, 10000, 0).kbps);
        assertEquals(2 * CHOSEN, AdaptiveBitrate.next(2 * CHOSEN, CHOSEN, 5, LONG, 10000, 0).kbps);
    }

    @Test
    public void raising_stopsAtTheSliderMaximum() {
        assertEquals(AdaptiveBitrate.MAX_KBPS, AdaptiveBitrate.next(290000, 200000, 1, LONG, 10000, 0).kbps);
    }

    @Test
    public void raising_alwaysMovesAtLeastOneMbps() {
        assertEquals(2000, AdaptiveBitrate.next(1000, CHOSEN, 1, LONG, 10000, 0).kbps);
    }
}
