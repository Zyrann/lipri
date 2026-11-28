package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FlowHazardsTest {
    @Test void lavaKeepsRoutesTwoBlocksAwayAndUndoClearsTheMargin() {
        Grid g = new Grid(-5, -2, -5, 5, 4, 5);
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) g.fill(g.idx(x, -1, z), 1, BlockRules.solid());
        Walk walk = new Walk(g, 3);
        int near = g.idx(2, -1, 0), far = g.idx(3, -1, 0);
        assertTrue(walk.valid(near));
        int mark = g.mark();
        g.set(g.idx(0, 0, 0), Grid.FLOW, FlowHazards.rules(Fluid.LAVA));
        assertFalse(walk.valid(near));
        assertTrue(walk.valid(far));
        g.rollback(mark);
        assertTrue(walk.valid(near));
    }
    @Test void generatedWaterBlocksWalkingButRemainsReplaceableAndUndoRestoresDryRoute() {
        Grid g = new Grid(-2, -1, -2, 2, 3, 2);
        int floor = g.idx(0, -1, 0), wet = g.idx(0, 0, 0);
        g.fill(floor, 1, BlockRules.solid());
        Walk walk = new Walk(g, 3);
        assertTrue(walk.valid(floor));
        int mark = g.mark();
        g.set(wet, Grid.FLOW, FlowHazards.rules(Fluid.WATER));
        assertTrue(g.isAir(wet));
        assertFalse(walk.valid(floor));
        assertTrue(g.rulesOf(wet).replaceable());
        assertEquals(Outline.EMPTY, g.rulesOf(wet).fluidShape());
        assertNotEquals(0, g.rulesOf(wet).traits().fluidLevel());
        g.rollback(mark);
        assertTrue(walk.valid(floor));
        assertEquals(BlockRules.AIR, g.rulesOf(wet));
    }
}
