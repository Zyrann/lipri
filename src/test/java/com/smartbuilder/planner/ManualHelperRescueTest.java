package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class ManualHelperRescueTest {
    @Test
    void aRescuedSideFacingBlockCanUseAndRemoveAHelperAfterTheEarlyBudgetIsSpent() throws ReflectiveOperationException {
        Scene scene = new Scene().player(-2, 0, 0);
        scene.legend.put('a', new Scene.Def(BlockRules.solid().withAllowedClickFaces(Set.of(Face.EAST)), false));
        scene.legend.put('b', new Scene.Def(BlockRules.solid().withAllowedClickFaces(Set.of(Face.WEST)), false));
        scene.layers("ab");
        Planner planner = new Planner(scene.input()).initForTest();
        int first = planner.g.idx(0, 0, 0), other = planner.g.idx(1, 0, 0);
        planner.markManual(other, Plan.ManualReason.NO_FACE, "the other half of the facing pair is not built");
        planner.retrying = true;
        var earlyBudget = Fallbacks.class.getDeclaredField("lenientTries");
        earlyBudget.setAccessible(true);
        earlyBudget.setInt(planner.fallbacks(), 300);
        assertTrue(planner.fallbacks().rescue(first), "an empty manual target must not disable the bounded helper macro");
        assertFalse(planner.g.isAir(first));
        assertTrue(planner.g.isAir(other), "the helper is removed; no other target is changed");
        assertTrue(planner.steps.stream().anyMatch(step -> step.type() == Plan.StepType.PLACE_TEMP && step.pos().equals(new Pos(1, 0, 0))));
        assertTrue(planner.steps.stream().anyMatch(step -> step.type() == Plan.StepType.BREAK_TEMP && step.pos().equals(new Pos(1, 0, 0))));
    }
}
