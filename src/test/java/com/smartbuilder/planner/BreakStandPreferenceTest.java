package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BreakStandPreferenceTest {
    @Test void aLegalEdgeClickHereComesBeforeWalkingToAnotherStandsCentre() {
        Grid grid = new Grid(-2, -1, -3, 8, 7, 3);
        for (int z = -3; z <= 3; z++) for (int x = -2; x <= 8; x++)
            grid.fill(grid.idx(x, -1, z), 1, BlockRules.solid());
        int target = grid.idx(4, 4, 0), current = grid.idx(0, -1, 0);
        grid.fill(target, Grid.TEMP, BlockRules.solid());
        Walk walk = new Walk(grid, 3);
        Reach reach = new Reach(walk, grid.size);
        reach.recompute(current);
        Placer placer = new Placer(grid, walk, reach, 4.2);
        // The centre is too far away. A small shift within this same floor
        // cell reaches the near edge; another stand also has a simple click.
        assertNotNull(placer.findBreak(target, current, current));
        var selected = placer.findBreakHereFirst(target, current);
        assertNotNull(selected);
        assertEquals(current, selected.stand(), "keep the current work area when its click is legal");
    }
}
