package com.lirpri.mixin;

import com.lirpri.event.Ev;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tells Lirpri the world is being LEFT (quit to the title, "disconnect", a kick), while the world and the player still exist: a running build then pauses and
 * saves its progress. {@code MinecraftClient.disconnect(Screen, boolean)} is the one method every way out of a world goes through; the hook is at its head and only
 * fires when a world is loaded. (Fabric API's {@code ClientPlayConnectionEvents.DISCONNECT} fires when the connection has closed, after the world is gone.)
 */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
    @Shadow
    public ClientWorld world;

    // Yarn 1.21.1 MinecraftClient#getWindowTitle supplies the title at startup and on world changes.
    @Inject(method = "getWindowTitle", at = @At("RETURN"), cancellable = true)
    private void lirpri$title(CallbackInfoReturnable<String> cir) {
        cir.setReturnValue(cir.getReturnValue() + " | Lipri");
    }

    @Inject(method = "disconnect(Lnet/minecraft/client/gui/screen/Screen;Z)V", at = @At("HEAD"))
    private void lirpri$leaving(Screen screen, boolean transferring, CallbackInfo ci) {
        if (world != null) Ev.gameLeft();
    }
}
