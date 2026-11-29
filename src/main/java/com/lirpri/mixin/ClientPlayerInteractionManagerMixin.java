package com.lirpri.mixin;

import com.lirpri.execute.MiningHold;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While Lirpri mines a scaffold block, vanilla must not abort it: {@code MinecraftClient.handleInputEvents} calls
 * {@code handleBlockBreaking(attackKey pressed && mouse locked)} every tick, and when that is false it calls
 * {@code ClientPlayerInteractionManager.cancelBlockBreaking()}, which sends ABORT_DESTROY_BLOCK and resets the progress. The hook is Lirpri's own
 * (Minecraft 1.21.1 sources only): a flag set only in a tick in which the executor itself advanced the mining ({@link MiningHold}) cancels that one call, and
 * nothing else does.
 */
@Mixin(ClientPlayerInteractionManager.class)
public abstract class ClientPlayerInteractionManagerMixin {
    @Inject(method = "cancelBlockBreaking", at = @At("HEAD"), cancellable = true)
    private void lirpri$keepMining(CallbackInfo ci) {
        if (MiningHold.active()) ci.cancel();
    }
}
