package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class JumpWitnessClearanceTest {
    @Test void aCeilingThatLeavesStandingRoomCanStillInvalidateAJumpPlacement() {
        var world = new MapWorldView();
        world.put(new Pos(0, -1, 0), 1, BlockRules.solid());
        var target = new Target(new Pos(0, 0, 0), 2, BlockRules.solid());
        var planner = new Planner(new PlanInput(List.of(target), world, new Pos(0, 0, 0),
            PlannerConfig.defaults())).initForTest();
        int cell = planner.g.idx(target.pos());
        assertNotNull(planner.witness[cell]);
        assertTrue(planner.witness[cell].jump(), "the only floor is directly under the target");
        int ceiling = planner.g.idx(0, 2, 0);
        // Yarn TrapdoorBlock.TOP_SHAPE: the eye clears its underside, but the
        // 1.8-high body at the planned 1.1-high jump pose does not.
        var plate = BlockRules.solid().withTraits(Traits.NONE
            .withOutline(Outline.of(0, .8125, 0, 1, 1, 1))
            .withRedstone(Redstone.of(Redstone.Kind.TRAPDOOR, null)));
        planner.g.set(ceiling, 3, plate);
        assertTrue(planner.walk.valid(planner.cur), "the standing body still fits");
        assertNull(planner.placer.pillarOption(planner.cur), "the ceiling blocks the jumping body");
        assertNull(planner.applyAndVerify(new int[]{ceiling}, true, planner.cur, -1),
            "a clear eye ray cannot preserve a jump blocked by the ceiling");
    }
}
