package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import static com.smartbuilder.planner.AquaticPlacement.*;
import static org.junit.jupiter.api.Assertions.*;

class AquaticPlacementTest {
    private static final Cell FLOOR = new Cell(Fluid.NONE, 0, true, false, false);
    private static Cell water(int level) {
        return new Cell(Fluid.WATER, level, false, false, false);
    }

    @Test
    void thinWaterCannotSupportPlantsAndFallingWaterCannotMakeWetPickles() {
        for (int level = 1; level < 8; level++) {
            assertFalse(ready(WaterNeed.FULL_CELL, Soil.FULL_TOP, water(level), FLOOR, f -> Cell.AIR));
            assertFalse(ready(WaterNeed.SOURCE, Soil.FULL_TOP, water(level), FLOOR, f -> Cell.AIR));
        }
        for (int level = 8; level <= 15; level++) {
            assertTrue(ready(WaterNeed.FULL_CELL, Soil.FULL_TOP, water(level), FLOOR, f -> Cell.AIR));
            assertFalse(ready(WaterNeed.SOURCE, Soil.FULL_TOP, water(level), FLOOR, f -> Cell.AIR));
        }
        assertTrue(ready(WaterNeed.SOURCE, Soil.FULL_TOP, water(0), FLOOR, f -> Cell.AIR));
        assertFalse(ready(WaterNeed.FULL_CELL, Soil.FULL_TOP, Cell.AIR, FLOOR, f -> water(0)));
    }

    @Test
    void kelpCanGrowOnKelpButOtherFloorPlantsCannot() {
        Cell kelp = new Cell(Fluid.WATER, 0, false, true, false);
        assertTrue(ready(WaterNeed.FULL_CELL, Soil.KELP, water(0), kelp, f -> Cell.AIR));
        assertFalse(ready(WaterNeed.FULL_CELL, Soil.FULL_TOP, water(0), kelp, f -> Cell.AIR));
        assertFalse(ready(WaterNeed.FULL_CELL, Soil.KELP, water(0), Cell.AIR, f -> Cell.AIR));
        Cell magma = new Cell(Fluid.NONE, 0, true, false, true);
        assertFalse(ready(WaterNeed.FULL_CELL, Soil.KELP, water(0), magma, f -> Cell.AIR));
        assertFalse(ready(WaterNeed.FULL_CELL, Soil.FULL_TOP, water(0), magma, f -> Cell.AIR));
    }

    @Test
    void solidCoralNeedsWaterTouchingItRatherThanWaterInsideIt() {
        assertTrue(ready(WaterNeed.TOUCHING, Soil.NONE, Cell.AIR, FLOOR, f -> f == Face.EAST ? water(6) : Cell.AIR));
        assertFalse(ready(WaterNeed.TOUCHING, Soil.NONE, Cell.AIR, FLOOR,
            f -> new Cell(Fluid.LAVA, 0, false, false, false)));
    }

    @Test void anEnvelopeCannotCertifyDepthButAnUnsealedVerticalSourceCan() {
        BlockRules plant = BlockRules.AIR.withTraits(Traits.NONE.withWaterNeed(WaterNeed.FULL_CELL)
            .withAquatic(new AquaticRules(Soil.KELP, true, false, false)));
        Pos at = new Pos(0, 0, 0);
        BlockRules source = FlowHazards.rules(Fluid.WATER).withTraits(Traits.NONE.withFluid(Fluid.WATER, 0).withOutline(Outline.EMPTY));
        assertFalse(ready(plant, at, p -> p.y() == -1 ? BlockRules.solid() : FlowHazards.rules(Fluid.WATER)));
        assertTrue(ready(plant, at, p -> p.y() == -1 ? BlockRules.solid()
            : p.y() == 2 ? source : p.y() >= 0 && p.y() < 2 ? FlowHazards.rules(Fluid.WATER) : BlockRules.AIR));
        assertFalse(ready(plant, at, p -> p.y() == -1 || p.y() == 1 ? BlockRules.solid()
            : p.y() == 2 ? source : FlowHazards.rules(Fluid.WATER)));
    }

    @Test void kelpClicksDoNotMakeOtherPlantsGenerallyClickable() {
        BlockRules kelp = BlockRules.AIR.withTraits(Traits.NONE.withAquatic(new AquaticRules(Soil.KELP, true, false, false)));
        assertTrue(clickableFor(kelp, kelp));
        assertFalse(clickableFor(BlockRules.solid(), kelp));
        assertFalse(clickableFor(kelp, BlockRules.AIR));
        var traits = kelp.traits().withFluid(Fluid.WATER, 0).withOutline(Outline.EMPTY).withWaterNeed(WaterNeed.FULL_CELL);
        assertTrue(traits.aquatic().kelp());
    }

    @Test void bubbleWaterMustBeFilledBottomUpOverTheCorrectNativeFeed() {
        BlockRules column = FlowHazards.rules(Fluid.WATER).withTraits(Traits.NONE.withFluid(Fluid.WATER, 0)
            .withOutline(Outline.EMPTY).withAquatic(new AquaticRules(Soil.NONE, false, false, false, false, BubbleFeed.UP)));
        BlockRules soul = BlockRules.solid().withTraits(Traits.NONE.withAquatic(new AquaticRules(Soil.NONE, false, true, false, true, BubbleFeed.NONE)));
        BlockRules magma = BlockRules.solid().withTraits(Traits.NONE.withAquatic(new AquaticRules(Soil.NONE, false, true, true)));
        Pos base = new Pos(0, 1, 0), above = new Pos(0, 2, 0);
        assertTrue(ready(column, base, p -> p.y() == 0 ? soul : BlockRules.AIR));
        assertFalse(ready(column, base, p -> p.y() == 0 ? magma : BlockRules.AIR));
        assertFalse(ready(column, above, p -> p.y() == 0 ? soul : BlockRules.AIR));
        assertTrue(ready(column, above, p -> p.y() == 0 ? soul : p.y() == 1 ? column : BlockRules.AIR));
        assertFalse(ready(column, above, p -> p.y() == 0 ? soul : p.y() == 1 ? FlowHazards.rules(Fluid.WATER) : BlockRules.AIR));
    }
}
