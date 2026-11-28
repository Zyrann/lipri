package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BubbleColumnPlannerTest {
    @Test void enclosedElevatorFillsEveryCellBottomUpWithoutAnUnsupportedBucketWitness() {
        BlockRules soul = BlockRules.solid().withTraits(Traits.NONE.withAquatic(
            new AquaticRules(AquaticPlacement.Soil.NONE, false, true, false, true, BubbleFeed.NONE)));
        BlockRules bubble = FlowHazards.rules(Fluid.WATER).withTraits(Traits.NONE.withOutline(Outline.EMPTY).withFluid(Fluid.WATER, 0)
            .withAquatic(new AquaticRules(AquaticPlacement.Soil.NONE, false, false, false, false, BubbleFeed.UP)));
        Scene scene = new Scene().def('S', soul).def('B', bubble).layers("...\n.S.\n...", ".#.\n#B#\n.#.", ".#.\n#B#\n.#.", ".#.\n#B#\n.#.");
        var outcome = scene.run();
        assertTrue(outcome.plan().manualSteps().isEmpty(), outcome.plan().manualSteps().toString());
        assertTrue(outcome.validation().ok(), outcome.validation().errors().toString());
        int previous = 0, filled = 0;
        for (var step : outcome.plan().steps()) if (step.type() == Plan.StepType.PLACE && step.pos().x() == 1 && step.pos().z() == 1 && step.pos().y() > 0) {
            assertEquals(previous + 1, step.pos().y());
            previous = step.pos().y();
            filled++;
        }
        assertEquals(3, filled);
    }
}
