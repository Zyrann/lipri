package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static com.smartbuilder.planner.Plan.StepType.*;
import static org.junit.jupiter.api.Assertions.*;

class PendingCellHelperTest {
    @Test void facingTargetsUseAndRemoveThePendingCellHelper() {
        var first = new Pos(0, 1, 0);
        var second = first.offset(Face.EAST);
        var targets = List.of(
            new Target(first, 2, BlockRules.solid().withAllowedClickFaces(Set.of(Face.EAST))),
            new Target(second, 3, BlockRules.solid().withAllowedClickFaces(Set.of(Face.WEST))));
        var input = new PlanInput(targets, new MapWorldView(0, 1, BlockRules.solid()),
            new Pos(0, 1, 3), PlannerConfig.defaults());
        var plan = new Planner(input).plan();
        var validation = PlanValidator.validate(input, plan);
        assertTrue(validation.ok(), validation.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(targets.size(), plan.stats().placed());

        var steps = plan.steps();
        var helper = steps.stream().filter(s -> s.type() == PLACE_TEMP)
            .filter(s -> s.pos().equals(first) || s.pos().equals(second)).findFirst().orElseThrow();
        var use = steps.stream().filter(s -> s.type() == PLACE && helper.pos().equals(s.neighbor()))
            .findFirst().orElseThrow();
        var removal = steps.stream().filter(s -> s.type() == BREAK_TEMP && helper.pos().equals(s.pos()))
            .findFirst().orElseThrow();
        var replacement = steps.stream().filter(s -> s.type() == PLACE && helper.pos().equals(s.pos()))
            .findFirst().orElseThrow();
        assertTrue(steps.indexOf(helper) < steps.indexOf(use));
        assertTrue(steps.indexOf(use) < steps.indexOf(removal));
        assertTrue(steps.indexOf(removal) < steps.indexOf(replacement));

        var unremoved = new Plan(steps.stream().filter(s -> s != removal).toList(),
            plan.stats(), plan.log(), plan.startStand(), plan.groundStand());
        assertFalse(PlanValidator.validate(input, unremoved).ok());
    }
}
