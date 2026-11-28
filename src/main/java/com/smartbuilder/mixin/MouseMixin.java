package com.smartbuilder.mixin;

import com.smartbuilder.execute.BuildSession;
import net.minecraft.client.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The once-per-frame place where the game applies the real mouse to the view ({@code MinecraftClient.render} calls {@code Mouse.tick}
 * right before it draws the world). While a build is running the builder's own "mouse" is applied here too: the view moves on by the
 * real time that passed since the last frame, so the camera moves on every frame (see {@code Aim}). Nothing happens when no build runs.
 */
@Mixin(Mouse.class)
public abstract class MouseMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void smartbuilder$frame(CallbackInfo ci) {
        BuildSession.frameHook();
    }
}
