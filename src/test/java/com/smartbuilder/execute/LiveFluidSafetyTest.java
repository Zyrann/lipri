package com.smartbuilder.execute;

import com.smartbuilder.planner.Fluid;
import com.smartbuilder.planner.FluidFlow;
import com.smartbuilder.planner.Outline;
import net.minecraft.util.math.Box;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LiveFluidSafetyTest {
    @Test void southBoneLavaNeedsAnAdjacentFloorRatherThanAnOffsetInTheCurrentCell() {
        var source = new com.smartbuilder.planner.Pos(107, -55, 4012);
        var flow = FluidFlow.simulate(new FluidFlow.Cells() {
            public boolean in(int x, int y, int z) { return true; }
            public Outline outlineAt(int x, int y, int z) { return fillable(x,y,z) ? Outline.EMPTY : Outline.FULL; }
            public boolean fillable(int x, int y, int z) { return x == source.x() && y == source.y() && z == source.z(); }
            public boolean fluidExpected(int x, int y, int z) { return fillable(x,y,z); }
        }, Fluid.LAVA, source.x(), source.y(), source.z(), p -> false);
        Box actual = new Box(109.32, -55, 4010.04, 109.92, -53.2, 4010.64);
        assertFalse(LiveFluidSafety.clearBody(flow, actual, true, 0));
        for (double x : new double[]{109.36, 109.5, 109.64}) for (double z : new double[]{4010.36, 4010.5, 4010.64})
            assertFalse(LiveFluidSafety.clearBody(flow, actual.offset(x-109.62, 0, z-4010.34), true, .05));
        var search = new com.smartbuilder.execute.solve.FollowUpStandSearch(107,-55,4012,109.62,-55,4010.34,4.25);
        var world = new com.smartbuilder.execute.solve.FollowUpStandSearch.World() {
            public double feet(int x, int y, int z) { return x == 109 && y == -56 && (z == 4009 || z == 4010) ? -55 : Double.NaN; }
            public boolean usable(com.smartbuilder.execute.solve.FollowUpStandSearch.Spot s, double y) {
                return LiveFluidSafety.clearBody(flow, actual.offset(s.x()-109.62, 0, s.z()-4010.34), true, .05);
            }
        };
        com.smartbuilder.execute.solve.FollowUpStandSearch.Found found = null;
        for (int i = 0; i < 200 && found == null && !search.done(); i++) found = search.next(world, 8, 2_000_000);
        assertNotNull(found, "safe recovery must search outside the rejected floor cell");
        assertEquals(4009, found.spot().floorZ());
        for (double dx : new double[]{-.02625,.02625}) for (double dz : new double[]{-.02625,.02625})
            assertTrue(LiveFluidSafety.clearBody(flow, actual.offset(found.spot().x()-109.62+dx,0,found.spot().z()-4010.34+dz),true,0));
    }

    private FluidFlow.Result enclosedLava() {
        return FluidFlow.simulate(new FluidFlow.Cells() {
            public boolean in(int x, int y, int z) { return true; }
            public Outline outlineAt(int x, int y, int z) { return z == 4002 && x == 108 && y == -55 ? Outline.EMPTY : Outline.FULL; }
            public boolean fillable(int x, int y, int z) { return z == 4002 && x == 108 && y == -55; }
            public boolean fluidExpected(int x, int y, int z) { return fillable(x, y, z); }
        }, Fluid.LAVA, 108, -55, 4002, p -> false);
    }

    @Test void recordedBoneStopNeedsClearanceBeforePouring() {
        var flow = enclosedLava();
        assertTrue(flow.safe());
        Box actual = new Box(110.08, -55, 4004.98, 110.68, -53.2, 4005.58);
        assertFalse(LiveFluidSafety.clearBody(flow, actual, true, 0));
        Box corrected = actual.offset(0, 0, .08);
        assertTrue(LiveFluidSafety.clearBody(flow, corrected, true, .05));
        // The precise walker may finish within 1.05 * .025 of the requested point.
        for (double dx : new double[]{-.02625, .02625}) for (double dz : new double[]{-.02625, .02625}) {
            assertTrue(LiveFluidSafety.clearBody(flow, corrected.offset(dx, 0, dz), true, 0));
        }
        assertFalse(LiveFluidSafety.clearBody(flow, actual.offset(0, 0, -1), true, 0));
    }
}
