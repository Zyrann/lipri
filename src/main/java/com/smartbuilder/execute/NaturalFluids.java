package com.smartbuilder.execute;

import com.smartbuilder.planner.Fluid;
import com.smartbuilder.planner.FluidFeed;
import com.smartbuilder.planner.Outline;
import com.smartbuilder.planner.Pos;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.FluidBlock;
import net.minecraft.fluid.FluidState;
import net.minecraft.fluid.Fluids;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Map;

/** Context-dependent verification of blocks that vanilla creates from placed sources. */
final class NaturalFluids {
    private NaturalFluids() { }

    static boolean generated(BlockState wanted) {
        return wanted.getBlock() instanceof FluidBlock && !wanted.getFluidState().isStill()
            || wanted.isOf(Blocks.BUBBLE_COLUMN);
    }

    static boolean matches(BlockState wanted, BlockState now, World world, BlockPos pos) {
        if (wanted.isOf(Blocks.BUBBLE_COLUMN)) return bubbleMatches(wanted, now, world, pos);
        if (!(wanted.getBlock() instanceof FluidBlock) || wanted.getFluidState().isStill()) return false;
        // A waterlogged solid is not the schematic's open flowing-water cell.
        // Its still FluidState could otherwise falsely satisfy the upstream proof.
        if (!(now.getBlock() instanceof FluidBlock)) return false;
        Fluid kind = kind(wanted.getFluidState());
        if (kind == Fluid.NONE || kind(now.getFluidState()) != kind) return false;
        Map<Pos, FluidFeed.Cell> observed = new HashMap<>();
        return FluidFeed.fed(at -> observed.computeIfAbsent(at, p -> {
            if (!world.getChunkManager().isChunkLoaded(p.x() >> 4, p.z() >> 4)) return FluidFeed.Cell.DRY;
            BlockPos cell = new BlockPos(p.x(), p.y(), p.z());
            BlockState state = world.getBlockState(cell);
            FluidState fluid = state.getFluidState();
            if (fluid.isEmpty()) return FluidFeed.Cell.DRY;
            // Yarn FlowableFluid.receivesFlow uses BlockState.getCollisionShape,
            // not getOutlineShape: kelp's full outline must not seal its water.
            return new FluidFeed.Cell(kind(fluid), fluid.getLevel(), fluid.isStill(), shape(state.getCollisionShape(world, cell)));
        }), new Pos(pos.getX(), pos.getY(), pos.getZ()), kind);
    }

    private static boolean bubbleMatches(BlockState wanted, BlockState now, World world, BlockPos pos) {
        // Yarn BubbleColumnBlock.update / isStillWater / getBubbleState: a column
        // consists of still water over soul sand (up) or magma (down), and can
        // pass through existing bubble columns. Verify the entire actual column.
        if (!stillColumn(now)) return false;
        if (now.isOf(Blocks.BUBBLE_COLUMN) && now.get(Properties.DRAG) != wanted.get(Properties.DRAG)) return false;
        BlockPos cursor = pos.down();
        // Yarn HeightLimitView.getBottomY supplies World's inclusive build-height floor.
        while (cursor.getY() >= world.getBottomY()) {
            BlockState below = world.getBlockState(cursor);
            if (below.isOf(Blocks.SOUL_SAND)) return !wanted.get(Properties.DRAG);
            if (below.isOf(Blocks.MAGMA_BLOCK)) return wanted.get(Properties.DRAG);
            if (!stillColumn(below)) return false;
            if (below.isOf(Blocks.BUBBLE_COLUMN) && below.get(Properties.DRAG) != wanted.get(Properties.DRAG)) return false;
            cursor = cursor.down();
        }
        return false;
    }

    private static boolean stillColumn(BlockState state) {
        return state.isOf(Blocks.BUBBLE_COLUMN)
            || state.isOf(Blocks.WATER) && state.getFluidState().isStill() && state.getFluidState().getLevel() >= 8;
    }

    private static Fluid kind(FluidState state) {
        if (state.isEmpty()) return Fluid.NONE;
        if (Fluids.WATER.matchesType(state.getFluid())) return Fluid.WATER;
        if (Fluids.LAVA.matchesType(state.getFluid())) return Fluid.LAVA;
        return Fluid.NONE;
    }

    private static Outline shape(VoxelShape collision) {
        if (collision.isEmpty()) return Outline.EMPTY;
        var boxes = collision.getBoundingBoxes();
        double[] values = new double[boxes.size() * 6];
        int i = 0;
        for (Box box : boxes) {
            values[i++] = box.minX; values[i++] = box.minY; values[i++] = box.minZ;
            values[i++] = box.maxX; values[i++] = box.maxY; values[i++] = box.maxZ;
        }
        return Outline.of(values);
    }
}
