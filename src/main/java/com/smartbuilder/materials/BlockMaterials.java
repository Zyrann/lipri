package com.smartbuilder.materials;

import net.minecraft.item.Item;

import java.util.List;

/**
 * What one target block state costs in items.
 *
 * @param items        items consumed (usually one; a double slab is 2 slabs; a waterlogged stair adds a water bucket)
 * @param manualReason non-null when the block cannot be obtained/placed as a plain item (fire, portal, flowing water, creative-only
 *                     blocks...): the player has to deal with it by hand. Null when the block is fine.
 * @param laterStage   non-null when the block itself can be placed but a detail of its state cannot be built yet (water inside a
 *                     waterlogged block: it needs a bucket used on the block, which is a later stage). The block is still placed.
 *
 * A block that needs no item by itself (the upper half of a door, the head of a bed) has an empty item list and no
 * manual reason: the other half already counts for the whole thing.
 */
public record BlockMaterials(List<ItemNeed> items, String manualReason, String laterStage) {

    public BlockMaterials(List<ItemNeed> items, String manualReason) {
        this(items, manualReason, null);
    }

    public BlockMaterials withLaterStage(String note) {
        return new BlockMaterials(items, manualReason, note);
    }

    /** {@code count} of one item. */
    public record ItemNeed(Item item, int count) {
    }

    public boolean needsManual() {
        return manualReason != null;
    }

    public static BlockMaterials of(Item item, int count) {
        return new BlockMaterials(List.of(new ItemNeed(item, count)), null);
    }

    public static BlockMaterials of(List<ItemNeed> items) {
        return new BlockMaterials(items, null);
    }

    /** Needs no item of its own (its other half counts). */
    public static BlockMaterials none() {
        return new BlockMaterials(List.of(), null);
    }

    public static BlockMaterials manual(String reason) {
        return new BlockMaterials(List.of(), reason);
    }
}
