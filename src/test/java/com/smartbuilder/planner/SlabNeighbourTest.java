package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 4 (found by the walking self-test, whose different start position changed the order of the plan): a slab or a stair is only
 * half a block high, so its SIDE faces cover only its own half. The planner used to click the upper half of the side of a bottom slab
 * (a point in the air) to place a top slab next to it; the live click solver, working on the real shapes, then found no click at all.
 */
class SlabNeighbourTest {

    @Test
    void aTopSlabIsNotPlacedByClickingTheUpperHalfOfABottomSlabsSide() {
        // x: stone, top slab, bottom slab. The top slab can only be clicked from the SIDE, in its upper half: the stone's east face
        // is the only face there, so the stone must come first and be the clicked block.
        Scene s = new Scene().player(-4, 0, -4).layers("#=_##=#");
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), "validator: " + o.validation().errors());
        assertEquals(7, o.placed(), "every block placed; manual: " + o.plan().manualSteps());
        Plan.PlanStep top = o.plan().steps().stream().filter(st -> st.type() == Plan.StepType.PLACE && st.pos().equals(new Pos(1, 0, 0))).findFirst().orElse(null);
        assertNotNull(top);
        assertEquals(new Pos(0, 0, 0), top.neighbor(), "the top slab is clicked against the stone, not the half-height bottom slab");
        int stone = -1, slab = -1, i = 0;
        for (Plan.PlanStep st : o.plan().steps()) {
            if (st.type() != Plan.StepType.PLACE) continue;
            if (st.pos().equals(new Pos(0, 0, 0))) stone = i;
            if (st.pos().equals(new Pos(1, 0, 0))) slab = i;
            i++;
        }
        assertTrue(stone >= 0 && slab > stone, "the stone (" + stone + ") is placed before the top slab (" + slab + ")");
    }

    @Test
    void aBottomSlabMayBeClickedOnItsLowerHalf() {
        Scene s = new Scene().player(-3, 0, 1).layers("__");
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), "validator: " + o.validation().errors());
        assertEquals(2, o.placed());
    }
}
