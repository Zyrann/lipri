package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmokeTest {
    @Test
    void singleBlockOnTheGround() {
        Scene s = new Scene().layers("#");
        Scene.Outcome o = s.run();
        System.out.println(o.plan().steps());
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertEquals(1, o.placed());
    }

    @Test
    void solidCube3x3x3() {
        Scene s = new Scene().layers("###\n###\n###", "###\n###\n###", "###\n###\n###");
        Scene.Outcome o = s.run();
        System.out.println(o.plan().stats() + " " + o.plan().log());
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertEquals(27, o.placed());
    }
}
