package com.smartbuilder.execute.solve;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FollowUpStandSearchTest {
    @Test void theLowerSlimeLeverCanRetryItsExactPlacementStand() {
        var original = new FollowUpStandSearch.Spot(107, -41, 6009, 107.43, 6009.47);
        var search = new FollowUpStandSearch(108, -40, 6009, 106.56, -36, 6007.48, 4.25, original);
        var world = new FollowUpStandSearch.World() {
            public double feet(int x, int y, int z) { return x == 107 && y == -41 && z == 6009 ? -40 : Double.NaN; }
            public boolean usable(FollowUpStandSearch.Spot spot, double feet) { return original.equals(spot); }
        };
        var found = search.next(world, 1, Long.MAX_VALUE / 2);
        assertNotNull(found);
        assertEquals(original, found.spot(), "the normal 0.35/0.50/0.65 search cannot reproduce the placement eye");
    }

    @Test void aClosedSlimeTrapdoorCanBeReachedFromTheFourthStandingCell() {
        FakeView view = new FakeView().bottomTrapdoor(106, -54, 6005)
            .block(106, -54, 6008).block(107, -54, 6007).block(107, -55, 6009);
        assertNull(ClickSolver.use(106, -54, 6005, Posture.at(107.69, -54, 6009.31, false),
            4.25, 0, 0, null, view), "the placement eye cannot see the new three-pixel plate");
        var search = new FollowUpStandSearch(106, -54, 6005, 107.69, -54, 6009.31, 4.25);
        int[] checks = {0};
        var world = new FollowUpStandSearch.World() {
            public double feet(int x, int y, int z) { return x == 107 && y == -55 && z == 6009 ? -54 : Double.NaN; }
            public boolean usable(FollowUpStandSearch.Spot s, double y) {
                checks[0]++;
                return ClickSolver.use(106, -54, 6005, Posture.at(s.x(), y, s.z(), false), 4.25, 0, 0, null, view) != null;
            }
        };
        FollowUpStandSearch.Found found = null;
        for (int i = 0; i < 100 && !search.done() && found == null; i++) {
            int before = checks[0];
            found = search.next(world, 2, 10_000_000);
            assertTrue(checks[0] - before <= 2, "native ray checks must be bounded per tick");
        }
        assertNotNull(found);
        assertEquals(6009, found.spot().floorZ(), "the old three-cell search missed this floor");
    }

    @Test void theWallLipCannotCatchTheFeetWithinTheNewStoppingTolerance() {
        var point = StandClearance.nearby(105.31, 6006.69, p -> p.z() + .33 < 6007);
        assertNotNull(point);
        assertTrue(Math.abs(point.x() - 105.31) <= .0300001 && Math.abs(point.z() - 6006.69) <= .0300001);
        assertTrue(point.z() + .025 + .3 < 6007, "even the far stopping error must clear the 1.5-high wall");
    }
}
