package com.smartbuilder.mixin;

import com.smartbuilder.execute.Corrections;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sees every position correction of the server ({@code onPlayerPositionLook}) on the game thread, before and after the client applies it,
 * so {@link Corrections} can say where the player was, where he was put and what the mod was doing (a "rubber band" is always a bug
 * during a build). Nothing is changed: the hooks only read. (The method runs twice for a packet that arrives on the network thread: once
 * there, where it hands itself over to the game thread, and once on the game thread; the hooks ignore the first.)
 */
@Mixin(ClientPlayNetworkHandler.class)
public abstract class ClientPlayNetworkHandlerMixin {
    @Inject(method = "onItemPickupAnimation", at = @At("HEAD"))
    private void smartbuilder$scaffoldPickup(net.minecraft.network.packet.s2c.play.ItemPickupAnimationS2CPacket packet, CallbackInfo ci) {
        com.smartbuilder.execute.BuildSession.scaffoldPickup(packet);
    }

    @Inject(method = "onPlayerPositionLook", at = @At("HEAD"))
    private void smartbuilder$beforeCorrection(PlayerPositionLookS2CPacket packet, CallbackInfo ci) {
        Corrections.before(packet);
    }

    @Inject(method = "onPlayerPositionLook", at = @At("RETURN"))
    private void smartbuilder$afterCorrection(PlayerPositionLookS2CPacket packet, CallbackInfo ci) {
        Corrections.after(packet);
    }
}
