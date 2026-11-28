package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExpectedFluidTest {
    @Test
    void schematicWaterDoesNotAuthorizeLava() {
        ExpectedFluid water = new ExpectedFluid(Fluid.WATER, 3);
        assertTrue(water.permits(Fluid.WATER));
        assertFalse(water.permits(Fluid.LAVA));
        assertFalse(water.permits(Fluid.NONE));
    }

    @Test
    void blockLevelsKeepSourceAndFullFallingWaterDistinct() {
        ExpectedFluid source = new ExpectedFluid(Fluid.WATER, 0);
        assertTrue(source.source());
        assertFalse(source.falling());
        assertEquals(8, source.amount());
        for (int level = 1; level < 8; level++) {
            ExpectedFluid flow = new ExpectedFluid(Fluid.WATER, level);
            assertFalse(flow.source());
            assertFalse(flow.falling());
            assertEquals(8 - level, flow.amount());
        }
        for (int level = 8; level <= 15; level++) {
            ExpectedFluid flow = new ExpectedFluid(Fluid.WATER, level);
            assertFalse(flow.source());
            assertTrue(flow.falling());
            assertEquals(8, flow.amount());
        }
    }

    @Test
    void invalidFluidStateCannotBecomeAnOptimisticCertificate() {
        assertThrows(IllegalArgumentException.class, () -> new ExpectedFluid(Fluid.NONE, 0));
        assertThrows(IllegalArgumentException.class, () -> new ExpectedFluid(Fluid.WATER, -1));
        assertThrows(IllegalArgumentException.class, () -> new ExpectedFluid(Fluid.LAVA, 16));
    }
}
