package com.smartbuilder.walk;

import com.smartbuilder.planner.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlacementExitRouteTest {
    @Test
    void aVisiblePlacementCannotReplaceTheWalkWhenItWouldCloseTheOnlyExit() {
        Grid grid = new Grid(-4, -1, -4, 4, 3, 4);
        for (int z = -4; z <= 4; z++) for (int x = -4; x <= 4; x++) grid.fill(grid.idx(x, -1, z), 1, BlockRules.solid());
        for (int z = -4; z <= 4; z++) for (int y = 0; y <= 2; y++) {
            if (z != 0 || y == 2) grid.fill(grid.idx(0, y, z), 1, BlockRules.solid());
        }
        Walk walk = new Walk(grid, 3);
        int start = grid.idx(-1, -1, 0), planned = grid.idx(1, -1, 0);
        assertNotNull(RouteBuilder.build(grid, walk, start, planned, 1.5, .5, null));
        grid.fill(grid.idx(0, 0, 0), 1, BlockRules.solid());
        assertNull(RouteBuilder.build(grid, walk, start, planned, 1.5, .5, null), "the post-placement graph closes the exit");
    }
}
