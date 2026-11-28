package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PoolCleanupPlannerTest {
    @Test void ownedWallsAndPlugsAreWorldBreaksAndTheOriginalGroundIsNeverRemoved() {
        var pool = RefillPoolPlan.at(new Pos(0, 0, 0));
        var world = new MapWorldView(-1, 100, BlockRules.solid());
        List<Pos> owned = new ArrayList<>(pool.walls()); owned.addAll(pool.water());
        for (Pos pos : owned) world.put(pos, 1, BlockRules.solid());
        PlanInput input = new PlanInput(List.of(), world, new Pos(4, 0, 4), PlannerConfig.defaults().withClearMode(PlannerConfig.ClearMode.FULL),
            List.of(), List.of(), owned, owned, pool.floor());
        Plan plan = new Planner(input).plan();
        assertEquals(12, plan.count(Plan.StepType.BREAK_WORLD));
        assertEquals(0, plan.count(Plan.StepType.BREAK_TEMP));
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        for (var step : plan.steps()) if (step.type() == Plan.StepType.BREAK_WORLD) assertTrue(owned.contains(step.pos()));
        var replay = PlanValidator.validate(input, plan);
        assertTrue(replay.ok(), replay.errors().toString());
    }
}
