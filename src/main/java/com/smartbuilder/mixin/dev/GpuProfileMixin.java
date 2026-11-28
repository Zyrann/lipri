package com.smartbuilder.mixin.dev;

import com.smartbuilder.dev.GpuProfile;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.GlTimer;
import net.minecraft.client.gui.hud.DebugHud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Exact pinned Yarn MinecraftClient.render: enable its existing GlTimer
 * branch during an explicitly profiled dev run, without showing the debug HUD. */
@Mixin(MinecraftClient.class)
public abstract class GpuProfileMixin {
    @Redirect(method="render",at=@At(value="INVOKE",target="Lnet/minecraft/client/gui/hud/DebugHud;shouldShowDebugHud()Z"),require=1)
    private boolean smartbuilder$profileGpu(DebugHud hud) {
        return GpuProfile.enabled() || hud.shouldShowDebugHud();
    }

    // Read both native availability checks, including the old query just
    // before Minecraft replaces it. A RETURN-only hook misses delayed queries
    // and biases the histogram toward results available in that same frame.
    @Redirect(method="render",at=@At(value="INVOKE",target="Lnet/minecraft/client/gl/GlTimer$Query;isResultAvailable()Z"),require=2)
    private boolean smartbuilder$collectGpu(GlTimer.Query query) {
        boolean available=query.isResultAvailable();
        if(available && GpuProfile.enabled()) GpuProfile.frame(query);
        return available;
    }
}
