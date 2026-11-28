package com.smartbuilder.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Opens {@code BlockItem.getPlacementState} (protected) to the click re-solver's placement prediction.
 *
 * <p>WHY the item's own method and not {@code item.getBlock().getPlacementState}: torches, signs, banners and other
 * {@code VerticallyAttachableBlockItem}s choose between the standing block and the WALL block inside the item (Minecraft 1.21.1
 * {@code VerticallyAttachableBlockItem.getPlacementState}: it walks {@code ctx.getPlacementDirections()}, clicked side first). Asking
 * only the standing block predicted a standing torch for every wall-torch click, so the solver threw every good click out
 * ("game predicts another state") in the NEW AUTO BREWER test. {@code BlockItem.place} itself calls exactly this method.
 */
@Mixin(BlockItem.class)
public interface BlockItemAccessor {
    @Invoker("getPlacementState")
    BlockState smartbuilder$placementState(ItemPlacementContext context);
}
