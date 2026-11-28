package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class RescueBudgetTest {
    @Test void anInterruptedPlanningWorkerCannotStartAnotherRescue() {
        var target = new Target(new Pos(0,10,0),2,BlockRules.solid());
        var input = new PlanInput(List.of(target),new MapWorldView(-1,1,BlockRules.solid()),new Pos(-2,0,0),PlannerConfig.defaults());
        var planner = new Planner(input).initForTest();
        Thread.currentThread().interrupt();
        try {
            assertTrue(planner.budgetGone());
            assertFalse(planner.fallbacks().rescue(planner.g.idx(target.pos())));
            assertTrue(planner.steps.isEmpty());
        } finally {
            Thread.interrupted(); // do not leak cancellation into the next JUnit case
        }
    }

    @Test void anExpiredBudgetCannotStartAnotherScaffoldRescue() {
        var world = new MapWorldView(-1, 1, BlockRules.solid());
        world.put(new Pos(1, 10, 0), 1, BlockRules.solid());
        var target = new Target(new Pos(0, 10, 0), 2, BlockRules.solid());
        var planner = new Planner(new PlanInput(List.of(target), world, new Pos(-2, 0, 0),
            PlannerConfig.defaults().withMaxMillis(0))).initForTest();
        assertTrue(planner.budgetGone());
        assertFalse(planner.fallbacks().rescue(planner.g.idx(target.pos())));
        assertTrue(planner.steps.isEmpty(), "no helper, pillar or target work may be appended after the deadline");
        assertTrue(planner.g.tempSet.isEmpty());
    }
}
