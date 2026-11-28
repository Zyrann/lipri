package com.smartbuilder.restock;

import net.minecraft.block.BarrelBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.EnderChestBlock;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;

/**
 * The containers the builder may take materials from (Stage 7): a chest, a trapped chest (only when the owner marked it), a barrel, an ender chest and a shulker
 * box that stands in the world. Not hoppers, droppers, dispensers, furnaces, brewing stands, crafters or decorated pots: nothing there is a store.
 */
public enum ContainerKind {
    CHEST("chest"), TRAPPED_CHEST("trapped_chest"), BARREL("barrel"), SHULKER_BOX("shulker_box"), ENDER_CHEST("ender_chest");

    /** The word in the sources file and in the messages. */
    public final String id;

    ContainerKind(String id) {
        this.id = id;
    }

    /** Which kind of container this block is, or null. (TrappedChestBlock is a ChestBlock: asked first.) */
    public static ContainerKind of(BlockState s) {
        if (s.isOf(Blocks.TRAPPED_CHEST)) return TRAPPED_CHEST;
        if (s.getBlock() instanceof ChestBlock) return CHEST;
        if (s.getBlock() instanceof BarrelBlock) return BARREL;
        if (s.getBlock() instanceof ShulkerBoxBlock) return SHULKER_BOX;
        if (s.getBlock() instanceof EnderChestBlock) return ENDER_CHEST;
        return null;
    }

    public static ContainerKind ofId(String id) {
        for (ContainerKind k : values()) if (k.id.equals(id)) return k;
        return null;
    }

    /** The other half of a double chest (chest or trapped chest), or null for every other block. */
    public static BlockPos partnerOf(BlockView world, BlockPos pos) {
        BlockState s = world.getBlockState(pos);
        if (!(s.getBlock() instanceof ChestBlock) || !s.contains(ChestBlock.CHEST_TYPE) || s.get(ChestBlock.CHEST_TYPE) == ChestType.SINGLE) return null;
        return pos.offset(ChestBlock.getFacing(s));
    }

    /** One position for a double chest, whichever half was asked for (the smaller x, then z): so the same chest is one source, not two. */
    public static BlockPos canonical(BlockView world, BlockPos pos) {
        BlockPos other = partnerOf(world, pos);
        if (other == null) return pos;
        return other.getX() < pos.getX() || (other.getX() == pos.getX() && other.getZ() < pos.getZ()) ? other : pos;
    }
}
