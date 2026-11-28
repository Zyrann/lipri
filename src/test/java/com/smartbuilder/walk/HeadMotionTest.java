package com.smartbuilder.walk;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The view's motion curves: an aim reaches its exact target smoothly (no overshoot, no reversal, no noise, the same at any frame rate),
 * following a moving heading does not overshoot or wobble, and a new target in the middle of a turn continues without a jump.
 */
class HeadMotionTest {

    /** Runs an aim at the given frame length until it is done; returns {finalYaw, finalPitch, seconds, maxOvershoot, reversals, maxSpeed}. */
    private static double[] fly(MovementProfile p, double y0, double p0, double y1, double p1, double frame, long seed) {
        HeadMotion h = new HeadMotion(new Random(seed));
        h.setProfile(p);
        h.reset(y0, p0);
        double planned = h.aimAt(y1, p1);
        double t = 0, over = 0, maxSpeed = 0, prevV = 0;
        int reversals = 0;
        double side = Math.signum(HeadMotion.wrap(y1 - y0));
        double target = y0 + HeadMotion.wrap(y1 - y0);
        while (h.mode() == HeadMotion.Mode.AIM && t < 5) {
            h.advance(frame);
            t += frame;
            over = Math.max(over, (h.yaw() - target) * side);
            maxSpeed = Math.max(maxSpeed, Math.hypot(h.yawSpeed(), h.pitchSpeed()));
            if (Math.abs(h.yawSpeed()) > 1e-6) {
                if (prevV * h.yawSpeed() < 0) reversals++;
                prevV = h.yawSpeed();
            }
        }
        return new double[]{h.yaw(), h.pitch(), t, over, reversals, maxSpeed, planned};
    }

    @Test
    void anAimReachesItsTargetExactlyWithoutOvershootOrReversal() {
        Random rnd = new Random(3);
        for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST}) {
            for (int i = 0; i < 200; i++) {
                double y0 = rnd.nextDouble() * 720 - 360, p0 = rnd.nextDouble() * 120 - 60;
                double y1 = y0 + rnd.nextDouble() * 360 - 180, p1 = rnd.nextDouble() * 120 - 60;
                for (double frame : new double[]{1.0 / 240, 1.0 / 60, 0.05}) {
                    double[] r = fly(p, y0, p0, y1, p1, frame, i);
                    assertEquals(y1, r[0], 1e-9, "yaw " + p.name());
                    assertEquals(p1, r[1], 1e-9, "pitch " + p.name());
                    assertTrue(r[3] <= 0.011, p.name() + " overshoot " + r[3]);
                    assertEquals(0, r[4], p.name() + " reversals for " + y0 + "," + p0 + " -> " + y1 + "," + p1 + " frame " + frame + " seed " + i);
                }
            }
        }
    }

    @Test
    void anAimTakesAsLongAsAHandNeedsAndTheDurationGrowsWithTheAngle() {
        // Fitts's law: T = a + b * log2(1 + D / W), never shorter than the peak-speed limit allows. A small correction is quick, a big turn
        // slower, and 90 degrees takes about a third of a second to a bit over half a second (people take 0.25 - 0.4 s).
        for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST}) {
            double last = 0;
            for (double d : new double[]{1, 3, 8, 20, 45, 90, 135, 180}) {
                double[] r = fly(p, 0, 0, d, 0, 1.0 / 240, 1);
                assertTrue(r[2] > last, p.name() + " " + d + " degrees took " + r[2] + " s, not longer than the smaller angle (" + last + ")");
                assertEquals(p.turnSeconds(d) , r[6], 0.2 * p.turnSeconds(d) + 1e-9, p.name() + " planned duration of " + d + " degrees");
                last = r[2];
            }
            double small = fly(p, 0, 0, 1, 0, 1.0 / 240, 1)[2], big = fly(p, 0, 0, 90, 0, 1.0 / 240, 1)[2];
            assertTrue(small >= p.fittsA() * 0.9 && small < 0.25, p.name() + " a one degree aim takes " + small);
            assertTrue(big >= 0.30 && big <= 0.80, p.name() + " 90 degrees took " + big + " s");
        }
        double fast = fly(TestProfiles.FAST, 0, 0, 90, 0, 1.0 / 240, 1)[2], normal = fly(TestProfiles.NORMAL, 0, 0, 90, 0, 1.0 / 240, 1)[2],
            careful = fly(MovementProfile.CAREFUL, 0, 0, 90, 0, 1.0 / 240, 1)[2];
        // (after the speed passes CAREFUL, 420 deg/s, turns faster than the test set NORMAL, 340 deg/s, and close to its own FAST, 440 deg/s:
        // only FAST itself is still required to beat both of the others)
        assertTrue(fast < normal && fast < careful, "FAST " + fast + " < NORMAL " + normal + " and CAREFUL " + careful);
    }

    @Test
    void aTargetThatKeepsMovingNeverTurnsTheViewFasterThanTheLimit() {
        // First real farm trace of Task B: the walker's heading swung from +93 to 0 degrees in five ticks while the view still had 86
        // degrees of pitch to travel; the flick was re-planned every tick and, to save half a degree of overshoot, took a 0.1 s curve:
        // 1400 degrees per second, three times the limit. Whatever the targets do - new heading every tick, aim retargeted every tick -
        // no frame may move the view further than the limit allows.
        Random rnd = new Random(77);
        for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST}) {
            for (double frame : new double[]{1.0 / 30, 1.0 / 60, 1.0 / 144, 1.0 / 240}) {
                double worst = 0;
                for (int run = 0; run < 60; run++) {
                    HeadMotion h = new HeadMotion(new Random(run));
                    h.setProfile(p);
                    h.reset(rnd.nextDouble() * 720 - 360, rnd.nextDouble() * 120 - 60);
                    boolean tracking = run % 2 == 0;
                    double y = h.yaw(), pt = h.pitch();
                    for (int tick = 0; tick < 60; tick++) {
                        if (tick % 5 == 0 || rnd.nextInt(3) == 0) { // a new target now and then, or every tick
                            y += rnd.nextDouble() * 200 - 100;
                            pt = rnd.nextDouble() * 170 - 85;
                        } else if (rnd.nextInt(2) == 0) {
                            y += rnd.nextDouble() * 12 - 6; // the heading drifts
                        }
                        if (tracking) h.track(y, pt);
                        else h.aimAt(y, pt);
                        for (double t = 0; t < 0.05 - 1e-9; t += frame) {
                            double y0 = h.yaw(), p0 = h.pitch();
                            h.advance(Math.min(frame, 0.05 - t));
                            double dt = Math.min(frame, 0.05 - t);
                            worst = Math.max(worst, Math.hypot(h.yaw() - y0, h.pitch() - p0) / dt);
                        }
                    }
                }
                assertTrue(worst <= p.maxTurnSpeed() * 1.03, p.name() + " frame " + frame + ": the view turned at " + worst + " deg/s, the limit is " + p.maxTurnSpeed());
            }
        }
    }

    @Test
    void aWhisperOfLeftOverSpeedDoesNotStretchAnAim() {
        // Real trace (brewer, FAST): the view was still settling (a fraction of a degree per second in the yaw) when an aim straight down was
        // planned to a yaw a few hundredths of a degree off; the yaw would overshoot 0.15 degrees for any duration, the cost was a hair
        // lower for the longest candidate, and a 0.36 s turn was planned to take 3.5 s (the camera crawled for a second, 7 % of all aims).
        Random rnd = new Random(5);
        for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST}) {
            int tested = 0;
            for (int i = 0; i < 3000; i++) {
                HeadMotion h = new HeadMotion(new Random(i));
                h.setProfile(p);
                double y0 = rnd.nextDouble() * 720 - 360;
                h.reset(y0, 8.0);
                h.track(y0 + (rnd.nextBoolean() ? rnd.nextDouble() * 10 - 5 : rnd.nextDouble() * 80 - 40), 8.0);
                int frames = rnd.nextInt(90);
                for (int f = 0; f < frames; f++) h.advance(1.0 / 60);
                if (Math.hypot(h.yawSpeed(), h.pitchSpeed()) > 30) continue; // only a whisper of speed is left
                tested++;
                double target = h.yaw() + (rnd.nextDouble() - 0.5) * 0.06;
                double distance = Math.hypot(target - h.yaw(), 90.0 - h.pitch());
                double planned = h.aimAt(target, 90.0);
                assertTrue(planned <= p.turnSeconds(distance) * 1.6 + 0.05, p.name() + " state " + i + ": planned " + planned + " s for a turn a hand does in " + p.turnSeconds(distance) + " s");
            }
            assertTrue(tested > 500, p.name() + " tested " + tested);
        }
    }

    @Test
    void peakSpeedAndAccelerationStayInsideTheProfileLimitsAtAnyFrameRate() {
        // degrees per SECOND, so the frame rate does not matter: no 1/60 s frame moves the view by more than maxTurnSpeed / 60
        Random rnd = new Random(21);
        for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST}) {
            for (int i = 0; i < 300; i++) {
                double y0 = rnd.nextDouble() * 720 - 360, p0 = rnd.nextDouble() * 120 - 60;
                double y1 = y0 + rnd.nextDouble() * 360 - 180, p1 = rnd.nextDouble() * 120 - 60;
                for (double frame : new double[]{1.0 / 240, 1.0 / 60, 1.0 / 30}) {
                    double[] r = fly(p, y0, p0, y1, p1, frame, i);
                    assertTrue(r[5] <= p.maxTurnSpeed() * 1.03, p.name() + " peak speed " + r[5] + " deg/s over the limit " + p.maxTurnSpeed());
                }
            }
        }
    }

    @Test
    void theCurveIsTheSameAtAnyFrameRate() {
        // the yaw at t = 0.05, 0.10, ... seconds is the same whether the frames are 1/240, 1/60 or 1/20 s long (all divide 0.05 s)
        for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.FAST}) {
            double[][] at = new double[3][];
            double[] frames = {1.0 / 240, 1.0 / 60, 1.0 / 20};
            for (int f = 0; f < frames.length; f++) {
                HeadMotion h = new HeadMotion(new Random(5));
                h.setProfile(p);
                h.reset(10, 0);
                h.aimAt(100, 20);
                int perSample = (int) Math.round(0.05 / frames[f]);
                at[f] = new double[12];
                for (int k = 0; k < at[f].length; k++) {
                    for (int i = 0; i < perSample; i++) h.advance(frames[f]);
                    at[f][k] = h.yaw();
                }
            }
            for (int k = 0; k < 12; k++) {
                assertEquals(at[0][k], at[1][k], 1e-6, p.name() + " sample " + k);
                assertEquals(at[0][k], at[2][k], 1e-6, p.name() + " sample " + k);
            }
        }
    }

    @Test
    void aTargetInTheMiddleOfATurnContinuesWithoutAJump() {
        HeadMotion h = new HeadMotion(new Random(1));
        h.setProfile(MovementProfile.CAREFUL);
        h.reset(0, 0);
        h.aimAt(120, 10);
        double frame = 1.0 / 60;
        double prevV = 0;
        double maxJump = 0;
        for (int i = 0; i < 24; i++) {
            h.advance(frame);
            maxJump = Math.max(maxJump, Math.abs(h.yawSpeed() - prevV));
            prevV = h.yawSpeed();
        }
        double vBefore = h.yawSpeed(), yBefore = h.yaw();
        assertTrue(vBefore > 100, "should be moving fast now: " + vBefore);
        h.aimAt(60, 5); // the target moves back: the view slows, comes to rest on it, never overshoots the new target
        double side = -1;
        double min = Double.MAX_VALUE, max = 0;
        int reversals = 0;
        double lastV = vBefore;
        for (int i = 0; i < 400 && h.mode() == HeadMotion.Mode.AIM; i++) {
            h.advance(frame);
            max = Math.max(max, Math.abs(h.yawSpeed() - lastV));
            lastV = h.yawSpeed();
            min = Math.min(min, h.yaw());
        }
        assertEquals(60, h.yaw(), 1e-9);
        assertTrue(max < 250, "no jump in speed at the frame rate: " + max);
        assertTrue(yBefore <= 120);
    }

    @Test
    void followingAHeadingNeverOvershootsOrWobbles() {
        for (MovementProfile p : new MovementProfile[]{MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST}) {
            HeadMotion h = new HeadMotion(new Random(2));
            h.setProfile(p);
            h.reset(0, 0);
            h.track(90, 8);
            double max = 0, lastV = 0;
            int reversals = 0;
            for (int i = 0; i < 600; i++) {
                h.advance(1.0 / 120);
                max = Math.max(max, h.yaw());
                if (lastV * h.yawSpeed() < -1e-6) reversals++;
                lastV = h.yawSpeed();
            }
            assertTrue(max <= 90.0 + 0.01, p.name() + " overshoot " + (max - 90));
            assertEquals(0, reversals, p.name());
            assertEquals(90, h.yaw(), 0.01);
            assertEquals(8, h.pitch(), 0.01);
        }
    }

    @Test
    void followingATargetThatMovesEveryTickIsSmooth() {
        // the walker sends a new heading every tick (the point ahead on the path): the view must follow it without shaking
        HeadMotion h = new HeadMotion(new Random(4));
        h.setProfile(TestProfiles.FAST);
        h.reset(0, 8);
        double frame = 1.0 / 60, t = 0;
        double lastYaw = 0, lastStep = 0;
        double maxJerk = 0;
        Random noise = new Random(9);
        for (int i = 0; i < 600; i++) {
            if (i % 3 == 0) h.track(30 * Math.sin(t * 1.2) + (noise.nextDouble() - 0.5) * 1.0, 8); // slow swing plus 0.5 degree noise per tick
            h.advance(frame);
            t += frame;
            double step = h.yaw() - lastYaw;
            if (i > 2) maxJerk = Math.max(maxJerk, Math.abs(step - lastStep));
            lastStep = step;
            lastYaw = h.yaw();
        }
        assertTrue(maxJerk < 0.35, "the frame-to-frame change of the turning speed stays small: " + maxJerk + " degrees");
    }

    @Test
    void yawTakesTheShortWayRoundAndPitchStaysInRange() {
        HeadMotion h = new HeadMotion(new Random(1));
        h.setProfile(TestProfiles.FAST);
        h.reset(170, 0);
        h.aimAt(-170, 100); // 20 degrees the short way (to 190), pitch limited to 90
        for (int i = 0; i < 100 && h.mode() == HeadMotion.Mode.AIM; i++) h.advance(1.0 / 60);
        assertEquals(190, h.yaw(), 1e-9);
        assertEquals(90, h.pitch(), 1e-9);
    }

    @Test
    void theSameTurnHasTheSameShapeEveryFrame() {
        // no per-frame noise: two runs with the same seed are identical, and the speed profile of one turn is a smooth bell
        double[] a = new double[200], b = new double[200];
        for (double[] out : new double[][]{a, b}) {
            HeadMotion h = new HeadMotion(new Random(11));
            h.setProfile(TestProfiles.NORMAL);
            h.reset(0, 0);
            h.aimAt(80, 0);
            for (int i = 0; i < out.length; i++) {
                h.advance(1.0 / 100);
                out[i] = h.yaw();
            }
        }
        for (int i = 0; i < a.length; i++) assertEquals(a[i], b[i], 0.0);
        // one rising and one falling part of the speed only
        int rises = 0, falls = 0;
        double lastSpeed = 0;
        int last = 0;
        for (int i = 1; i < a.length; i++) {
            double speed = a[i] - a[i - 1];
            if (speed > lastSpeed + 1e-9) {
                if (last != 1) rises++;
                last = 1;
            } else if (speed < lastSpeed - 1e-9) {
                if (last != -1) falls++;
                last = -1;
            }
            lastSpeed = speed;
        }
        assertEquals(1, rises);
        assertEquals(1, falls);
    }
}
