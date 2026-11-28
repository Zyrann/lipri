package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class WaterBeforeLavaTest {
    @Test void independentReplayRejectsLavaThatClosesWaterAccessFirst() {
        var world = new MapWorldView(-1, 99, BlockRules.solid());
        Pos water = new Pos(-7, 0, 0), lava = new Pos(0, 0, 0);
        for (Pos source : List.of(water, lava)) for (Face face : Face.HORIZONTAL)
            world.put(source.offset(face), 1, BlockRules.solid());
        BlockRules waterRules = new BlockRules(false, 0, false, false, false, null, null, null,
            Phase.FLUIDS, HitHalf.ANY, null, null, false).withTraits(Traits.NONE.withOutline(Outline.EMPTY)
                .withFluidCollision(Outline.EMPTY).withFluid(Fluid.WATER, 0));
        var lavaRules = waterRules.withTraits(waterRules.traits().withFluid(Fluid.LAVA, 0));
        var input = new PlanInput(List.of(new Target(water, 2, waterRules), new Target(lava, 3, lavaRules)),
            world, new Pos(-11, 0, -4), PlannerConfig.defaults());
        var plan = new Planner(input).plan();
        assertEquals(2, plan.stats().placed());
        assertTrue(plan.manualSteps().isEmpty());
        assertTrue(PlanValidator.validate(input, plan).ok());
        var steps = new ArrayList<>(plan.steps());
        int at = -1;
        for (int i = 0; i < steps.size(); i++) if (steps.get(i).stateId() == 3) { at = i; break; }
        assertTrue(at >= 0);
        steps.addFirst(steps.remove(at));
        var wrong = new Plan(steps, plan.stats(), plan.log(), plan.startStand());
        var validation = PlanValidator.validate(input, wrong);
        assertTrue(validation.errors().stream().anyMatch(error -> error.contains("lava source placed before the water")), validation.errors().toString());
    }
}
