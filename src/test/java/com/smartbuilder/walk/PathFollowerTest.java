package com.smartbuilder.walk;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The path follower against the vanilla-physics model: arriving, stopping within about a tenth of a block (one step of walking is
 * 0.216 blocks, so a stop by letting go is good to 0.108, a stop from a sprint to 0.14 before its one correction), jumping,
 * dropping, staying on ledges.
 */
class PathFollowerTest {
    @Test void crouchesBeforeMovingIntoALowPassage() {
        var route = new Route(java.util.List.of(
            new Node(0, -1, 0, .5, .5, 0, Move.START, false),
            new Node(1, -1, 0, 1.5, .5, 0, Move.WALK, false, true)), 1);
        var follower = new PathFollower(route, MovementProfile.CAREFUL, null, new Random(1), false);
        Controls first = follower.tick(MoveState.at(.5, 0, .5, -90));
        assertTrue(first.sneak);
        assertFalse(first.forward || first.back || first.left || first.right || first.jump);
        var crouched = new MoveState(.5, 0, .5, 0, 0, true, true, false, false, -90, 0,
            Physics.NORMAL_SLIPPERINESS, 1, true);
        assertTrue(follower.tick(crouched).sneak);
    }


    record Result(PathFollower.Status status, int ticks, double x, double y, double z, boolean onGround, boolean hazard, double maxFall,
                  int jumps, int drops, int sprintTicks, String why) {
    }

    /** Runs the follower on the simulated player until it stops moving (or 2000 ticks). */
    static Result run(TestField f, Route route, MovementProfile p, double sx, double sy, double sz, double yaw, long seed) {
        PlayerSim sim = new PlayerSim(f, sx, sy, sz, yaw);
        sim.profile = p;
        PathFollower pf = new PathFollower(route, p, f, new Random(seed), false);
        int t = 0;
        while (pf.status() == PathFollower.Status.MOVING && t < 2000) {
            Controls c = pf.tick(sim.state());
            sim.tick(c);
            t++;
        }
        // let the last taps settle
        for (int i = 0; i < 30; i++) sim.tick(new Controls());
        return new Result(pf.status(), t, sim.x, sim.y, sim.z, sim.onGround, sim.touchedHazard, sim.maxFall, pf.jumpsMade(), pf.dropsMade(), sim.sprintTicks,
            pf.stuckReason());
    }

    static TestField field() {
        return new TestField(-10, -10, 60, 60);
    }

    @Test
    void shortPlacementWalkCanGoBackwardsWithoutTurningAway() {
        TestField f = field();
        Route route = f.route(0, 2, 0, 0, .5, .5);
        PlayerSim sim = new PlayerSim(f, .5, 0, 2.5, 0);
        PathFollower follower = new PathFollower(route, MovementProfile.CAREFUL, f, new Random(4), false);
        follower.setFinalLook(0, 25);
        boolean usedBack = false;
        for (int tick = 0; tick < 400 && follower.status() == PathFollower.Status.MOVING; tick++) {
            Controls c = follower.tick(sim.state());
            if (!Double.isNaN(c.yaw)) assertEquals(0, HeadMotion.wrap(c.yaw), .01, "keep the placement view");
            usedBack |= c.back;
            sim.tick(c);
        }
        assertTrue(usedBack, "use the backward key for the nearby stand");
        assertEquals(PathFollower.Status.ARRIVED, follower.status());
        assertTrue(Math.hypot(sim.x - .5, sim.z - .5) < .15);
    }

    @Test
    void halfASneakingTapCanReachTheRecordedObserverStand() {
        TestField f = field();
        // The native observer pocket has blocks beside both close edges.
        // The first geometric detour goes into the north wall; the other is safe.
        f.set(9, 13, TestField.WALL).set(8, 12, TestField.WALL);
        Route route = f.route(8, 13, 8, 13, 8.66, 13.31);
        for (int heading = 0; heading < 360; heading += 30) {
            Result result = run(f, route, MovementProfile.CAREFUL.withArrivalTolerance(.025),
                8.69, 0, 13.32, heading, 4);
            assertArrived(result, 8.66, 13.31, .02625);
        }
    }

    @Test
    void halfASneakingTapCanReachTheRecordedOverhangStop() {
        TestField field = field().set(0, 0, 3);
        Terrain tread = new Terrain() {
            @Override public boolean supported(double x, double z, double feetY) {
                return feetY == 3 && Math.abs(x - .5) <= .16 && Math.abs(z - .5) <= .68;
            }

            @Override public boolean clearMove(MoveState from, double dx, double dz) {
                return field.clearMove(from, dx, dz);
            }
        };
        Route route = new Route(java.util.List.of(new Node(0, 2, 0, .5, .5, 3, Move.START, true),
            new Node(0, 2, 0, .5, 1.12, 3, Move.WALK, true, true)), .62);
        PlayerSim sim = new PlayerSim(field, .532, 3, 1.12, 0);
        sim.profile = MovementProfile.CAREFUL;
        PathFollower follower = new PathFollower(route, MovementProfile.CAREFUL.withArrivalTolerance(.025), tread, new Random(4), true);
        boolean corrected = false;
        for (int tick = 0; tick < 160 && follower.status() == PathFollower.Status.MOVING; tick++) {
            Controls controls = follower.tick(sim.state());
            assertTrue(controls.sneak);
            assertFalse(controls.jump);
            corrected |= controls.note.contains("two-heading crouched edge correction");
            sim.tick(controls);
            assertEquals(3, sim.y, 1e-6, "feet stay on the tread");
        }
        assertTrue(corrected);
        assertEquals(PathFollower.Status.ARRIVED, follower.status(), follower.stuckReason());
        assertTrue(Math.hypot(sim.x - .5, sim.z - 1.12) <= .025);
    }

    @Test
    void preciseChestStopCanUseTheOpenSideOfTheDirtTread() {
        // Slime1 tick 18909, translated to the local dirt floor. The hopper
        // occupies the west side and the other sides have no floor at this height.
        TestField field = field().set(0, 0, 3).set(-1, 0, 4);
        Route route = new Route(java.util.List.of(new Node(0, 2, 0, .34, .69, 3, Move.START, true)), 0);
        PlayerSim sim = new PlayerSim(field, .359568115, 3, .658569782, 30.821);
        sim.profile = MovementProfile.CAREFUL;
        sim.sneakInput = sim.sneakPose = true;
        sim.vz = .002713577;
        sim.pitch = 8;
        PathFollower follower = new PathFollower(route, MovementProfile.CAREFUL.withArrivalTolerance(.025),
            field, new Random(4), true);
        boolean changedHeading = false;
        var phases = new java.util.ArrayList<String>();
        for (int tick = 0; tick < 160 && follower.status() == PathFollower.Status.MOVING; tick++) {
            Controls controls = follower.tick(sim.state());
            assertTrue(controls.sneak);
            assertFalse(controls.jump);
            changedHeading |= controls.note.contains("two-heading precise correction");
            phases.add(follower.debug());
            sim.tick(controls);
            assertEquals(3, sim.y, 1e-6, "feet stay on the original dirt tread");
        }
        assertEquals(PathFollower.Status.ARRIVED, follower.status(), follower.stuckReason());
        assertTrue(changedHeading, phases::toString);
        assertTrue(Math.hypot(sim.x - .34, sim.z - .69) <= .025);
        assertTrue(sim.x - Physics.HALF_WIDTH > 0, "body clears the chest placement");
    }

    @Test
    void precisePlacementClearanceCanUseOpposingCorrectionTaps() {
        TestField f = field();
        Route route = f.route(0, 1, 0, 1, 0.31, 1.34);
        assertNotNull(route);
        for (int heading = 0; heading < 360; heading += 30) {
            Result result = run(f, route, MovementProfile.CAREFUL.withArrivalTolerance(0.025),
                0.32, 0, 1.299, heading, 4);
            assertArrived(result, 0.31, 1.34, 0.02625);
            assertTrue(result.z() > 1.3, "body clears the neighbouring placement cell");
        }
    }

    /**
     * A stop right after a jump or a drop carries the landing speed (0.13 blocks per tick): one correction tap moves the rest point by 0.216,
     * so the stop ends within 0.135 of the point (Task B: at most ONE tap at a stop; the old 2 - 3 taps got it to 0.12).
     */
    private static final double LANDING_TOLERANCE = 0.135;

    private static void assertArrived(Result r, double gx, double gz, double tol) {
        assertEquals(PathFollower.Status.ARRIVED, r.status(), "status: " + r.why());
        assertTrue(Math.hypot(r.x() - gx, r.z() - gz) <= tol, String.format("ended %.3f,%.3f, wanted %.2f,%.2f (%.3f away)", r.x(), r.z(), gx, gz, Math.hypot(r.x() - gx, r.z() - gz)));
        assertTrue(r.onGround());
        assertFalse(r.hazard());
    }

    @Test
    void walksAStraightLineAndStopsOnThePoint() {
        TestField f = field();
        Route route = f.route(0, 0, 10, 0, 10.5, 0.5);
        assertNotNull(route);
        for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST}) {
            Result r = run(f, route, p, 0.5, 0, 0.5, 0, 1);
            assertArrived(r, 10.5, 0.5, 0.12);
            assertTrue(r.ticks() < 120, p.name() + " took " + r.ticks() + " ticks");
        }
    }

    @Test
    void stopsWithinATenthOfAnyPointInTheCell() {
        TestField f = field();
        Random rnd = new Random(7);
        int worst = 0;
        double worstErr = 0;
        for (int trial = 0; trial < 150; trial++) {
            double gx = 6 + 0.3 + rnd.nextDouble() * 0.4, gz = 3 + 0.3 + rnd.nextDouble() * 0.4; // inside the stand cell (the plan's px, pz range)
            double sx = 0.5 + rnd.nextDouble() * 0.4 - 0.2, sz = 0.5 + rnd.nextDouble() * 0.4 - 0.2;
            double yaw = rnd.nextDouble() * 360 - 180;
            Route route = f.route(0, 0, 6, 3, gx, gz);
            MovementProfile p = trial % 3 == 0 ? MovementProfile.CAREFUL : trial % 3 == 1 ? TestProfiles.NORMAL : TestProfiles.FAST;
            Result r = run(f, route, p, sx, 0, sz, yaw, trial);
            assertEquals(PathFollower.Status.ARRIVED, r.status(), "trial " + trial + ": " + r.why());
            double err = Math.hypot(r.x() - gx, r.z() - gz);
            worstErr = Math.max(worstErr, err);
            worst = Math.max(worst, r.ticks());
            // (0.13, not 0.12: over 900 random stops the worst is 0.127 and 3 in 900 pass 0.12 - with the profile of the Task B code exactly as with
            // the speed-pass numbers, mean 0.061 / 0.060 - so a fixed-seed run of 50 stops passes 0.12 or not by chance)
            assertTrue(err <= 0.13, String.format("trial %d (%s): ended %.3f from the point", trial, p.name(), err));
        }
        System.out.printf("stop precision: worst error %.3f, slowest %d ticks%n", worstErr, worst);
    }

    @Test
    void sprintsOnALongFlatRunOnlyWhenTheProfileAllowsIt() {
        TestField f = field();
        Route route = f.route(0, 0, 40, 0, 40.5, 0.5);
        Result fast = run(f, route, TestProfiles.FAST, 0.5, 0, 0.5, 0, 3);
        Result careful = run(f, route, MovementProfile.CAREFUL, 0.5, 0, 0.5, 0, 3);
        assertArrived(fast, 40.5, 0.5, 0.12);
        assertArrived(careful, 40.5, 0.5, 0.12);
        assertTrue(fast.sprintTicks() > 30, "FAST should sprint: " + fast.sprintTicks());
        assertEquals(0, careful.sprintTicks(), "CAREFUL never sprints");
        assertTrue(fast.ticks() < careful.ticks() * 0.85, "FAST " + fast.ticks() + " vs CAREFUL " + careful.ticks() + " ticks");
    }

    @Test
    void doesNotSprintWithoutHunger() {
        TestField f = field();
        Route route = f.route(0, 0, 40, 0, 40.5, 0.5);
        PlayerSim sim = new PlayerSim(f, 0.5, 0, 0.5, 0);
        sim.hunger = false;
        PathFollower pf = new PathFollower(route, TestProfiles.FAST, f, new Random(1), false);
        for (int t = 0; t < 600 && pf.status() == PathFollower.Status.MOVING; t++) sim.tick(pf.tick(sim.state()));
        assertEquals(PathFollower.Status.ARRIVED, pf.status());
        assertEquals(0, sim.sprintTicks);
    }

    @Test
    void anOpenFieldIsCrossedDiagonally() {
        TestField f = field();
        Route route = f.route(0, 0, 20, 20, 20.5, 20.5);
        assertTrue(route.size() <= 3, "pulled tight: " + route.summary() + " " + route.nodes());
        Result r = run(f, route, TestProfiles.FAST, 0.5, 0, 0.5, 0, 5);
        assertArrived(r, 20.5, 20.5, 0.12);
        assertTrue(r.ticks() < 20 * 1.5 * 1.42 / 0.2159 * 0.9, "took " + r.ticks());
    }

    @Test
    void walksAroundAWallAndAHazard() {
        TestField f = field();
        f.rect(5, -3, 5, 8, TestField.WALL);     // a long wall across the way
        f.hazardRect(2, 3, 3, 4);                // a lava pool
        Route route = f.route(0, 0, 10, 0, 10.5, 0.5);
        assertNotNull(route);
        Result r = run(f, route, TestProfiles.NORMAL, 0.5, 0, 0.5, 90, 2);
        assertArrived(r, 10.5, 0.5, 0.12);
    }

    // ---------------------------------------------------------------- jumping

    @Test
    void jumpsUpOneBlockFromAnyDirection() {
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : dirs) {
            for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.FAST}) {
                TestField f = field();
                f.rect(10 + d[0] * 1, 10 + d[1] * 1, 10 + d[0] * 1, 10 + d[1] * 1, 1.0); // one block up, right next to the goal side
                int gx = 10 + d[0], gz = 10 + d[1];
                Route route = f.route(10 - 6 * d[0], 10 - 6 * d[1], gx, gz, gx + 0.5, gz + 0.5);
                assertNotNull(route, "route " + d[0] + "," + d[1]);
                assertEquals(1, route.count(Move.JUMP));
                Result r = run(f, route, p, 10 - 6 * d[0] + 0.5, 0, 10 - 6 * d[1] + 0.5, 33, 11);
                assertArrived(r, gx + 0.5, gz + 0.5, LANDING_TOLERANCE);
                assertEquals(1.0, r.y(), 1e-6);
                assertEquals(1, r.jumps());
            }
        }
    }

    @Test
    void jumpsOntoASingleBlockPillarWithoutFlyingOverIt() {
        TestField f = field();
        f.set(10, 10, 1.0); // a 1x1 pillar in the middle of nothing (the scaffold case)
        Route route = f.route(5, 10, 10, 10, 10.5, 10.5);
        for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST}) {
            for (int trial = 0; trial < 20; trial++) {
                Random rnd = new Random(trial);
                Result r = run(f, route, p, 5.5 + rnd.nextDouble() * 0.3 - 0.15, 0, 10.5 + rnd.nextDouble() * 0.3 - 0.15, rnd.nextInt(360) - 180, trial);
                assertEquals(PathFollower.Status.ARRIVED, r.status(), p.name() + " trial " + trial + ": " + r.why());
                assertEquals(1.0, r.y(), 1e-6, p.name() + " trial " + trial + ": on the pillar");
                assertTrue(Math.hypot(r.x() - 10.5, r.z() - 10.5) <= 0.13, p.name() + " trial " + trial + " ended " + r.x() + "," + r.z());
            }
        }
    }

    @Test
    void climbsAStaircaseOfThreeBlocks() {
        TestField f = field();
        f.rect(10, 10, 20, 10, 1.0);
        f.rect(11, 10, 20, 10, 2.0);
        f.rect(12, 10, 20, 10, 3.0);
        Route route = f.route(4, 10, 12, 10, 12.5, 10.5);
        assertEquals(3, route.count(Move.JUMP));
        Result r = run(f, route, TestProfiles.FAST, 4.5, 0, 10.5, 90, 4);
        assertArrived(r, 12.5, 10.5, 0.12);
        assertEquals(3.0, r.y(), 1e-6);
        assertEquals(3, r.jumps());
    }

    @Test
    void stepsOverSlabsWithoutJumping() {
        TestField f = field();
        f.rect(5, 0, 8, 0, 0.5);
        Route route = f.route(0, 0, 10, 0, 10.5, 0.5);
        assertEquals(0, route.count(Move.JUMP));
        Result r = run(f, route, TestProfiles.NORMAL, 0.5, 0, 0.5, 0, 6);
        assertArrived(r, 10.5, 0.5, 0.12);
        assertEquals(0, r.jumps());
    }

    // ---------------------------------------------------------------- dropping

    @Test
    void dropsOneTwoAndThreeBlocksAndLandsOnTheLowerCell() {
        for (int h = 1; h <= 3; h++) {
            for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.FAST}) {
                TestField f = field();
                f.rect(-10, -10, 9, 50, h); // a plateau h high...
                f.rect(10, 5, 10, 5, 0.0);  // ...with one lower cell to step down onto (1 wide, walls of the plateau on 3 sides)
                Route route = f.route(4, 5, 10, 5, 10.5, 5.5);
                assertNotNull(route, "h " + h);
                assertEquals(1, route.count(Move.DROP), route.nodes().toString());
                Result r = run(f, route, p, 4.5, h, 5.5, 0, 12);
                assertArrived(r, 10.5, 5.5, LANDING_TOLERANCE);
                assertEquals(0.0, r.y(), 1e-6);
                assertEquals(1, r.drops());
                assertTrue(r.maxFall() <= 3.0 + 1e-6, "fell " + r.maxFall());
            }
        }
    }

    @Test
    void neverWalksOffALedgeItDoesNotMeanToDropFrom() {
        // a one block wide bridge over a void, 12 long: many starting offsets and yaws, all profiles
        for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST}) {
            for (int trial = 0; trial < 25; trial++) {
                TestField f = field();
                f.rect(-10, -10, 49, 49, TestField.VOID);
                f.rect(0, 5, 12, 5, 0.0);
                Route route = f.route(0, 5, 12, 5, 12.5, 5.5);
                assertNotNull(route);
                Random rnd = new Random(trial * 31L);
                Result r = run(f, route, p, 0.5 + rnd.nextDouble() * 0.4 - 0.2, 0, 5.5 + rnd.nextDouble() * 0.4 - 0.2, rnd.nextInt(360) - 180, trial);
                assertEquals(PathFollower.Status.ARRIVED, r.status(), p.name() + " trial " + trial + ": " + r.why());
                assertEquals(0.0, r.y(), 1e-6, p.name() + " trial " + trial + ": never fell");
                assertTrue(r.maxFall() < 0.01);
            }
        }
    }

    @Test
    void aTurnAtTheEndOfALongRunNextToAVoidDoesNotFlingThePlayerOff() {
        // sprint run along a bridge that then turns: FAST must not overshoot the corner into the void
        TestField f = field();
        f.rect(-10, -10, 49, 49, TestField.VOID);
        f.rect(0, 5, 20, 5, 0.0);
        f.rect(20, 5, 20, 12, 0.0);
        Route route = f.route(0, 5, 20, 12, 20.5, 12.5);
        assertNotNull(route);
        Result r = run(f, route, TestProfiles.FAST, 0.5, 0, 5.5, 90, 9);
        assertArrived(r, 20.5, 12.5, 0.12);
        assertEquals(0.0, r.y(), 1e-6);
    }

    @Test
    void routeAvoidsHazardEdgeCells() {
        TestField f = field();
        f.hazardRect(4, 0, 4, 0);
        Route route = f.route(0, 0, 8, 0, 8.5, 0.5);
        assertNotNull(route);
        Result r = run(f, route, TestProfiles.NORMAL, 0.5, 0, 0.5, 90, 2);
        assertArrived(r, 8.5, 0.5, 0.12);
    }

    /**
     * Bone Bottem, in the game: the walk came to the stand point 0.29 off its line and pressed forward (the view had to face the click, south) into a
     * scaffold column that stood on the neighbouring cell - the free-space model of the approach never saw the wall, so it pressed the same key for 60
     * ticks and the build stopped ("no progress for 60 ticks, 0.9 blocks still to go"). A key that moves nobody is left out; forward + a side slides along the wall.
     */
    @Test
    void anApproachAgainstAWallBesideThePointSlidesAlongItInsteadOfPressingForEver() {
        for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST}) {
            TestField f = field();
            f.set(7, 5, TestField.WALL); // the column beside the goal cell (6, 5), in the goal's row
            Route route = f.route(6, 1, 6, 5, 6.5, 5.5);
            assertNotNull(route);
            PlayerSim sim = new PlayerSim(f, 6.79, 0, 3.7, 0); // 0.29 east of the goal's line: the box (to 7.09) overlaps the wall's cell
            sim.profile = p;
            PathFollower pf = new PathFollower(route, p, f, new Random(3), false);
            pf.setFinalLook(0, 20); // the click is to the south: the view faces +z, the body must go there by W / A / S / D
            int t = 0;
            while (pf.status() == PathFollower.Status.MOVING && t < 600) {
                sim.tick(pf.tick(sim.state()));
                t++;
            }
            assertEquals(PathFollower.Status.ARRIVED, pf.status(), p.name() + ": " + pf.stuckReason() + " at " + sim.x + "," + sim.z);
            assertTrue(Math.hypot(sim.x - 6.5, sim.z - 5.5) <= 0.3, p.name() + String.format(": ended %.2f,%.2f", sim.x, sim.z));
        }
    }
    @Test
    void climbsTheOutsideRefillStairsAndTurnsOntoTheUpperPlatform() {
        TestField field = field();
        int[][] cells = {{9,15,0}, {9,17,0}, {10,17,1}, {10,16,2}, {10,15,3}, {10,14,3},
            {10,13,3}, {11,13,4}, {11,12,5}, {11,11,4}, {11,10,5}, {10,10,5}, {9,9,5}, {9,8,5}};
        Move[] moves = {Move.START, Move.WALK, Move.JUMP, Move.JUMP, Move.JUMP, Move.WALK, Move.WALK,
            Move.JUMP, Move.JUMP, Move.DROP, Move.JUMP, Move.WALK, Move.WALK, Move.WALK};
        var nodes = new java.util.ArrayList<Node>();
        for (int index = 0; index < cells.length; index++) {
            int[] cell = cells[index];
            field.set(cell[0], cell[1], cell[2]);
            nodes.add(new Node(cell[0], cell[2] - 1, cell[1], cell[0] + .5, cell[1] + .5, cell[2], moves[index], true));
        }
        Route route = new Route(nodes, 21.4);
        for (int seed = 0; seed < 10; seed++) {
            Result result = run(field, route, MovementProfile.CAREFUL, 9.49, 0, 15.60, seed * 36, seed);
            assertArrived(result, 9.5, 8.5, .15);
        }
    }
}
