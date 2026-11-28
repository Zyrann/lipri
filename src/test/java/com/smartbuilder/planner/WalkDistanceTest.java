package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WalkDistanceTest {
    @Test
    void aNearbyStandAcrossAWallCostsTheDetourAndWorldChangesInvalidateIt() {
        Grid grid = new Grid(-8, -1, -8, 8, 3, 8);
        for (int z = -8; z <= 8; z++) for (int x = -8; x <= 8; x++) grid.fill(grid.idx(x, -1, z), 1, BlockRules.solid());
        for (int z = -4; z <= 4; z++) for (int y = 0; y <= 2; y++) grid.fill(grid.idx(0, y, z), 1, BlockRules.solid());
        Walk walk = new Walk(grid, 3);
        WalkDistance costs = new WalkDistance(grid, walk);
        int start = grid.idx(-1, -1, 0), opposite = grid.idx(1, -1, 0), nearby = grid.idx(-1, -1, 3);
        assertTrue(costs.from(start, opposite) >= 12, "two blocks away by a chord, twelve around the wall");
        assertEquals(3, costs.from(start, nearby));
        int checkpoint = grid.mark();
        for (int y = 0; y <= 2; y++) grid.clear(grid.idx(0, y, 0));
        assertEquals(2, costs.from(start, opposite));
        grid.rollback(checkpoint);
        assertTrue(costs.from(start, opposite) >= 12, "rollback is a new world too");
    }
}
