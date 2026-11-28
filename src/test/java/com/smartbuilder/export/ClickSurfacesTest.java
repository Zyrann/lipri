package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.ClickFaces;
import com.smartbuilder.planner.Face;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.EmptyBlockView;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bone Bottem, found in the game 2026-10-03: the hopper on top of a composter was planned against the composter's INSIDE floor (a pocket 13/16 deep in the middle
 * of the top face). A player beside the block aims across the rim and the game's raycast stops at the wall: every candidate "hit the composter's west wall",
 * the block was NO_FACE for ever. Only the rim is a click surface of a pocketed top; a step of a stair still is (it is open on one side).
 */
class ClickSurfacesTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private static ClickFaces faces(Block b) {
        VoxelShape shape = b.getDefaultState().getOutlineShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
        return ClickSurfaces.of(shape);
    }

    private static double deepest(ClickFaces f, Face side) {
        double[] r = f.rects(side);
        double d = 0;
        for (int i = 0; i < r.length; i += 5) d = Math.max(d, r[i]);
        return d;
    }

    @Test
    void theInsideOfAComposterIsNoClickSurfaceButItsRimIs() {
        ClickFaces f = faces(Blocks.COMPOSTER);
        assertNotNull(f);
        assertTrue(f.any(Face.UP), "the rim can be clicked");
        assertTrue(deepest(f, Face.UP) < 0.01, "nothing sunk into the pocket is offered: deepest " + deepest(f, Face.UP));
    }

    @Test
    void theInsideOfAHopperAndACauldronIsNoClickSurfaceEither() {
        for (Block b : new Block[]{Blocks.HOPPER, Blocks.CAULDRON}) {
            ClickFaces f = faces(b);
            assertNotNull(f, b.toString());
            assertTrue(f.any(Face.UP), b + ": the rim can be clicked");
            assertTrue(deepest(f, Face.UP) < 0.01, b + ": deepest " + deepest(f, Face.UP));
        }
    }

    @Test
    void aStairsLowerStepIsStillASurfaceBecauseItIsOpenOnOneSide() {
        ClickFaces f = faces(Blocks.OAK_STAIRS);
        assertNotNull(f);
        assertTrue(deepest(f, Face.UP) > 0.4, "the lower step of a stair is 0.5 below the top: deepest " + deepest(f, Face.UP));
    }
}
