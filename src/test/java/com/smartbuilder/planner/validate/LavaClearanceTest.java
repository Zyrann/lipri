package com.smartbuilder.planner.validate;

import com.smartbuilder.planner.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LavaClearanceTest {
    @Test void anEmptyHazardSetCanBecomeWetAndDryAgainWithoutLosingTheTwoBlockBuffer() {
        var world = new VWorld(-8,-3,-8,8,6,8,new MapWorldView(-1,1,BlockRules.solid()));
        var motion = new Motion(world,3);
        assertFalse(motion.collides(.5,0,.5));
        world.set(2,0,0,7,FlowHazards.rules(Fluid.LAVA),false);
        assertTrue(motion.collides(.5,0,.5), "dry body is still inside the required lava buffer");
        assertFalse(motion.collides(-.31,0,.5), "body is outside the lava buffer");
        world.clear(2,0,0);
        assertFalse(motion.collides(.5,0,.5));
        world.set(0,3,0,7,FlowHazards.rules(Fluid.LAVA),false);
        assertTrue(motion.collides(.5,0,.5), "vertical separation must obey the same buffer");
    }
}
