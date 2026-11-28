package com.smartbuilder.walk;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static com.smartbuilder.walk.StepClearance.*;

class StepClearanceTest {
    private static final Box BODY = new Box(-68.922747, -55.125, 217.35531, -68.322747, -53.325, 217.95531);
    private static final Box FLOOR = new Box(-70, -56, 217, -69, -55, 218);

    @Test
    void farmChestLidToFullBlockIsAnAutomaticEighthBlockStep() {
        assertTrue(clear(BODY, -0.9, 0, List.of(FLOOR), true, 0.6));
        assertFalse(clear(BODY, -0.9, 0, List.of(FLOOR), false, 0.6));
        assertFalse(clear(BODY, -0.9, 0, List.of(FLOOR), true, 0.1));
    }

    @Test
    void raisingTheBodyMustNotClipTheCeiling() {
        Box ceiling = new Box(-70, -53.3, 217, -68, -52, 218);
        assertFalse(clear(BODY, -0.9, 0, List.of(FLOOR, ceiling), true, 0.6));
    }

    @Test
    void aFullWallCannotBecomeAnAutomaticStep() {
        Box wall = new Box(-70, -56, 217, -69, -53, 218);
        assertFalse(clear(BODY, -0.9, 0, List.of(wall), true, 0.6));
        assertTrue(clear(BODY, 0.1, 0, List.of(wall), true, 0.6));
    }
}
