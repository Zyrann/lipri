package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.Plan.StepType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Extra situations from the stage brief. All go through the independent validator. */
class ExtraScenarioTest {

    @Test
    void gravityColumns() {
        // sand columns on the ground, and sand stacked on a solid block: every sand block needs a solid block below at all times
        Scene s = new Scene();
        s.layers(0, 0, 0, "g", "g", "g", "g");
        s.layers(2, 0, 0, "#", "g", "g");
        Check.allPlaced(s);
    }

    @Test
    void floatingBlockNeedsAHelper() {
        // a stone one cell above the air: nothing to click except the ground two cells below -> place a helper, place, remove the helper
        Scene s = new Scene().layers(3, 1, 3, "#");
        Scene.Outcome o = Check.allPlaced(s);
        assertEquals(1, o.plan().count(StepType.PLACE_TEMP), "one helper block expected");
        assertEquals(1, o.plan().count(StepType.BREAK_TEMP), "and it must be removed again");
    }

    @Test
    void floatingBlockHighUpGetsAHelperColumn() {
        // 6 blocks above the ground with nothing around it: a column of helper blocks from the ground up to the cell next to it,
        // then the block against the top helper, then every helper is removed again
        Scene s = new Scene().layers(3, 6, 3, "#");
        Scene.Outcome o = Check.allPlaced(s);
        assertTrue(o.plan().count(StepType.PLACE_TEMP) >= 6, "a helper column is expected: " + o.plan().stats());
        assertEquals(o.plan().count(StepType.PLACE_TEMP), o.plan().count(StepType.BREAK_TEMP), "every helper must be removed again");
    }

    @Test
    void blockHigherThanAnyHelperColumnIsManualAndTheValidatorAgrees() {
        // higher above the ground than the tallest allowed helper column / pillar: impossible, and the validator agrees
        int y = PlannerConfig.defaults().maxPillar() + 3;
        Scene s = new Scene().layers(3, y, 3, "#");
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), "the validator must agree the manual step is justified: " + o.validation().errors());
        assertEquals(1, o.plan().manualSteps().size());
        assertEquals(ManualReason.NO_FACE, o.plan().manualSteps().get(0).reason(), o.plan().manualSteps().get(0).note());
    }

    @Test
    void sealedRoomWithDustAndObserverNeedsAPhaseOverride() {
        // structure first would close the room around the dust and the observer; the planner must place them early and say so
        String floor = "#####\n#####\n#####\n#####\n#####";
        String l1 = "#####\n#...#\n#.D.#\n#.O.#\n#####";
        String l2 = "#####\n#...#\n#...#\n#...#\n#####";
        String roof = "#####\n#####\n#####\n#####\n#####";
        Scene s = new Scene().player(-2, 0, 2).layers(floor, l1, l2, roof);
        Scene.Outcome o = Check.allPlaced(s);
        assertTrue(o.plan().stats().overrides() >= 1, "expected at least one PHASE_OVERRIDE, got " + o.plan().stats());
        assertTrue(o.plan().log().stream().anyMatch(l -> l.startsWith("PHASE_OVERRIDE")), o.plan().log().toString());
    }

    @Test
    void structureTouchingExistingWallsAndTerrain() {
        // a lean-to built against an existing wall (terrain) with a roof reaching the wall top
        Scene s = new Scene().player(-2, 0, 2);
        s.layers(0, 0, 0, "w", "w", "w", "w");            // existing wall column at x=0
        s.layers(0, 0, 1, "w", "w", "w", "w");
        s.layers(0, 0, 2, "w", "w", "w", "w");
        s.layers(1, 0, 0, "###\n###\n###");                // floor slab next to the wall
        s.layers(1, 1, 0, "#..\n#..\n#..", "#..\n#..\n#..");
        s.layers(1, 3, 0, "###\n###\n###");                // roof
        Check.allPlaced(s);
    }

    @Test
    void schematicPartlyUnderground() {
        // a 3x3 pit, 3 deep, already dug in the terrain; the schematic lines its floor and walls and continues above ground
        Scene s = new Scene().player(-2, 0, 1);
        for (int y = -3; y <= -1; y++) for (int z = 0; z < 3; z++) for (int x = 0; x < 3; x++) s.world.put(new Pos(x, y, z), 0, BlockRules.AIR);
        s.layers(0, -4, 0, "#");  // (0,-4,0) is ground already: an "already correct" style check is not needed; place on the pit floor instead
        s.targets.clear();
        s.layers(1, -3, 1, "#");          // block on the pit floor
        s.layers(1, -2, 1, "#");
        s.layers(1, -1, 1, "#");          // reaches ground level
        s.layers(1, 0, 1, "#", "#");      // and above ground
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertEquals(0, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
    }

    @Test
    void playerStartingInsideTheBuildArea() {
        // the player stands in the middle of a future 3x3 slab, and a block is even planned on the player's own cell
        Scene s = new Scene().player(1, 0, 1);
        s.layers("###\n###\n###", "###\n#.#\n###");
        s.layers(1, 0, 1, "#"); // wait: (1,0,1) is part of the slab layer already; this duplicates the cell and must be ignored
        Scene.Outcome o = Check.allPlaced(new Scene().player(1, 0, 1).layers("###\n###\n###", "###\n###\n###"));
        assertTrue(o.plan().stats().steps() >= 18);
    }

    @Test
    void horizontallyFacingBlockIsPlacedFromTheSideThatGivesTheRightFacing() {
        // A stair-like block whose facing needs the player to face WEST (so he must stand east of it). The player starts far to
        // the west, so the plan has to walk around and place it from the east side: the yaw rule is part of the plan.
        Scene s = new Scene().player(-4, 0, 1);
        s.def('S', BlockRules.solid().withRequiredYaw(Face.WEST));
        s.layers(0, 0, 0, "##S");
        Scene.Outcome o = Check.allPlaced(s);
        Plan.PlanStep step = o.plan().steps().stream().filter(p -> p.type() == StepType.PLACE && p.pos().x() == 2).findFirst().orElseThrow();
        double lookX = step.hx() - (step.stand().x() + 0.5), lookZ = step.hz() - (step.stand().z() + 0.5);
        assertEquals(Face.WEST, Geometry.horizontalLook(lookX, lookZ), "the player must face west when he places it: " + step);
    }

    @Test
    void facingWithTerrainAllAroundStaysValidatorApproved() {
        // the block needs the player to face WEST, but everything east of it is solid terrain: the only legal way left is to jump on
        // the block's own column and aim slightly west; either way the validator has to approve whatever the planner decides
        Scene s = new Scene().player(-3, 0, 0);
        s.def('S', BlockRules.solid().withRequiredYaw(Face.WEST));
        s.layers(0, 0, 0, "#S");
        for (int x = 2; x <= 4; x++) for (int z = -6; z <= 6; z++) for (int y = 0; y <= 8; y++) s.world.put(new Pos(x, y, z), 'w', BlockRules.solid());
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertEquals(0, o.plan().manualSteps().size(), o.plan().stats().toString() + " " + o.plan().manualSteps());
    }

    /**
     * The owner's "downward observer stack": the bottom block needs a look DOWN (observer[facing=down], sitting on the ground), the
     * one above it a look UP (observer[facing=up]: ObserverBlock sets FACING = the look direction, proven by real placement in
     * runSelftest), then dirt and a floor row. The upper observer is placed looking UP: sneaking, pressed against its column, clicking
     * the underside of the block above it (top-down) or a helper next to it.
     */
    @Test
    void downwardObserverStackOnTheGround() {
        Scene s = new Scene().player(-3, 0, 0);
        s.layers(0, 0, 0, "O", "U", "#", "####");
        Scene.Outcome o = Check.allPlaced(s);
        Plan.PlanStep up = o.plan().steps().stream().filter(p -> p.type() == StepType.PLACE && p.pos().equals(new Pos(0, 1, 0))).findFirst().orElseThrow();
        double eye = up.stand().y() + 1 + (up.jump() ? PlayerModel.PILLAR_FEET_ABOVE_FLOOR : 0) + (up.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
        assertTrue(up.hy() > eye, "the upper observer must be clicked while looking up: " + up);
    }

    /**
     * The same stack with the look-UP observer at the very bottom, directly on flat ground: every face it could be clicked on is
     * lower than the player's eyes (even sneaking), so it is impossible without digging - which the temporary pit does (Stage 6, PitTest).
     */
    @Test
    void lookUpBlockDirectlyOnTheGroundIsBuiltFromATemporaryPit() {
        Scene s = new Scene().player(-3, 0, 0);
        s.layers(0, 0, 0, "U", "O", "#", "####");
        Check.allPlaced(s);
    }

    /**
     * The same stack with the pit technique switched off: exactly one ROOT (ORIENTATION_IMPOSSIBLE), the validator agrees, and every block
     * above it is still planned (no cascade).
     */
    @Test
    void lookUpBlockDirectlyOnTheGroundIsOneRootAndNothingCascadesWithPitsOff() {
        Scene s = new Scene().player(-3, 0, 0).config(PlannerConfig.defaults().withMaxMillis(60_000).withAllowPits(false));
        s.layers(0, 0, 0, "U", "O", "#", "####");
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertEquals(1, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
        Plan.PlanStep m = o.plan().manualSteps().get(0);
        assertEquals(new Pos(0, 0, 0), m.pos());
        assertEquals(ManualReason.ORIENTATION_IMPOSSIBLE, m.reason(), m.note());
        assertEquals(s.targets.size() - 1, o.placed());
    }

    /** A block that only fails because it hangs on a MANUAL block is BLOCKED_BY that block (not a misleading reason of its own). */
    @Test
    void torchOnAnImpossibleBlockIsBlockedByIt() {
        Scene s = new Scene().player(-3, 0, 0).config(PlannerConfig.defaults().withMaxMillis(60_000).withAllowPits(false));
        s.layers(0, 0, 0, "U", "T");
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), o.validation().errors().toString());
        assertEquals(2, o.plan().manualSteps().size(), o.plan().manualSteps().toString());
        Plan.PlanStep torch = o.plan().manualSteps().stream().filter(p -> p.pos().equals(new Pos(0, 1, 0))).findFirst().orElseThrow();
        assertEquals(ManualReason.BLOCKED_BY, torch.reason(), torch.note());
        assertEquals(java.util.List.of(new Pos(0, 0, 0)), torch.blockedBy());
    }
}
