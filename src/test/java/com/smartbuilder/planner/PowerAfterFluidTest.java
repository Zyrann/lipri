package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class PowerAfterFluidTest {
    private PlanInput input() {
        Pos lava = new Pos(0, 0, 0);
        var world = new MapWorldView(-1, 99, BlockRules.solid());
        for (Face face : Face.HORIZONTAL) world.put(lava.offset(face), 1, BlockRules.solid());
        BlockRules fluid = new BlockRules(false, 0, false, false, false, null, null, null,
            Phase.FLUIDS, HitHalf.ANY, null, null, false).withTraits(Traits.NONE.withOutline(Outline.EMPTY)
                .withFluidCollision(Outline.EMPTY).withFluid(Fluid.LAVA, 0));
        BlockRules lever = new BlockRules(false, 0, true, true, false, Face.DOWN, null, null,
            Phase.POWER, HitHalf.ANY, null, null, false)
            .withTraits(Traits.NONE.withRedstone(Redstone.of(Redstone.Kind.SWITCH, Face.DOWN)));
        return new PlanInput(List.of(new Target(lava, 2, fluid), new Target(new Pos(-5, 0, -5), 3, lever)),
            world, new Pos(-7, 0, -7), PlannerConfig.defaults());
    }

    @Test void finalPowerWaitsForTheLavaEvenWhenItsPhaseComesFirst() {
        var input = input();
        var plan = new Planner(input).plan();
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(2, plan.stats().placed());
        var placements = plan.steps().stream().filter(s -> s.type() == Plan.StepType.PLACE).toList();
        assertEquals(2, placements.getFirst().stateId());
        assertTrue(PlanValidator.validate(input, plan).ok());
    }

    @Test void independentReplayRejectsPowerBeforeTheFluid() {
        var input = input();
        var safe = new Planner(input).plan();
        var steps = new ArrayList<>(safe.steps());
        int power = -1;
        for (int index = 0; index < steps.size(); index++) if (steps.get(index).stateId() == 3) { power = index; break; }
        assertTrue(power >= 0);
        steps.addFirst(steps.remove(power));
        var wrong = new Plan(steps, safe.stats(), safe.log(), safe.startStand());
        var replay = PlanValidator.validate(input, wrong);
        assertTrue(replay.errors().stream().anyMatch(error -> error.contains("power source placed before the fluid")), replay.errors().toString());
    }
}
