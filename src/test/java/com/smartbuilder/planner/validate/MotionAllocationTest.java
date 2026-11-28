package com.smartbuilder.planner.validate;

import com.smartbuilder.planner.*;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MotionAllocationTest {
    @Test void repeatedBodyChecksDoNotAllocateOneHeightArrayPerSolidCell() {
        var world=new VWorld(-3,-3,-3,3,5,3,new MapWorldView(-1,1,BlockRules.solid()));
        var motion=new Motion(world,3);
        for(int i=0;i<100;i++) assertTrue(motion.collides(.5,-.1,.5));
        var memory=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        assertTrue(memory.isThreadAllocatedMemorySupported());
        memory.setThreadAllocatedMemoryEnabled(true);
        long thread=Thread.currentThread().threadId(), before=memory.getThreadAllocatedBytes(thread);
        int collisions=0;
        for(int i=0;i<1000;i++) if(motion.collides(.5,-.1+(i%4)*.01,.5)) collisions++;
        long allocated=memory.getThreadAllocatedBytes(thread)-before;
        assertEquals(1000,collisions);
        System.out.println("Body collision queries allocated "+allocated+" bytes for 1000 checks");
        assertTrue(allocated<8000,"temporary height arrays: "+allocated+" bytes");
    }

    @Test void removingHeightArraysMustKeepFloorAndHalfBlockBoundaryRules() {
        var world=new VWorld(-3,-3,-3,3,5,3,new MapWorldView(-1,1,BlockRules.solid()));
        var motion=new Motion(world,3);
        assertFalse(motion.collides(.5,0,.5),"touching the floor is legal");
        assertTrue(motion.collides(.5,-.01,.5),"penetrating the floor is not");
        world.set(0,1,0,2,BlockRules.topSlab(),false);
        assertTrue(motion.collides(.5,0,.5));
        assertFalse(motion.collides(.5,0,.5,true),"a crouched head can touch the upper slab's underside");
        world.set(0,1,0,3,BlockRules.bottomSlab(),false);
        assertTrue(motion.collides(.5,0,.5,true),"the lower slab still blocks the same crouched body");
    }
}
