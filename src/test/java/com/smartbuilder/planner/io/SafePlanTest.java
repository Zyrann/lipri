package com.smartbuilder.planner.io;

import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bone Bottem, found in the game 2026-10-03: the second re-plan of the build (after a click that did not work) put the torch at 106,-58,4005 in before the lava
 * that lies in a piston's push line, and the independent check refused the plan. Both models follow the chain; the planner incorrectly exempted a temporarily
 * refused fluid cell from its unfinished-build check. The saved input must now pass without either safety net.
 */
class SafePlanTest {

    private static final Path FIXTURE = Path.of("src/test/resources/real/bone_bottem_replan2.json");

    @Test
    void theNamedSourceIsFoundInTheCheckMessage() {
        Pos p = SafePlan.sourceNamedBy(List.of("step 551: the piston at 103,-55,4007 is powered (power comes from torch at 106,-58,4005 -> comparator at 106,-58,4006 -> "
            + "repeater at 106,-58,4007) while the block at 112,-55,4007 around it is still to be built (hard redstone rule)"));
        assertEquals(new Pos(106, -58, 4005), p);
        assertNull(SafePlan.sourceNamedBy(List.of("step 3: something else is wrong")));
        assertNull(SafePlan.sourceNamedBy(List.of()));
    }

    @Test
    void theSavedPowerChainNeedsNoDeferredSourceSafetyNet() throws IOException {
        PlanInputFile.Data data = PlanInputFile.read(Files.readString(FIXTURE, StandardCharsets.UTF_8));
        var plain = com.smartbuilder.planner.InTheWay.plan(data.toPlanInput(PlannerConfig.defaults(), List.of()));
        assertTrue(plain.validation().ok(), () -> plain.validation().errors().toString());
        SafePlan.Result r = SafePlan.plan(data, PlannerConfig.defaults(), List.of());
        assertTrue(r.planned().validation().ok(), () -> "errors: " + r.planned().validation().errors());
        assertTrue(r.deferred().isEmpty());
        assertTrue(r.overCareful().isEmpty());
        assertEquals(data.targetCount(), r.data().targetCount());
    }

    /**
     * Bone Bottem, the verification sweep (re-plan 16): the planner left a water source to the owner (UNSAFE_REDSTONE, "10 other blocks are still to be built"), the
     * check said that is not justified. Its justification had missed an existing observer watching that water cell; the frozen-cell rule also applies to water.
     */
    @Test
    void theSavedWatchedWaterCellNeedsNoOverCarefulSafetyNet() throws IOException {
        PlanInputFile.Data data = PlanInputFile.read(Files.readString(Path.of("src/test/resources/real/bone_bottem_replan16.json"), StandardCharsets.UTF_8));
        var plain = com.smartbuilder.planner.InTheWay.plan(data.toPlanInput(PlannerConfig.defaults(), List.of()));
        assertTrue(plain.validation().ok(), () -> plain.validation().errors().toString());
        SafePlan.Result r = SafePlan.plan(data, PlannerConfig.defaults(), List.of());
        assertTrue(r.validation().ok(), () -> "errors: " + r.validation().errors());
        assertTrue(r.overCareful().isEmpty());
        assertTrue(r.deferred().isEmpty());
    }
}
