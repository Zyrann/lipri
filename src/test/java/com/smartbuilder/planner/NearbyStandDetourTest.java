package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class NearbyStandDetourTest {
    @Test void aNearbyTargetUsesAnApproachNearTheEndOfTheWall() {
        var world = new MapWorldView(-1, 1, BlockRules.solid());
        Grid grid = new Grid(-8, -1, -8, 8, 4, 8);
        for (int z = -8; z <= 8; z++) for (int x = -8; x <= 8; x++)
            grid.fill(grid.idx(x, -1, z), 1, BlockRules.solid());
        for (int z = -4; z <= 4; z++) for (int y = 0; y <= 2; y++) {
            world.put(new Pos(0, y, z), 1, BlockRules.solid());
            grid.fill(grid.idx(0, y, z), 1, BlockRules.solid());
        }
        var target = new Target(new Pos(2, 0, 0), 2, BlockRules.solid());
        // An already built cell keeps the wall's southern end inside the
        // schematic's planning bounds, just as it is in a larger real build.
        var existing = new Target(new Pos(3, 0, 5), 1, BlockRules.solid());
        world.put(existing.pos(), existing.stateId(), existing.rules());
        grid.fill(grid.idx(existing.pos()), existing.stateId(), existing.rules());
        var input = new PlanInput(List.of(target, existing), world, new Pos(-1, 0, 0), PlannerConfig.defaults());
        var plan = new Planner(input).plan();
        var validation = PlanValidator.validate(input, plan);
        assertTrue(validation.ok(), validation.errors().toString());
        assertTrue(plan.manualSteps().isEmpty());
        var placement = plan.steps().stream().filter(step -> step.type() == Plan.StepType.PLACE).findFirst().orElseThrow();
        var walk = new Walk(grid, 3);
        walk.setDescend(false);
        var distance = new WalkDistance(grid, walk);
        double travel = distance.from(grid.idx(-1, -1, 0), grid.idx(placement.stand()));
        // (1,-1,-3) has a legal clear click and a nine-edge route around the
        // wall. Walking twelve edges to (1,-1,0) adds avoidable backtracking.
        assertTrue(travel <= 9, "chosen stand " + placement.stand() + " requires " + travel + " walking edges");
    }
}
