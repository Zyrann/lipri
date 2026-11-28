package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import java.lang.management.ManagementFactory;
import java.util.HashSet;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class FluidAllocationTest {
    private static FluidFlow.Cells floor(int x0, int y0, int z0) {
        return new FluidFlow.Cells() {
            public boolean in(int x, int y, int z) { return Math.abs(x-x0) <= 8 && Math.abs(z-z0) <= 8 && y >= y0-1 && y <= y0+1; }
            public Outline outlineAt(int x, int y, int z) { return y < y0 ? Outline.FULL : Outline.EMPTY; }
            public boolean fluidExpected(int x, int y, int z) { return true; }
            public boolean fillable(int x, int y, int z) { return y >= y0; }
        };
    }

    @Test void aFlatWaterEnvelopeDoesNotAllocateBoxedCoordinatesForEveryNeighbor() {
        var cells = floor(110, -57, 4007);
        for (int i = 0; i < 100; i++) FluidFlow.simulate(cells, Fluid.WATER, 110, -57, 4007, p -> true);
        var memory = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(memory.isThreadAllocatedMemorySupported());
        memory.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId(), before = memory.getThreadAllocatedBytes(thread);
        int count = 0;
        for (int i = 0; i < 100; i++) count += FluidFlow.simulate(cells, Fluid.WATER, 110, -57, 4007, p -> true).reached().size();
        long perFlow = (memory.getThreadAllocatedBytes(thread) - before) / 100;
        System.out.println("Flat 113-cell flow allocated " + perFlow + " bytes per simulation");
        assertEquals(11300, count);
        assertTrue(perFlow < 16000, "boxed-coordinate allocation pressure: " + perFlow + " bytes per flow");
    }

    @Test void translatedNegativeAndFarmCoordinatesRetainTheExactWaterEnvelope() {
        for (int[] origin : new int[][]{{0,0,0}, {110,-57,4007}, {-120,-64,-4007}}) {
            var flow = FluidFlow.simulate(floor(origin[0], origin[1], origin[2]), Fluid.WATER,
                origin[0], origin[1], origin[2], p -> true);
            Set<Pos> expected = new HashSet<>();
            for (int x = -7; x <= 7; x++) for (int z = -7; z <= 7; z++)
                if (Math.abs(x) + Math.abs(z) <= 7) expected.add(new Pos(x, 0, z));
            Set<Pos> actual = new HashSet<>();
            for (long key : flow.reached()) {
                Pos p = FluidFlow.decode(key);
                actual.add(new Pos(p.x()-origin[0], p.y()-origin[1], p.z()-origin[2]));
            }
            assertEquals(expected, actual);
            assertTrue(flow.safe(), flow.escapes().toString());
        }
    }
}
