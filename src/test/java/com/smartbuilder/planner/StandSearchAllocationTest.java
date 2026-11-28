package com.smartbuilder.planner;

import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StandSearchAllocationTest {
    @Test void repeatedSearchesReuseTheirSortingStorageWithoutChangingEarlierResults() {
        Grid grid = new Grid(-8, -2, -8, 8, 7, 8);
        for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++)
            grid.fill(grid.idx(x, -1, z), 1, BlockRules.solid());
        Walk walk = new Walk(grid, 3);
        Reach reach = new Reach(walk, grid.size);
        int start = grid.idx(0, -1, 0);
        reach.recompute(start);
        Placer placer = new Placer(grid, walk, reach, 4.25);
        int[] first = placer.candidateStands(0, 1, 0, start);
        int[] expected = first.clone();
        for (int i = 0; i < 100; i++) placer.candidateStands(i % 3, 1, 0, start);
        assertArrayEquals(expected, first, "later searches must not overwrite a caller's candidates");
        var memory = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(memory.isThreadAllocatedMemorySupported());
        memory.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId(), before = memory.getThreadAllocatedBytes(thread);
        int candidates = 0;
        for (int i = 0; i < 1000; i++) candidates += placer.candidateStands(i % 3, 1, 0, start).length;
        long allocated = memory.getThreadAllocatedBytes(thread) - before;
        assertEquals(81_000, candidates);
        System.out.println("Stand searches allocated " + allocated + " bytes for 1000 queries");
        assertTrue(allocated < 400_000, "only the independent result array is needed per query: " + allocated);
        assertArrayEquals(expected, placer.candidateStands(0, 1, 0, start));
    }
}
