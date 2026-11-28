package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FluidRevisionTest {
    @Test void temporaryPillarsLeaveTheCurrentFluidWorldUnchanged() {
        Grid grid = new Grid(0, 0, 0, 2, 2, 2);
        int cell = grid.idx(1, 0, 1), mark = grid.mark();
        long fluid = grid.fluidRevision(), movement = grid.revision();
        grid.set(cell, Grid.TEMP, BlockRules.solid());
        grid.set(grid.idx(1, 1, 1), Grid.TEMP, BlockRules.solid());
        assertEquals(fluid, grid.fluidRevision(), "fluid guards see removable scaffold as air");
        assertTrue(grid.revision() > movement, "walking still sees both solid supports");
        grid.rollback(mark);
        assertEquals(fluid, grid.fluidRevision());
    }

    @Test void realWallsAndTheirRollbackInvalidateFluidResults() {
        Grid grid = new Grid(0, 0, 0, 2, 2, 2);
        int cell = grid.idx(1, 0, 1), mark = grid.mark();
        grid.set(cell, 1, BlockRules.solid());
        long wall = grid.fluidRevision();
        assertTrue(wall > 0);
        grid.rollback(mark);
        assertTrue(grid.fluidRevision() > wall, "a restored earlier world must not alias another lookahead branch");
        grid.set(cell, 1, BlockRules.solid());
        long beforeTemporaryReplacement = grid.fluidRevision();
        grid.set(cell, Grid.TEMP, BlockRules.solid());
        assertTrue(grid.fluidRevision() > beforeTemporaryReplacement, "a removable replacement cannot certify the former wall");
    }
}
