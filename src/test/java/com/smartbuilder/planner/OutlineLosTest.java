package com.smartbuilder.planner;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage 5, planner accuracy (LESSONS.md TC-8): the planner's line of sight is the block's real OUTLINE, the shape the game's crosshair hits - a
 * torch or a bamboo stem blocks a ray although the player walks through it, a slab or a fence lets a ray through above / beside its parts, and
 * water never blocks.
 */
class OutlineLosTest {
    /** A bamboo stem: 3 px wide, the whole cell high, in the middle. Passable (no collision). */
    private static final BlockRules BAMBOO = new BlockRules(false, 0, true, false, false, Face.DOWN, java.util.EnumSet.of(Face.DOWN), null, Phase.STRUCTURE,
        HitHalf.ANY, null, null, false).withTraits(Traits.NONE.withOutline(Outline.of(0.40625, 0, 0.40625, 0.59375, 1, 0.59375)));
    /** A bottom slab: the lower half of the cell. Collides. */
    private static final BlockRules SLAB = BlockRules.bottomSlab().withTraits(Traits.NONE.withOutline(Outline.of(0, 0, 0, 1, 0.5, 1)));
    /** Water: the ray goes through. */
    private static final BlockRules WATER = new BlockRules(false, 0, false, false, false, null, null, null, Phase.FLUIDS, HitHalf.ANY, null, null, false)
        .withTraits(Traits.NONE.withOutline(Outline.EMPTY).withFluid(Fluid.WATER, 0));

    private static Grid grid() {
        return new Grid(0, 0, 0, 9, 5, 9);
    }

    private static void put(Grid g, int x, int y, int z, BlockRules r) {
        g.fill(g.idx(x, y, z), 7, r);
    }

    @Test
    void anOutlineIsExactBoxesWithValueEquality() {
        assertSame(Outline.FULL, Outline.of(0, 0, 0, 1, 1, 1));
        assertSame(Outline.EMPTY, Outline.of());
        assertEquals(Outline.of(0, 0, 0, 1, 0.5, 1), Outline.of(0, 0, 0, 1, 0.5, 1));
        assertNotEquals(Outline.of(0, 0, 0, 1, 0.5, 1), Outline.of(0, 0, 0, 1, 0.6, 1));
        assertEquals(Outline.of(0, 0, 0, 1, 0.5, 1).hashCode(), Outline.of(0, 0, 0, 1, 0.5, 1).hashCode());
        assertThrows(IllegalArgumentException.class, () -> Outline.of(0, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> Outline.of(0.5, 0, 0, 0.5, 1, 1));
        assertTrue(Outline.FULL.isFullCube() && !Outline.EMPTY.isFullCube() && Outline.EMPTY.isEmpty());
    }

    @Test
    void theOldTwoWayGuessIsWhatARuleWithoutAnOutlineMeans() {
        assertSame(Outline.FULL, BlockRules.solid().lineOfSightShape());
        assertSame(Outline.EMPTY, BlockRules.AIR.lineOfSightShape());
        assertSame(Outline.EMPTY, BlockRules.floorAttached(Phase.POWER).lineOfSightShape());
        assertEquals(Grid.LOS_FULL, Grid.losClass(BlockRules.solid()));
        assertEquals(Grid.LOS_FREE, Grid.losClass(BlockRules.AIR));
        assertEquals(Grid.LOS_PARTIAL, Grid.losClass(BAMBOO));
        assertEquals(Grid.LOS_FREE, Grid.losClass(WATER));
    }

    @Test
    void aPlantWithoutCollisionStillBlocksTheRayThroughItsStem() {
        Grid g = grid();
        put(g, 5, 1, 5, BAMBOO);
        // eye at the west of the stem, level with it: straight through the middle of the cell hits the stem
        assertFalse(Geometry.lineClear(g, 2.5, 1.5, 5.5, 8.5, 1.5, 5.5), "through the stem");
        // the same ray a third of a block to the side passes between the stem and the cell's edge
        assertTrue(Geometry.lineClear(g, 2.5, 1.5, 5.15, 8.5, 1.5, 5.15), "beside the stem");
        // the old model called the cell free either way (passable): the walker's graph still does
        assertTrue(g.isPassable(g.idx(5, 1, 5)));
    }

    @Test
    void aBottomSlabLetsARayPassAboveItsTopAndBlocksOneThroughItsBody() {
        Grid g = grid();
        put(g, 5, 1, 5, SLAB);
        assertTrue(Geometry.lineClear(g, 2.5, 1.9, 5.5, 8.5, 1.9, 5.5), "above the slab's top (y 1.5) the ray is free");
        assertFalse(Geometry.lineClear(g, 2.5, 1.3, 5.5, 8.5, 1.3, 5.5), "through the slab");
        // a ray from above going down across the slab's top surface into the cell below it ends inside the slab's cell but above the body
        assertTrue(Geometry.lineClear(g, 4.5, 4.5, 5.5, 5.5, 1.6, 5.5));
        assertFalse(Geometry.lineClear(g, 4.5, 4.5, 5.5, 5.5, 1.2, 5.5), "ends inside the slab");
    }

    @Test
    void waterNeverBlocksTheCrosshair() {
        Grid g = grid();
        put(g, 5, 1, 5, WATER);
        put(g, 5, 2, 5, WATER);
        assertTrue(Geometry.lineClear(g, 1.5, 2.5, 5.5, 8.5, 1.5, 5.5));
        assertFalse(g.isPassable(g.idx(5, 1, 5)), "but the walker never wades");
    }

    @Test
    void aWholeCubeStillBlocksAndOutsideTheBoxIsSolid() {
        Grid g = grid();
        put(g, 5, 1, 5, BlockRules.solid());
        assertFalse(Geometry.lineClear(g, 2.5, 1.5, 5.5, 8.5, 1.5, 5.5));
        assertTrue(Geometry.lineClear(g, 2.5, 3.5, 5.5, 8.5, 3.5, 5.5));
        assertFalse(Geometry.lineClear(g, -3.5, 1.5, 5.5, 8.5, 1.5, 5.5), "the cells outside the grid count as solid");
    }

    @Test
    void aRayThatOnlyTouchesTheEdgeOfAPartialBoxIsBlocked() {
        Grid g = grid();
        put(g, 5, 1, 5, SLAB);
        // the top face of the slab is at y = 1.5: a ray along it touches the box (closed test: not reliable in the game)
        assertFalse(Geometry.lineClear(g, 2.5, 1.5, 5.5, 8.5, 1.5, 5.5));
    }

    @Test
    void theHitPointOnTheClickedBlocksOwnCellIsStillExempt() {
        Grid g = grid();
        put(g, 5, 1, 5, SLAB);
        // a click on the slab's top face from above: the hit point (5.5, 1.5, 5.5) is on the slab itself
        assertTrue(Geometry.lineClear(g, 4.0, 4.0, 5.5, 5.5, 1.5, 5.5, 5, 1, 5));
    }

    @Test
    void aPlanNeverClicksThroughABambooStem() {
        // A block to place on flat ground, a bamboo stem standing right in the straight line from where the player is to the middle of the
        // click surface. The plan still exists (another hit point on the face passes beside the stem) but no click of it may cross the stem's box.
        Scene s = new Scene().player(1, 0, 5);
        s.world.put(new Pos(3, 0, 5), 1001, BAMBOO);
        s.targets.add(new Target(new Pos(5, 0, 5), '#', BlockRules.solid()));
        Scene.Outcome o = s.run();
        assertTrue(o.validation().ok(), () -> o.validation().errors() + " " + o.plan().log());
        assertEquals(1, o.placed());
        double[] stem = BAMBOO.outline().raw();
        for (Plan.PlanStep st : o.plan().steps()) {
            if (st.type() != Plan.StepType.PLACE) continue;
            double feet = st.stand().y() + 1.0 + (st.jump() ? PlayerModel.PILLAR_FEET_ABOVE_FLOOR : 0);
            double eyeY = feet + (st.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
            assertFalse(Outline.hits(stem, 3, 0, 5, st.px(), eyeY, st.pz(), st.hx() - st.px(), st.hy() - eyeY, st.hz() - st.pz()),
                "the click from " + st.stand() + " at " + st.hx() + "," + st.hy() + "," + st.hz() + " crosses the bamboo stem");
        }
    }
}
