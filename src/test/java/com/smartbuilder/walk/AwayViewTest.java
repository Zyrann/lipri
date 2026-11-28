package com.smartbuilder.walk;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Grim-server run of Task B: after a drop the walker had 2 blocks to go to an exact spot, the view was turning to the look of the click (west,
 * looking up) and the point was to the south; he pressed forward-and-left for 24 minutes and walked 13 blocks the wrong way, into a wall. Every
 * option that did not hold forward was charged for the "forward cannot be pressed again for 6 ticks" rule, so a combination that made the rest
 * point WORSE still won.
 */
class AwayViewTest {
    private static Route route(double[][] pts) {
        List<Node> nodes = new ArrayList<>();
        double len = 0;
        for (int i = 0; i < pts.length; i++) {
            nodes.add(new Node((int) Math.floor(pts[i][0]), -1, (int) Math.floor(pts[i][1]), pts[i][0], pts[i][1], 0.0, i == 0 ? Move.START : Move.WALK, false));
            if (i > 0) len += Math.hypot(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]);
        }
        return new Route(nodes, len);
    }

    @Test
    void aViewThatFacesAwayFromThePointDoesNotWalkHimAway() {
        // the real case: from the landing spot west 2 blocks, then south 1 to the exact spot; the click look is west and 73 degrees up
        double[][] pts = {{23.5, 20.5}, {21.5, 20.5}, {21.5, 21.5}};
        for (double yaw0 : new double[]{900, 180, 0, 90, -90, 270}) {
            TestField f = new TestField(-10, -10, 80, 80);
            WalkMetrics m = WalkMetrics.run(f, route(pts), MovementProfile.CAREFUL.withArrivalTolerance(0.04), 23.46, 0, 20.56, yaw0, 3, false, 810, -73);
            assertEquals(PathFollower.Status.ARRIVED, m.status, "yaw " + yaw0 + ": " + m.stuckReason + " ended at " + m.endX + "," + m.endZ);
            assertTrue(Math.hypot(m.endX - 21.5, m.endZ - 21.5) < 0.15, "yaw " + yaw0 + " ended at " + m.endX + "," + m.endZ);
            assertTrue(m.ticks < 200, "yaw " + yaw0 + " took " + m.ticks + " ticks");
        }
    }

    @Test
    void aWalkerThatKeepsWalkingTheWrongWayIsStuckNotEndless() {
        // whatever the reason, pressing into a wall while sliding along it is no progress: the follower gives up (the walker then re-routes)
        double[][] pts = {{23.5, 20.5}, {21.5, 20.5}, {21.5, 21.5}};
        Random rnd = new Random(5);
        for (int i = 0; i < 60; i++) {
            TestField f = new TestField(-10, -10, 80, 80);
            f.rect(-10, -10, 79, 14, TestField.VOID); // no floor west of x = 4: the edge guard, not a wall - and a wall below
            WalkMetrics m = WalkMetrics.run(f, route(pts), MovementProfile.CAREFUL, 23.46 + rnd.nextDouble() * 0.1, 0, 20.56, rnd.nextInt(360) - 180, i, false, rnd.nextInt(360) - 180, -73);
            assertTrue(m.ticks < 600, "trial " + i + " walked " + m.ticks + " ticks: " + m.status);
        }
    }
}
