package com.smartbuilder.schematic;

import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;

/** One block the schematic wants at a world position: the full block state, rotation/mirror already applied. */
public record TargetBlock(BlockPos pos, BlockState state) {
}
