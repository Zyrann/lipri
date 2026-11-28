package com.smartbuilder.execute.solve;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.Geometry;
import com.smartbuilder.planner.PlayerModel;
import com.smartbuilder.planner.PlannerConfig;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The click re-solver from RECORDED eye positions: the player positions of the real placements in ORIENTATION.md (flat world,
 * ground surface y = -60 feet), and the same positions moved off-centre the way a person stands (the plan's x.5 is only a target).
 */
class ClickSolverTest {
    @Test
    void aStillValidLookIsHeldAfterTheEyeMovesSlightly() {
        FakeView v = new FakeView().block(0, 0, 0);
        BlockRules rules = BlockRules.solid();
        v.wanted = rules;
        Posture original = Posture.at(.5, 0, 2.5, false);
        Click first = ClickSolver.place(0, 1, 0, rules, original, REACH, 180, 30, false, v, v);
        assertNotNull(first);
        Posture stopped = Posture.at(.502, 0, 2.499, false);
        Click held = ClickSolver.place(0, 1, 0, rules, stopped, REACH, first.yaw(), first.pitch(), false, v, v);
        assertNotNull(held);
        assertEquals(first.yaw(), held.yaw(), "no second micro turn while the original ray still works");
        assertEquals(first.pitch(), held.pitch());
        v.remove(0, 0, 0);
        assertNull(ClickSolver.place(0, 1, 0, rules, stopped, REACH, first.yaw(), first.pitch(), false, v, v), "recheck the live world");
    }
    private static final double REACH = PlannerConfig.defaults().effectiveReach(); // the one reach (4.25)

    private static FakeView flat() {
        return new FakeView().floor(-50, 50, -61, -90, -30);
    }

    @Test void brewersClosedTrapdoorNeedsAnotherEyeAfterPlacementBehindTheSeal() {
        // Recorded native failure: placement on its south helper was visible,
        // but the plate itself is hidden between the block above and east seal.
        FakeView world = new FakeView().bottomTrapdoor(101, -56, 705)
            .block(101, -55, 705).block(102, -56, 705).block(101, -56, 706);
        assertNull(ClickSolver.use(101, -56, 705, Posture.at(103.33, -54, 705.48, false), REACH, 0, 0, world));
        assertNotNull(ClickSolver.use(101, -56, 705, Posture.at(101.5, -56.3125, 704.5, false), REACH, 0, 0, world));
    }

    private static void assertLegal(Click c, Posture p, BlockRules r) {
        assertNotNull(c, "a click must be found");
        assertTrue(c.distance() <= REACH + 1e-9, "within reach: " + c.describe());
        double[] eye = p.eye(c.sneak());
        double vx = c.hx() - eye[0], vy = c.hy() - eye[1], vz = c.hz() - eye[2];
        if (r.requiredLook() != null) assertTrue(Geometry.looksClearly(r.requiredLook(), vx, vy, vz), "clear look " + r.requiredLook() + ": " + c.describe());
        if (r.requiredYaw() != null) assertTrue(Geometry.facesClearly(r.requiredYaw(), vx, vz), "clear facing " + r.requiredYaw() + ": " + c.describe());
        double[] v = ClickSolver.dir(c.yaw(), c.pitch());
        double len = Math.sqrt(vx * vx + vy * vy + vz * vz);
        assertTrue(Math.abs(v[0] - vx / len) + Math.abs(v[1] - vy / len) + Math.abs(v[2] - vz / len) < 1e-3, "yaw/pitch point at the hit: " + c.describe());
    }

    @Test
    void theSecondHalfOfADoubleChestIsSneakClickedOnTheSideOfTheFirstWhateverWayThePlayerLooks() {
        // Stage 4 farm test: chest[facing=south,type=left] east of a single chest, 4 blocks above the ground. The only click is a
        // sneaking click on the east face of the first chest: the game takes the facing from that chest, so the look need not face north.
        FakeView v = flat().block(-40, -60, -78).chest(-41, -57, -79); // something to stand next to, and the first chest
        v.sneakMergeIgnoresYaw = true;
        BlockRules chest = BlockRules.solid().withRequiredYaw(Face.NORTH).withInteractive(true); // facing south = the player looks north
        v.wanted = chest;
        Posture p = Posture.at(-39.5, -60, -78.5, true);
        Click c = ClickSolver.place(-40, -57, -79, chest, p, REACH, 0, 0, true, v, v);
        assertNotNull(c, "a sneak click on the first chest's side must be found");
        assertEquals(-41, c.cx());
        assertEquals(Face.EAST, c.side());
        assertTrue(c.sneak());
        // without the merge rule (a chest that would take its facing from the yaw) the yaw rule still applies
        FakeView plain = flat().block(-41, -57, -79);
        plain.wanted = chest;
        assertNull(ClickSolver.place(-40, -57, -79, chest, p, REACH, 0, 0, true, plain, plain), "no yaw north from there, and no opener to merge with");
    }

    @Test
    void observerFacingDownFromTheRecordedSpot() {
        // ORIENTATION.md: observer[facing=down]: player at -40.50,-60.00,-79.50, clicking -40,-60,-80 face UP
        FakeView v = flat().block(-40, -60, -80);
        BlockRules r = BlockRules.solid().withRequiredLook(Face.DOWN);
        v.wanted = r;
        Posture p = Posture.at(-40.5, -60, -79.5, false);
        Click c = ClickSolver.place(-40, -59, -80, r, p, REACH, 0, 0, true, v, v);
        assertLegal(c, p, r);
        assertEquals(Face.UP, c.side());
        assertTrue(c.pitch() > 30, "looks down (the game compares each axis, so ~40 degrees can be DOWN, as recorded): " + c.describe());
    }

    @Test
    void observerFacingUpNeedsALowSneakingEye() {
        // ORIENTATION.md: observer[facing=up]: player at 1.50,-60.00,-79.50 sneaking, clicking 2,-58,-80 face DOWN
        FakeView v = flat().block(2, -58, -80);
        BlockRules r = BlockRules.solid().withRequiredLook(Face.UP);
        v.wanted = r;
        Posture standing = Posture.at(1.5, -60, -79.5, false);
        Click c = ClickSolver.place(2, -59, -80, r, standing, REACH, 0, 0, true, v, v);
        assertLegal(c, standing, r);
        assertTrue(c.sneak(), "only the sneaking (lower) eye can look up at the underside clearly enough: " + c.describe());
        assertEquals(Face.DOWN, c.side());
        assertNull(ClickSolver.place(2, -59, -80, r, standing, REACH, 0, 0, false, v, v), "without sneaking there is no clear look up");
    }

    @Test
    void offCentreSpotsStillWork() {
        // nobody stands at exactly x.5: for a plain block every position within 0.3 of the plan's spot must find a legal click
        FakeView v = flat().block(-40, -60, -80);
        BlockRules r = BlockRules.solid();
        v.wanted = r;
        Random rnd = new Random(7);
        for (int i = 0; i < 40; i++) {
            Posture p = Posture.at(-41.5 + (rnd.nextDouble() - 0.5) * 0.6, -60, -79.5 + (rnd.nextDouble() - 0.5) * 0.6, false);
            assertLegal(ClickSolver.place(-40, -59, -80, r, p, REACH, rnd.nextFloat() * 360 - 180, 0, true, v, v), p, r);
        }
    }

    @Test
    void steepLooksNeedToStandCloseAndSaySoOtherwise() {
        // observer[facing=down] clicked on the top of the block below it: the eye is only 0.62 above that face, so the look is
        // "down" only within 0.6 of the face. Pressed against the block (x = -40.3) it works; 0.3 further back it cannot work
        // at all - the executor then shows "move closer" instead of clicking something wrong.
        FakeView v = flat().block(-40, -60, -80);
        BlockRules r = BlockRules.solid().withRequiredLook(Face.DOWN);
        v.wanted = r;
        Posture pressed = Posture.at(-40.31, -60, -79.5, false);
        assertLegal(ClickSolver.place(-40, -59, -80, r, pressed, REACH, 0, 0, true, v, v), pressed, r);
        Posture back = Posture.at(-40.81, -60, -79.5, false);
        assertNull(ClickSolver.place(-40, -59, -80, r, back, REACH, 0, 0, true, v, v));
    }

    @Test
    void chestFacingNorthNeedsTheFacingAndSneaksAgainstAChest() {
        // chest[facing=north] next to another chest: the player must face SOUTH and must sneak (a plain click opens the chest)
        FakeView v = flat().chest(10, -60, -60);
        BlockRules r = BlockRules.solid().withRequiredYaw(Face.SOUTH).withAllowedClickFaces(EnumSet.of(Face.WEST));
        v.wanted = r;
        Posture p = Posture.at(11.5, -60, -62.3, false);
        Click c = ClickSolver.place(11, -60, -60, r, p, REACH, 0, 0, true, v, v);
        assertLegal(c, p, r);
        assertTrue(c.sneak(), "clicking against a chest must sneak");
        assertNull(ClickSolver.place(11, -60, -60, r, p, REACH, 0, 0, false, v, v), "not sneaking and not allowed to change: no click");
    }

    @Test
    void farAwayMeansMoveCloser() {
        FakeView v = flat().block(-40, -60, -80);
        BlockRules r = BlockRules.solid();
        Posture p = Posture.at(-46.5, -60, -79.5, false);
        assertNull(ClickSolver.place(-40, -59, -80, r, p, REACH, 0, 0, true, v, v), "6 blocks away is out of reach");
    }

    @Test
    void aWallInTheWayIsSeenByTheRaycast() {
        // the block below the target is hidden behind a 3-high wall between player and target: no clean line to its top from the
        // ground behind the wall, but the target's other free neighbour (the wall itself) can be clicked from the player's side
        FakeView v = flat().block(0, -60, 0);
        for (int y = -60; y <= -58; y++) for (int z = -1; z <= 1; z++) v.block(-1, y, z);
        BlockRules onlyFromBelow = BlockRules.solid().withAllowedClickFaces(EnumSet.of(Face.DOWN));
        v.wanted = onlyFromBelow;
        Posture p = Posture.at(-2.5, -60, 0.5, false);
        assertNull(ClickSolver.place(0, -59, 0, onlyFromBelow, p, REACH, 0, 0, true, v, v), "the top of the block below is hidden behind the wall");
        BlockRules any = BlockRules.solid();
        v.wanted = any;
        Click c = ClickSolver.place(0, -59, 0, any, p, REACH, 0, 0, true, v, v);
        assertNull(c, "the wall's east face points away from the player: nothing visible either");
    }

    @Test
    void topSlabHalfIsRespected() {
        // a top slab clicked on the side of the neighbour: the hit must land in the upper half
        FakeView v = flat().block(5, -59, -50);
        BlockRules r = BlockRules.topSlab();
        v.wanted = r;
        Posture p = Posture.at(8.2, -60, -49.5, false);
        Click c = ClickSolver.place(6, -59, -50, r, p, REACH, 0, 0, true, v, v);
        assertNotNull(c);
        assertTrue(c.side() == Face.DOWN || c.hy() - (-59) > 0.55, "upper half: " + c.describe());
    }

    @Test
    void neverPlacesIntoThePlayer() {
        FakeView v = flat();
        BlockRules r = BlockRules.solid();
        v.wanted = r;
        Posture p = Posture.at(0.5, -60, 0.5, false);
        v.player = new double[]{0.2, -60, 0.2, 0.8, -58.2, 0.8};
        assertNull(ClickSolver.place(0, -60, 0, r, p, REACH, 0, 0, true, v, v), "the target cell is where the player stands");
    }

    @Test
    void pillarUnderTheFeetFacesTheWayTheBlockNeeds() {
        // A repeater / comparator / chest / stair takes its facing from the player's yaw, so the click under the feet must be made
        // looking that way (NEW AUTO BREWER: a repeater came out facing south instead of north and every click was refused).
        FakeView v = flat().block(3, -60, 3);
        Posture rising = Posture.at(3.47, -57.75, 3.57, false); // near the top of the jump: 1.25 above the floor's top (-59)
        for (Face want : Face.HORIZONTAL) {
            Click k = ClickSolver.topFace(3, -60, 3, rising, REACH, 183f, 76f, v, want);
            assertNotNull(k, "a click exists for the facing " + want);
            assertEquals(Face.UP, k.side());
            double[] eye = rising.eye(false);
            assertTrue(Geometry.facesClearly(want, k.hx() - eye[0], k.hz() - eye[2]), "the look faces " + want + ": " + k.describe());
        }
        assertNotNull(ClickSolver.topFace(3, -60, 3, rising, REACH, 183f, 76f, v, null), "no facing needed: any click works");
    }

    @Test
    void pillarDownLooksSoThatTheRayGoesOnIntoTheBlockHeDropsOnto() {
        // 2026-10-02: the vanilla break cooldown only runs down while the crosshair is on a block. After the block under the feet is gone the ray must still
        // meet the next block (the one he drops onto), or the cooldown does not run during the fall and every block of the pillar costs 3 ticks more.
        FakeView v = flat().block(3, -60, 3).block(3, -61, 3); // a pillar of two, standing on the floor (top at -59)
        Random rnd = new Random(11);
        for (int i = 0; i < 200; i++) {
            double fx = 3.5 + (rnd.nextDouble() - 0.5) * 0.3, fz = 3.5 + (rnd.nextDouble() - 0.5) * 0.3;
            Posture p = Posture.at(fx, -59, fz, false);
            // he arrived looking along the ground at a pitch of 72 (what the shallow look of the old solver was)
            Click k = ClickSolver.topFaceDown(3, -60, 3, p, REACH, 40f, 72f, v);
            assertNotNull(k, "a click exists");
            assertEquals(3, k.cx());
            assertEquals(-60, k.cy());
            assertEquals(Face.UP, k.side());
            double[] eye = p.eye(false);
            double hx = k.hx() - eye[0], hy = k.hy() - eye[1], hz = k.hz() - eye[2];
            double t = (-60 - eye[1]) / hy; // the plane y = -60: the bottom of the block he stands on = the top of the block below
            double ex = eye[0] + hx * t, ez = eye[2] + hz * t;
            assertTrue(ex > 3.05 && ex < 3.95 && ez > 3.05 && ez < 3.95, "the ray goes on into the column below: " + ex + "," + ez + " from " + k.describe());
            assertTrue(k.pitch() > 74f, "steeper than the shallow look of 72: " + k.pitch());
        }
    }

    @Test
    void theJumpLookStaysOnTheStandBlockWhileTheEyeRises() {
        // NEW AUTO BREWER, CAREFUL profile: the look chosen for the standing eye pointed at the far edge of the block, walked off it as
        // the eye rose, and the human-speed aim could not turn in time (3 jumps in a row missed). The jump look is solved for the eye at
        // the click and must be on the block from the ground to the top of the jump, for a player a little off the middle of the column.
        FakeView v = flat().block(3, -60, 3);
        Random rnd = new Random(7);
        double clickFeet = -60 + 1.0 + PlayerModel.PILLAR_FEET_ABOVE_FLOOR;
        for (int i = 0; i < 200; i++) {
            double fx = 3.5 + (rnd.nextDouble() - 0.5) * 0.3, fz = 3.5 + (rnd.nextDouble() - 0.5) * 0.3; // within 0.15 of the middle
            Posture ground = Posture.at(fx, -59, fz, false), raised = Posture.at(fx, clickFeet, fz, false);
            for (Face want : new Face[]{null, Face.NORTH, Face.EAST, Face.SOUTH, Face.WEST}) {
                Click k = ClickSolver.topFaceForJump(3, -60, 3, ground, raised, REACH, (float) (rnd.nextDouble() * 360 - 180), 20f, v, want);
                assertNotNull(k, "a jump look exists (facing " + want + ") at " + fx + "," + fz);
                if (want == null) assertTrue(k.pitch() > 85, "without a facing the look is (nearly) straight down: " + k.describe());
                double[] eye = raised.eye(false);
                if (want != null) assertTrue(Geometry.facesClearly(want, k.hx() - eye[0], k.hz() - eye[2]), "the look faces " + want + ": " + k.describe());
                double[] d = ClickSolver.dir(k.yaw(), k.pitch());
                for (double feet = -59; feet <= -57.75 + 1e-9; feet += 0.05) {
                    double ey = feet + PlayerModel.EYE_STAND;
                    RayHit h = v.raycast(fx, ey, fz, fx + d[0] * REACH, ey + d[1] * REACH, fz + d[2] * REACH, REACH);
                    assertTrue(h != null && h.is(3, -60, 3) && h.face() == Face.UP, "the crosshair is on the block with the feet at " + feet + " (facing " + want + ", " + k.describe() + ")");
                }
            }
        }
    }

    @Test
    void aCentredPlayerLooksStraightDownAndKeepsHisYaw() {
        FakeView v = flat().block(3, -60, 3);
        Posture ground = Posture.at(3.5, -59, 3.5, false), raised = Posture.at(3.5, -57.9, 3.5, false);
        Click k = ClickSolver.topFaceForJump(3, -60, 3, ground, raised, REACH, 183f, 40f, v, null);
        assertNotNull(k);
        assertEquals(90f, k.pitch(), 1e-3);
        assertEquals(183f, k.yaw(), 1e-3, "no turn for nothing");
    }

    @Test
    void aBlockMadeOfPartsIsAimedAtPartByPart() {
        // a brewing stand's bounding box has faces the ray goes straight through: the solver must aim at the plate and the rod themselves
        FakeView v = flat().brewingStand(-40, -60, -80);
        v.wanted = BlockRules.solid();
        Posture p = Posture.at(-38.5, -60, -80.5, true); // standing 1.5 east of the stand, sneaking (a brewing stand opens when clicked)
        Click k = ClickSolver.place(-39, -60, -80, BlockRules.solid(), p, REACH, 90f, 0f, true, v, v);
        assertNotNull(k, "the base plate's east side or the rod can be clicked");
        assertEquals(new double[]{-40}[0], k.cx());
        assertEquals(Face.EAST, k.side());
        // the base plate is 2 px high: the point is on the plate or on the rod, never in the air beside them
        boolean onPlate = k.hy() <= -60 + 2 / 16.0 + 1e-9 && Math.abs(k.hx() - (-40 + 15 / 16.0)) < 1e-6;
        boolean onRod = k.hy() <= -60 + 14 / 16.0 + 1e-9 && Math.abs(k.hx() - (-40 + 9 / 16.0)) < 1e-6;
        assertTrue(onPlate || onRod, "the hit is on a real surface: " + k.describe());
    }

    @Test
    void theClickTheStepPlannedIsOneMoreCandidate() {
        // the plan's own point (0.25 across the face) is tried, even when it is not on the solver's grid
        FakeView v = flat().block(-40, -60, -80);
        Posture p = Posture.at(-38.5, -60, -79.5, false);
        Planned plan = new Planned(-40, -60, -80, Face.EAST, -39.0, -59.75, -79.5);
        Click k = ClickSolver.place(-39, -60, -80, BlockRules.solid(), p, REACH, 90f, 0f, true, v, v, null, null, plan);
        assertNotNull(k);
    }

    @Test
    void useBreakAndPillarDown() {
        FakeView v = flat().block(3, -60, 3).slab(6, -60, 3);
        Posture p = Posture.at(4.5, -60, 5.5, false);
        Click use = ClickSolver.use(6, -60, 3, p, REACH, 0, 0, v);
        assertNotNull(use, "a thin block can be clicked on its real shape");
        assertTrue(use.hy() <= -59.5 + 1e-9, "the slab's top is at half height: " + use.describe());
        Click hit = ClickSolver.hit(3, -60, 3, p, REACH, 0, 0, v);
        assertNotNull(hit);
        assertTrue(hit.distance() <= REACH);
        // standing on the block at 3,-60,3 (feet at -59): straight down at its top
        Posture on = Posture.at(3.4, -59, 3.6, false);
        Click down = ClickSolver.below(3, -60, 3, on, REACH, 12f, v);
        assertNotNull(down);
        assertEquals(90f, down.pitch());
        assertEquals(Face.UP, down.side());
        assertEquals(-59.0, down.hy(), 1e-9);
        assertTrue(Math.abs(down.hx() - 3.4) < 1e-9 && Math.abs(down.hz() - 3.6) < 1e-9, "the point right under the feet");
        assertNull(ClickSolver.use(6, -60, 3, Posture.at(4.5, -60, 5.5, true), REACH, 0, 0, v), "never use a block while sneaking");
        assertTrue(PlayerModel.EYE_SNEAK < PlayerModel.EYE_STAND);
    }
}
