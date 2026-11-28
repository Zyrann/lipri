package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class FluidSealProposalTest {
    private PlanInput pool(boolean insideHole) {
        List<Target> targets = new ArrayList<>();
        targets.add(new Target(new Pos(0, 1, 0), 2, FlowHazards.rules(Fluid.WATER)
            .withTraits(FlowHazards.rules(Fluid.WATER).traits().withFluid(Fluid.WATER, 0))));
        targets.add(new Target(new Pos(0, 0, 0), 1, BlockRules.solid()));
        for (Face face : Face.HORIZONTAL) if (face != Face.EAST) targets.add(new Target(new Pos(0, 1, 0).offset(face), 1, BlockRules.solid()));
        if (insideHole) targets.add(new Target(new Pos(2, 0, 0), 1, BlockRules.solid()));
        return new PlanInput(targets, new MapWorldView(0, 1, BlockRules.solid()), new Pos(-3, 1, 0), PlannerConfig.defaults());
    }
    @Test void proposesOnlyTheOutsideBoundaryWallInsteadOfAllDownstreamFlow() {
        var result = FluidSealProposal.find(pool(false), new FluidSealProposal.Box(new Pos(-1, 0, -1), new Pos(0, 1, 1)));
        assertTrue(result.safe(), result.refusal());
        assertEquals(List.of(new Pos(1, 1, 0)), result.seals());
    }
    @Test void aHoleInsideTheSchematicIsNeverAnOutsideSealingRequest() {
        var result = FluidSealProposal.find(pool(true), new FluidSealProposal.Box(new Pos(-1, 0, -1), new Pos(2, 1, 1)));
        assertFalse(result.safe());
        assertTrue(result.refusal().startsWith("FLUID_ESCAPE inside"));
        assertTrue(result.seals().isEmpty());
    }
    @Test void aProtectedOutsideBlockIsNotReplaced() {
        var input = pool(false);
        var world = new MapWorldView(0, 1, BlockRules.solid());
        world.put(new Pos(1, 1, 0), 3, BlockRules.floorAttached(Phase.STRUCTURE));
        input = new PlanInput(input.targets(), world, input.playerFeet(), input.config());
        var result = FluidSealProposal.find(input, new FluidSealProposal.Box(new Pos(-1, 0, -1), new Pos(0, 1, 1)));
        assertFalse(result.safe());
        assertTrue(result.refusal().contains("existing block"));
    }
}
