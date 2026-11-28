package com.smartbuilder.planner;

import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class FluidScaffoldSealTest {
    private static final Pos SOURCE = new Pos(0, 0, 0);
    private static final Pos WALL = new Pos(0, 0, 1);
    private static final BlockRules WATER = new BlockRules(false, 0, false, false, false, null, null, null,
        Phase.FLUIDS, HitHalf.ANY, null, null, false).withTraits(Traits.NONE.withOutline(Outline.EMPTY)
        .withFluidCollision(Outline.EMPTY).withFluid(Fluid.WATER, 0));

    private PlanInput input(boolean temporary, boolean wallTarget) {
        var world = new MapWorldView(-1, 100, BlockRules.solid());
        for (Face face : List.of(Face.NORTH, Face.SOUTH, Face.EAST, Face.WEST))
            world.put(SOURCE.offset(face), 1, BlockRules.solid());
        var targets = new java.util.ArrayList<Target>();
        targets.add(new Target(SOURCE, 2, WATER));
        if (wallTarget) targets.add(new Target(WALL, 1, BlockRules.solid()));
        return new PlanInput(targets, world, new Pos(3, 0, 0), PlannerConfig.defaults(),
            temporary ? List.of(WALL) : List.of());
    }

    @Test void aTemporaryWallCannotAllowPouringBeforeItsPermanentReplacement() {
        var planner = new Planner(input(true, true)).initForTest();
        assertTrue(planner.fluidNotYet(planner.g.idx(SOURCE)), "removing the temporary wall opens a leak");
        var sealed = new Planner(input(false, true)).initForTest();
        assertFalse(sealed.fluidNotYet(sealed.g.idx(SOURCE)), "the permanent wall seals it");
    }

    @Test void independentReplayRejectsAPourThatDependsOnScaffold() {
        Plan safe = new Planner(input(false, false)).plan();
        assertTrue(PlanValidator.validate(input(false, false), safe).ok());
        var replay = PlanValidator.validate(input(true, true), safe);
        assertTrue(replay.errors().stream().anyMatch(e -> e.contains("fluid escapes")), replay.errors().toString());
    }
    @Test void independentReplayRejectsAOneWayRefillPlatform() {
        var input = input(false, false);
        Plan oldPlan = new Planner(input).plan();
        Pos refill = new Pos(8, 1, 0);
        ((MapWorldView) input.world()).put(refill, 1, BlockRules.solid());
        // A two-block drop is legal, but the isolated platform cannot be climbed from the ground.
        var replay = PlanValidator.validate(input.withRefillHome(refill), oldPlan);
        assertTrue(replay.errors().stream().anyMatch(e -> e.contains("dry round trip")), replay.errors().toString());
    }
}
