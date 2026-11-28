package com.smartbuilder.filter;

import com.smartbuilder.McBootstrap;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.block.enums.StairShape;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.Direction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** "Replace A with B": B keeps every property both blocks have (same name, same kind of value, a value B accepts) and drops the rest. */
class PropertyMapperTest {
    @BeforeAll
    static void boot() {
        McBootstrap.init();
    }

    @Test
    void stairsKeepFacingHalfShapeAndWater() {
        BlockState from = Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.EAST).with(Properties.BLOCK_HALF, BlockHalf.TOP)
            .with(Properties.STAIR_SHAPE, StairShape.INNER_LEFT).with(Properties.WATERLOGGED, true);
        BlockState to = PropertyMapper.map(from, Blocks.COBBLESTONE_STAIRS);
        assertSame(Blocks.COBBLESTONE_STAIRS, to.getBlock());
        assertEquals(Direction.EAST, to.get(Properties.HORIZONTAL_FACING));
        assertEquals(BlockHalf.TOP, to.get(Properties.BLOCK_HALF));
        assertEquals(StairShape.INNER_LEFT, to.get(Properties.STAIR_SHAPE));
        assertTrue(to.get(Properties.WATERLOGGED));
    }

    @Test
    void logsKeepTheirAxis() {
        for (Direction.Axis axis : Direction.Axis.values()) {
            BlockState to = PropertyMapper.map(Blocks.OAK_LOG.getDefaultState().with(Properties.AXIS, axis), Blocks.SPRUCE_LOG);
            assertEquals(axis, to.get(Properties.AXIS));
        }
    }

    @Test
    void slabsKeepTheirType() {
        for (SlabType type : SlabType.values()) {
            BlockState to = PropertyMapper.map(Blocks.OAK_SLAB.getDefaultState().with(Properties.SLAB_TYPE, type), Blocks.STONE_SLAB);
            assertEquals(type, to.get(Properties.SLAB_TYPE));
        }
    }

    @Test
    void aBlockWithoutPropertiesGetsNone() {
        assertSame(Blocks.STONE.getDefaultState(), PropertyMapper.map(Blocks.COBBLESTONE.getDefaultState(), Blocks.STONE));
        // and a block with properties turned into one without drops them
        BlockState stone = PropertyMapper.map(Blocks.OAK_STAIRS.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.WEST), Blocks.STONE);
        assertSame(Blocks.STONE.getDefaultState(), stone);
    }

    @Test
    void aPropertyWithTheSameNameButAnotherKindOfValueIsNotCopied() {
        // a door's "half" is upper / lower, a trapdoor's is top / bottom: the same name, another kind of value
        BlockState door = Blocks.OAK_DOOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.SOUTH).with(Properties.OPEN, true).with(Properties.POWERED, true);
        BlockState trapdoor = PropertyMapper.map(door, Blocks.OAK_TRAPDOOR);
        assertEquals(Direction.SOUTH, trapdoor.get(Properties.HORIZONTAL_FACING), "facing is the same kind of value");
        assertTrue(trapdoor.get(Properties.OPEN) && trapdoor.get(Properties.POWERED), "open and powered are booleans on both");
        assertEquals(BlockHalf.BOTTOM, trapdoor.get(Properties.BLOCK_HALF), "the door's half (upper / lower) is not the trapdoor's: it keeps its default");
    }

    @Test
    void aValueTheNewBlockCannotHaveFallsBackToItsDefault() {
        // a dispenser can face up; a hopper's facing is never up
        BlockState dispenser = Blocks.DISPENSER.getDefaultState().with(Properties.FACING, Direction.UP);
        BlockState hopper = PropertyMapper.map(dispenser, Blocks.HOPPER);
        assertEquals(Blocks.HOPPER.getDefaultState().get(Properties.HOPPER_FACING), hopper.get(Properties.HOPPER_FACING));
        // and a sideways hopper keeps its side when it becomes a dispenser
        BlockState side = PropertyMapper.map(Blocks.HOPPER.getDefaultState().with(Properties.HOPPER_FACING, Direction.WEST), Blocks.DISPENSER);
        assertEquals(Direction.WEST, side.get(Properties.FACING));
    }

    @Test
    void observersKeepFacingAndThePropertiesTheyShare() {
        BlockState from = Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.UP).with(Properties.POWERED, true);
        BlockState to = PropertyMapper.map(from, Blocks.PISTON);
        assertEquals(Direction.UP, to.get(Properties.FACING));
        assertFalse(to.contains(Properties.POWERED));
        assertTrue(PropertyMapper.dropped(Blocks.OBSERVER, Blocks.PISTON).contains("powered"));
    }
}
