package com.smartbuilder.export;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.MapWorldView;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.Target;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.planner.validate.PlanValidator;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static com.smartbuilder.planner.validate.PlanValidator.PlacementAccess.*;
import static org.junit.jupiter.api.Assertions.*;

class HopperRingTest {
    private static final Pos HOPPER = new Pos(105, -55, 6005);

    @Test void campfireRingOverAHopperFloorBlocksTheFloorClick() throws Exception {
        var replay = replay();
        var hopper = targetAt(replay, HOPPER);
        var campfire = targetAt(replay, HOPPER.offset(Face.NORTH));
        List<Target> targets = new ArrayList<>();
        var center = new Pos(0, 1, 0);
        targets.add(new Target(center, hopper.stateId(), hopper.rules()));
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            targets.add(new Target(new Pos(x, 0, z), hopper.stateId(), hopper.rules()));
            if (x != 0 || z != 0) {
                targets.add(new Target(new Pos(x, 1, z), campfire.stateId(), campfire.rules()));
            }
        }
        var floor = new MapWorldView(-1, 1000, BlockRules.solid());
        var input = new PlanInput(targets, floor, new Pos(0, 0, 3), replay.config());
        var access = PlanValidator.finalGeometry(input, center);
        assertEquals(NO_LINE_OF_SIGHT, access.get(Face.DOWN), access.toString());
        for (Face side : Face.ALL) if (side != Face.DOWN) {
            assertEquals(NO_CLICK_FACE, access.get(side), access.toString());
        }
        assertComplete(input);
    }

    @Test void theFullReplayAndLocalReductionLoseTheSameVerticalApproaches() throws Exception {
        var replay = replay();
        assertSealed(replay);

        // Keep the three-by-three floor and campfire ring and the trapdoors above.
        // The remote build, restock state, and inherited scaffold are unnecessary
        // to reproduce the closed placement geometry.
        var targets = replay.targets().stream()
            .filter(t -> Math.abs(t.pos().x() - HOPPER.x()) <= 1 && Math.abs(t.pos().z() - HOPPER.z()) <= 1)
            .filter(t -> t.pos().y() >= -59 && t.pos().y() <= -53).toList();
        var floor = new MapWorldView(-60, 1000, BlockRules.solid());
        var reduced = new PlanInput(targets, floor, replay.playerFeet(), replay.config());
        assertSealed(reduced);
        assertComplete(reduced);
    }

    @Test void openingTheSouthEastColumnExposesTheCampfireUnderside() throws Exception {
        var column = List.of(new Pos(106, -57, 6006), new Pos(106, -56, 6006), new Pos(106, -55, 6006));
        var opened = replayData().withoutTargets(column).toPlanInput(PlannerConfig.defaults());
        var access = PlanValidator.finalGeometry(opened, HOPPER);
        assertEquals(LEGAL_CLICK, access.get(Face.UP), access.toString());
    }

    @Test void mixedThinAndSolidRingOfFourPlansCompletely() throws Exception {
        assertComplete(mixedRing(4));
    }

    @Test void mixedThinAndSolidRingOfEightPlansCompletely() throws Exception {
        assertComplete(mixedRing(8));
    }

    private static PlanInput mixedRing(int count) throws Exception {
        var replay = replay();
        var hopper = targetAt(replay, HOPPER);
        var campfire = targetAt(replay, HOPPER.offset(Face.NORTH));
        List<Target> targets = new ArrayList<>();
        var center = new Pos(0, 1, 0);
        targets.add(new Target(center, hopper.stateId(), hopper.rules()));
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            int distance = Math.abs(x) + Math.abs(z);
            if (distance == 0 || count == 4 && distance > 1) continue;
            boolean thin = (x + 2 * z) % 2 != 0;
            targets.add(new Target(new Pos(x, 1, z), thin ? campfire.stateId() : 1000,
                thin ? campfire.rules() : BlockRules.solid()));
        }
        return new PlanInput(targets, new MapWorldView(0, 1000, BlockRules.solid()),
            new Pos(0, 1, 3), replay.config());
    }

    private static Target targetAt(PlanInput input, Pos pos) {
        return input.targets().stream().filter(t -> t.pos().equals(pos)).findFirst().orElseThrow();
    }

    private static PlanInput replay() throws Exception {
        return replayData().toPlanInput(PlannerConfig.defaults());
    }

    private static PlanInputFile.Data replayData() throws Exception {
        var file = Path.of("src/test/resources/regression/slime1-after-restock-hopper.json");
        return PlanInputFile.read(Files.readString(file));
    }

    private static void assertSealed(PlanInput input) {
        var access = PlanValidator.finalGeometry(input, HOPPER);
        assertEquals(NO_REACHABLE_STAND, access.get(Face.DOWN), access.toString());
        assertEquals(NO_LINE_OF_SIGHT, access.get(Face.UP), access.toString());
        for (Face side : Face.HORIZONTAL) assertEquals(NO_CLICK_FACE, access.get(side), access.toString());
    }

    private static void assertComplete(PlanInput input) {
        var plan = new Planner(input).plan();
        var validation = PlanValidator.validate(input, plan);
        assertTrue(validation.ok(), validation.errors().toString());
        assertTrue(plan.manualSteps().isEmpty(), plan.manualSteps().toString());
        assertEquals(input.targets().size(), plan.stats().placed());
    }
}
