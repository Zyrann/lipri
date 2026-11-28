package com.smartbuilder.planner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shared assertions: every test goes through the independent validator, never through the planner's own word. */
final class Check {
    private Check() {
    }

    /** 100% placed, no MANUAL, and the independent validator accepts every step. */
    static Scene.Outcome allPlaced(Scene s) {
        Scene.Outcome o = s.run();
        String detail = "stats=" + o.plan().stats() + " log=" + o.plan().log()
            + " manual=" + o.plan().manualSteps().stream().map(m -> m.pos() + ":" + m.reason() + " " + m.note()).toList()
            + " validator=" + o.validation().errors();
        assertTrue(o.validation().ok(), "validator rejected the plan: " + detail);
        assertEquals(s.targets.size(), o.placed(), "not everything was placed: " + detail);
        assertEquals(0, o.plan().manualSteps().size(), "manual steps: " + detail);
        return o;
    }
}
