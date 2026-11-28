package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WaterBudgetTest {
    @Test
    void oneReusableBucketIsEnoughOnlyWithARealCertifiedRefill() {
        assertEquals(1, WaterBudget.filledBuckets(20, true, false));
        assertEquals(20, WaterBudget.filledBuckets(20, false, false));
        assertEquals(2, WaterBudget.filledBuckets(20, false, true));
    }

    @Test
    void aSingleUseNeedsNoExtraPoolSeed() {
        assertEquals(0, WaterBudget.filledBuckets(0, true, true));
        assertEquals(1, WaterBudget.filledBuckets(1, false, true));
        assertThrows(IllegalArgumentException.class, () -> WaterBudget.filledBuckets(-1, false, false));
    }
}
