package com.smartbuilder.execute.solve;

import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.Geometry;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StandClearanceTest {
    @Test
    void kelpServerCleanupMustClearTheNeighborBeforeMiningUnderfoot() {
        // Recorded Grim run: its center was over the scaffold, but x=100.99 still rested on adjacent glass.
        assertFalse(StandClearance.insideCell(101.29 - 0.3, 5201.33 - 0.3, 101.29 + 0.3, 5201.33 + 0.3, 101, 5201));
        // Every possible stop within the requested 0.04-block tolerance leaves a clear vertical drop.
        for (double dx : new double[]{-0.04, 0.04}) for (double dz : new double[]{-0.04, 0.04}) {
            assertTrue(StandClearance.insideCell(101.5 + dx - 0.3, 5201.5 + dz - 0.3,
                101.5 + dx + 0.3, 5201.5 + dz + 0.3, 101, 5201));
        }
        assertFalse(StandClearance.insideCell(101.2, 5200.99, 101.8, 5201.59, 101, 5201));
        assertFalse(StandClearance.insideCell(101.41, 5201.2, 102.01, 5201.8, 101, 5201));
        assertFalse(StandClearance.insideCell(101.2, 5201.41, 101.8, 5202.01, 101, 5201));
    }
    @Test
    void farmObserverClearancePreservesTheDownwardLookAtTheObservedStoppingOffset() {
        var old = StandClearance.clear(-66.69, 216.31, -67, 216, -68, 216, 0.10);
        assertFalse(Geometry.looksClearly(Face.DOWN, -67.10 - (old.x() + 0.017543566), -57.90 - (-57.38), 216 - 216.346282945));
        var fixed = StandClearance.clear(-66.69, 216.31, -67, 216, -68, 216, 0.04);
        assertEquals(-66.66, fixed.x(), 1e-9);
        for (double dx : new double[]{-0.02625, 0.02625}) for (double dz : new double[]{-0.02625, 0.02625}) {
            assertTrue(Geometry.looksClearly(Face.DOWN, -67.10 - (fixed.x() + dx), -57.90 - (-57.38), 216 - (fixed.z() + dz)));
            assertTrue(fixed.x() + dx - 0.3 > -67, "the body remains outside the new block");
        }
    }

    @Test
    void alreadyClearPointsStayPutAndClearanceCannotLeaveItsSupportingCell() {
        var clear = StandClearance.clear(3.5, 3.5, 3, 3, 0, 0, 0.10);
        assertEquals(new StandClearance.Point(3.5, 3.5), clear);
        var enclosed = StandClearance.clear(0.5, 0.5, 0, 0, 0, 0, 0.10);
        assertEquals(new StandClearance.Point(0.5, 0.5), enclosed);
    }
}
