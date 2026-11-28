package com.smartbuilder.planner;

import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ReachSnapshotAllocationTest {
    @Test void repeatedMacroSnapshotsReuseTheGridBufferWithoutAliasingReachMarks() {
        Grid grid = new Grid(-4, -2, -4, 4, 15, 4);
        int start = grid.idx(0, -1, 0);
        grid.fill(start, 1, BlockRules.solid());
        Reach reach = new Reach(new Walk(grid, 3), grid.size);
        reach.recompute(start);
        reach.saveBase();
        assertTrue(reach.baseContained(start));

        var memory = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(memory.isThreadAllocatedMemorySupported());
        memory.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId();
        long before = memory.getThreadAllocatedBytes(thread);
        for (int i = 0; i < 1000; i++) reach.saveBase();
        long allocated = memory.getThreadAllocatedBytes(thread) - before;
        assertTrue(allocated < 100_000, "only the one-node snapshot is needed: " + allocated);

        reach.recompute(grid.idx(0, 1, 0));
        assertFalse(reach.contains(start));
        assertTrue(reach.baseContained(start));
        reach.saveBase();
        assertFalse(reach.baseContained(start));
    }
}
