package com.smartbuilder.compare;

import com.smartbuilder.McBootstrap;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.StairShape;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TargetComparatorTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    @Test
    void sameStateIsCorrect() {
        BlockState stairs = Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST);
        assertEquals(TargetStatus.CORRECT, TargetComparator.compare(stairs, stairs));
    }

    @Test
    void airAndReplaceableThingsCountAsEmpty() {
        BlockState stone = Blocks.STONE.getDefaultState();
        assertEquals(TargetStatus.EMPTY, TargetComparator.compare(stone, Blocks.AIR.getDefaultState()));
        assertEquals(TargetStatus.EMPTY, TargetComparator.compare(stone, Blocks.CAVE_AIR.getDefaultState()));
        assertEquals(TargetStatus.EMPTY, TargetComparator.compare(stone, Blocks.WATER.getDefaultState()));
        assertEquals(TargetStatus.EMPTY, TargetComparator.compare(stone, Blocks.SHORT_GRASS.getDefaultState()));
    }

    @Test
    void differentSolidBlockIsWrongBlock() {
        assertEquals(TargetStatus.WRONG_BLOCK, TargetComparator.compare(Blocks.STONE.getDefaultState(), Blocks.DIRT.getDefaultState()));
        // dirt and grass are NOT treated as the same block (the old attempt did, see LESSONS.md)
        assertEquals(TargetStatus.WRONG_BLOCK, TargetComparator.compare(Blocks.DIRT.getDefaultState(), Blocks.GRASS_BLOCK.getDefaultState()));
    }

    @Test
    void wrongFacingOrHalfIsWrongState() {
        BlockState want = Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH);
        BlockState facingWrong = want.with(Properties.HORIZONTAL_FACING, Direction.SOUTH);
        BlockState halfWrong = want.with(Properties.BLOCK_HALF, BlockHalf.TOP);
        assertEquals(TargetStatus.WRONG_STATE, TargetComparator.compare(want, facingWrong));
        assertEquals(TargetStatus.WRONG_STATE, TargetComparator.compare(want, halfWrong));

        BlockState observer = Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.UP);
        assertEquals(TargetStatus.WRONG_STATE, TargetComparator.compare(observer, observer.with(Properties.FACING, Direction.DOWN)));
    }

    @Test
    void designStatesAreCompared() {
        // open/closed and repeater delay are part of a design, so they must match (the old attempt ignored "open")
        BlockState closed = Blocks.OAK_TRAPDOOR.getDefaultState().with(Properties.OPEN, false);
        assertEquals(TargetStatus.WRONG_STATE, TargetComparator.compare(closed, closed.with(Properties.OPEN, true)));
        BlockState repeater = Blocks.REPEATER.getDefaultState().with(Properties.DELAY, 3);
        assertEquals(TargetStatus.WRONG_STATE, TargetComparator.compare(repeater, repeater.with(Properties.DELAY, 1)));
        BlockState waterlogged = Blocks.OAK_STAIRS.getDefaultState().with(Properties.WATERLOGGED, true);
        assertEquals(TargetStatus.WRONG_STATE, TargetComparator.compare(waterlogged, waterlogged.with(Properties.WATERLOGGED, false)));
    }

    @Test
    void selfUpdatingPropertiesAreOnlySettling() {
        BlockState lever = Blocks.LEVER.getDefaultState();
        assertEquals(TargetStatus.SETTLING_ONLY, TargetComparator.compare(lever, lever.with(Properties.POWERED, true)));

        BlockState stairs = Blocks.OAK_STAIRS.getDefaultState();
        assertEquals(TargetStatus.SETTLING_ONLY, TargetComparator.compare(stairs, stairs.with(Properties.STAIR_SHAPE, StairShape.INNER_LEFT)));

        BlockState fence = Blocks.OAK_FENCE.getDefaultState();
        assertEquals(TargetStatus.SETTLING_ONLY, TargetComparator.compare(fence, fence.with(Properties.NORTH, true)));

        BlockState wire = Blocks.REDSTONE_WIRE.getDefaultState();
        assertEquals(TargetStatus.SETTLING_ONLY, TargetComparator.compare(wire, wire.with(Properties.POWER, 7)));
    }

    @Test
    void wrongStateWinsOverSettling() {
        // facing differs AND powered differs: still WRONG_STATE
        BlockState lever = Blocks.LEVER.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH);
        BlockState other = lever.with(Properties.HORIZONTAL_FACING, Direction.EAST).with(Properties.POWERED, true);
        assertEquals(TargetStatus.WRONG_STATE, TargetComparator.compare(lever, other));
    }
}
