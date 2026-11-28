package com.smartbuilder.planner;

import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RayGeometryAllocationTest {
    @Test void checkingTheSameFourAimPerturbationsDoesNotAllocateOffsetArrays() {
        Grid grid = new Grid(-5, -2, -5, 5, 5, 5);
        double[] bounds = {0, 1, 1, 2};
        for (int i = 0; i < 100; i++) assertTrue(clear(grid, bounds));
        var memory = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(memory.isThreadAllocatedMemorySupported());
        memory.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId(), before = memory.getThreadAllocatedBytes(thread);
        int accepted = 0;
        for (int i = 0; i < 1000; i++) if (clear(grid, bounds)) accepted++;
        long allocated = memory.getThreadAllocatedBytes(thread) - before;
        assertEquals(1000, accepted);
        System.out.println("Aim-perturbation geometry allocated " + allocated + " bytes for 1000 checks");
        assertTrue(allocated < 8000, "constant perturbations need no per-query arrays: " + allocated);
        grid.fill(grid.idx(0, 1, -1), 1, BlockRules.solid());
        assertFalse(clear(grid, bounds), "a newly blocked ray must fail immediately");
        grid.clear(grid.idx(0, 1, -1));
        assertTrue(clear(grid, bounds));
        assertFalse(clear(grid, new double[]{.499, .501, 1, 2}), "a narrow face must still fail the shake margin");
    }

    private static boolean clear(Grid grid, double[] bounds) {
        return Geometry.rayStaysOnFace(grid, .5, 1.5, -3, .5, 1.5, 0,
            Face.NORTH, bounds, 4.25, Geometry.NO_CELL, Geometry.NO_CELL, Geometry.NO_CELL);
    }
}
