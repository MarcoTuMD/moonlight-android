package com.limelight.preferences;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class AdaptiveBitrateTest {
    private static final int CHOSEN = 80000;
    private static final long LONG = 60000;
    private static final int N = 2;
    private static final int LOADED = 60;

    private static AdaptiveBitrate.State at(int kbps, int clean, int lossy) {
        return new AdaptiveBitrate.State(kbps, clean, lossy);
    }

    private static AdaptiveBitrate.State next(AdaptiveBitrate.State before, int streams, long durationMs,
                                              int totalFrames, int lostFrames, int loadedSeconds) {
        return AdaptiveBitrate.next(before, CHOSEN, streams, durationMs, totalFrames, lostFrames, loadedSeconds);
    }

    /** A long stream that lost the given share (in thousandths) of 10000 frames. */
    private static AdaptiveBitrate.State stream(AdaptiveBitrate.State before, int streams, int lostPerMille) {
        return next(before, streams, LONG, 10000, lostPerMille * 10, LOADED);
    }

    private static AdaptiveBitrate.State stream(int kbps, int clean, int lossy, int streams, int lostPerMille) {
        return stream(at(kbps, clean, lossy), streams, lostPerMille);
    }

    @Test
    public void shortStream_changesNothing() {
        AdaptiveBitrate.State s = next(at(80000, 1, 1), N, 20000, 5000, 500, LOADED);
        assertEquals(80000, s.kbps);
        assertEquals(1, s.cleanStreak);
        assertEquals(1, s.lossyStreak);
    }

    @Test
    public void stillScreen_withFewFramesChangesNothing() {
        // A minute of a still desktop: the host sent few frames
        AdaptiveBitrate.State s = next(at(80000, 1, 0), N, LONG, 200, 3, LOADED);
        assertEquals(80000, s.kbps);
        assertEquals(1, s.cleanStreak);
    }

    @Test
    public void slowFrameRate_countsWhenLongEnough() {
        // About 10 frames per second for a minute, none lost
        AdaptiveBitrate.State s = next(at(80000, 0, 0), N, LONG, 600, 0, LOADED);
        assertEquals(1, s.cleanStreak);
    }

    @Test
    public void lossyStreams_lowerAfterTheConfiguredNumberInARow() {
        // 3% lost
        AdaptiveBitrate.State first = stream(80000, 1, 0, N, 30);
        assertEquals(80000, first.kbps);
        assertEquals(1, first.lossyStreak);
        assertEquals(0, first.cleanStreak);

        AdaptiveBitrate.State second = stream(first, N, 30);
        assertEquals(64000, second.kbps);
        assertEquals(0, second.lossyStreak);
    }

    @Test
    public void oneLossyStream_lowersWhenSetToOne() {
        assertEquals(64000, stream(80000, 0, 0, 1, 30).kbps);
    }

    @Test
    public void lowering_roundsDownAndStopsAtTheMinimum() {
        assertEquals(41000, stream(52000, 0, 0, 1, 30).kbps);
        assertEquals(AdaptiveBitrate.MIN_KBPS, stream(500, 0, 5, 1, 30).kbps);
    }

    @Test
    public void someLoss_keepsTheBitrateAndResetsBothStreaks() {
        // 1% lost: between clean and lossy
        AdaptiveBitrate.State s = stream(64000, 1, 1, N, 10);
        assertEquals(64000, s.kbps);
        assertEquals(0, s.cleanStreak);
        assertEquals(0, s.lossyStreak);
    }

    @Test
    public void cleanStream_breaksALossyStreak() {
        AdaptiveBitrate.State s = stream(64000, 0, 1, N, 0);
        assertEquals(0, s.lossyStreak);
        assertEquals(1, s.cleanStreak);
    }

    @Test
    public void cleanStreams_raiseAfterTheConfiguredNumberInARow() {
        AdaptiveBitrate.State first = stream(64000, 0, 0, N, 0);
        assertEquals(64000, first.kbps);
        assertEquals(1, first.cleanStreak);

        AdaptiveBitrate.State second = stream(first, N, 1);
        assertEquals(73000, second.kbps);
        assertEquals(0, second.cleanStreak);

        assertEquals(64000, stream(64000, 3, 0, 5, 0).kbps);
        assertEquals(73000, stream(64000, 4, 0, 5, 0).kbps);
    }

    @Test
    public void raising_goesPastTheChosenBitrate() {
        assertEquals(92000, stream(CHOSEN, 1, 0, N, 0).kbps);
    }

    @Test
    public void raising_stopsAtTwiceTheChosenBitrate() {
        assertEquals(2 * CHOSEN, stream(150000, 1, 0, N, 0).kbps);
        assertEquals(2 * CHOSEN, stream(2 * CHOSEN, 5, 0, N, 0).kbps);
    }

    @Test
    public void raising_stopsAtTheSliderMaximum() {
        assertEquals(AdaptiveBitrate.MAX_KBPS,
                AdaptiveBitrate.next(at(290000, 1, 0), 200000, N, LONG, 10000, 0, LOADED).kbps);
    }

    @Test
    public void raising_alwaysMovesAtLeastOneMbps() {
        assertEquals(2000, stream(1000, 1, 0, N, 0).kbps);
    }

    @Test
    public void cleanStillScreen_doesNotRaise() {
        // No loss, but the network carried the bitrate for only 3 seconds
        AdaptiveBitrate.State s = next(at(80000, 1, 0), N, LONG, 3000, 0, 3);
        assertEquals(80000, s.kbps);
        assertEquals(1, s.cleanStreak);
    }

    @Test
    public void lowering_aboveTheChosenBitrate_undoesTheLastRaise() {
        // Raises from 80 went 92, 105, 120, 138
        assertEquals(120000, stream(138000, 0, 1, N, 28).kbps);
        assertEquals(105000, AdaptiveBitrate.lower(110000, CHOSEN, AdaptiveBitrate.BIG_STEP_DOWN));
        assertEquals(CHOSEN, AdaptiveBitrate.lower(92000, CHOSEN, AdaptiveBitrate.STEP_DOWN));
    }

    @Test
    public void lowering_atOrBelowTheChosenBitrate_takesAFifth() {
        assertEquals(64000, AdaptiveBitrate.lower(CHOSEN, CHOSEN, AdaptiveBitrate.STEP_DOWN));
    }

    @Test
    public void heavyLoss_lowersByMore() {
        // 12% lost, like a game over a busy link
        assertEquals(52000, stream(80000, 0, 0, 1, 120).kbps);
        // 5% exactly is still the normal step
        assertEquals(64000, stream(80000, 0, 0, 1, 50).kbps);
    }

    @Test
    public void heavyLoss_aboveTheChosenBitrate_undoesTheLastRaise() {
        assertEquals(105000, stream(120000, 0, 0, 1, 120).kbps);
    }

    /** 92 Mbps under a ceiling of 105 that lost frames, after the given failed tries. */
    private static AdaptiveBitrate.State underCeiling(int failedTries) {
        return new AdaptiveBitrate.State(92000, 0, 0, 105000, 0, 0, failedTries);
    }

    @Test
    public void lossyBitrate_becomesACeilingThatCleanStreamsStayBelow() {
        // 80 -> 92 -> 105, which loses frames
        AdaptiveBitrate.State s = stream(at(80000, 0, 0), 1, 0);
        s = stream(s, 1, 0);
        assertEquals(105000, s.kbps);
        s = stream(s, 1, 30);
        assertEquals(92000, s.kbps);
        assertEquals(105000, s.lossCeilingKbps);
        assertEquals(0, s.failedTries);

        // Clean streams keep 92 instead of climbing straight back to 105
        s = stream(s, 1, 0);
        assertEquals(92000, s.kbps);
        assertEquals(1, s.cleanBelowCeiling);
        // After enough of them, 105 gets another try, still under watch
        s = stream(s, 1, 0);
        assertEquals(105000, s.kbps);
        assertEquals(105000, s.lossCeilingKbps);
    }

    @Test
    public void failedTries_doubleTheWaitUpToALimit() {
        assertEquals(2, AdaptiveBitrate.retryWait(1, 0));
        assertEquals(4, AdaptiveBitrate.retryWait(2, 0));
        assertEquals(8, AdaptiveBitrate.retryWait(2, 1));
        assertEquals(16, AdaptiveBitrate.retryWait(2, 2));
        assertEquals(32, AdaptiveBitrate.retryWait(2, 3));
        assertEquals(32, AdaptiveBitrate.retryWait(2, 10));
    }

    @Test
    public void tryThatLosesAgain_waitsLongerForTheNext() {
        // The try at 105 loses frames again
        AdaptiveBitrate.State s = stream(new AdaptiveBitrate.State(105000, 0, 0, 105000, 0, 0, 0), 1, 30);
        assertEquals(92000, s.kbps);
        assertEquals(105000, s.lossCeilingKbps);
        assertEquals(1, s.failedTries);

        // Now it takes four clean streams instead of two
        for (int i = 1; i < 4; i++) {
            s = stream(s, 1, 0);
            assertEquals(92000, s.kbps);
        }
        s = stream(s, 1, 0);
        assertEquals(105000, s.kbps);
    }

    @Test
    public void tryThatHolds_forgetsTheCeilingAndKeepsRising() {
        AdaptiveBitrate.State trying = new AdaptiveBitrate.State(105000, 0, 0, 105000, 0, 0, 2);
        AdaptiveBitrate.State first = stream(trying, N, 0);
        assertEquals(105000, first.kbps);
        assertEquals(105000, first.lossCeilingKbps);

        AdaptiveBitrate.State second = stream(first, N, 0);
        assertEquals(120000, second.kbps);
        assertEquals(0, second.lossCeilingKbps);
        assertEquals(0, second.failedTries);
    }

    @Test
    public void someLoss_doesNotPutOffTheNextTry() {
        AdaptiveBitrate.State s = stream(underCeiling(0), 1, 0);
        assertEquals(1, s.cleanBelowCeiling);
        // 1% lost: the clean streak resets, the count toward the next try does not
        s = stream(s, 1, 10);
        assertEquals(0, s.cleanStreak);
        assertEquals(1, s.cleanBelowCeiling);
        s = stream(s, 1, 0);
        assertEquals(105000, s.kbps);
    }

    @Test
    public void lossyStream_startsTheWaitOver() {
        // A lossy stream at 92 that does not lower yet, as it takes two in a row
        AdaptiveBitrate.State s = new AdaptiveBitrate.State(92000, 0, 0, 105000, 0, 3, 1);
        s = stream(s, N, 30);
        assertEquals(92000, s.kbps);
        assertEquals(0, s.cleanBelowCeiling);
        assertEquals(1, s.failedTries);
    }

    @Test
    public void newLowerCeiling_startsWithNoFailedTries() {
        // 92 itself loses frames now: a new ceiling, unrelated to the tries at 105
        AdaptiveBitrate.State s = stream(new AdaptiveBitrate.State(92000, 0, 0, 105000, 0, 0, 3), 1, 30);
        assertEquals(CHOSEN, s.kbps);
        assertEquals(92000, s.lossCeilingKbps);
        assertEquals(0, s.failedTries);
    }

    @Test
    public void retriedCeiling_thatLosesAgainIsSetAgain() {
        AdaptiveBitrate.State s = stream(at(105000, 0, 0), 1, 30);
        assertEquals(92000, s.kbps);
        assertEquals(105000, s.lossCeilingKbps);
    }

    @Test
    public void lossBelowTheChosenBitrate_alsoSetsACeiling() {
        AdaptiveBitrate.State s = stream(at(80000, 0, 0), 1, 30);
        assertEquals(64000, s.kbps);
        assertEquals(80000, s.lossCeilingKbps);
        s = stream(s, 1, 0);
        assertEquals(73000, s.kbps);
        assertEquals(0, s.cleanBelowCeiling);
        // The next step, 83, reaches the 80 that lost frames: it waits two clean streams at 73
        s = stream(s, 1, 0);
        assertEquals(73000, s.kbps);
        s = stream(s, 1, 0);
        assertEquals(83000, s.kbps);
    }

    @Test
    public void crashCeiling_isNeverTriedAgain() {
        AdaptiveBitrate.State s = new AdaptiveBitrate.State(92000, 0, 0, 0, 105000);
        for (int i = 0; i < 20; i++) {
            s = stream(s, 1, 0);
        }
        assertEquals(92000, s.kbps);
        assertEquals(105000, s.crashCeilingKbps);
    }

    @Test
    public void ceilings_carryThroughStreamsThatChangeNothing() {
        AdaptiveBitrate.State before = new AdaptiveBitrate.State(92000, 1, 0, 105000, 120000);
        AdaptiveBitrate.State some = stream(before, N, 10);
        assertEquals(105000, some.lossCeilingKbps);
        assertEquals(120000, some.crashCeilingKbps);
        AdaptiveBitrate.State lossy = stream(before, N, 30);
        assertEquals(120000, lossy.crashCeilingKbps);
    }
}
