package com.smartbuilder.planner.validate;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Geometry;
import com.smartbuilder.planner.Grid;
import com.smartbuilder.planner.Outline;
import com.smartbuilder.planner.Traits;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The planner's line of sight (a voxel walk with exact tests inside partial cells) and the independent checker's (a plain loop over every cell of
 * the segment's bounding box) must agree on real outlines: the checker may never call blocked what the planner promised clear... and the other way
 * round the planner may be more careful, but only in ties (a ray exactly on an edge).
 */
class OutlineAgreementTest {
    private static BlockRules rule(Outline o, boolean passable) {
        return new BlockRules(!passable && o.isFullCube(), 0, passable, false, false, null, null, null, com.smartbuilder.planner.Phase.STRUCTURE,
            com.smartbuilder.planner.HitHalf.ANY, null, null, false).withTraits(Traits.NONE.withOutline(o));
    }

    private static final BlockRules[] PALETTE = {
        BlockRules.solid(),
        rule(Outline.of(0, 0, 0, 1, 0.5, 1), false),                                  // bottom slab
        rule(Outline.of(0, 0.5, 0, 1, 1, 1), false),                                  // top slab
        rule(Outline.of(0.40625, 0, 0.40625, 0.59375, 1, 0.59375), true),             // bamboo / a thin stem
        rule(Outline.of(0.375, 0, 0.375, 0.625, 1, 0.625, 0, 0.375, 0.4375, 0.375, 0.5625, 0.5625), false), // a fence post and an arm
        rule(Outline.of(0.375, 0, 0.375, 0.625, 0.625, 0.625), true),                  // a torch-like box
        rule(Outline.of(0, 0, 0, 1, 0.125, 1), true),                                  // a repeater
        rule(Outline.EMPTY, false),                                                    // water
        BlockRules.AIR,
    };

    @Test
    void thePlannersRayAndTheCheckersRayAgreeOnRandomOutlines() {
        Random rnd = new Random(20260927L);
        int cases = 0, plannerClearCheckerBlocked = 0, plannerBlockedCheckerClear = 0, bothClear = 0;
        for (int round = 0; round < 60; round++) {
            Grid g = new Grid(0, 0, 0, 9, 9, 9);
            BlockRules[][][] cells = new BlockRules[10][10][10];
            for (int z = 0; z < 10; z++) for (int y = 0; y < 10; y++) for (int x = 0; x < 10; x++) {
                BlockRules r = rnd.nextInt(3) == 0 ? PALETTE[rnd.nextInt(PALETTE.length)] : BlockRules.AIR;
                cells[x][y][z] = r;
                if (!r.equals(BlockRules.AIR)) g.fill(g.idx(x, y, z), 5, r);
            }
            Sight.Cells view = (x, y, z) -> x < 0 || y < 0 || z < 0 || x > 9 || y > 9 || z > 9 ? new double[]{0, 0, 0, 1, 1, 1} : Sight.shapeOf(cells[x][y][z]);
            for (int k = 0; k < 400; k++) {
                double ex = 0.3 + rnd.nextDouble() * 8.4, ey = 0.3 + rnd.nextDouble() * 8.4, ez = 0.3 + rnd.nextDouble() * 8.4;
                double hx = 0.3 + rnd.nextDouble() * 8.4, hy = 0.3 + rnd.nextDouble() * 8.4, hz = 0.3 + rnd.nextDouble() * 8.4;
                boolean planner = Geometry.lineClear(g, ex, ey, ez, hx, hy, hz);
                boolean checker = Sight.clear(view, ex, ey, ez, hx, hy, hz);
                cases++;
                if (planner && checker) bothClear++;
                if (planner && !checker) plannerClearCheckerBlocked++;
                if (!planner && checker) plannerBlockedCheckerClear++;
            }
        }
        System.out.println("OUTLINE agreement: " + cases + " rays, both clear " + bothClear + ", planner clear / checker blocked " + plannerClearCheckerBlocked
            + ", planner blocked / checker clear " + plannerBlockedCheckerClear);
        assertEquals(0, plannerClearCheckerBlocked, "the planner must never promise a click the checker calls blocked");
        assertTrue(bothClear > cases / 20, "the test must have plenty of free rays too: " + bothClear);
        assertTrue(plannerBlockedCheckerClear <= cases / 200, "the two tests differ only in exact ties: " + plannerBlockedCheckerClear);
    }
}
