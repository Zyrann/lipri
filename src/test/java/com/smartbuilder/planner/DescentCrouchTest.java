package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class DescentCrouchTest {
    @Test void scaffoldRemovedOnTheWayDownDoesNotTurnTheNextJumpIntoALowPassage() {
        Grid grid = new Grid(-2, -1, -2, 3, 6, 2);
        int lower = grid.idx(0, 0, 0), step = grid.idx(1, 1, 0);
        grid.fill(lower, 1, BlockRules.solid());
        grid.fill(step, 1, BlockRules.solid());
        grid.fill(grid.idx(0, 1, 0), Grid.TEMP, BlockRules.solid());
        grid.fill(grid.idx(0, 2, 0), Grid.TEMP, BlockRules.solid());
        Walk walk = new Walk(grid, 3);
        assertFalse(walk.requiresSneak(lower), "the own-column scaffold is mined before arriving here");
        int[] neighbors = new int[walk.maxEdges];
        int count = walk.neighbors(lower, neighbors);
        assertTrue(Arrays.stream(neighbors, 0, count).anyMatch(cell -> cell == step));
        walk.setDescend(false);
        assertFalse(walk.valid(lower), "the live walking graph cannot pass through unmined scaffold");
    }
}
