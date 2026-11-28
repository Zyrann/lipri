package com.smartbuilder.mixin.dev;

import net.minecraft.client.Mouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * DEVELOPMENT ONLY (see {@code WindowQuietMixin}'s class comment for why this whole package is excluded from the release jar,
 * LESSONS.md S5-11): a quiet run's window is invisible, but {@code Mouse.lockCursor} - called on any mouse-button event while no
 * screen is open and the window is focused - still calls {@code InputUtil.setCursorParameters(..., GLFW_CURSOR_DISABLED, ...)} on the
 * real window handle, which GLFW/Windows applies to the OS cursor (hidden and clipped to the window's rectangle) REGARDLESS of the
 * window's visibility - an invisible window is still a real window as far as the OS cursor is concerned. That is what made a quiet
 * run once grab the owner's mouse system-wide with no visible window to explain why (2026-09-27: "cant click anywhere"). Our own
 * executor never uses the real mouse (it drives yaw/pitch itself, see {@code Aim}) and a self-test never opens a real menu to click
 * in, so the lock serves no purpose here and is cancelled outright in quiet mode.
 *
 * <p>Split out of {@code MouseMixin} (which keeps the always-shipped {@code tick} injection the aim system needs) so this class, and
 * only this class, could be moved under {@code com.smartbuilder.mixin.dev} and physically excluded from the jar deployed to Prism -
 * before the split, {@code require = 0} and the runtime flag check were the only thing stopping this from shipping active, which is
 * weaker than the owner asked for in CLAUDE.md Stage 5 task 5.
 *
 * <p>2026-10-01 (LESSONS.md S6-20): the cancel used to depend on {@code smartbuilder.quiet} only, and {@code gradlew runSelftest -Pvisible=true} does not set
 * it - so a VISIBLE run grabbed the owner's mouse again ("game is locking my mouse again"). It now also holds for {@code smartbuilder.nofocus}, which every
 * test run sets, visible or not.
 */
@Mixin(Mouse.class)
public abstract class MouseQuietMixin {
    @Inject(method = "lockCursor", at = @At("HEAD"), cancellable = true, require = 1)
    private void smartbuilder$noCursorLockInQuietMode(CallbackInfo ci) {
        // quiet runs AND visible runs (-Pvisible=true): every test run of the dev game keeps its hands off the owner's mouse (LESSONS.md S6-20)
        if (Boolean.getBoolean("smartbuilder.quiet") || Boolean.getBoolean("smartbuilder.nofocus")) {
            if (!smartbuilder$logged) {
                smartbuilder$logged = true;
                com.smartbuilder.SmartBuilder.LOG.info("TEST RUN (dev only): Mouse.lockCursor is cancelled, the game never grabs the mouse (MouseQuietMixin, smartbuilder-dev.mixins.json)");
            }
            ci.cancel();
        }
    }

    @org.spongepowered.asm.mixin.Unique
    private static boolean smartbuilder$logged;
}
