package com.smartbuilder.planner;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One test per ROOT CAUSE in LESSONS.md. Each scene is run twice: with the old attempt's behaviour (Planner.NAIVE: lowest
 * layer first, no commit rule) to REPRODUCE the failure, and with the real planner, which must reach 100% and satisfy the
 * independent validator.
 */
class RootCauseTest {
    @AfterEach
    void reset() {
        Planner.NAIVE = false;
    }

    private static String rows(int w, int d, char c) {
        return String.join("\n", java.util.Collections.nCopies(d, String.valueOf(c).repeat(w)));
    }

    private static String ring(int w, int d, char wall, char inside) {
        StringBuilder sb = new StringBuilder();
        for (int z = 0; z < d; z++) {
            if (z > 0) sb.append('\n');
            for (int x = 0; x < w; x++) sb.append(x == 0 || z == 0 || x == w - 1 || z == d - 1 ? wall : inside);
        }
        return sb.toString();
    }

    /** Runs naive then real; the naive run must FAIL to place everything (the old bug), the real one must succeed. */
    private static void oldFailsNewSucceeds(Scene naiveScene, Scene realScene) {
        Planner.NAIVE = true;
        Scene.Outcome old = naiveScene.run();
        Planner.NAIVE = false;
        boolean oldComplete = old.placed() == naiveScene.targets.size() && old.plan().manualSteps().isEmpty() && old.validation().ok();
        assertTrue(!oldComplete, "the OLD behaviour was expected to get stuck on this scene, but it built everything");
        Check.allPlaced(realScene);
    }

    // ---------------------------------------------------------------------------------------------------------

    /** RC1: no plan, lowest-layer-first ordering walls in blocks that still need a stand. */
    @Test
    void rc1_heightFirstOrderSealsInteriorBlocks() {
        // A block that must be placed while LOOKING WEST (like a piston/observer facing east) inside a room whose 1-high wall
        // ring is finished layer by layer. Lowest-layer-first closes the ring before the interior block's layer, so there is
        // no standing place left inside; the planner builds the inside first.
        // 4x4 room, walls 3 high, the facing block on the third layer (found by searching room shapes: the old order fails on all of these)
        oldFailsNewSucceeds(Rooms.room(4, 4, 3, 3, 2, 2), Rooms.room(4, 4, 3, 3, 2, 2));
    }

    /** RC2: the only look-ahead ignored blocks that were already blocked; a block that cannot be placed YET needs protection too. */
    @Test
    void rc2_lookaheadIgnoresAlreadyBlockedBlocks() {
        // Two such blocks side by side: the second can only be placed after the first (its neighbour) exists, so it is
        // "not placeable now" for a long time, and the old look-ahead never protected its viewing position.
        String floor = rows(6, 5, '#');
        String l1 = "######\n#....#\n##...#\n#....#\n######";
        String l2 = "######\n#....#\n##PP.#\n#....#\n######";
        String roof = rows(6, 5, '#');
        oldFailsNewSucceeds(new Scene().player(-2, 0, 2).layers(floor, l1, l2, roof),
            new Scene().player(-2, 0, 2).layers(floor, l1, l2, roof));
    }
    /** RC3: a refusal by the safety checks counted as a failure and the block was abandoned; here refusals only reorder. */
    @Test
    void rc3_safetyRefusalMustReorderNeverAbandon() {
        // a block that would seal the player's only way to a later block is refused for now, but it must still get built
        String floor = rows(4, 3, '#');
        String walls = "####\n#..#\n####";
        String roof = rows(4, 3, '#');
        Scene s = new Scene().player(-2, 0, 1).layers(floor, walls, walls, roof);
        Scene.Outcome o = Check.allPlaced(s);
        assertTrue(o.plan().manualSteps().isEmpty(), "nothing may be abandoned");
    }

    /** RC4: 'unblock' broke correct blocks and never put them back; the new planner never removes a target block. */
    @Test
    void rc4_neverRemovesCorrectBlocksAsASideEffect() {
        Scene s = new Scene().layers(2, 0, 2, "#", "#", "#", "#", "#", "#");
        s.layers(3, 2, 2, "#");
        s.layers(1, 4, 2, "#");
        Scene.Outcome o = Check.allPlaced(s);
        // the only BREAK steps allowed are of temporary blocks, and the validator already checks every one of them is temporary
        for (Plan.PlanStep st : o.plan().steps()) {
            if (st.type() == Plan.StepType.BREAK_TEMP) {
                assertTrue(s.targets.stream().noneMatch(t -> t.pos().equals(st.pos())), "a target block was broken: " + st.pos());
            }
        }
    }

    /** RC5: scaffold work counted as progress and towers went up and down forever; here everything is finite and the plan ends. */
    @Test
    void rc5_scaffoldWorkNeverLoopsAndAlwaysEnds() {
        Scene s = new Scene().layers(3, 0, 3, "#", "#", "#", "#", "#", "#", "#", "#");
        s.config = s.config.withMaxMillis(20_000);
        Scene.Outcome o = Check.allPlaced(s);
        assertTrue(o.plan().stats().steps() < 400, "a plan with runaway scaffold work: " + o.plan().stats());
        assertTrue(o.plan().stats().planningMillis() < 20_000);
    }

    /** RC6: facing-dependent blocks need a reserved viewing position (nearest look direction), not just a neighbour face. */
    @Test
    void rc6_facingBlocksNeedTheirViewingPosition() {
        // two observers that must be placed looking down, each with blocks around and above them (closed in: 15 of the 45 blocks stay
        // MANUAL in the old order). Task C: with a one-block hole above each observer the old order found a way by the luck of which points
        // the sideways-steady click search accepted, so the scene is closed; the plan of the real planner is what this test guards.
        String l0 = "#####\n#O#O#\n#####";
        String l1 = "#####\n#####\n#####";
        String l2 = "#####\n#####\n#####";
        oldFailsNewSucceeds(new Scene().layers(l0, l1, l2), new Scene().layers(l0, l1, l2));
    }

    /** RC7: too many special cases. Not a behaviour: covered by the structure of the code; here a mixed scene must simply work. */
    @Test
    void rc7_oneEngineHandlesMixedScene() {
        String floor = rows(6, 6, '#');
        String walls = ring(6, 6, '#', '.');
        String inner = "######\n#T..T#\n#.CC.#\n#.OO.#\n#T..T#\n######";
        Check.allPlaced(new Scene().player(-2, 0, 3).layers(floor, inner, walls, rows(6, 6, '#')));
    }

    /**
     * RC8 (Stage 2 bug-fix pass, the owner's RUN 1): a block that must be placed looking DOWN floats one block above the grass, with
     * the rest of the build above it. The independent validator found "with a helper block below it: jumping on the helper", but the
     * planner gave up on it and, with it, on every block above: (a) after a JUMP placement inside a helper macro the planner still
     * believed the player stood on the helper, whose head room the new block now fills, so every later step of the macro failed;
     * (b) the only helper it knew was ONE block that itself had to be clickable, so nothing two or more blocks above the ground
     * could ever be supported. This is the exact case the validator disagreed about; it must now plan completely.
     */
    @Test
    void rc8_validatorFoundAHelperWayThePlannerMissed() {
        Scene s = new Scene().player(-3, 0, 0);
        s.layers(0, 1, 0, "O", "#", "###\n###\n###");
        Scene.Outcome o = Check.allPlaced(s);
        assertTrue(o.plan().count(Plan.StepType.PLACE_TEMP) > 0, "a helper is needed: nothing is below the lowest block");
    }
}
