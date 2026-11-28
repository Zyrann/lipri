package com.smartbuilder.execute;

import com.smartbuilder.walk.Move;
import com.smartbuilder.walk.Node;
import net.minecraft.util.math.Box;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WalkerRouteClearanceTest {
    @Test
    void checksTheRecordedTrapdoorPassageAtTheRoutesCrouchedHeight() {
        double feet = -40 + 3.0 / 16;
        Box upperTrapdoor = new Box(104, -39 + 13.0 / 16, 6008, 105, -38, 6009);
        Node crouched = new Node(104, -40, 6008, 104.5, 6008.5, feet, Move.WALK, true, true);
        Node standing = new Node(104, -40, 6008, 104.5, 6008.5, feet, Move.WALK, true, false);
        assertFalse(Walker.routeBody(crouched).intersects(upperTrapdoor));
        assertTrue(Walker.routeBody(standing).intersects(upperTrapdoor));
        assertTrue(Walker.routeBody(crouched).intersects(new Box(104, -39, 6008, 105, -38, 6009)));
    }
}
