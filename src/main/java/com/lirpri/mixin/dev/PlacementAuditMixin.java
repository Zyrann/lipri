package com.lirpri.mixin.dev;

import com.lirpri.Lirpri;
import net.minecraft.block.BlockState;
import net.minecraft.block.DispenserBlock;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.network.ServerPlayerInteractionManager;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** DEV ONLY: retain server evidence if Bone's intermittent dispenser state recurs. */
@Mixin(ServerPlayerInteractionManager.class)
public abstract class PlacementAuditMixin {
    @Unique private BlockPos lirpri$auditPos;
    @Unique private BlockState lirpri$before;

    // Exact Yarn 1.21.1 ServerPlayerInteractionManager.interactBlock invokes
    // ItemStack.useOnBlock. ItemPlacementContext resolves replaceable vs adjacent
    // placement before that call; read both classes in the pinned Loom sources.
    @Inject(method = "interactBlock", at = @At("HEAD"), require = 1)
    private void lirpri$before(ServerPlayerEntity player, World world, ItemStack stack, Hand hand,
                                    BlockHitResult hit, CallbackInfoReturnable<ActionResult> cir) {
        lirpri$auditPos = null;
        if (!Boolean.getBoolean("lirpri.selftest") || !(stack.getItem() instanceof BlockItem item)
            || !(item.getBlock() instanceof DispenserBlock)) return;
        lirpri$auditPos = new ItemPlacementContext(player, hand, stack, hit).getBlockPos().toImmutable();
        lirpri$before = world.getBlockState(lirpri$auditPos);
        Lirpri.LOG.info("SERVER PLACEMENT before: target={} state={} eye={} yaw={} pitch={} sneak={} item={} click={} side={}",
            lirpri$auditPos, lirpri$before, player.getEyePos(), player.getYaw(), player.getPitch(),
            player.isSneaking(), stack, hit.getBlockPos(), hit.getSide());
    }

    @Inject(method = "interactBlock", at = @At("RETURN"), require = 1)
    private void lirpri$after(ServerPlayerEntity player, World world, ItemStack stack, Hand hand,
                                   BlockHitResult hit, CallbackInfoReturnable<ActionResult> cir) {
        if (lirpri$auditPos == null) return;
        Lirpri.LOG.info("SERVER PLACEMENT after: target={} before={} after={} result={} remaining={}",
            lirpri$auditPos, lirpri$before, world.getBlockState(lirpri$auditPos), cir.getReturnValue(), stack);
        lirpri$auditPos = null;
        lirpri$before = null;
    }
}
