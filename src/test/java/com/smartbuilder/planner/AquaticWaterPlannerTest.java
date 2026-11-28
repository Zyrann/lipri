package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AquaticWaterPlannerTest {
    @Test void extendingKelpClicksTheCurrentShortTipRatherThanItsFutureBody() {
        List<Target> targets = new ArrayList<>();
        targets.add(new Target(new Pos(0, 0, 0), 1, BlockRules.solid()));
        var kelp = new BlockRules(false, 0, true, false, false, Face.DOWN, java.util.Set.of(Face.DOWN), null,
            Phase.FLUIDS, HitHalf.ANY, null, null, false).withTraits(Traits.NONE.withOutline(Outline.FULL)
                .withFluidCollision(Outline.EMPTY).withFluid(Fluid.WATER, 0).withWaterNeed(WaterNeed.FULL_CELL)
                .withAquatic(new AquaticRules(AquaticPlacement.Soil.KELP, true, false, false)));
        for (int y = 1; y <= 3; y++) {
            Pos plant = new Pos(0, y, 0);
            for (Face face : Face.HORIZONTAL) targets.add(new Target(plant.offset(face), 1, BlockRules.solid()));
            targets.add(new Target(plant, 2, kelp));
        }
        var input = new PlanInput(targets, new MapWorldView(-1, 1, BlockRules.solid()),
            new Pos(-3, 0, 0), PlannerConfig.defaults().withMaxMillis(20_000));
        var plan = new Planner(input).plan();
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        var extensions = plan.steps().stream().filter(s -> s.type() == Plan.StepType.PLACE
            && s.stateId() == 2 && s.pos().y() > 1).toList();
        assertEquals(2, extensions.size());
        for (var step : extensions) {
            assertEquals(Face.UP, step.face());
            assertEquals(step.neighbor().y() + 9.0 / 16, step.hy(), 1e-9);
        }
        var replay = PlanValidator.validate(input, plan);
        assertTrue(replay.ok(), replay.errors().toString());
        var wrong = new ArrayList<>(plan.steps());
        var step = extensions.getFirst();
        wrong.set(wrong.indexOf(step), new Plan.PlanStep(step.type(), step.pos(), step.stateId(), step.phase(),
            step.stand(), step.px(), step.pz(), step.sneak(), step.jump(), step.neighbor(), step.face(),
            step.hx(), step.neighbor().y() + 1, step.hz(), step.reason(), step.note(), step.blockedBy(), step.breakKind()));
        var rejected = PlanValidator.validate(input, new Plan(wrong, plan.stats(), plan.log(), plan.startStand()));
        assertTrue(rejected.errors().stream().anyMatch(error -> error.contains("hit point")), rejected.errors().toString());
    }

    @Test void aDryPlantCellHasARealBucketStepBeforeThePlantAndKeepsTheSamePlan() {
        List<Target> targets = new ArrayList<>();
        targets.add(new Target(new Pos(0, 0, 0), 1, BlockRules.solid()));
        for (Face face : Face.HORIZONTAL) targets.add(new Target(new Pos(0, 1, 0).offset(face), 1, BlockRules.solid()));
        var kelp = new BlockRules(false, 0, false, false, false, Face.DOWN, null, null,
            Phase.FLUIDS, HitHalf.ANY, null, null, false).withTraits(Traits.NONE.withOutline(Outline.EMPTY)
                .withFluid(Fluid.WATER, 0).withWaterNeed(WaterNeed.FULL_CELL)
                .withAquatic(new AquaticRules(AquaticPlacement.Soil.KELP, true, false, false)));
        Pos plant = new Pos(0, 1, 0);
        targets.add(new Target(plant, 2, kelp));
        var input = new PlanInput(targets, new MapWorldView(-1, 1, BlockRules.solid()), new Pos(-3, 0, 0), PlannerConfig.defaults().withMaxMillis(10_000));
        var plan = new Planner(input).plan();
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(1, plan.count(Plan.StepType.PREPARE_WATER));
        int prepare = -1, placed = -1;
        for (int i = 0; i < plan.steps().size(); i++) {
            var s = plan.steps().get(i);
            if (s.pos().equals(plant) && s.type() == Plan.StepType.PREPARE_WATER) prepare = i;
            if (s.pos().equals(plant) && s.type() == Plan.StepType.PLACE) placed = i;
        }
        assertTrue(prepare >= 0 && placed > prepare);
        var checked = PlanValidator.validate(input, plan);
        assertTrue(checked.ok(), checked.errors().toString());
    }
}
