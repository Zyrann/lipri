package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OutsideStairPathTest {
    @Test void tallReturnRouteTurnsWithinTheExistingWorldMargin() {
        for (boolean clockwise : new boolean[]{false, true}) {
            var path = OutsideStairPath.descending(new Pos(111, -37, 6008), 99, 5999, 111, 6011, clockwise, 24);
            assertEquals(25, path.size());
            assertEquals(-61, path.getLast().y());
            for (int i = 1; i < path.size(); i++) {
                Pos a = path.get(i - 1), b = path.get(i);
                assertEquals(1, Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()));
                assertEquals(a.y() - 1, b.y());
                assertTrue(b.x() >= 99 && b.x() <= 111 && b.z() >= 5999 && b.z() <= 6011);
                assertTrue(b.x() == 99 || b.x() == 111 || b.z() == 5999 || b.z() == 6011);
            }
        }
    }
}
