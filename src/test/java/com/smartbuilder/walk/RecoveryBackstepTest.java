package com.smartbuilder.walk;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecoveryBackstepTest {
    private static final Terrain SOUL_SAND_LEDGE = (x, z, y) ->
        x >= 108 && x < 109 && z >= 6008 && z < 6009 && Math.abs(y + 40.875) < 1e-6;

    @Test
    void recordedSlimeBackstepBrakesBeforeLeavingSoulSand() {
        assertTrue(SOUL_SAND_LEDGE.canBackstep(pose(108.398000015, 0.053508008, true)));
        assertFalse(SOUL_SAND_LEDGE.canBackstep(pose(108.730231414, 0.098674981, true)));
        assertFalse(SOUL_SAND_LEDGE.canBackstep(pose(109.342430940, 0.114736445, false)));
    }

    private static MoveState pose(double x, double vx, boolean grounded) {
        return new MoveState(x, -40.875, 6008.42744, vx, 0, grounded, false, false, false,
            -4230, 8, Physics.NORMAL_SLIPPERINESS, 1.0, true);
    }
}
