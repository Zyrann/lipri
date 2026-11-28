package com.smartbuilder.walk;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sharp corners on a narrow path over a void (the farm's walkways): the view must turn fast enough that the player does not swing wide
 * of the corner, the edge guard must never have to brake (a brake plus sneak at every corner was the worst stutter in the Stage 4 farm
 * trace once the view was smoothed), forward stays held, the view never turns back on itself, and nobody falls.
 */
class CornerTest {

    private static final MovementProfile[] PROFILES = {MovementProfile.CAREFUL, TestProfiles.NORMAL, TestProfiles.FAST};

    /** A polyline of points (cell centres); a floor band of about one block wide along it, void everywhere else. */
    private static TestField band(double[][] pts, double halfWidth) {
        TestField f = new TestField(-10, -10, 80, 80);
        f.rect(-10, -10, 69, 69, TestField.VOID);
        for (int i = 0; i + 1 < pts.length; i++) {
            double dx = pts[i + 1][0] - pts[i][0], dz = pts[i + 1][1] - pts[i][1];
            int n = (int) Math.ceil(Math.hypot(dx, dz) * 8);
            for (int k = 0; k <= n; k++) {
                double x = pts[i][0] + dx * k / n, z = pts[i][1] + dz * k / n;
                for (int cx = (int) Math.floor(x - halfWidth); cx <= (int) Math.floor(x + halfWidth); cx++) {
                    for (int cz = (int) Math.floor(z - halfWidth); cz <= (int) Math.floor(z + halfWidth); cz++) {
                        if (Math.hypot(cx + 0.5 - x, cz + 0.5 - z) <= halfWidth + 0.5) f.set(cx, cz, 0.0);
                    }
                }
            }
        }
        return f;
    }

    /** The route along the polyline as the walker would get it: a node at every point, all of them on an edge (no sprint). */
    private static Route route(double[][] pts) {
        List<Node> nodes = new ArrayList<>();
        double len = 0;
        for (int i = 0; i < pts.length; i++) {
            Node n = new Node((int) Math.floor(pts[i][0]), -1, (int) Math.floor(pts[i][1]), pts[i][0], pts[i][1], 0.0, i == 0 ? Move.START : Move.WALK, true);
            nodes.add(n);
            if (i > 0) len += Math.hypot(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]);
        }
        return new Route(nodes, len);
    }

    private static int guardBrakes(WalkMetrics m) {
        int n = 0;
        for (Controls c : m.controls) if (c.note.contains("edge guard")) n++;
        return n;
    }

    private static double maxYawStep(WalkMetrics m) {
        double worst = 0;
        for (int i = 1; i < m.states.size(); i++) worst = Math.max(worst, Math.abs(PathFollower.wrap(m.states.get(i)[4] - m.states.get(i - 1)[4])));
        return worst;
    }

    /** Ticks in which the view turned back the other way after having turned one way for at least 3 degrees in total. */
    private static int reversals(WalkMetrics m) {
        int n = 0;
        double run = 0;
        int dir = 0;
        for (int i = 1; i < m.states.size(); i++) {
            double d = PathFollower.wrap(m.states.get(i)[4] - m.states.get(i - 1)[4]);
            if (Math.abs(d) < 0.3) continue;
            int sg = d > 0 ? 1 : -1;
            if (sg != dir) {
                if (dir != 0 && run >= 3) n++;
                dir = sg;
                run = 0;
            }
            run += Math.abs(d);
        }
        return n;
    }

    private void walk(String name, double[][] pts) {
        for (MovementProfile p : PROFILES) {
            TestField f = band(pts, 0.5);
            Route r = route(pts);
            double[] end = pts[pts.length - 1];
            WalkMetrics m = WalkMetrics.run(f, r, p, pts[0][0], 0, pts[0][1], PathFollower.yawToward(pts[1][0] - pts[0][0], pts[1][1] - pts[0][1]), 7, false);
            assertEquals(PathFollower.Status.ARRIVED, m.status, name + " " + p.name());
            assertTrue(Math.hypot(m.endX - end[0], m.endZ - end[1]) <= 0.15, name + " " + p.name() + " ended " + Math.hypot(m.endX - end[0], m.endZ - end[1]) + " away");
            int first = 0;
            while (first < m.controls.size() && !m.controls.get(first).forward) first++;
            int stops = m.idleTicksWhileWalking(first); // ticks of standing still while walking (the body follows the path by W A D, the view lags)
            System.out.printf("corner %-22s %-8s ticks %3d guard-brakes %d forward-released %d yaw-reversals %d headflips %d max-yaw-step %.1f keyflips %d%n", name, p.name(), m.ticks,
                guardBrakes(m), stops, reversals(m), m.headingFlips(), maxYawStep(m), m.keyFlips());
            assertEquals(0, guardBrakes(m), name + " " + p.name() + " the edge guard had to brake: " + m.keyString());
            assertEquals(0, m.headingFlips(), name + " " + p.name());
            assertTrue(stops <= 3, name + " " + p.name() + " stood still " + stops + " ticks in the middle of the walk: " + m.keyString());
            // the view never turns faster than the profile's limit, in degrees per SECOND: no frame of a 60 fps screen jumps more than limit / 60
            assertTrue(m.maxFrameJump() <= p.maxTurnSpeed() / 60 * 1.03, name + " " + p.name() + " a frame moved the view " + m.maxFrameJump() + " degrees");
            assertEquals(0, m.swayFlips(), name + " " + p.name() + " the view swung past the wanted heading and back");
        }
    }

    @Test
    void aRightAngleCornerOnANarrowPath() {
        walk("90 degrees", new double[][]{{0.5, 5.5}, {12.5, 5.5}, {12.5, 17.5}});
    }

    @Test
    void aSharpCornerOfAbout135Degrees() {
        walk("135 degrees", new double[][]{{0.5, 5.5}, {12.5, 5.5}, {5.5, 12.5}});
    }

    @Test
    void aZigzagOfShortSegments() {
        walk("zigzag", new double[][]{{0.5, 5.5}, {3.5, 5.5}, {3.5, 8.5}, {6.5, 8.5}, {6.5, 11.5}, {9.5, 11.5}, {9.5, 14.5}, {12.5, 14.5}});
    }

    @Test
    void anSCurve() {
        walk("S curve", new double[][]{{0.5, 5.5}, {6.5, 5.5}, {6.5, 11.5}, {12.5, 11.5}, {12.5, 17.5}, {18.5, 17.5}});
    }

    @Test
    void theSteeringPointDoesNotJumpWhenAWaypointIsPassed() {
        // the wanted heading changes smoothly along a polyline of many corners: no tick-to-tick jump beyond what the bend itself asks for
        double[][] pts = {{0.5, 5.5}, {3.5, 5.5}, {3.5, 8.5}, {6.5, 8.5}, {6.5, 11.5}, {9.5, 11.5}};
        TestField f = band(pts, 0.5);
        Route r = route(pts);
        PlayerSim sim = new PlayerSim(f, 0.5, 0, 5.5, -90);
        sim.profile = TestProfiles.NORMAL;
        PathFollower pf = new PathFollower(r, TestProfiles.NORMAL, f, new Random(3), false);
        double last = Double.NaN, worst = 0;
        for (int t = 0; t < 400 && pf.status() == PathFollower.Status.MOVING; t++) {
            Controls c = pf.tick(sim.state());
            if (!Double.isNaN(c.yaw) && c.note.startsWith("Walking")) {
                if (!Double.isNaN(last)) worst = Math.max(worst, Math.abs(PathFollower.wrap(c.yaw - last)));
                last = c.yaw;
            } else {
                last = Double.NaN;
            }
            sim.tick(c);
        }
        System.out.printf("largest tick-to-tick change of the wanted heading on the zigzag: %.1f degrees%n", worst);
        assertTrue(worst <= 45, "the wanted heading jumped " + worst + " degrees in one tick");
    }
}
