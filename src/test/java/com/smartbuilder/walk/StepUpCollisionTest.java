package com.smartbuilder.walk;

import org.junit.jupiter.api.Test;

import java.util.Random;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The Bone Bottem trace: take off 0.049 blocks ahead of centre, bump the ledge on tick two, clear it on tick three. */
class StepUpCollisionTest {
    @Test
    void refillClimbDoesNotPressIntoTheLedgeBeforeTheFeetClearIt() {
        // Bone Bottem at tick 14180. The player's leading edge is only
        // 0.019251 blocks away, less than a single 0.0196-block air push.
        double x = 111.560768157, z = 4012.319251176;
        TestField field = new TestField(110, 4010, 3, 4).set(111, 4012, -55).set(111, 4011, -54);
        Route route = new Route(List.of(
            new Node(111, -56, 4012, x, z, -55, Move.START, true),
            new Node(111, -55, 4011, x, 4011.5, -54, Move.JUMP, true)), 1);
        PlayerSim sim = new PlayerSim(field, x, -55, z, -180);
        sim.profile = MovementProfile.CAREFUL;
        PathFollower follower = new PathFollower(route, MovementProfile.CAREFUL, field, new Random(1), false);
        for (int tick = 0; tick < 160 && follower.status() == PathFollower.Status.MOVING; tick++) {
            sim.tick(follower.tick(sim.state()));
            if (!sim.onGround && sim.y < -54) {
                assertFalse(sim.collided, "horizontal collision below the ledge at tick " + tick);
            }
        }
        assertEquals(PathFollower.Status.ARRIVED, follower.status(), follower.stuckReason());
        assertEquals(1, sim.jumpsPressed);
        assertEquals(-54, sim.y, 1e-6);
    }

    @Test
    void airborneCollisionStopsTheForwardVelocityBeforeTheLedgeIsCleared() {
        TestField field = PathFollowerTest.field().set(0, -1, 1);
        PlayerSim sim = new PlayerSim(field, 0.5, 0, 0.451, 180);
        Controls first = new Controls();
        first.forward = first.jump = true;
        sim.tick(first);
        assertFalse(sim.collided);
        Controls second = new Controls();
        second.forward = true;
        sim.tick(second);
        assertTrue(sim.collided, "feet are still below the top of the ledge on tick two");
        assertEquals(0.3, sim.z, 1e-6);
        assertEquals(0, sim.vz, 1e-12, "Entity.move resets the clipped axis");
    }

    @Test
    void retriesTheRecordedSoulSandJumpFromCloserToTheLanding() {
        TestField field = new TestField(107, 6007, 3, 4)
            .rect(107, 6007, 109, 6010, TestField.VOID)
            .set(108, 6008, -40.875)
            .set(108, 6009, -40);
        Route route = new Route(java.util.List.of(
            new Node(108, -41, 6008, 108.5, 6008.5, -40.875, Move.START, true),
            new Node(108, -41, 6009, 108.5, 6009.5, -40, Move.JUMP, true)), 1);
        PlayerSim sim = new PlayerSim(field, 108.51699, -40.875, 6008.503325, 0);
        sim.profile = MovementProfile.CAREFUL;
        sim.ceilingX = 108;
        sim.ceilingZ = 6008;
        sim.ceilingBottom = -38;
        PathFollower follower = new PathFollower(route, MovementProfile.CAREFUL, field, new Random(1), false);
        for (int tick = 0; tick < 300 && follower.status() == PathFollower.Status.MOVING; tick++) {
            sim.tick(follower.tick(sim.state()));
        }
        assertEquals(PathFollower.Status.ARRIVED, follower.status(), follower.stuckReason());
        assertEquals(-40, sim.y, 1e-6);
        assertTrue(sim.jumpsPressed <= 3);
        assertTrue(sim.maxFall < 1.5, "the retry must stay over the take-off or landing");
    }

    @Test
    void retriesOntoTheBrewingStandPostBeforeFallingToItsBase() {
        TestField field = new TestField(98, 704, 4, 3)
            .rect(98, 704, 101, 706, TestField.VOID)
            .set(99, 705, -57)
            .set(100, 705, -56.875);
        Route route = new Route(java.util.List.of(
            new Node(99, -58, 705, 99.5, 705.5, -57, Move.START, true),
            new Node(100, -57, 705, 100.5, 705.5, -56.125, Move.JUMP, true)), 1);
        PlayerSim sim = new PlayerSim(field, 99.56, -57, 705.489, -90);
        sim.profile = MovementProfile.CAREFUL;
        // Yarn BrewingStandBlock.SHAPE: a 2/16 base and a 2/16 post up to 14/16.
        sim.narrowSupport = new StepClearance.Box(100.4375, -57, 705.4375, 100.5625, -56.125, 705.5625);
        PathFollower follower = new PathFollower(route, MovementProfile.CAREFUL, field, new Random(1), false);
        for (int tick = 0; tick < 350 && follower.status() == PathFollower.Status.MOVING; tick++) {
            sim.tick(follower.tick(sim.state()));
        }
        assertEquals(PathFollower.Status.ARRIVED, follower.status(), follower.stuckReason());
        assertEquals(-56.125, sim.y, 1e-6);
        assertTrue(sim.jumpsPressed <= 3);
    }

    @Test
    void stepUpFromAcceptedOffCentreStartsDoesNotBumpTheLedge() {
        int[][] directions = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] dir : directions) {
          for (boolean lowCeiling : new boolean[]{false, true}) {
            for (double along : new double[]{-0.08, 0, 0.049, 0.08}) {
                TestField field = PathFollowerTest.field().set(dir[0], dir[1], 1);
                Route route = field.route(0, 0, dir[0], dir[1], dir[0] + 0.5, dir[1] + 0.5);
                double yaw = Math.toDegrees(Math.atan2(-dir[0], dir[1]));
                PlayerSim sim = new PlayerSim(field, 0.5 + dir[0] * along, 0, 0.5 + dir[1] * along, yaw);
                sim.profile = MovementProfile.CAREFUL;
                if (lowCeiling) sim.ceilingBottom = 3;
                PathFollower follower = new PathFollower(route, MovementProfile.CAREFUL, field, new Random(1), false);
                boolean jumped = false;
                for (int tick = 0; tick < 300 && follower.status() == PathFollower.Status.MOVING; tick++) {
                    Controls keys = follower.tick(sim.state());
                    jumped |= keys.jump;
                    sim.tick(keys);
                    if (jumped && sim.y < 1 && !sim.onGround)
                        assertFalse(sim.collided, "ledge bump: direction " + dir[0] + "," + dir[1] + ", start error " + along);
                }
                assertTrue(jumped);
                assertEquals(PathFollower.Status.ARRIVED, follower.status(), follower.stuckReason());
                assertEquals(1, sim.y, 1e-6);
            }
          }
        }
    }
}
