package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import java.util.HashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class FluidFeedTest {
    private final Map<Pos, FluidFeed.Cell> observed = new HashMap<>();

    private void water(int x, int y, int z, int level, boolean source) {
        observed.put(new Pos(x, y, z), new FluidFeed.Cell(Fluid.WATER, level, source, Outline.EMPTY));
    }

    private boolean fed(int x, int y, int z) {
        return FluidFeed.fed(p -> observed.getOrDefault(p, FluidFeed.Cell.DRY), new Pos(x, y, z), Fluid.WATER);
    }

    @Test void aTrenchNeedsAnActualUpstreamSource() {
        for (int x = 1; x <= 7; x++) water(x, 0, 0, 8 - x, false);
        assertFalse(fed(7, 0, 0));
        water(0, 0, 0, 8, true);
        assertTrue(fed(7, 0, 0));
    }

    @Test void aFallingColumnCanBeFedFromAboveButNotBelow() {
        water(0, 2, 0, 8, true);
        water(0, 1, 0, 8, false);
        water(0, 0, 0, 8, false);
        assertTrue(fed(0, 0, 0));
        observed.clear();
        water(0, 0, 0, 8, true);
        water(0, 1, 0, 8, false);
        assertFalse(fed(0, 1, 0));
    }

    @Test void aDifferentFluidAndASealedFaceDoNotFeedWater() {
        water(1, 0, 0, 7, false);
        observed.put(new Pos(0, 0, 0), new FluidFeed.Cell(Fluid.LAVA, 8, true, Outline.EMPTY));
        assertFalse(fed(1, 0, 0));
        observed.put(new Pos(0, 0, 0), new FluidFeed.Cell(Fluid.WATER, 8, true, Outline.FULL));
        assertFalse(fed(1, 0, 0));
    }

    @Test void anAdjacentLowerPoolCannotValidateAnUnfedHigherFlow() {
        water(0, 0, 0, 6, false);
        water(1, 0, 0, 5, false);
        water(2, 0, 0, 8, true);
        assertFalse(fed(0, 0, 0));
        assertTrue(fed(1, 0, 0));
    }
}
