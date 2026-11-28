package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class TallRefillAccessTest {
    @Test void keepsATallLandingConnectedToWaterWithoutDismantlingItsStairsDuringConstruction() {
        checkReturn(true);
    }

    @Test void carriedWaterStillRequiresADryWalkBackFromTheUpperLanding() {
        checkReturn(false);
    }

    private void checkReturn(boolean markedSource) {
        var terrain = new MapWorldView(-1, 1, BlockRules.solid());
        List<Pos> keep = new ArrayList<>(), temps = new ArrayList<>();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            Pos at = new Pos(x, 20, z);
            terrain.put(at, 1, BlockRules.solid()); keep.add(at);
        }
        for (int y = 0; y <= 20; y++) {
            Pos at = new Pos(3, y, 2);
            terrain.put(at, 1, BlockRules.solid()); temps.add(at);
        }
        for (Face side : Face.HORIZONTAL) terrain.put(new Pos(side.dx, 21, side.dz), 1, BlockRules.solid());
        var water = FlowHazards.rules(Fluid.WATER).withTraits(FlowHazards.rules(Fluid.WATER).traits().withFluid(Fluid.WATER, 0));
        var input = new PlanInput(List.of(new Target(new Pos(0, 21, 0), 2, water)), terrain, new Pos(3, 21, 2),
            PlannerConfig.defaults(), temps, List.of(), List.of(), List.of(), keep, List.of(), Map.of(),
            markedSource ? new Pos(5, -1, 0) : null);
        var initial = new Planner(input).initForTest();
        assertFalse(initial.refillAccessible(initial.cur), "mining down a pillar is not a reusable walking connection");
        var plan = new Planner(input).plan();
        var validation = PlanValidator.validate(input, plan);
        assertTrue(validation.ok(), validation.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(1, plan.stats().placed());
        assertTrue(plan.log().stream().anyMatch(line -> line.startsWith("REFILL STAIRS:")), plan.log().toString());
    }
}
