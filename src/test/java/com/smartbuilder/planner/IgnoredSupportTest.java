package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Task C: an ignored block is simply not a target, so the planner never sees it as support, as a face to click or as a floor - only what the REAL world has
 * in that cell counts (the same rule as for any block that is not part of the schematic).
 */
class IgnoredSupportTest {
    @Test
    void aBlockThatHangsOnAnIgnoredBlockHasNothingToHangOn() {
        // '>' hangs on its EAST neighbour; that neighbour is the ignored block: neither a target nor in the world
        Scene.Outcome o = new Scene().player(-2, 0, 0).layers(0, 0, 0, ">").run();
        assertEquals(0, o.placed(), "nothing may be placed on air: " + o.plan().log());
        assertEquals(1, o.plan().manualSteps().size(), "the button is a MANUAL block with a reason: " + o.plan().manualSteps());
        assertTrue(o.validation().ok(), "the plan is still valid: " + o.validation().errors());
    }

    @Test
    void theSameBlockIsPlacedWhenTheRealWorldAlreadyHasTheSupport() {
        // "...unless the real world already has a suitable block there": the neighbour is terrain (a wall that stands in the world)
        Check.allPlaced(new Scene().player(-2, 0, 0).layers(0, 0, 0, ">w"));
    }

    @Test
    void theSameBlockIsPlacedWhenTheSupportIsPartOfTheBuild() {
        // and when the block is NOT ignored it is a target, built first
        Check.allPlaced(new Scene().player(-2, 0, 0).layers(0, 0, 0, ">#"));
    }
}
