package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ScaffoldBudgetFallbackTest {
    @Test void aRealNeedForMoreThanOneStackDoesNotBecomeAnUnreachableLabel() {
        var c = PlannerConfig.defaults();
        var config = new PlannerConfig(c.reachMargin(), c.maxDrop(), c.backtrackDepth(), c.maxBacktracks(), c.maxSteps(),
            30_000, 80, c.margin(), c.seed(), c.phaseOverride(), c.efficiency());
        var world = new MapWorldView(-1, 1, BlockRules.solid());
        Pos neighbor = new Pos(1, 70, 0);
        world.put(neighbor, 1, BlockRules.solid());
        var input = new PlanInput(List.of(new Target(new Pos(0, 70, 0), 2, BlockRules.solid())), world,
            new Pos(0, 0, 2), config, List.of(), List.of(), List.of(), List.of(), List.of(neighbor));
        var plan = new Planner(input).plan();
        var validation = PlanValidator.validate(input, plan);
        assertTrue(validation.ok(), validation.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(1, plan.stats().placed());
        assertTrue(PlanMetrics.of(plan).peakScaffold() > 64, PlanMetrics.of(plan).toString());
        assertTrue(plan.log().stream().anyMatch(line -> line.startsWith("SCAFFOLD BUDGET:")));
    }
}
