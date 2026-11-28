package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class StartFloorBoundsTest {
    @Test void recordingTheStartingFloorAsARefillHomeDoesNotShiftAnIdenticalWorld() {
        var input = new PlanInput(List.of(new Target(new Pos(6, 4, 0), 2, BlockRules.solid()),
            new Target(new Pos(6, 4, 1), 2, BlockRules.solid())),
            new MapWorldView(-1, 1, BlockRules.solid()), new Pos(0, 0, 0), PlannerConfig.defaults());
        var withHome = input.withRefillHome(new Pos(0, -1, 0));
        var first = new Planner(input);
        var second = new Planner(withHome);
        assertEquals(first.g.minY, second.g.minY);
        assertEquals(first.g.sy, second.g.sy);
        var a = first.plan();
        var b = second.plan();
        assertEquals(a.steps(), b.steps());
        assertTrue(a.manualSteps().isEmpty());
        assertTrue(PlanValidator.validate(input, a).ok());
        assertTrue(PlanValidator.validate(withHome, b).ok());
    }
}
