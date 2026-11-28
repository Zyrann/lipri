package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Speed of the planner on a very large, farm-like structure (CLAUDE.md / Stage 2: 50,000 blocks must plan in under 60 s).
 * The structure is a multi-storey building: solid floors with shafts, walls every 8 blocks with doorways, and torches, chests,
 * buttons and observers sprinkled inside, so most rooms end up enclosed (the case that gets naive planners stuck).
 */
class PerformanceTest {

    /** A building of {@code stories} storeys on a size x size footprint. Storey height = floor + 3 layers of rooms. */
    static Scene farm(int size, int stories, long seed) {
        Random r = new Random(seed);
        Scene s = new Scene().player(-3, 0, size / 2);
        s.config = s.config.withMaxMillis(120_000);
        int period = 4;
        for (int story = 0; story <= stories; story++) {
            int y0 = story * period;
            // floor (also the roof of the last storey): solid with a 1x1 shaft in the middle of every room
            for (int z = 0; z <= size; z++) {
                for (int x = 0; x <= size; x++) {
                    boolean shaft = story > 0 && x % 8 == 4 && z % 8 == 4;
                    if (shaft) continue;
                    s.targets.add(new Target(new Pos(x, y0, z), '#', BlockRules.solid()));
                }
            }
            if (story == stories) break;
            // three layers of walls along the 8x8 room grid, with doorways
            for (int ly = 1; ly <= 3; ly++) {
                int y = y0 + ly;
                for (int z = 0; z <= size; z++) {
                    for (int x = 0; x <= size; x++) {
                        boolean xWall = x % 8 == 0, zWall = z % 8 == 0;
                        if (!xWall && !zWall) continue;
                        boolean doorX = xWall && !zWall && z % 8 >= 3 && z % 8 <= 4 && ly <= 2; // doorway through a wall running along z
                        boolean doorZ = zWall && !xWall && x % 8 >= 3 && x % 8 <= 4 && ly <= 2;
                        if (doorX || doorZ) continue;
                        BlockRules rules = BlockRules.solid();
                        char c = '#';
                        if (ly == 2 && r.nextDouble() < 0.01) {
                            rules = BlockRules.solid().withPhase(Phase.OBSERVERS).withRequiredLook(Face.DOWN);
                            c = 'O';
                        }
                        s.targets.add(new Target(new Pos(x, y, z), c, rules));
                    }
                }
                // things standing inside the rooms
                if (ly != 1) continue;
                for (int z = 1; z < size; z++) {
                    for (int x = 1; x < size; x++) {
                        if (x % 8 == 0 || z % 8 == 0) continue;
                        double d = r.nextDouble();
                        boolean floorBelow = !(story > 0 && x % 8 == 4 && z % 8 == 4);
                        if (!floorBelow) continue;
                        if (d < 0.02) {
                            s.targets.add(new Target(new Pos(x, y, z), 'T', BlockRules.floorAttached(Phase.POWER)));
                        } else if (d < 0.025) {
                            s.targets.add(new Target(new Pos(x, y, z), 'C', BlockRules.solid().withPhase(Phase.COMPONENTS).withInteractive(true)));
                        } else if (d < 0.035 && x % 8 == 1 && !(z % 8 >= 3 && z % 8 <= 4)) { // (no button where the wall it needs has a doorway)
                            s.targets.add(new Target(new Pos(x, y, z), '<', BlockRules.wallAttached(Face.WEST, Phase.COMPONENTS)));
                        }
                    }
                }
            }
        }
        // An outside staircase along the west face, like real schematics have (stairs / ladders): two blocks per step, one step up
        // per two blocks, arranged so that every storey's floor level meets a doorway of the west wall.
        for (int i = 0; i < period * stories; i++) {
            s.targets.add(new Target(new Pos(-1, i, 3 + 2 * i), '#', BlockRules.solid()));
            s.targets.add(new Target(new Pos(-1, i, 4 + 2 * i), '#', BlockRules.solid()));
        }
        return s;
    }

    @Test
    void fiftyThousandBlockFarmPlansInUnderSixtySeconds() {
        Scene s = farm(74, 5, 7);
        int blocks = s.targets.size();
        System.out.println("PERF farm blocks = " + blocks);
        assertTrue(blocks >= 50_000, "the synthetic farm must have at least 50,000 blocks, has " + blocks);
        long t0 = System.nanoTime();
        Plan plan = new Planner(s.input()).plan();
        long planMs = (System.nanoTime() - t0) / 1_000_000L;
        System.out.println("PERF planning time = " + planMs + " ms; " + plan.stats());
        long t1 = System.nanoTime();
        var result = com.smartbuilder.planner.validate.PlanValidator.validate(s.input(), plan);
        long valMs = (System.nanoTime() - t1) / 1_000_000L;
        System.out.println("PERF validation time = " + valMs + " ms; ok=" + result.ok() + " manual=" + plan.manualSteps().size());
        assertTrue(planMs < 60_000, "planning took " + planMs + " ms");
        assertTrue(result.ok(), result.errors().subList(0, Math.min(5, result.errors().size())).toString());
        org.junit.jupiter.api.Assertions.assertEquals(0, plan.manualSteps().size(), "every block of the farm must be placed");
        org.junit.jupiter.api.Assertions.assertEquals(blocks, plan.count(Plan.StepType.PLACE));
    }
}
