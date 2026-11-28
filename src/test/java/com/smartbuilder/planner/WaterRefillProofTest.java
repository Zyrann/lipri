package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WaterRefillProofTest {
    private static final WaterRefillProof.Cell AIR = new WaterRefillProof.Cell(false, false, Outline.EMPTY);
    private static final WaterRefillProof.Cell WATER = new WaterRefillProof.Cell(true, false, Outline.EMPTY);
    private static final WaterRefillProof.Cell FLOOR = new WaterRefillProof.Cell(false, true, Outline.FULL);

    @Test void twoAccessibleSourcesAndSolidFloorRegenerate() {
        assertTrue(WaterRefillProof.regenerates(true, true, FLOOR,
            face -> face == Face.NORTH || face == Face.EAST ? WATER : AIR));
    }

    @Test void oneSourceGameruleOffOrWaterloggedTargetCannotPromiseRepeatedRefills() {
        assertFalse(WaterRefillProof.regenerates(true, true, FLOOR, face -> face == Face.NORTH ? WATER : AIR));
        assertFalse(WaterRefillProof.regenerates(false, true, FLOOR, face -> WATER));
        assertFalse(WaterRefillProof.regenerates(true, false, FLOOR, face -> WATER));
    }

    @Test void sourceBelowCanSupportConversionButOpenAirCannot() {
        assertTrue(WaterRefillProof.regenerates(true, true, WATER, face -> WATER));
        assertFalse(WaterRefillProof.regenerates(true, true, AIR, face -> WATER));
    }

    @Test void sealedWaterloggedNeighborsDoNotCountAsAccessibleSources() {
        var sealed = new WaterRefillProof.Cell(true, true, Outline.FULL);
        assertFalse(WaterRefillProof.regenerates(true, true, FLOOR,
            face -> face == Face.NORTH ? WATER : sealed));
    }
}
