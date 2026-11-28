package com.smartbuilder.execute;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MiningCracksTest {
    @Test
    void aCatchUpTickCannotRemoveTheBlockBeforeItsFinalRenderedTexture() {
        long duration = MiningCracks.duration(.4f, 0);
        // The finishing tick is already late, but the last pre-stall image was
        // only stage 5. Elapsed time alone cannot establish visual completion.
        assertFalse(MiningCracks.finalFrameVisible(duration, 5));
        assertEquals(9, MiningCracks.displayStage(duration + 50_000_000, duration, true));
        assertTrue(MiningCracks.finalFrameVisible(duration, 9));
        // A delayed first image still starts at zero, then the next image can
        // finish. Instant blocks have no crack animation to wait for.
        int first = MiningCracks.displayStage(duration + 50_000_000, duration, false);
        assertEquals(0, first);
        assertFalse(MiningCracks.finalFrameVisible(duration, first));
        assertTrue(MiningCracks.finalFrameVisible(0, -1));
    }

    @Test
    void delayedFirstFrameStillStartsLightWithoutExtendingMining() {
        long duration = MiningCracks.duration(0.4f, 150);
        assertEquals(0, MiningCracks.displayStage(50_000_000, duration, false));
        assertEquals(0, MiningCracks.displayStage(90_000_000, duration, false));
        assertEquals(3, MiningCracks.displayStage(90_000_000, duration, true));
        assertEquals(9, MiningCracks.displayStage(duration, duration, true));
        assertEquals(-1, MiningCracks.displayStage(0, 0, false));
    }

    @Test
    void shovelCracksGrowAcrossTheServerWaitInsteadOfJumpingToEight() {
        long duration = MiningCracks.duration(0.4f, 150);
        assertEquals(300_000_000L, duration);
        for (int stage = 0; stage < 10; stage++) {
            assertEquals(stage, MiningCracks.stage(stage * duration / 10, duration));
        }
        assertEquals(1, MiningCracks.stage(50_000_000L, duration));
        assertEquals(3, MiningCracks.stage(100_000_000L, duration));
        assertEquals(9, MiningCracks.stage(Long.MAX_VALUE, duration));
    }

    @Test
    void instantAndUnbreakableBlocksHaveNoAnimation() {
        assertEquals(-1, MiningCracks.stage(0, MiningCracks.duration(1, 150)));
        assertEquals(-1, MiningCracks.stage(0, MiningCracks.duration(0, 150)));
        assertEquals(-1, MiningCracks.stage(-1, 300_000_000));
    }

    @Test
    void slowMiningKeepsItsRealDuration() {
        assertEquals(980_000_000L, MiningCracks.duration(0.05f, 0));
        assertEquals(130_000_000L, MiningCracks.duration(0.4f, 0));
        assertEquals(9, MiningCracks.stage(120_000_000L, MiningCracks.duration(0.4f, 0)));
    }
}
