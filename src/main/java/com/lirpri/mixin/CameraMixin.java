package com.lirpri.mixin;

import com.lirpri.execute.MoveTrace;
import com.lirpri.execute.MiningAnimation;
import net.minecraft.client.render.Camera;
import net.minecraft.entity.Entity;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reads the camera once per rendered frame, after {@code Camera.update} gave it the player's interpolated look and position, for the
 * movement trace ({@link MoveTrace#frame}) and the executor's local crack animation.
 */
@Mixin(Camera.class)
public abstract class CameraMixin {
    @Inject(method = "update", at = @At("TAIL"))
    private void lirpri$traceFrame(BlockView area, Entity focusedEntity, boolean thirdPerson, boolean inverseView, float tickDelta, CallbackInfo ci) {
        MiningAnimation.frame();
        if (MoveTrace.enabled()) MoveTrace.frame((Camera) (Object) this, focusedEntity, tickDelta);
    }
}
