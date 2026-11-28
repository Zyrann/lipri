package com.smartbuilder.dev;

import com.smartbuilder.SmartBuilder;
import com.smartbuilder.config.SbConfig;
import com.smartbuilder.ui.core.HudPlacements;
import com.smartbuilder.ui.hud.HudStack;
import com.smartbuilder.ui.hud.HudStyle;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.util.ScreenshotRecorder;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Path;

/**
 * DEV ONLY. The small tools the interface test runs share: set the window to a size and GUI scale, put the HUD stack on the game view in a style,
 * and save a picture of the game's own framebuffer. The window is never focused (every test run sets {@code smartbuilder.nofocus}).
 */
public final class UiShots {
    private UiShots() {
    }

    /** Resizes the window and sets the GUI scale. The size really in effect is read back after a few frames (see {@link #capture}). */
    public static void setWindow(MinecraftClient mc, int w, int h, int gui) {
        com.smartbuilder.ui.UiClock.maxStep = 1.0; // the window is behind others and renders slowly: animations must still run in real time
        mc.options.getGuiScale().setValue(gui);
        long handle = mc.getWindow().getHandle();
        // a window with a title bar and a border cannot be as large as the monitor; a borderless one at the corner can (it stays at the back of the desktop)
        GLFW.glfwSetWindowAttrib(handle, GLFW.GLFW_DECORATED, GLFW.GLFW_FALSE);
        GLFW.glfwSetWindowPos(handle, 0, 0);
        GLFW.glfwSetWindowSize(handle, w, h);
        mc.onResolutionChanged();
        SmartBuilder.LOG.info("UI SELFTEST window {}x{} gui {} -> framebuffer {}x{}, scaled {}x{}", w, h, gui, mc.getWindow().getFramebufferWidth(), mc.getWindow().getFramebufferHeight(),
            mc.getWindow().getScaledWidth(), mc.getWindow().getScaledHeight());
    }

    /** Is the window really the size and GUI scale that was asked for (the picture's name and the layout depend on it)? */
    public static boolean windowIs(MinecraftClient mc, int w, int h, int gui) {
        return mc.getWindow().getFramebufferWidth() == w && mc.getWindow().getFramebufferHeight() == h && (int) mc.getWindow().getScaleFactor() == gui;
    }

    /** Where one HUD panel is on the window now (real pixels): the checks read it like a window of its own. */
    public static final class Panel {
        private final HudPlacements.Id id;

        Panel(HudPlacements.Id id) {
            this.id = id;
        }

        public int getX() {
            return HudStack.rectOf(id).x();
        }

        public int getY() {
            return HudStack.rectOf(id).y();
        }

        public int getWidth() {
            return HudStack.rectOf(id).w();
        }

        public int getHeight() {
            return HudStack.rectOf(id).h();
        }
    }

    public static Panel panel(HudPlacements.Id id) {
        return new Panel(id);
    }

    /** The progress panel. */
    public static Panel hudElement() {
        return panel(HudPlacements.Id.PROGRESS);
    }

    /** Starts from the default HUD stack (progress, info, collect list at the top right) with every panel switched on. */
    public static void stack() {
        SbConfig.get().hud().reset();
        SbConfig.get().hudHideWhenNoBuild.reset();
    }

    static void setHud(HudStyle style) {
        for (HudPlacements.Id id : HudPlacements.Id.values()) {
            HudPlacements h = SbConfig.get().hud();
            if (!h.get(id).visible()) h.set(id, h.get(id).withVisible(true));
        }
        SbConfig.get().hudStyle.set(style);
    }

    /** Saves the framebuffer as {@code <name>_<w>x<h>_gui<g>.png}; returns the file name, or null when it failed. Reports the real size. */
    public static String capture(MinecraftClient mc, Path dir, String name, int gui) {
        try (NativeImage image = ScreenshotRecorder.takeScreenshot(mc.getFramebuffer())) {
            String file = name + "_" + image.getWidth() + "x" + image.getHeight() + "_gui" + gui + ".png";
            image.writeTo(dir.resolve(file));
            SmartBuilder.LOG.info("UI SELFTEST screenshot {} ({}x{})", file, image.getWidth(), image.getHeight());
            return file;
        } catch (IOException | RuntimeException e) {
            SmartBuilder.LOG.error("UI SELFTEST screenshot {} failed", name, e);
            return null;
        }
    }

    static int framebufferWidth(MinecraftClient mc) {
        return mc.getWindow().getFramebufferWidth();
    }

    static int framebufferHeight(MinecraftClient mc) {
        return mc.getWindow().getFramebufferHeight();
    }
}
