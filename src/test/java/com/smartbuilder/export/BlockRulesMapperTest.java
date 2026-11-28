package com.smartbuilder.export;

import com.smartbuilder.McBootstrap;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.HitHalf;
import com.smartbuilder.planner.Phase;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.FluidBlock;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.enums.BlockFace;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The mapper against the real 1.21.1 block data (no world needed: collision shapes and properties only). */
class BlockRulesMapperTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    private static BlockRules r(BlockState s) {
        return BlockRulesMapper.rulesFor(s);
    }

    @Test
    void campfiresFaceWithThePlayerInsteadOfPromisingAnArbitraryClick() {
        for (var block : new net.minecraft.block.Block[]{Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE}) {
            for (Direction direction : Direction.Type.HORIZONTAL) {
                var mapped = BlockRulesMapper.map(block.getDefaultState().with(Properties.HORIZONTAL_FACING, direction));
                assertFalse(mapped.facingUnmodeled());
                assertEquals(Face.valueOf(direction.name()), mapped.rules().requiredYaw());
            }
        }
    }

    @Test
    void trapdoorsCanUseVerticalSupportsWithTheCorrectFacingAndHalf() {
        for (var half : BlockHalf.values()) {
            var rules = r(Blocks.OAK_TRAPDOOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.WEST).with(Properties.BLOCK_HALF, half));
            Face neighbor = half == BlockHalf.BOTTOM ? Face.DOWN : Face.UP;
            assertTrue(rules.acceptsClickNeighbor(neighbor));
            assertFalse(rules.acceptsClickNeighbor(neighbor.opposite()));
            assertEquals(Face.EAST, rules.yawForClick(neighbor.opposite()));
            assertTrue(rules.acceptsClickNeighbor(Face.EAST));
            assertNull(rules.yawForClick(Face.WEST), "a wall click takes facing from its side");
        }
    }

    @Test
    void fullBlocksAreSolidStandableClickable() {
        BlockRules stone = r(Blocks.STONE.getDefaultState());
        assertTrue(stone.fullSolid());
        assertEquals(1.0, stone.standableTop());
        assertFalse(stone.passable());
        assertTrue(stone.clickable());
        assertEquals(Phase.STRUCTURE, stone.phase());
        assertNull(stone.attachTo());
        assertTrue(stone.allowedClickFaces().isEmpty());
        assertFalse(stone.interactive());
        assertEquals(BlockRules.solid(), stone, "a plain cube must equal the planner's own solid()");
        assertEquals(BlockRules.AIR, r(Blocks.AIR.getDefaultState()));
    }

    /**
     * LESSONS.md S5-15: a waterlogged block's water is released the moment the executor fills it, so it is built in the LAST phase with the
     * fluids - after every block that seals it. (It kept its structure phase, the inside-out order put a waterlogged slab before its own
     * walls, and the water ran over the whole site.) The same blocks dry keep their ordinary phase.
     */
    @Test
    void aWaterloggedBlockIsBuiltInTheLastPhaseAndTheSameBlockDryIsNot() {
        BlockState trapdoor = Blocks.OAK_TRAPDOOR.getDefaultState();
        BlockState slab = Blocks.OAK_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.BOTTOM);
        BlockState stairs = Blocks.OAK_STAIRS.getDefaultState();
        for (BlockState dry : new BlockState[]{trapdoor, slab, stairs}) {
            BlockState wet = dry.with(Properties.WATERLOGGED, true);
            assertEquals(Phase.FLUIDS, r(wet).phase(), wet.toString());
            assertTrue(r(dry).phase().ordinal() < Phase.FLUIDS.ordinal(), "the dry " + dry + " keeps an ordinary phase");
        }
    }

    @Test
    void slabsAndStairsKeepTheirHalfAndStandingHeight() {
        BlockRules bottom = r(Blocks.STONE_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.BOTTOM));
        assertEquals(0.5, bottom.standableTop());
        assertEquals(HitHalf.BOTTOM, bottom.hitHalf());
        assertFalse(bottom.fullSolid());
        BlockRules top = r(Blocks.STONE_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.TOP));
        assertEquals(1.0, top.standableTop());
        assertEquals(HitHalf.TOP, top.hitHalf());
        BlockRules dbl = r(Blocks.STONE_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.DOUBLE));
        assertTrue(dbl.fullSolid());

        BlockState stairs = Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST).with(Properties.BLOCK_HALF, BlockHalf.TOP);
        BlockRules sr = r(stairs);
        assertEquals(Face.EAST, sr.requiredYaw(), "stairs face the way the player faces");
        assertEquals(HitHalf.TOP, sr.hitHalf());
        assertFalse(sr.fullSolid());
        assertTrue(sr.standableTop() > 0 && sr.standableTop() <= 1.0);
        BlockRules low = r(Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST).with(Properties.BLOCK_HALF, BlockHalf.BOTTOM));
        assertEquals(0.5, low.standableTop(), "the low step of a bottom stair is what the player stands on");
    }

    @Test
    void torchesAndWallAttachedBlocksNeedTheirSupport() {
        BlockRules floorTorch = r(Blocks.TORCH.getDefaultState());
        assertEquals(Face.DOWN, floorTorch.attachTo());
        assertEquals(Set.of(Face.DOWN), floorTorch.allowedClickFaces());
        assertTrue(floorTorch.passable());
        assertFalse(floorTorch.clickable());
        assertEquals(0.0, floorTorch.standableTop());

        BlockRules wallTorch = r(Blocks.WALL_TORCH.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH));
        assertEquals(Face.SOUTH, wallTorch.attachTo(), "a torch facing north hangs on the block to its south");
        assertEquals(Set.of(Face.SOUTH), wallTorch.allowedClickFaces());

        assertEquals(Phase.POWER, r(Blocks.REDSTONE_TORCH.getDefaultState()).phase());
        assertEquals(Phase.COMPONENTS, floorTorch.phase());

        BlockRules leverFloor = r(Blocks.LEVER.getDefaultState().with(Properties.BLOCK_FACE, BlockFace.FLOOR));
        assertEquals(Face.DOWN, leverFloor.attachTo());
        assertEquals(Face.NORTH, leverFloor.requiredYaw(), "a floor lever faces the way the player faces (default FACING north)");
        BlockRules leverCeiling = r(Blocks.LEVER.getDefaultState().with(Properties.BLOCK_FACE, BlockFace.CEILING).with(Properties.HORIZONTAL_FACING, Direction.EAST));
        assertEquals(Face.EAST, leverCeiling.requiredYaw());
        assertEquals(Face.UP, leverCeiling.attachTo());
        BlockRules buttonWall = r(Blocks.STONE_BUTTON.getDefaultState().with(Properties.BLOCK_FACE, BlockFace.WALL).with(Properties.HORIZONTAL_FACING, Direction.EAST));
        assertEquals(Face.WEST, buttonWall.attachTo());
        assertNull(buttonWall.requiredYaw(), "a wall button gets its facing from the wall, not from the player");
        assertEquals(Phase.POWER, buttonWall.phase());

        BlockRules ladder = r(Blocks.LADDER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.WEST));
        assertEquals(Face.EAST, ladder.attachTo());
    }

    @Test
    void redstoneComponentsGetPhasesAndDependencies() {
        BlockRules dust = r(Blocks.REDSTONE_WIRE.getDefaultState());
        assertEquals(Phase.POWER, dust.phase());
        assertEquals(Face.DOWN, dust.attachTo());
        assertEquals(EnumSet.allOf(Face.class), dust.dependsOnNeighbors());
        BlockRules repeater = r(Blocks.REPEATER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH));
        assertEquals(Face.SOUTH, repeater.requiredYaw(), "a repeater facing north is placed by a player facing south");
        assertEquals(Face.DOWN, repeater.attachTo());
        assertTrue(repeater.interactive());
        assertEquals(Phase.POWER, repeater.phase());

        BlockRules observerUp = r(Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.UP));
        assertEquals(Face.UP, observerUp.requiredLook(), "ObserverBlock: FACING = look direction, so facing=up needs a player looking up");
        assertEquals(Face.DOWN, r(Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.DOWN)).requiredLook());
        assertEquals(Face.SOUTH, r(Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.SOUTH)).requiredLook());
        assertEquals(Phase.OBSERVERS, observerUp.phase());
        BlockRules piston = r(Blocks.STICKY_PISTON.getDefaultState().with(Properties.FACING, Direction.NORTH));
        assertEquals(Face.SOUTH, piston.requiredLook());
        assertEquals(Phase.COMPONENTS, piston.phase());
        BlockRules dropper = r(Blocks.DROPPER.getDefaultState().with(Properties.FACING, Direction.DOWN));
        assertEquals(Face.UP, dropper.requiredLook());
        assertTrue(dropper.interactive());
        BlockRules rail = r(Blocks.RAIL.getDefaultState());
        assertEquals(Face.DOWN, rail.attachTo());
        assertEquals(EnumSet.allOf(Face.class), rail.dependsOnNeighbors());
    }


    @Test
    void crafterOrientationNeedsLookAndSometimesYaw() {
        // CrafterBlock.getPlacementState: facing = look.getOpposite(); rotation = UP (sideways), player facing (up), opposite (down)
        BlockRules northUp = r(Blocks.CRAFTER.getDefaultState().with(Properties.ORIENTATION, net.minecraft.block.enums.Orientation.NORTH_UP));
        assertEquals(Face.SOUTH, northUp.requiredLook());
        assertNull(northUp.requiredYaw());
        assertTrue(northUp.interactive());
        BlockRules upEast = r(Blocks.CRAFTER.getDefaultState().with(Properties.ORIENTATION, net.minecraft.block.enums.Orientation.UP_EAST));
        assertEquals(Face.DOWN, upEast.requiredLook());
        assertEquals(Face.EAST, upEast.requiredYaw());
        BlockRules downEast = r(Blocks.CRAFTER.getDefaultState().with(Properties.ORIENTATION, net.minecraft.block.enums.Orientation.DOWN_EAST));
        assertEquals(Face.UP, downEast.requiredLook());
        assertEquals(Face.WEST, downEast.requiredYaw());
        assertFalse(BlockRulesMapper.map(Blocks.CRAFTER.getDefaultState()).facingUnmodeled());
    }
    @Test
    void redstoneDustMustBeSneakClickedSoItsShapeToggleDoesNotConsumePlacement() {
        assertTrue(BlockRulesMapper.isInteractive(Blocks.REDSTONE_WIRE));
        assertTrue(r(Blocks.REDSTONE_WIRE.getDefaultState()).interactive());
    }

    @Test
    void containersAndOpenableBlocksAreInteractive() {
        BlockRules chest = r(Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH));
        assertTrue(chest.interactive());
        assertEquals(Face.NORTH, chest.requiredYaw());
        assertEquals(Phase.COMPONENTS, chest.phase());
        assertTrue(r(Blocks.HOPPER.getDefaultState()).interactive());
        assertTrue(r(Blocks.CRAFTING_TABLE.getDefaultState()).interactive());
        assertTrue(r(Blocks.OAK_DOOR.getDefaultState()).interactive());
        assertTrue(r(Blocks.NOTE_BLOCK.getDefaultState()).interactive());
        assertFalse(r(Blocks.STONE.getDefaultState()).interactive());
        assertFalse(r(Blocks.OAK_PLANKS.getDefaultState()).interactive());
    }

    @Test
    void hoppersLogsAndTrapdoorsRestrictTheClickedFace() {
        BlockRules hopperDown = r(Blocks.HOPPER.getDefaultState().with(Properties.HOPPER_FACING, Direction.DOWN));
        assertEquals(Set.of(Face.DOWN, Face.UP), hopperDown.allowedClickFaces(), "a hopper pointing down: clicked on the block below or under the block above");
        BlockRules hopperEast = r(Blocks.HOPPER.getDefaultState().with(Properties.HOPPER_FACING, Direction.EAST));
        assertEquals(Set.of(Face.EAST), hopperEast.allowedClickFaces());

        BlockRules logY = r(Blocks.OAK_LOG.getDefaultState().with(Properties.AXIS, Direction.Axis.Y));
        assertEquals(Set.of(Face.UP, Face.DOWN), logY.allowedClickFaces());
        BlockRules logX = r(Blocks.OAK_LOG.getDefaultState().with(Properties.AXIS, Direction.Axis.X));
        assertEquals(Set.of(Face.EAST, Face.WEST), logX.allowedClickFaces());
        assertTrue(logX.fullSolid());

        BlockRules trap = r(Blocks.OAK_TRAPDOOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH).with(Properties.BLOCK_HALF, BlockHalf.TOP));
        assertEquals(Set.of(Face.SOUTH), trap.allowedClickFaces());
        assertEquals(HitHalf.TOP, trap.hitHalf());
    }

    @Test
    void gravityCarpetPlantsFluidsAndFences() {
        assertTrue(r(Blocks.SAND.getDefaultState()).needsSupport());
        assertTrue(r(Blocks.GRAVEL.getDefaultState()).needsSupport());
        assertTrue(r(Blocks.WHITE_CONCRETE_POWDER.getDefaultState()).needsSupport());
        assertFalse(r(Blocks.WHITE_CONCRETE.getDefaultState()).needsSupport());

        BlockRules carpet = r(Blocks.WHITE_CARPET.getDefaultState());
        assertTrue(carpet.passable());
        assertEquals(0.0625, carpet.standableTop(), 1e-9);
        assertEquals(Face.DOWN, carpet.attachTo());

        BlockRules flower = r(Blocks.DANDELION.getDefaultState());
        assertEquals(Face.DOWN, flower.attachTo());
        assertTrue(flower.passable());

        BlockRules water = r(Blocks.WATER.getDefaultState());
        assertEquals(Phase.FLUIDS, water.phase());
        assertFalse(water.clickable());

        BlockRules fence = r(Blocks.OAK_FENCE.getDefaultState());
        assertEquals(0.0, fence.standableTop(), "fences are 1.5 high: not standable");
        assertFalse(fence.passable());
        // a fence post is 4/16 wide: the plan cannot promise to aim at that (see faceCoverage)
        assertFalse(fence.clickable());
    }

    @Test
    void onlyNeighboursWithABigFaceCanBeClickedAgainst() {
        // Stage 4 farm test: bamboo (3/16 wide) grew into the build and the plan clicked it at the cell's face, beside the shape: REPLAN_LOOP
        assertFalse(r(Blocks.BAMBOO.getDefaultState()).clickable(), "bamboo");
        assertFalse(r(Blocks.GLASS_PANE.getDefaultState()).clickable(), "a lone glass pane is a post");
        assertTrue(r(Blocks.STONE.getDefaultState()).clickable(), "stone");
        assertTrue(r(Blocks.CHEST.getDefaultState()).clickable(), "a chest covers 14/16 x 14/16");
        assertTrue(r(Blocks.OAK_SLAB.getDefaultState()).clickable(), "a bottom slab: 1.0 from above");
        assertTrue(r(Blocks.OAK_STAIRS.getDefaultState()).clickable(), "stairs");
        assertTrue(r(Blocks.HOPPER.getDefaultState()).clickable(), "a hopper");
        assertTrue(r(Blocks.REPEATER.getDefaultState()).clickable(), "a repeater is flat but its top is a whole face");
        assertTrue(BlockRulesMapper.faceCoverage(Blocks.BAMBOO.getDefaultState().getCollisionShape(net.minecraft.world.EmptyBlockView.INSTANCE, net.minecraft.util.math.BlockPos.ORIGIN)) < 0.3);
    }

    @Test
    void partsCreatedByAnotherBlockAreSkipped() {
        assertNotNull(BlockRulesMapper.skipReason(Blocks.OAK_DOOR.getDefaultState().with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)));
        assertNull(BlockRulesMapper.skipReason(Blocks.OAK_DOOR.getDefaultState().with(Properties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER)));
        assertNotNull(BlockRulesMapper.skipReason(Blocks.RED_BED.getDefaultState().with(Properties.BED_PART, BedPart.HEAD)));
        assertNull(BlockRulesMapper.skipReason(Blocks.RED_BED.getDefaultState().with(Properties.BED_PART, BedPart.FOOT)));
        assertNotNull(BlockRulesMapper.skipReason(Blocks.PISTON_HEAD.getDefaultState()));
        assertNotNull(BlockRulesMapper.skipReason(Blocks.WATER.getDefaultState().with(FluidBlock.LEVEL, 3)));
        assertNull(BlockRulesMapper.skipReason(Blocks.WATER.getDefaultState()));
        assertNull(BlockRulesMapper.skipReason(Blocks.STONE.getDefaultState()));
    }

    @Test
    void hazardsAreNeitherWalkableNorStandable() {
        for (net.minecraft.block.Block b : new net.minecraft.block.Block[]{Blocks.LAVA, Blocks.WATER, Blocks.FIRE, Blocks.MAGMA_BLOCK, Blocks.CACTUS,
            Blocks.SWEET_BERRY_BUSH, Blocks.POWDER_SNOW, Blocks.COBWEB, Blocks.CAMPFIRE, Blocks.STONE_PRESSURE_PLATE, Blocks.TRIPWIRE, Blocks.SEAGRASS}) {
            BlockState s = b.getDefaultState();
            assertTrue(BlockRulesMapper.hazard(s), b.toString());
            BlockRules r = BlockRulesMapper.rulesFor(s);
            assertFalse(r.passable(), b.toString());
            assertEquals(0.0, r.standableTop(), b.toString());
        }
        // ordinary ground, plants and waterlogged solid blocks are not hazards
        assertFalse(BlockRulesMapper.hazard(Blocks.GRASS_BLOCK.getDefaultState()));
        assertFalse(BlockRulesMapper.hazard(Blocks.SHORT_GRASS.getDefaultState()));
        assertFalse(BlockRulesMapper.hazard(Blocks.OAK_SLAB.getDefaultState().with(net.minecraft.state.property.Properties.WATERLOGGED, true)));
        assertEquals(1.0, BlockRulesMapper.rulesFor(Blocks.OAK_SLAB.getDefaultState().with(net.minecraft.state.property.Properties.SLAB_TYPE,
            net.minecraft.block.enums.SlabType.TOP).with(net.minecraft.state.property.Properties.WATERLOGGED, true)).standableTop(), 1e-9);
    }

    @Test
    void aFloorBelowTheWaterSurfaceOfItsOwnCellIsNoFloor() {
        // Bone Bottem, in the game: the builder filled a bottom trapdoor with water, then planned a walk across it; the feet stood IN the water and three
        // jumps onto the next block failed. A source fills 8/9 of its cell: a bottom trapdoor (3/16) and a bottom slab (1/2) are no floor once waterlogged,
        // a top slab (1) and a full block are; dry, every one of them is a floor as before.
        var wl = net.minecraft.state.property.Properties.WATERLOGGED;
        BlockState trapdoor = Blocks.OAK_TRAPDOOR.getDefaultState().with(net.minecraft.state.property.Properties.BLOCK_HALF, net.minecraft.block.enums.BlockHalf.BOTTOM);
        assertTrue(BlockRulesMapper.rulesFor(trapdoor).standableTop() > 0, "dry bottom trapdoor");
        assertEquals(0.0, BlockRulesMapper.rulesFor(trapdoor.with(wl, true)).standableTop(), 1e-9, "waterlogged bottom trapdoor");
        BlockState slab = Blocks.OAK_SLAB.getDefaultState();
        assertEquals(0.5, BlockRulesMapper.rulesFor(slab).standableTop(), 1e-9, "dry bottom slab");
        assertEquals(0.0, BlockRulesMapper.rulesFor(slab.with(wl, true)).standableTop(), 1e-9, "waterlogged bottom slab");
    }

    @Test
    void everyRegisteredStateMapsWithoutThrowing() {
        // 1.21.1 has ~27,000 block states: none may crash the mapper, and the rules must always be internally consistent
        int count = 0, unmodeled = 0;
        java.util.Map<String, Integer> unmodeledBlocks = new java.util.TreeMap<>();
        for (BlockState s : net.minecraft.block.Block.STATE_IDS) {
            BlockRulesMapper.Mapped m = BlockRulesMapper.map(s);
            BlockRules r = m.rules();
            count++;
            if (m.facingUnmodeled()) {
                unmodeled++;
                unmodeledBlocks.merge(net.minecraft.registry.Registries.BLOCK.getId(s.getBlock()).getPath(), 1, Integer::sum);
            }
            if (r.fullSolid() && !BlockRulesMapper.hazard(s)) assertEquals(1.0, r.standableTop(), s.toString());
            if (BlockRulesMapper.hazard(s)) { // Stage 4: never walked into or stood on
                assertEquals(0.0, r.standableTop(), s.toString());
                assertFalse(r.passable(), s.toString());
            }
            assertTrue(r.standableTop() >= 0 && r.standableTop() <= 1.0, s.toString());
            if (r.fullSolid()) assertFalse(r.passable(), s.toString());
            if (r.attachTo() != null) assertTrue(r.allowedClickFaces().contains(r.attachTo()), s.toString());
        }
        System.out.println("MAPPER states=" + count + " with unmodelled facing=" + unmodeled + " kinds=" + unmodeledBlocks.size() + " " + unmodeledBlocks.keySet());
        assertTrue(count > 20000, "expected the whole block state registry, got " + count);
    }

    // ---------------------------------------------------------------------------------------------------- Stage 5: real outlines

    @Test
    void theOutlineIsTheShapeTheCrosshairHitsNotTheCollisionBox() {
        assertNull(r(Blocks.STONE.getDefaultState()).outline(), "a cube keeps the default");
        assertEquals(com.smartbuilder.planner.Outline.FULL, r(Blocks.STONE.getDefaultState()).lineOfSightShape());

        BlockRules slab = r(Blocks.STONE_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.BOTTOM));
        assertEquals(com.smartbuilder.planner.Outline.of(0, 0, 0, 1, 0.5, 1), slab.outline(), "a bottom slab is the lower half of its cell");

        // walked through, but the ray hits it (the whole point of TC-8)
        BlockRules torch = r(Blocks.TORCH.getDefaultState());
        assertTrue(torch.passable());
        assertFalse(torch.lineOfSightShape().isEmpty(), "a torch has an outline");
        BlockRules dust = r(Blocks.REDSTONE_WIRE.getDefaultState());
        assertTrue(dust.passable() && !dust.lineOfSightShape().isEmpty());
        BlockRules repeater = r(Blocks.REPEATER.getDefaultState());
        assertFalse(repeater.lineOfSightShape().isEmpty());
        BlockRules button = r(Blocks.STONE_BUTTON.getDefaultState());
        assertFalse(button.lineOfSightShape().isEmpty());

        // the collision of a fence is 1.5 high, its outline one block: a ray one block up passes over the post's top only outside the cell
        BlockRules fence = r(Blocks.OAK_FENCE.getDefaultState());
        assertFalse(fence.passable());
        double[] fb = fence.lineOfSightShape().bounds();
        assertEquals(1.0, fb[4], 1e-9, "the outline of a fence post ends at the top of its cell");
        assertTrue(fb[3] - fb[0] < 0.3, "and is only a post wide");

        BlockRules hopper = r(Blocks.HOPPER.getDefaultState());
        assertTrue(hopper.lineOfSightShape().count() > 1, "a hopper is several boxes (rim, funnel, spout)");
    }

    @Test
    void waterAndLavaHaveNoOutlineSoTheRayGoesThrough() {
        for (BlockState s : new BlockState[]{Blocks.WATER.getDefaultState(), Blocks.LAVA.getDefaultState(), Blocks.WATER.getDefaultState().with(FluidBlock.LEVEL, 3)}) {
            BlockRules w = r(s);
            assertTrue(w.lineOfSightShape().isEmpty(), s.toString());
            assertFalse(w.passable(), "the walker never wades: " + s);
        }
    }

    @Test
    void aBlockWithARandomModelOffsetHasItsOutlineWhereThatCellPutsIt() {
        BlockState bamboo = Blocks.BAMBOO.getDefaultState();
        assertTrue(bamboo.hasModelOffset());
        java.util.Set<com.smartbuilder.planner.Outline> seen = new java.util.HashSet<>();
        for (int x = 0; x < 6; x++) {
            for (int z = 0; z < 6; z++) {
                BlockRules at = BlockRulesMapper.rulesFor(bamboo, net.minecraft.world.EmptyBlockView.INSTANCE, new net.minecraft.util.math.BlockPos(x, 64, z));
                double[] b = at.lineOfSightShape().bounds();
                assertTrue(b[0] >= 0 && b[3] <= 1 && b[2] >= 0 && b[5] <= 1, "the stem stays inside its cell: " + at.lineOfSightShape());
                assertTrue(b[3] - b[0] < 0.4 && b[5] - b[2] < 0.4, "and is thin (a bamboo stem is 6 px wide): " + at.lineOfSightShape());
                seen.add(at.lineOfSightShape());
            }
        }
        assertTrue(seen.size() > 4, "the stems of different cells sit in different places: " + seen.size() + " different outlines in 36 cells");
    }
}
