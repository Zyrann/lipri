package com.smartbuilder.planner;

import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RedstoneAllocationTest {
    @Test void screeningEmptyCellsDoesNotBoxEveryNeighborOfAnActiveCircuit() {
        Scene scene = new Scene();
        scene.legend.put('S', new Scene.Def(Rs.redstoneBlock(), true));
        scene.legend.put('G', new Scene.Def(Rs.glass(), true));
        scene.legend.put('M', new Scene.Def(Rs.dropper(Face.UP), true));
        scene.layers("SG.M", "...#");
        Planner planner = new Planner(scene.input()).initForTest();
        int candidate = planner.g.idx(2, 3, 0);
        assertTrue(candidate > 127, "exercise cells outside Java's small Integer cache");
        for (int i = 0; i < 100; i++) assertFalse(planner.redstone().scaffoldFires(candidate));
        var memory = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(memory.isThreadAllocatedMemorySupported());
        memory.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId(), before = memory.getThreadAllocatedBytes(thread);
        int safe = 0;
        for (int i = 0; i < 1000; i++) if (!planner.redstone().scaffoldFires(candidate)) safe++;
        long allocated = memory.getThreadAllocatedBytes(thread) - before;
        assertEquals(1000, safe);
        System.out.println("Cached scaffold power screening allocated " + allocated + " bytes for 1000 checks");
        assertTrue(allocated < 8000, "membership checks must not allocate neighbor wrappers: " + allocated);
    }
}
