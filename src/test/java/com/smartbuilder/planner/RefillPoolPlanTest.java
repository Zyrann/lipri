package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import java.util.HashSet;
import static org.junit.jupiter.api.Assertions.*;

class RefillPoolPlanTest {
    @Test void twoDiagonalSeedsHaveRealFloorsAndAllCardinalWalls() {
        var plan = RefillPoolPlan.at(new Pos(-12, 4, 8));
        assertEquals(4, plan.floor().size());
        assertEquals(8, plan.walls().size());
        assertEquals(2, plan.seeds().size());
        assertTrue(plan.water().containsAll(plan.seeds()));
        assertEquals(2, Math.abs(plan.seeds().get(0).x() - plan.seeds().get(1).x())
            + Math.abs(plan.seeds().get(0).z() - plan.seeds().get(1).z()));
        for (Pos water : plan.water()) {
            assertTrue(plan.floor().contains(water.offset(Face.DOWN)));
            for (Face side : Face.HORIZONTAL) assertTrue(plan.water().contains(water.offset(side)) || plan.walls().contains(water.offset(side)));
        }
        assertEquals(16, new HashSet<>(plan.cleanupOrder()).size());
    }

    @Test void everyWaterPlugIsRemovedBeforeWallsAndFloorsAndPoolCannotOverlapBuild() {
        var plan = RefillPoolPlan.at(new Pos(0, 1, 0));
        assertEquals(plan.water(), plan.cleanupOrder().subList(0, 4));
        assertTrue(plan.outside(new Pos(4, 0, 4), new Pos(9, 8, 9)));
        assertFalse(plan.outside(new Pos(-1, 1, 0), new Pos(-1, 1, 0))); // even a wall in the schematic is refused
        assertFalse(plan.outside(new Pos(0, 0, 0), new Pos(0, 0, 0))); // its floor is protected too
    }
}
