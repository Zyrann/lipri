package com.smartbuilder.walk;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The acceptance numbers of the human-aim pass (Task B), measured on the simulated player exactly like tools/analyze_trace.py measures
 * the real trace, per profile:
 * <ul>
 * <li>the view never turns faster than the profile's limit in degrees per SECOND, so no frame of a 60 fps screen moves it by more than
 *     limit / 60 (FAST at most 8 degrees, the other profiles less);</li>
 * <li>a turn takes as long as a hand takes (Fitts's law) - covered in {@link HeadMotionTest};</li>
 * <li>no overshoot, no sway of the view after a corner on a one block wide path;</li>
 * <li>at most one correction tap at the end of a stop.</li>
 * </ul>
 */
class AimAcceptanceTest {
    private static final MovementProfile[] PROFILES = {MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST};
    /** The walk of the last stop that needed more than one tap (for the failure message). */
    private String worstTrace = "";
    private static String lastHop = "";
    /** The per-frame jump at 60 fps each profile must stay under: its own speed limit / 60, plus 3 % slack for floating-point roundoff. */
    private static double jumpLimit(MovementProfile p) {
        return p.maxTurnSpeed() / 60.0 * 1.03;
    }

    /** A short hop from the middle of a cell to a spot in a cell up to 3 away, as the executor asks for between two clicks. */
    private static WalkMetrics hop(MovementProfile p, Random rnd, int trial) {
        return hop(p, rnd, trial, false, false);
    }

    /**
     * The same hop as the executor makes it: {@code look} = the view turns to the look of the click that comes next while he walks (a random
     * yaw and pitch), {@code sneak} = the click needs the sneak key (the last stretch is walked sneaking: a tap moves him 0.065 blocks).
     */
    private static WalkMetrics hop(MovementProfile p, Random rnd, int trial, boolean look, boolean sneak) {
        TestField f = new TestField(-10, -10, 80, 80);
        int dx, dz;
        do {
            dx = rnd.nextInt(7) - 3;
            dz = rnd.nextInt(7) - 3;
        } while (dx == 0 && dz == 0);
        double gx = 20 + dx + 0.3 + rnd.nextDouble() * 0.4, gz = 20 + dz + 0.3 + rnd.nextDouble() * 0.4;
        Route route = f.route(20, 20, 20 + dx, 20 + dz, gx, gz);
        double sx = 20.3 + rnd.nextDouble() * 0.4, sz = 20.3 + rnd.nextDouble() * 0.4;
        int yaw = rnd.nextInt(360) - 180;
        double fy = look ? rnd.nextInt(360) - 180 : Double.NaN, fp = look ? rnd.nextInt(120) - 50 : Double.NaN;
        lastHop = String.format(java.util.Locale.ROOT, "hop (%d,%d) goal %.3f,%.3f start %.3f,%.3f yaw %d look %.0f/%.0f sneak %s", dx, dz, gx, gz, sx, sz, yaw, fy, fp, sneak);
        return WalkMetrics.run(f, route, p, sx, 0, sz, yaw, trial, sneak, fy, fp);
    }

    @Test
    void noFrameOfAScreenMovesTheViewMoreThanTheLimitAndTheSpeedNeverPassesIt() {
        Random rnd = new Random(31);
        for (MovementProfile p : PROFILES) {
            double worstJump = 0, worstSpeed = 0;
            List<Double> p95s = new ArrayList<>();
            for (int trial = 0; trial < 150; trial++) {
                WalkMetrics m = hop(p, rnd, trial);
                assertEquals(PathFollower.Status.ARRIVED, m.status, p.name() + " hop " + trial);
                worstJump = Math.max(worstJump, m.maxFrameJump());
                worstSpeed = Math.max(worstSpeed, m.viewSpeedPercentile(100));
                p95s.add(m.viewSpeedPercentile(95));
            }
            double p95 = p95s.stream().mapToDouble(Double::doubleValue).average().orElse(0);
            System.out.printf("AIM %-8s max %.0f deg/s, mean p95 of a hop %.0f deg/s, biggest frame at 60 fps %.2f degrees (limit %.1f)%n", p.name(), worstSpeed, p95, worstJump, jumpLimit(p));
            assertTrue(worstJump <= jumpLimit(p), p.name() + " a frame moved the view " + worstJump + " degrees");
            assertTrue(worstSpeed <= p.maxTurnSpeed() * 1.03, p.name() + " the view turned at " + worstSpeed + " deg/s, the limit is " + p.maxTurnSpeed());
        }
    }

    @Test
    void aStopNeedsAtMostOneCorrectionTap() {
        Random rnd = new Random(41);
        for (MovementProfile p : PROFILES) {
            int stops = 0, none = 0, one = 0, more = 0, worst = 0, notArrived = 0;
            for (int trial = 0; trial < 900; trial++) {
                // a third of the stops as they really are: the view turning to the next click while he walks, a third of those sneaking
                WalkMetrics m = hop(p, rnd, trial, trial % 3 != 0, trial % 3 == 2);
                if (m.status != PathFollower.Status.ARRIVED) {
                    if (notArrived++ < 2) System.out.printf("NOTARRIVED %s trial %d %s: %s | %s%n", p.name(), trial, lastHop, m.status, m.stuckReason);
                    continue;
                }
                int taps = m.correctionPresses();
                if (taps > 1) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < m.states.size(); i++) {
                        double[] st = m.states.get(i);
                        sb.append(String.format("%n   n=%d x=%.3f z=%.3f v=(%.3f,%.3f) yaw=%.1f keys=%s %s", i, st[0], st[1], st[2], st[3], st[4], WalkMetrics.keys(m.controls.get(i)), m.phases.get(i)));
                    }
                    worstTrace = p.name() + " trial " + trial + " " + lastHop + " ends at " + m.endX + "," + m.endZ + sb;
                }
                stops++;
                worst = Math.max(worst, taps);
                if (taps == 0) none++;
                else if (taps == 1) one++;
                else more++;
            }
            System.out.printf("TAPS %-8s %d stops: %d without a tap, %d with one, %d with more (worst %d)%n", p.name(), stops, none, one, more, worst);
            assertTrue(stops >= 870, p.name() + " " + stops + " of 900 hops arrived");
            assertEquals(0, more, p.name() + " stops that needed more than one correction tap: " + worstTrace);
        }
    }

    @Test
    void aDetourDoesNotTurnTheViewTheWrongWayFirst() {
        // Real farm trace (FAST): a U-shaped leg - 1 block east, 2 south, 1 west - with the view already facing south. The view looked at
        // the first block, swung 30 degrees towards the east, and came back through south to the west. It must look ahead over several
        // blocks (the way it is going, not the way of the first step) and turn ONE way: the view's travel is not much more than the net turn.
        double[][] pts = {{0.5, 0.5}, {1.5, 0.5}, {1.5, 2.5}, {0.5, 2.5}};
        for (MovementProfile p : PROFILES) {
            TestField f = new TestField(-10, -10, 40, 40);
            List<Node> nodes = new ArrayList<>();
            double len = 0;
            for (int i = 0; i < pts.length; i++) {
                nodes.add(new Node((int) Math.floor(pts[i][0]), -1, (int) Math.floor(pts[i][1]), pts[i][0], pts[i][1], 0.0, i == 0 ? Move.START : Move.WALK, true));
                if (i > 0) len += Math.hypot(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]);
            }
            double yaw0 = -19.7;
            WalkMetrics m = WalkMetrics.run(f, new Route(nodes, len), p, 0.5, 0, 0.5, yaw0, 5, false);
            assertEquals(PathFollower.Status.ARRIVED, m.status, p.name());
            double travel = 0, prev = m.states.get(0)[4], last = prev;
            for (double[] s : m.states) {
                travel += Math.abs(PathFollower.wrap(s[4] - prev));
                prev = s[4];
                last = s[4];
            }
            double net = Math.abs(PathFollower.wrap(last - yaw0));
            System.out.printf("DETOUR %-8s the view turned %.0f degrees to get %.0f degrees round%n", p.name(), travel, net);
            assertTrue(travel <= net * 1.25 + 8, p.name() + " the view turned " + travel + " degrees for a net turn of " + net);
        }
    }

    @Test
    void noSwayAfterCornersOnAOneBlockWidePath() {
        double[][][] paths = {
            {{0.5, 5.5}, {12.5, 5.5}, {12.5, 17.5}},                                                   // 90 degrees
            {{0.5, 5.5}, {12.5, 5.5}, {5.5, 12.5}},                                                    // 135 degrees
            {{0.5, 5.5}, {6.5, 5.5}, {6.5, 11.5}, {12.5, 11.5}, {12.5, 17.5}, {18.5, 17.5}},           // S curve
        };
        for (MovementProfile p : PROFILES) {
            for (double[][] pts : paths) {
                TestField f = new TestField(-10, -10, 80, 80);
                f.rect(-10, -10, 69, 69, TestField.VOID);
                for (int i = 0; i + 1 < pts.length; i++) {
                    double dx = pts[i + 1][0] - pts[i][0], dz = pts[i + 1][1] - pts[i][1];
                    int n = (int) Math.ceil(Math.hypot(dx, dz) * 8);
                    for (int k = 0; k <= n; k++) {
                        double x = pts[i][0] + dx * k / n, z = pts[i][1] + dz * k / n;
                        for (int cx = (int) Math.floor(x - 0.5); cx <= (int) Math.floor(x + 0.5); cx++) {
                            for (int cz = (int) Math.floor(z - 0.5); cz <= (int) Math.floor(z + 0.5); cz++) {
                                if (Math.hypot(cx + 0.5 - x, cz + 0.5 - z) <= 1.0) f.set(cx, cz, 0.0);
                            }
                        }
                    }
                }
                List<Node> nodes = new ArrayList<>();
                double len = 0;
                for (int i = 0; i < pts.length; i++) {
                    nodes.add(new Node((int) Math.floor(pts[i][0]), -1, (int) Math.floor(pts[i][1]), pts[i][0], pts[i][1], 0.0, i == 0 ? Move.START : Move.WALK, true));
                    if (i > 0) len += Math.hypot(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]);
                }
                WalkMetrics m = WalkMetrics.run(f, new Route(nodes, len), p, pts[0][0], 0, pts[0][1], PathFollower.yawToward(pts[1][0] - pts[0][0], pts[1][1] - pts[0][1]), 7, false);
                assertEquals(PathFollower.Status.ARRIVED, m.status, p.name());
                assertEquals(0, m.swayFlips(), p.name() + " the view swung past a steady heading and back");
                assertTrue(m.maxFrameJump() <= jumpLimit(p), p.name() + " a frame moved the view " + m.maxFrameJump() + " degrees");
            }
        }
    }
}
