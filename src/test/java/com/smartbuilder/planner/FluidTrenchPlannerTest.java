package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class FluidTrenchPlannerTest {
    private PlanInput trench(boolean wrongKind) {
        List<Target> targets = new ArrayList<>();
        for (int x = -1; x <= 7; x++) {
            for (int z = -1; z <= 1; z++) targets.add(new Target(new Pos(x, 0, z), 1, BlockRules.solid()));
            targets.add(new Target(new Pos(x, 1, -1), 1, BlockRules.solid()));
            targets.add(new Target(new Pos(x, 1, 1), 1, BlockRules.solid()));
        }
        targets.add(new Target(new Pos(-1, 1, 0), 1, BlockRules.solid()));
        targets.add(new Target(new Pos(7, 1, 0), 1, BlockRules.solid()));
        BlockRules water = new BlockRules(false, 0, false, false, false, null, null, null,
            Phase.FLUIDS, HitHalf.ANY, null, null, false).withTraits(Traits.NONE.withOutline(Outline.EMPTY).withFluid(Fluid.WATER, 0));
        targets.add(new Target(new Pos(0, 1, 0), 2, water));
        targets.add(new Target(new Pos(6, 1, 0), 2, water));
        List<Pos> flow = new ArrayList<>();
        Map<Pos, ExpectedFluid> expected = new HashMap<>();
        for (int x = 0; x <= 6; x++) {
            Pos at = new Pos(x, 1, 0);
            int level = Math.min(x, 6 - x);
            if (level > 0) flow.add(at);
            expected.put(at, new ExpectedFluid(wrongKind && x == 3 ? Fluid.LAVA : Fluid.WATER, level));
        }
        return new PlanInput(targets, new MapWorldView(-1, 100, BlockRules.solid()), new Pos(-5, 0, -4),
            PlannerConfig.defaults().withMaxMillis(15_000), List.of(), List.of(), List.of(), List.of(), List.of(), flow, expected);
    }

    @Test void bothSourcesArePlannedFromDryStandsAndIndependentReplayAcceptsAllCleanup() {
        PlanInput input = trench(false);
        Plan plan = new Planner(input).plan();
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(49, plan.count(Plan.StepType.PLACE));
        var replay = PlanValidator.validate(input, plan);
        assertTrue(replay.ok(), replay.errors().toString());
        for (var step : plan.steps()) if (step.type() == Plan.StepType.PLACE && step.stateId() == 2)
            assertTrue(step.stand().y() >= 1 || step.stand().z() != 0, "A source must not be poured from inside its stream: " + step);
    }

    @Test void waterCannotUseAnExpectedLavaCellAsPermissionToLeak() {
        PlanInput input = trench(true);
        Plan plan = new Planner(input).plan();
        assertEquals(2, plan.manualSteps().stream().filter(s -> s.reason() == Plan.ManualReason.FLUID_ESCAPE).count());
        assertTrue(PlanValidator.validate(input, plan).ok());
    }

    @Test void aSourceCanReplaceItsOwnThinFlowWithoutMiningOrRebuildingTheExistingEnclosure() {
        PlanInput input = trench(false);
        MapWorldView world = (MapWorldView) input.world();
        BlockRules water = input.targets().getLast().rules();
        for (Target target : input.targets()) if (target.stateId() == 1) world.put(target.pos(), target.stateId(), target.rules());
        world.put(new Pos(0, 1, 0), 2, water);
        for (int x = 1; x <= 6; x++) world.put(new Pos(x, 1, 0), 12 + x,
            water.withTraits(water.traits().withFluid(Fluid.WATER, x)));
        Plan plan = new Planner(input).plan();
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(1, plan.count(Plan.StepType.PLACE), "the original source and enclosure are already correct");
        assertEquals(0, plan.count(Plan.StepType.BREAK_WORLD));
        assertTrue(PlanValidator.validate(input, plan).ok(), PlanValidator.validate(input, plan).errors().toString());
    }
}
