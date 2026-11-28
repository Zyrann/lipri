package com.smartbuilder.execute;

import com.smartbuilder.McBootstrap;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.ChestType;
import net.minecraft.block.enums.ComparatorMode;
import net.minecraft.block.enums.SlabType;
import net.minecraft.block.enums.StairShape;
import net.minecraft.fluid.FluidState;
import net.minecraft.fluid.Fluids;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Stage 3 comparison rule (PLANNER.md "Exact states") and the follow-up clicks, with the game's real block states. */
class StateMatchTest {
    @Test void theFinalPoweredLeverNeedsAUseClickAfterVanillaPlacement() {
        BlockState placed = Blocks.LEVER.getDefaultState();
        BlockState wanted = placed.with(Properties.POWERED, true);

        FollowUp click = FollowUp.next(wanted, placed);
        assertNotNull(click, "placing the lever does not energize the piston circuit");
        assertEquals(FollowUp.Kind.USE, click.kind());
        assertNull(FollowUp.duringConstruction(wanted, placed), "ordinary placement must leave the circuit off");
        assertNull(FollowUp.next(wanted, wanted), "an activated lever must not be toggled again on resume");
    }

    @Test void leverPowerMustMatchAtFinalVerification() {
        BlockState off = Blocks.LEVER.getDefaultState();
        BlockState on = off.with(Properties.POWERED, true);

        assertTrue(StateMatch.acceptsPlacement(on, off, new MapView(), P));
        assertEquals("powered", StateMatch.finalDifference(on, off));
        assertEquals("powered", StateMatch.finalDifference(off, on));
        assertNull(StateMatch.finalDifference(on, on));
    }

    @Test void aquaticGrowthAlreadySuppliesFullPreparationWater() {
        assertTrue(StateMatch.preparedWater(Blocks.KELP.getDefaultState()));
        assertTrue(StateMatch.preparedWater(Blocks.KELP_PLANT.getDefaultState()));
        assertTrue(StateMatch.preparedWater(Blocks.WATER.getDefaultState()));
        assertTrue(StateMatch.preparedWater(Blocks.SEAGRASS.getDefaultState()));
        assertFalse(StateMatch.preparedWater(Blocks.WATER.getDefaultState().with(net.minecraft.block.FluidBlock.LEVEL, 4)));
        assertFalse(StateMatch.preparedWater(Blocks.LAVA.getDefaultState()));
        assertFalse(StateMatch.preparedWater(Blocks.AIR.getDefaultState()));
    }
    @Test void expectedFlowInAnUnfinishedFluidCellIsNotAnUnexpectedSolidBlock() {
        BlockState waterFlow = Blocks.WATER.getDefaultState().with(net.minecraft.block.FluidBlock.LEVEL, 6);
        assertTrue(StateMatch.expectedFluidBeforePlacement(Blocks.WATER.getDefaultState(), waterFlow));
        assertTrue(StateMatch.expectedFluidBeforePlacement(Blocks.KELP.getDefaultState(), waterFlow));
        assertFalse(StateMatch.expectedFluidBeforePlacement(Blocks.LAVA.getDefaultState(), waterFlow));
        assertFalse(StateMatch.expectedFluidBeforePlacement(Blocks.STONE.getDefaultState(), waterFlow));
        assertFalse(StateMatch.expectedFluidBeforePlacement(Blocks.WATER.getDefaultState(), Blocks.STONE.getDefaultState()));
    }
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    /** A tiny world: only the blocks put in, air elsewhere. */
    private static final class MapView implements BlockView {
        final Map<BlockPos, BlockState> blocks = new HashMap<>();

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return blocks.getOrDefault(pos, Blocks.AIR.getDefaultState());
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return Fluids.EMPTY.getDefaultState();
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getBottomY() {
            return -64;
        }
    }

    private static final BlockPos P = new BlockPos(0, 0, 0);

    @Test
    void transientAndConnectionPropertiesAreNeverWrong() {
        BlockState observer = Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.UP);
        assertTrue(StateMatch.finalMatch(observer, observer.with(Properties.POWERED, true)));
        BlockState fence = Blocks.OAK_FENCE.getDefaultState();
        assertTrue(StateMatch.finalMatch(fence, fence.with(Properties.NORTH, true)));
        assertTrue(StateMatch.onlyConnectionsDiffer(fence, fence.with(Properties.NORTH, true)));
        // but a facing is
        assertEquals("facing", StateMatch.finalDifference(observer, observer.with(Properties.FACING, Direction.DOWN)));
    }

    @Test
    void stairShapeIsIgnoredRightAfterTheClickButCheckedAtTheEnd() {
        BlockState target = Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH).with(Properties.STAIR_SHAPE, StairShape.OUTER_LEFT);
        BlockState placed = target.with(Properties.STAIR_SHAPE, StairShape.STRAIGHT);
        assertTrue(StateMatch.acceptsPlacement(target, placed, new MapView(), P));
        assertEquals("shape", StateMatch.finalDifference(target, placed));
        assertFalse(StateMatch.acceptsPlacement(target, placed.with(Properties.BLOCK_HALF, BlockHalf.TOP), new MapView(), P));
    }

    @Test
    void followUpPropertiesAreNotExpectedRightAfterTheClick() {
        BlockState repeater = Blocks.REPEATER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST).with(Properties.DELAY, 3);
        BlockState placed = repeater.with(Properties.DELAY, 1);
        assertTrue(StateMatch.acceptsPlacement(repeater, placed, new MapView(), P));
        assertEquals("delay", StateMatch.finalDifference(repeater, placed));
        assertFalse(StateMatch.acceptsPlacement(repeater, placed.with(Properties.HORIZONTAL_FACING, Direction.WEST), new MapView(), P));
        // an iron trapdoor cannot be opened by hand: "open" must come out of the placement itself
        BlockState iron = Blocks.IRON_TRAPDOOR.getDefaultState().with(Properties.OPEN, true);
        assertFalse(StateMatch.acceptsPlacement(iron, iron.with(Properties.OPEN, false), new MapView(), P));
        BlockState oak = Blocks.OAK_TRAPDOOR.getDefaultState().with(Properties.OPEN, true);
        assertTrue(StateMatch.acceptsPlacement(oak, oak.with(Properties.OPEN, false), new MapView(), P));
    }

    @Test
    void chestHalvesMaySingleOnlyWhileThePartnerIsMissing() {
        BlockState left = Blocks.CHEST.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH).with(Properties.CHEST_TYPE, ChestType.LEFT);
        BlockState single = left.with(Properties.CHEST_TYPE, ChestType.SINGLE);
        MapView w = new MapView();
        assertTrue(StateMatch.acceptsPlacement(left, single, w, P), "first half of a double: single is fine for now");
        // the partner of a LEFT chest facing north is to the east
        w.blocks.put(P.east(), left.with(Properties.CHEST_TYPE, ChestType.SINGLE));
        assertFalse(StateMatch.acceptsPlacement(left, single, w, P), "partner there: it must be a real double now");
        // a target single chest must never be merged by accident
        assertFalse(StateMatch.acceptsPlacement(single, left, new MapView(), P));
    }

    @Test
    void bambooShootCountsAsBamboo() {
        BlockState bamboo = Blocks.BAMBOO.getDefaultState();
        assertTrue(StateMatch.acceptsPlacement(bamboo, Blocks.BAMBOO_SAPLING.getDefaultState(), new MapView(), P));
        assertTrue(StateMatch.finalMatch(bamboo, Blocks.BAMBOO_SAPLING.getDefaultState()));
        assertTrue(StateMatch.finalMatch(bamboo, bamboo.with(Properties.AGE_1, 1)));
    }

    @Test
    void dirtAndGrassAndRegrowingPlantSegmentsAreNatural() {
        assertTrue(StateMatch.finalMatch(Blocks.DIRT.getDefaultState(), Blocks.GRASS_BLOCK.getDefaultState()));
        assertTrue(StateMatch.finalMatch(Blocks.GRASS_BLOCK.getDefaultState(), Blocks.DIRT.getDefaultState()));
        BlockState bamboo = Blocks.BAMBOO.getDefaultState();
        // an upper segment regrows when the segment below is there (a shoot counts)
        assertTrue(StateMatch.regrowingSegment(bamboo, bamboo, Blocks.BAMBOO_SAPLING.getDefaultState()));
        assertFalse(StateMatch.regrowingSegment(bamboo, bamboo, Blocks.AIR.getDefaultState()), "nothing below: it cannot grow back");
        assertFalse(StateMatch.regrowingSegment(bamboo, Blocks.DIRT.getDefaultState(), Blocks.DIRT.getDefaultState()), "the base itself is not a regrowing segment");
        assertFalse(StateMatch.regrowingSegment(Blocks.STONE.getDefaultState(), Blocks.STONE.getDefaultState(), Blocks.STONE.getDefaultState()));
    }

    @Test
    void followUpsAreComputedFromTheActualStateOneClickAtATime() {
        BlockState target = Blocks.REPEATER.getDefaultState().with(Properties.DELAY, 4);
        assertNotNull(FollowUp.next(target, target.with(Properties.DELAY, 2)));
        assertNull(FollowUp.next(target, target), "already right: no click (never repeated after a relog)");
        BlockState comparator = Blocks.COMPARATOR.getDefaultState().with(Properties.COMPARATOR_MODE, ComparatorMode.SUBTRACT);
        assertEquals(FollowUp.Kind.USE, FollowUp.next(comparator, comparator.with(Properties.COMPARATOR_MODE, ComparatorMode.COMPARE)).kind());
        BlockState dbl = Blocks.OAK_SLAB.getDefaultState().with(Properties.SLAB_TYPE, SlabType.DOUBLE);
        assertEquals(FollowUp.Kind.SECOND_SLAB, FollowUp.next(dbl, dbl.with(Properties.SLAB_TYPE, SlabType.BOTTOM)).kind());
        BlockState gate = Blocks.OAK_FENCE_GATE.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST).with(Properties.OPEN, true);
        FollowUp open = FollowUp.next(gate, gate.with(Properties.OPEN, false));
        assertEquals(Direction.WEST, open.avoidFacing(), "facing the gate's back while opening would turn it around");
        BlockState note = Blocks.NOTE_BLOCK.getDefaultState().with(Properties.NOTE, 5);
        assertNotNull(FollowUp.next(note, note.with(Properties.NOTE, 4)));
        assertNull(FollowUp.next(note, note.with(Properties.NOTE, 5)));
    }
}
