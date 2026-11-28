package com.smartbuilder.dev;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Stage 6 (task 1): the three redstone structures that fire while half built if their parts go in the wrong order. One definition for the in-game
 * self-test ({@code BuildSelfTest}: built for real, the world watched every tick) and for the offline test that plans the same blocks with the real block
 * rules ({@code RedstoneCasesTest}), so both always talk about the same structures. Positions are relative to the scenario's origin.
 */
public final class RedstoneCases {
    private RedstoneCases() {
    }

    /**
     * The classic observer-and-piston clock. The observer watches the piston, its output runs through a stone and two dust back to the cell above the
     * piston (quasi-connectivity). Whatever moves first would start it, so the observer (which starts it) has to come after everything it powers.
     */
    public static Map<BlockPos, BlockState> pistonClock() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(new BlockPos(0, 0, 0), Blocks.PISTON.getDefaultState().with(Properties.FACING, Direction.NORTH));
        m.put(new BlockPos(1, 0, 0), Blocks.OBSERVER.getDefaultState().with(Properties.FACING, Direction.WEST));
        m.put(new BlockPos(2, 0, 0), Blocks.STONE.getDefaultState());
        m.put(new BlockPos(1, 1, 0), Blocks.REDSTONE_WIRE.getDefaultState());
        m.put(new BlockPos(2, 1, 0), Blocks.REDSTONE_WIRE.getDefaultState());
        return m;
    }

    /**
     * Two hoppers passing items back and forth, a comparator reading one of them, dust from the comparator into a dropper, and a redstone torch beside the
     * first dust (the lock): the torch powers the line, so it goes in last of all, after the dropper and the stone above it.
     */
    public static Map<BlockPos, BlockState> hopperClock() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(new BlockPos(0, 0, 0), Blocks.HOPPER.getDefaultState().with(Properties.HOPPER_FACING, Direction.EAST));
        m.put(new BlockPos(1, 0, 0), Blocks.HOPPER.getDefaultState().with(Properties.HOPPER_FACING, Direction.WEST));
        m.put(new BlockPos(0, 0, 1), Blocks.COMPARATOR.getDefaultState().with(Properties.HORIZONTAL_FACING, Direction.NORTH));
        for (int x = 0; x <= 2; x++) m.put(new BlockPos(x, 0, 2), Blocks.REDSTONE_WIRE.getDefaultState());
        m.put(new BlockPos(3, 0, 2), Blocks.DROPPER.getDefaultState().with(Properties.FACING, Direction.EAST));
        m.put(new BlockPos(0, 0, 3), Blocks.REDSTONE_TORCH.getDefaultState());
        m.put(new BlockPos(3, 1, 2), Blocks.STONE.getDefaultState());
        return m;
    }

    /** A redstone block, a line of dust pointing into a dispenser, and stones around it: the redstone block goes in last, when the dispenser's surroundings exist. */
    public static Map<BlockPos, BlockState> dustIntoDispenser() {
        Map<BlockPos, BlockState> m = new LinkedHashMap<>();
        m.put(new BlockPos(0, 0, 0), Blocks.REDSTONE_BLOCK.getDefaultState());
        for (int x = 1; x <= 3; x++) m.put(new BlockPos(x, 0, 0), Blocks.REDSTONE_WIRE.getDefaultState());
        m.put(new BlockPos(4, 0, 0), Blocks.DISPENSER.getDefaultState().with(Properties.FACING, Direction.NORTH));
        m.put(new BlockPos(5, 0, 0), Blocks.STONE.getDefaultState());
        m.put(new BlockPos(4, 1, 0), Blocks.STONE.getDefaultState());
        return m;
    }
}
