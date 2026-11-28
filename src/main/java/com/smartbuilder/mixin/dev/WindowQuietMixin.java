package com.smartbuilder.mixin.dev;

import net.minecraft.client.util.Window;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeWin32;
import org.lwjgl.system.APIUtil;
import org.lwjgl.system.JNI;
import org.lwjgl.system.windows.User32;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * DEVELOPMENT ONLY, and inert unless {@code -Dsmartbuilder.quiet=true} or {@code -Dsmartbuilder.nofocus=true} is set (only {@code gradlew runSelftest} / {@code
 * runServertest} set them): the game window stays VISIBLE (the owner can glance at it), but is created without taking focus and is
 * initially hidden, given Win32 {@code WS_EX_NOACTIVATE}, then shown at the bottom of the desktop's window stack in one
 * {@code SetWindowPos(HWND_BOTTOM, SWP_SHOWWINDOW | SWP_NOACTIVATE)} call, so it
 * never covers or interrupts whatever the owner is doing and the owner's own clicks/typing keep going to the owner's own window.
 * {@code gradlew runSelftest -Pvisible=true} shows the window at its normal size with the normal settings to watch a run up close - but it is still created
 * unfocused and sent to the back, and the mouse is still never grabbed ({@code smartbuilder.nofocus}, set by every test run).
 *
 * <p>CLAUDE.md Stage 5 task 5 (LESSONS.md S5-11): this whole class - and the rest of the {@code com.smartbuilder.mixin.dev} package -
 * is excluded from the release jar ({@code build.gradle}'s {@code jar { exclude "com/smartbuilder/mixin/dev/**" } }, the same pattern
 * already used for {@code com.smartbuilder.dev}), and its own config file ({@code smartbuilder-dev.mixins.json}) is excluded too. The
 * runtime flag check was the FIRST safety net (this mixin could never do anything unless a dev run
 * asked for it); being physically absent from what ships to Prism is the second, stronger one the owner actually asked for: even a
 * bug in the flag check can no longer matter if the class was never in the jar to begin with. The source {@code fabric.mod.json} lists
 * {@code smartbuilder-dev.mixins.json} so the dev runs load it; the jar's copy has that line removed ({@code build.gradle}), and the
 * build check {@code verifyDevMixinsExcluded} fails the build if the built jar holds this package, the config, or a fabric.mod.json
 * that lists it (LESSONS.md S5-11).
 *
 * <p>HISTORY, 2026-09-27, in the order things were actually tried (kept so the same dead end is not retried the same way):
 * <ol>
 * <li>The window was fully invisible ({@code GLFW_VISIBLE = false}). That fixed the original disturbance complaint but an invisible
 * window still grabbed the OS mouse cursor on any click ({@code Mouse.lockCursor}); fixed separately and permanently in {@code
 * MouseQuietMixin}, independent of visibility, so that fix stays regardless of what this mixin does.</li>
 * <li>A stuck NEW AUTO BREWER selftest, examined with jstack, showed the render thread - the one thread every one of our tick handlers
 * runs on - asleep for MINUTES inside the engine's own frame-pacing wait. The working theory was that a fully invisible, never-focused
 * window was the trigger, so this mixin was changed to the visible/unfocused/sent-to-back form described above. A further jstack
 * showed the exact same multi-minute sleep regardless, with the screen locked and ~10% CPU load, which pointed at the process's
 * BELOW-NORMAL CPU priority instead - not window visibility or focus.</li>
 * <li>{@code QuietMode} no longer lowers the process's CPU priority (see its own class comment); that is what actually stops the
 * multi-minute stalls. With the window visible/unfocused/behind ALSO kept (the owner prefers being able to glance at it over a fully
 * invisible window, now that priority - not visibility - was the real lever), both changes are combined here.</li>
 * </ol>
 */
@Mixin(Window.class)
public abstract class WindowQuietMixin {
    // LWJGL 3.3.3 does not expose Win32 BOOL EnableWindow(HWND, BOOL).
    @Unique private static final long SMARTBUILDER_ENABLE_WINDOW =
        APIUtil.apiGetFunctionAddress(User32.getLibrary(), "EnableWindow");

    @Shadow
    public abstract long getHandle();

    @Shadow private boolean fullscreen;
    @Shadow private boolean currentFullscreen;

    /**
     * Quiet runs AND visible runs ({@code -Pvisible=true}): the window never takes the focus and sits behind the owner's windows. Visible only changes the
     * size and the graphics settings, never this (LESSONS.md S6-20: "game is locking my mouse again" was a visible run).
     */
    @org.spongepowered.asm.mixin.Unique
    private static boolean noFocus() {
        return Boolean.getBoolean("smartbuilder.quiet") || Boolean.getBoolean("smartbuilder.nofocus");
    }

    // Yarn Window.onWindowFocusChanged forwards GLFW's focus callback. Latch
    // even a transient activation between the harness's ordinary tick samples.
    @Inject(method = "onWindowFocusChanged", at = @At("HEAD"), require = 1)
    private void smartbuilder$recordFocus(long window, boolean focused, CallbackInfo ci) {
        if (noFocus() && window == getHandle() && focused) com.smartbuilder.dev.DesktopSafety.focused(window);
    }

    @Inject(method = "<init>", at = @At(value = "INVOKE", target = "Lorg/lwjgl/glfw/GLFW;glfwDefaultWindowHints()V", shift = At.Shift.AFTER), require = 1)
    private void smartbuilder$noFocusOnCreate(CallbackInfo ci) {
        if (noFocus()) {
            // Yarn 1.21.1 Window.<init>: run after hints reset, BEFORE create arguments
            // (including its monitor) are evaluated. GLFW ignores VISIBLE/FOCUSED hints
            // for fullscreen windows, so tests must always be windowed.
            fullscreen = currentFullscreen = false;
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
            GLFW.glfwWindowHint(GLFW.GLFW_FOCUSED, GLFW.GLFW_FALSE);
            GLFW.glfwWindowHint(GLFW.GLFW_FOCUS_ON_SHOW, GLFW.GLFW_FALSE);
        }
    }

    /** Reveal only after the window has protection against activation, already at the back. */
    @Inject(method = "<init>", at = @At("TAIL"), require = 1)
    private void smartbuilder$sendToBack(CallbackInfo ci) {
        if (!noFocus()) return;
        long hwnd = GLFWNativeWin32.glfwGetWin32Window(getHandle());
        if (hwnd != 0) {
            // Win32 extended-window-styles / SetWindowPos: install NOACTIVATE while hidden,
            // then reveal at HWND_BOTTOM in the SAME call. Moving an already visible window
            // to the back was too late to prevent the owner's fullscreen game losing focus.
            smartbuilder$protectWindow(hwnd);
            if (!User32.SetWindowPos(hwnd, User32.HWND_BOTTOM, 0, 0, 0, 0,
                    User32.SWP_NOMOVE | User32.SWP_NOSIZE | User32.SWP_NOACTIVATE | User32.SWP_SHOWWINDOW)) {
                throw new IllegalStateException("Could not show the test window without activation");
            }
            com.smartbuilder.SmartBuilder.LOG.info("TEST WINDOW (dev only): created hidden, disabled for desktop input, shown at the back without activation");
        }
    }

    @Inject(method = "updateWindowRegion", at = @At("HEAD"), require = 1)
    private void smartbuilder$neverEnterFullscreen(CallbackInfo ci) {
        if (noFocus()) fullscreen = currentFullscreen = false;
    }

    @org.spongepowered.asm.mixin.Unique
    private static void smartbuilder$protectWindow(long hwnd) {
        // Win32 tool windows remain visible but have no taskbar/Alt-Tab activation
        // entry. NOACTIVATE alone does not prevent explicit taskbar activation.
        long style = User32.GetWindowLongPtr(hwnd, User32.GWL_EXSTYLE);
        User32.SetWindowLongPtr(hwnd, User32.GWL_EXSTYLE,
            (style | User32.WS_EX_NOACTIVATE | User32.WS_EX_TOOLWINDOW) & ~User32.WS_EX_APPWINDOW);
        // Win32 EnableWindow: a window must be enabled to be activated.
        // NOACTIVATE still allows explicit activation and proved insufficient
        // in the overnight Bone run. Automated key bindings do not use OS input.
        if ((User32.GetWindowLongPtr(hwnd, User32.GWL_STYLE) & User32.WS_DISABLED) == 0) {
            JNI.invokePI(hwnd, 0, SMARTBUILDER_ENABLE_WINDOW);
        }
        if ((User32.GetWindowLongPtr(hwnd, User32.GWL_STYLE) & User32.WS_DISABLED) == 0
            || (User32.GetWindowLongPtr(hwnd, User32.GWL_EXSTYLE) & User32.WS_EX_NOACTIVATE) == 0) {
            throw new IllegalStateException("Could not protect the dev window from desktop activation");
        }
    }

    @Inject(method = "updateWindowRegion", at = @At("TAIL"), require = 1)
    private void smartbuilder$retainFocusProtection(CallbackInfo ci) {
        if (noFocus()) smartbuilder$protectWindow(GLFWNativeWin32.glfwGetWin32Window(getHandle()));
    }
}
