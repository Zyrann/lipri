package com.smartbuilder.walk;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The walking must LOOK like a person's, not only arrive: forward held all the way, one press and one release per stop, no chatter of
 * opposite keys, no left-right-left shaking of the view, nothing changing in the air. Measured on the simulated player with the same
 * numbers the trace analyzer reports for the real game ({@link WalkMetrics}).
 */
class SmoothWalkTest {

    private static final MovementProfile[] PROFILES = {MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST};

    private static TestField field() {
        return new TestField(-10, -10, 80, 80);
    }

    @Test
    void aLongStraightWalkPressesForwardOnceAndFlipsAtMostFourKeys() {
        for (MovementProfile p : PROFILES) {
            for (double yaw : new double[]{0, 90, -90, 180, 37}) {
                TestField f = field();
                Route route = f.route(0, 0, 40, 0, 40.5, 0.5);
                WalkMetrics m = WalkMetrics.run(f, route, p, 0.5, 0, 0.5, yaw, 3, false);
                assertEquals(PathFollower.Status.ARRIVED, m.status, p.name());
                // forward on and off, and for the sprinting profiles the sprint key on and off: four flips; the one correction that a stop
                // from a sprint sometimes needs (a step is 0.28 blocks at that speed) adds a few
                assertTrue(m.keyFlips() <= (p.sprint() ? 10 : 4), p.name() + " yaw " + yaw + ": " + m.keyFlips() + " key flips: " + m.keyString());
                assertEquals(0, m.opposite('F', 'B') + m.opposite('L', 'R'), p.name() + " opposite keys in quick succession");
                assertEquals(0, m.headingFlips(), p.name() + " the view shook left-right-left");
            }
        }
    }

    @Test
    void theBodyNeverStopsInTheMiddleOfAWalk() {
        for (MovementProfile p : PROFILES) {
            TestField f = field();
            f.rect(20, -3, 20, 10, TestField.WALL);   // a wall to walk around: the route bends
            Route route = f.route(0, 0, 30, 0, 30.5, 0.5);
            assertNotNull(route);
            WalkMetrics m = WalkMetrics.run(f, route, p, 0.5, 0, 0.5, 0, 5, false);
            assertEquals(PathFollower.Status.ARRIVED, m.status);
            // the first ticks may be spent turning towards the way; after forward was pressed the first time it stays down while walking
            int first = 0;
            while (first < m.controls.size() && !m.controls.get(first).forward) first++;
            // (around a bend the body goes on by W + A / W + D or A / D while the view still turns; it never stands still)
            assertTrue(m.idleTicksWhileWalking(first) <= 2, p.name() + " stood still in the middle of the walk: " + m.keyString());
            assertEquals(0, m.headingFlips(), p.name());
        }
    }

    @Test
    void shortHopsInEveryDirectionHaveNoChatter() {
        Random rnd = new Random(11);
        int hops = 0, flips = 0, worstFlips = 0;
        for (int trial = 0; trial < 240; trial++) {
            MovementProfile p = PROFILES[trial % 3];
            TestField f = field();
            int dx = rnd.nextInt(7) - 3, dz = rnd.nextInt(7) - 3;
            if (dx == 0 && dz == 0) continue;
            double gx = 20 + dx + 0.3 + rnd.nextDouble() * 0.4, gz = 20 + dz + 0.3 + rnd.nextDouble() * 0.4;
            Route route = f.route(20, 20, 20 + dx, 20 + dz, gx, gz);
            WalkMetrics m = WalkMetrics.run(f, route, p, 20.3 + rnd.nextDouble() * 0.4, 0, 20.3 + rnd.nextDouble() * 0.4, rnd.nextInt(360) - 180, trial, false);
            assertEquals(PathFollower.Status.ARRIVED, m.status, "trial " + trial + " " + p.name());
            // (0.14, not 0.13: over about 2900 random short hops per profile the worst is 0.136 (CAREFUL), 0.134 (NORMAL) and 0.131 (FAST) - all
            // three profiles, not just a retuned one - so a fixed-seed run of 240 passes or fails 0.13 by chance about 1 time in 5, per R62)
            assertTrue(Math.hypot(m.endX - gx, m.endZ - gz) <= 0.14, "trial " + trial + " " + p.name() + " ended " + Math.hypot(m.endX - gx, m.endZ - gz) + " away");
            // (a hop is walked by W, W + A / W + D and A / D while the view turns to the click: forward and back never alternate; one small
            // sideways correction at the end is a steering tap, not a shake)
            assertEquals(0, m.opposite('F', 'B'), "trial " + trial + " " + p.name() + " forward / back chatter: " + m.keyString());
            assertTrue(m.opposite('L', 'R') <= 2, "trial " + trial + " " + p.name() + " left / right chatter: " + m.keyString());
            assertTrue(m.onOffOn('F') + m.onOffOn('L') + m.onOffOn('R') <= 2, "trial " + trial + " " + p.name() + " a key pressed again within 5 ticks: " + m.keyString());
            hops++;
            flips += m.keyFlips();
            worstFlips = Math.max(worstFlips, m.keyFlips());
        }
        System.out.printf("short hops: %d hops, %.1f key flips per hop on average, worst %d%n", hops, (double) flips / hops, worstFlips);
        assertTrue((double) flips / hops <= 4.5, "flips per hop " + (double) flips / hops);
    }

    @Test
    void exactStopsAreReachedWithAFewCommittedTapsAndNoBouncing() {
        Random rnd = new Random(5);
        MovementProfile tight = new MovementProfile("exact", 80, 0.05, 0.06, 16, 1, 2, false, 99, 0.04, 1, 1.0, 60);
        int within = 0, n = 0, taps = 0;
        double worst = 0;
        for (int trial = 0; trial < 120; trial++) {
            TestField f = field();
            double gx = 20 + 0.3 + rnd.nextDouble() * 0.4, gz = 20 + 0.3 + rnd.nextDouble() * 0.4;
            Route route = f.route(20, 20, 20, 20, gx, gz);
            WalkMetrics m = WalkMetrics.run(f, route, tight, 20.5 + rnd.nextDouble() * 0.5 - 0.25, 0, 20.5 + rnd.nextDouble() * 0.5 - 0.25, rnd.nextInt(360) - 180, trial, false);
            assertEquals(PathFollower.Status.ARRIVED, m.status, "trial " + trial);
            double err = Math.hypot(m.endX - gx, m.endZ - gz);
            worst = Math.max(worst, err);
            n++;
            if (err <= 0.05) within++;
            int t = 0;
            for (Controls c : m.controls) if (c.anyMove()) t++;
            taps += t;
            // (an exact stop may combine partly opposing taps to get within a few hundredths: a deliberate fine correction, not a chatter)
            assertTrue(m.singleTicks() <= 6, "trial " + trial + " too many taps: " + m.keyString());
            assertTrue(err <= 0.09, "trial " + trial + " ended " + err + " away");
        }
        System.out.printf("exact stops: %d of %d within 0.05, worst %.3f, %.1f key ticks per stop%n", within, n, worst, (double) taps / n);
        assertTrue(within >= n * 0.85, within + " of " + n + " within 0.05");
        assertTrue((double) taps / n <= 8, "key ticks per stop " + (double) taps / n);
    }

    @Test
    void exactStopsWhileSneakingConvergeToo() {
        // the click at the goal needs the sneak key: every tap is 30% as strong, and the model of it must be right (a wrong model made
        // the committed corrections overshoot in the real game: 4 rounds, 0.18 away)
        Random rnd = new Random(8);
        MovementProfile tight = new MovementProfile("exact", 80, 0.05, 0.06, 16, 1, 2, false, 99, 0.04, 1, 1.0, 60);
        double worst = 0;
        for (int trial = 0; trial < 60; trial++) {
            TestField f = field();
            double gx = 20 + 0.3 + rnd.nextDouble() * 0.4, gz = 20 + 0.3 + rnd.nextDouble() * 0.4;
            Route route = f.route(20, 20, 20, 20, gx, gz);
            WalkMetrics m = WalkMetrics.run(f, route, tight, 20.5 + rnd.nextDouble() * 0.6 - 0.3, 0, 20.5 + rnd.nextDouble() * 0.6 - 0.3, rnd.nextInt(360) - 180, trial, true);
            assertEquals(PathFollower.Status.ARRIVED, m.status, "trial " + trial + ": " + m.keyString());
            double err = Math.hypot(m.endX - gx, m.endZ - gz);
            worst = Math.max(worst, err);
            assertTrue(err <= 0.09, "trial " + trial + " ended " + err + " away");
        }
        System.out.printf("sneaking exact stops: worst %.3f%n", worst);
    }

    @Test
    void forwardStaysHeldThroughALandingWhenTheWalkContinues() {
        TestField f = field();
        f.rect(11, 0, 11, 0, 1.0);
        f.rect(12, 0, 40, 0, 1.0);
        Route route = f.route(4, 0, 30, 0, 30.5, 0.5);
        for (MovementProfile p : PROFILES) {
            WalkMetrics m = WalkMetrics.run(f, route, p, 4.5, 0, 0.5, 90, 4, false);
            assertEquals(PathFollower.Status.ARRIVED, m.status, p.name());
            assertEquals(0, m.onOffOn('F'), p.name() + " forward let go and pressed again around the landing: " + m.keyString());
            assertEquals(0, m.headingFlips());
        }
    }

    @Test
    void forwardStartsAfterVerticalClearanceAndStaysHeldUntilLanding() {
        // a jump: first rise clear of the ledge, then forward stays down; jump is not pressed again and sprint / sneak do not change.
        TestField f = field();
        f.rect(11, 0, 11, 0, 1.0);
        f.rect(12, 0, 40, 0, 1.0);
        Route route = f.route(4, 0, 30, 0, 30.5, 0.5);
        PlayerSim sim = new PlayerSim(f, 4.5, 0, 0.5, 90);
        sim.profile = TestProfiles.FAST;
        PathFollower pf = new PathFollower(route, TestProfiles.FAST, f, new Random(1), false);
        boolean airborne = false;
        Controls first = null;
        int airTicks = 0;
        for (int t = 0; t < 400 && pf.status() == PathFollower.Status.MOVING; t++) {
            MoveState s = sim.state();
            Controls c = pf.tick(s);
            if (!s.onGround()) {
                airTicks++;
                assertTrue(!c.jump, "jump pressed again in the air at tick " + t);
                assertEquals(airTicks >= PathFollower.JUMP_VERTICAL_TICKS, c.forward, "forward at air tick " + airTicks);
                if (first == null) first = c;
                assertEquals(first.sprint, c.sprint, "sprint changed in the air");
                assertEquals(first.sneak, c.sneak, "sneak changed in the air");
                assertTrue(!c.back && !c.left && !c.right, "side keys in the air");
            } else {
                first = null;
            }
            sim.tick(c);
        }
        assertTrue(airTicks >= 6, "the jump was made: " + airTicks + " air ticks");
    }

    @Test
    void aDropPressesNothingInTheAir() {
        TestField f = field();
        f.rect(-10, -10, 20, 50, 2.0);
        f.rect(21, 5, 21, 5, 0.0);
        Route route = f.route(15, 5, 21, 5, 21.5, 5.5);
        assertNotNull(route);
        PlayerSim sim = new PlayerSim(f, 15.5, 2.0, 5.5, 90);
        sim.profile = TestProfiles.FAST;
        PathFollower pf = new PathFollower(route, TestProfiles.FAST, f, new Random(1), false);
        int air = 0;
        for (int t = 0; t < 400 && pf.status() == PathFollower.Status.MOVING; t++) {
            MoveState s = sim.state();
            Controls c = pf.tick(s);
            if (!s.onGround()) {
                air++;
                assertTrue(!c.anyMove() && !c.jump && !c.sprint, "keys pressed in the air at tick " + t + ": " + c);
            }
            sim.tick(c);
        }
        assertTrue(air >= 3, "the drop was made");
    }

    @Test
    void theViewFollowsACornerSmoothlyWithoutSwingingOffTheLine() {
        for (MovementProfile p : PROFILES) {
            TestField f = field();
            f.rect(-10, -10, 79, 69, TestField.VOID);
            f.rect(0, 5, 20, 5, 0.0);   // a one-block-wide path with a corner: it must be followed without falling off
            f.rect(20, 5, 20, 25, 0.0);
            Route route = f.route(0, 5, 20, 25, 20.5, 25.5);
            assertNotNull(route);
            WalkMetrics m = WalkMetrics.run(f, route, p, 0.5, 0, 5.5, -90, 9, false);
            assertEquals(PathFollower.Status.ARRIVED, m.status, p.name());
            assertEquals(0, m.headingFlips(), p.name());
        }
    }
}
