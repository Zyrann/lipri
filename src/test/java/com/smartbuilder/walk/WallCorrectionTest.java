package com.smartbuilder.walk;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

/** Bone Bottem tick 15493: a sneaking diagonal tap clipped X against the block beside the standing spot. */
class WallCorrectionTest {
    @Test
    void slimePreJumpCorrectionDoesNotClipAnIntermediateTapAgainstTheWall() {
        // Translate the Slime1 tick 29969 pose and its east wall to a local origin.
        TestField field = PathFollowerTest.field().rect(1, 0, 1, 1, TestField.WALL).rect(0, -2, 0, -1, 1);
        var route = new Route(List.of(new Node(0, -1, 0, .5, .5, 0, Move.START, false),
            new Node(0, 0, -1, .5, -.5, 1, Move.JUMP, false),
            new Node(0, 0, -2, .5, -1.1, 1, Move.WALK, false)), 0);
        var profile = MovementProfile.CAREFUL.withArrivalTolerance(.025);
        PlayerSim sim = new PlayerSim(field, .600570598, 0, .572351726, -180.924);
        sim.profile = profile;
        var follower = new PathFollower(route, profile, field, new Random(1), false);

        boolean tapped = false;
        for (int tick = 0; tick < 100 && follower.status() == PathFollower.Status.MOVING; tick++) {
            sim.yaw = tapped ? -180 : -180.924;
            Controls keys = follower.tick(sim.state());
            if (keys.jump) return;
            tapped |= keys.forward || keys.back || keys.left || keys.right;
            sim.tick(keys);
            assertFalse(sim.collided, "pre-jump correction clipped against the wall at tick " + tick);
        }
        fail("The player never reached a legal take-off point: " + follower.stuckReason());
    }

    @Test
    void offCentreRouteStartClearsTheSideOfTheCorridorBeforeCruising() {
        TestField field = PathFollowerTest.field().rect(-1, -4, -1, -1, TestField.WALL);
        Terrain corner = new Terrain() {
            public boolean supported(double x, double z, double y) { return field.supported(x, z, y); }
            public boolean clearMove(MoveState from, double dx, double dz) {
                return Math.min(from.x(), from.x() + dx) - 0.3 >= 0
                    || Math.min(from.z(), from.z() + dz) - 0.3 >= 0;
            }
        };
        Route route = field.route(0, 0, 0, -3, 0.5, -2.5);
        PlayerSim sim = new PlayerSim(field, 0.201955085, 0, 0.300000012, 180);
        sim.profile = MovementProfile.CAREFUL;
        PathFollower follower = new PathFollower(route, sim.profile, corner, new Random(1), false);
        for (int tick = 0; tick < 300 && follower.status() == PathFollower.Status.MOVING; tick++) {
            sim.tick(follower.tick(sim.state()));
            assertFalse(sim.collided, "the route must clear the corner instead of pressing into it");
        }
        assertEquals(PathFollower.Status.ARRIVED, follower.status(), follower.stuckReason());
    }

    @Test
    void correctionBesideAWallNeverReliesOnClippingTheUnwantedAxis() {
        Terrain wall = new Terrain() {
            public boolean supported(double x, double z, double y) { return true; }
            public boolean clearMove(MoveState from, double dx, double dz) { return from.x() + Math.max(0, dx) <= 1.7 + 1e-8; }
        };
        var route = new Route(List.of(new Node(1, -1, 0, 1.69, 0.5, 0, Move.START, false)), 0);
        var follower = new PathFollower(route, MovementProfile.CAREFUL.withArrivalTolerance(0.025), wall, new Random(1), true);
        var state = new MoveState(1.7, 0, 0.584755035, 0, 0, true, true, false, false,
            -575.717, 8, Physics.NORMAL_SLIPPERINESS, 1, true);
        boolean corrected = false;
        for (int tick = 0; tick < 20; tick++) {
            Controls keys = follower.tick(state);
            double f = (keys.forward ? 1 : 0) - (keys.back ? 1 : 0);
            double side = (keys.left ? 1 : 0) - (keys.right ? 1 : 0);
            if (f == 0 && side == 0) continue;
            double yaw = Math.toRadians(state.yaw());
            double xPush = side * Math.cos(yaw) - f * Math.sin(yaw);
            double zPush = f * Math.cos(yaw) + side * Math.sin(yaw);
            assertTrue(xPush <= 1e-8, "a correction must not push into the wall and assume X will be clipped");
            assertTrue(zPush < 0, "the correction must approach the goal");
            corrected = true;
            break;
        }
        assertTrue(corrected, "a free correction remains possible beside the wall");
    }
}
