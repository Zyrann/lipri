package com.smartbuilder.walk;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The decisions of the follower, one at a time, on hand-made states (no physics model): which waypoint is next, when an arrival
 * counts, when the player sneaks or brakes at an edge.
 */
class PathFollowerLogicTest {

    private static Node node(int cx, double x, double z, Move m, boolean edge) {
        return new Node(cx, -1, 0, x, z, 0.0, m, edge);
    }

    private static Route line(Move... moves) {
        java.util.ArrayList<Node> nodes = new java.util.ArrayList<>();
        for (int i = 0; i < moves.length; i++) nodes.add(node(i * 3, i * 3 + 0.5, 0.5, moves[i], false));
        return new Route(nodes, (moves.length - 1) * 3.0);
    }

    private static PathFollower follower(Route r, MovementProfile p, Terrain t, boolean sneakAtGoal) {
        return new PathFollower(r, p, t, new Random(1), sneakAtGoal);
    }

    private static MoveState at(double x, double vx) {
        return new MoveState(x, 0, 0.5, vx, 0, true, false, false, false, -90, 8, Physics.NORMAL_SLIPPERINESS, 1.0, true);
    }

    // ---------------------------------------------------------------- waypoint selection

    @Test
    void aWaypointIsPassedShortlyBeforeItsPlaneAndNotBefore() {
        Route r = line(Move.START, Move.WALK, Move.WALK, Move.WALK);
        PathFollower f = follower(r, TestProfiles.NORMAL, null, false);
        f.tick(at(0.5, 0.0));
        assertEquals(1, f.index(), "first target is the first node after the start");
        f.tick(at(2.0, 0.2)); // 1.5 short of node 1 (x = 3.5)
        assertEquals(1, f.index());
        f.tick(at(3.3, 0.2)); // within the pass margin
        assertEquals(2, f.index(), "node 1 passed at 0.2 before its plane");
    }

    @Test
    void aNodeBeforeAJumpOrADropIsNeverPassedInStrideButStoppedOn() {
        Route r = line(Move.START, Move.WALK, Move.JUMP, Move.WALK); // node 1 is the alignment node of the jump onto node 2
        PathFollower f = follower(r, TestProfiles.FAST, null, false);
        f.tick(at(0.5, 0.0));
        // close to node 1 the follower must switch to positioning (taps), and must not run on past the block edge
        Controls c = f.tick(at(3.2, 0.2));
        assertEquals("Positioning", f.activity());
        assertFalse(c.sprint, "no sprint into an exact stop");
        assertEquals(1, f.index(), "still heading for the alignment node");
    }

    @Test
    void theRouteIsPulledTightOverFlatGroundButKeepsTheAnchorsOfJumpsAndDrops() {
        TestField f = new TestField(-10, -10, 60, 60);
        f.rect(12, 0, 12, 0, 1.0); // a step up right in front of the goal
        Route r = f.route(0, 0, 12, 0, 12.5, 0.5);
        assertNotNull(r);
        assertEquals(1, r.count(Move.JUMP));
        Node jump = r.nodes().stream().filter(n -> n.move() == Move.JUMP).findFirst().orElseThrow();
        int idx = r.nodes().indexOf(jump);
        Node before = r.get(idx - 1);
        assertEquals(11, before.cx(), "the node before the jump is the cell right in front of the block: the exact stop");
        assertTrue(r.size() <= 4, "the flat part is one straight line: " + r.nodes());
    }

    // ---------------------------------------------------------------- arrival tolerance

    @Test
    void arrivesOnlyWithinTheToleranceAndStanding() {
        Node only = node(0, 0.5, 0.5, Move.START, false);
        Route r = new Route(List.of(only), 0);
        // 0.07 away and standing still: arrived
        PathFollower a = follower(r, TestProfiles.FAST, null, false);
        a.tick(new MoveState(0.57, 0, 0.5, 0, 0, true, false, false, false, 0, 0, 0.6, 1.0, true));
        assertEquals(PathFollower.Status.ARRIVED, a.status());
        // 0.15 away: not arrived; after a moment of standing still (a person looks first) one correcting tap is pressed
        PathFollower b = follower(r, TestProfiles.FAST, null, false);
        MoveState off = new MoveState(0.65, 0, 0.5, 0, 0, true, false, false, false, 0, 0, 0.6, 1.0, true);
        Controls c = b.tick(off);
        assertEquals(PathFollower.Status.MOVING, b.status());
        for (int i = 0; i < PathFollower.REST_BEFORE_CORRECTION && !c.anyMove(); i++) c = b.tick(off);
        assertTrue(c.anyMove(), "a tap towards the point: " + c);
        // on the point but still gliding: not arrived
        PathFollower d = follower(r, TestProfiles.FAST, null, false);
        d.tick(new MoveState(0.5, 0, 0.5, 0.08, 0, true, false, false, false, 0, 0, 0.6, 1.0, true));
        assertEquals(PathFollower.Status.MOVING, d.status());
    }

    @Test
    void theProfileTolerancesAreHonoured() {
        assertEquals(0.11, MovementProfile.CAREFUL.arrivalTolerance());
        assertEquals(0.11, TestProfiles.FAST.arrivalTolerance());
        // the tight walk to an exact click point uses its own tolerance through a profile copy (see Walker.withTolerance)
        Node only = node(0, 0.5, 0.5, Move.START, false);
        Route r = new Route(List.of(only), 0);
        MovementProfile tight = new MovementProfile("tight", 80, 0.05, 0.06, 16, 1, 2, false, 99, 0.04, 1, 1.0, 60);
        PathFollower f = follower(r, tight, null, false);
        f.tick(new MoveState(0.57, 0, 0.5, 0, 0, true, false, false, false, 0, 0, 0.6, 1.0, true));
        assertEquals(PathFollower.Status.MOVING, f.status(), "0.07 is outside a tolerance of 0.04");
    }

    @Test
    void aPrecisePlacementStopCannotDeclareArrivalInsideTheTargetCell() {
        Node goal = new Node(113, -59, 4006, 113.31, 4006.34, -58, Move.START, false);
        PathFollower f = follower(new Route(List.of(goal), 0),
            MovementProfile.CAREFUL.withArrivalTolerance(0.025), null, false);
        MoveState body = MoveState.at(113.32, -58, 4006.299, 0);
        for (int tick = 0; tick < 150 && f.status() == PathFollower.Status.MOVING; tick++) {
            f.tick(body); // an unresponsive body must fail, never falsely arrive
        }
        assertEquals(PathFollower.Status.STUCK, f.status());
    }

    // ---------------------------------------------------------------- edges: sneak and brake

    /** Ground only for x < 5: an edge at x = 5. */
    private static final Terrain EDGE_AT_5 = (x, z, feet) -> x < 5.0;

    @Test
    void slidingTowardsAnEdgeTheRouteDoesNotGoOverBrakesAndSneaks() {
        Route r = line(Move.START, Move.WALK, Move.WALK, Move.WALK, Move.WALK);
        PathFollower f = follower(r, TestProfiles.NORMAL, EDGE_AT_5, false);
        f.tick(at(0.5, 0.0));
        // coasting from 4.5 at 0.3 blocks per tick ends at 4.5 + 0.3 / 0.454 = 5.16: over the edge
        Controls c = f.tick(new MoveState(4.5, 0, 0.5, 0.3, 0, true, false, false, false, -90, 8, 0.6, 1.0, true));
        assertTrue(c.sneak, "sneaking cannot fall off an edge: " + c);
        assertFalse(c.forward || c.sprint, "and no more forward: " + c);
        // slower: coasting ends at 4.5 + 0.1 / 0.454 = 4.72: fine, no guard
        PathFollower g = follower(r, TestProfiles.NORMAL, EDGE_AT_5, false);
        g.tick(at(0.5, 0.0));
        Controls d = g.tick(new MoveState(4.5, 0, 0.5, 0.1, 0, true, false, false, false, -90, 8, 0.6, 1.0, true));
        assertFalse(d.sneak);
    }

    @Test
    void theStopNeverTapsTowardsAPointFromWhichItWouldSlideOver() {
        // the goal is right at the edge; a forward tap from 4.75 would rest at 4.75 + 0.216 = 4.97 (fine), from 4.85 at 5.07 (over)
        Node goal = node(4, 4.9, 0.5, Move.START, false);
        Route r = new Route(List.of(goal), 0);
        PathFollower f = follower(r, TestProfiles.NORMAL, EDGE_AT_5, false);
        Controls c = f.tick(new MoveState(4.85, 0, 0.5, 0, 0, true, false, false, false, -90, 8, 0.6, 1.0, true));
        assertFalse(c.forward, "no tap that would end over the edge: " + c);
    }

    @Test
    void theClickAtTheGoalCanAskForSneaking() {
        Node goal = node(4, 4.5, 0.5, Move.START, false);
        Route r = new Route(List.of(goal), 0);
        PathFollower f = follower(r, MovementProfile.CAREFUL, EDGE_AT_5, true);
        Controls c = f.tick(new MoveState(4.3, 0, 0.5, 0, 0, true, false, false, false, -90, 8, 0.6, 1.0, true));
        assertTrue(c.sneak, "sneak for the final approach when the click needs it: " + c);
    }

    @Test
    void neverSprintsAlongARouteWithEdgeNodes() {
        java.util.ArrayList<Node> nodes = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) nodes.add(node(i * 3, i * 3 + 0.5, 0.5, i == 0 ? Move.START : Move.WALK, i > 0));
        Route r = new Route(nodes, 33);
        TestField f = new TestField(-10, -10, 60, 60);
        PlayerSim sim = new PlayerSim(f, 0.5, 0, 0.5, -90);
        PathFollower pf = follower(r, TestProfiles.FAST, f, false);
        for (int t = 0; t < 400 && pf.status() == PathFollower.Status.MOVING; t++) sim.tick(pf.tick(sim.state()));
        assertEquals(0, sim.sprintTicks, "edge nodes: walking only");
    }

    // ---------------------------------------------------------------- vanilla details

    @Test
    void aJumpWaitsUntilTheDoubleTapWindowIsOver() {
        // A forward tap (to reach the middle of the cell) and then a jump within 6 ticks: the second forward press would start a sprint
        // (vanilla double-tap), and a sprint jump carries 0.2 further and would fly over a 1x1 pillar. So the jump waits.
        Route r = line(Move.START, Move.JUMP);
        PathFollower f = follower(r, TestProfiles.FAST, null, false);
        MoveState far = new MoveState(0.25, 0, 0.5, 0, 0, true, false, false, false, -90, 8, 0.6, 1.0, true);
        Controls first = f.tick(far);
        int tapTick = 1;
        while (!first.forward && tapTick < 10) {
            first = f.tick(far);
            tapTick++;
        }
        assertTrue(first.forward, "a tap towards the middle of the cell: " + first);
        MoveState still = new MoveState(0.5, 0, 0.5, 0, 0, true, false, false, false, -90, 8, 0.6, 1.0, true);
        int jumpTick = -1;
        for (int t = tapTick + 1; t < tapTick + 30; t++) {
            Controls c = f.tick(still);
            if (c.jump) {
                jumpTick = t;
                break;
            }
        }
        assertTrue(jumpTick > tapTick + PathFollower.DOUBLE_TAP_TICKS, "jumped at tick " + jumpTick + ", but the double-tap window lasts until tick " + (tapTick + PathFollower.DOUBLE_TAP_TICKS));
        // without the forward tap before it, the jump comes at once
        PathFollower g = follower(r, TestProfiles.FAST, null, false);
        Controls c = g.tick(still);
        assertTrue(c.jump, "standing on the middle already: jump at once " + c);
        assertFalse(c.forward, "clear the ledge vertically before moving towards it");
    }

    @Test
    void physicsClosedFormsMatchTheGameNumbers() {
        assertEquals(0.098, Physics.accel(0.6, false, false), 1e-9);
        assertEquals(0.1274, Physics.accel(0.6, true, false), 1e-9);
        assertEquals(0.0294, Physics.accel(0.6, false, true), 1e-9);
        // one tap moves 0.216 blocks in all, however it is spaced (the walking speed 4.317 m/s is 0.2159 blocks per tick)
        assertEquals(0.2159, Physics.accel(0.6, false, false) / (1 - Physics.friction(0.6)), 1e-3);
        assertEquals(1.0013, Physics.jumpHeight(3), 1e-3);
        assertEquals(1.2492, Physics.jumpHeight(5), 1e-3);
        assertEquals(5, Physics.fallTicks(1.0));
    }

    @Test
    void aDropIntoABowlGoesOnToTheMiddleOfTheBowl() {
        // a composter's inside is 0.75 wide: the 0.6 body clears the 0.125 rim only with its centre at least 0.425 past the edge (0.5 + 0.34 = 0.84 of the way is not enough)
        assertEquals(0.34, PathFollower.dropPastEdge(false), 1e-9);
        assertTrue(PathFollower.dropPastEdge(true) >= 0.425 + 0.03, "a centre 0.455 past the edge or more clears the rim with a little to spare");
        assertTrue(PathFollower.dropPastEdge(true) <= 0.5, "never beyond the middle of the bowl");
        // and the Terrain default says no bowl, so every walk that does not know about bowls drops as before
        assertFalse(((Terrain) (x, z, feetY) -> true).hollow(0, 0, 0));
    }
    @Test
    void aLooseStopBesideTheStairCannotRecurseBackIntoTheRejectedJump() {
        // Bone crash: the body stopped 0.15 blocks sideways from the launch centre
        // after four correction rounds. The old 0.225 loose stop was accepted,
        // then immediately rejected by jump's 0.15 lateral limit in the same tick.
        Node start = new Node(110, -58, 4013, 110.5, 4013.5, -57, Move.START, false);
        Node upper = new Node(111, -57, 4013, 111.5, 4013.5, -56, Move.JUMP, false);
        Route route = new Route(List.of(start, upper), 1);
        PathFollower follower = follower(route, MovementProfile.CAREFUL, null, false);
        MoveState stopped = MoveState.at(110.51, -57, 4013.651, -90);
        for (int tick = 0; tick < 100 && follower.status() == PathFollower.Status.MOVING; tick++)
            assertFalse(follower.tick(stopped).jump, "a misaligned body must not jump");
        assertEquals(PathFollower.Status.STUCK, follower.status(), "bounded failure when the body never responds to corrections");
    }
}
