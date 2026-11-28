package com.smartbuilder.render;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.Window;
import com.mojang.blaze3d.systems.VertexSorter;
import org.joml.Matrix4f;

/**
 * Draws a piece of the HUD on RAW WINDOW PIXELS instead of GUI pixels (MIGRATION.md section 2.5). The HUD panels, the toasts and the floating panel place everything
 * on whole multiples of the GUI scale (UI.md rule 5) and the floating panel steps its size in fractions of it (3/4, 1/2 of the GUI scale), so they need 1 unit = 1 real
 * pixel. {@code InGameHud.render} runs with the GUI projection (1 unit = GUI scale pixels); this swaps in the window's own orthographic projection for the duration of
 * {@code body}, exactly as {@code GameRenderer.render} builds it for the GUI but with the framebuffer size, and puts the GUI one back. The caller flushes its
 * {@code DrawContext} ({@code Px.flush}) inside {@code body}, so everything is drawn while the projection is the raw one.
 */
public final class RawGui {
    private RawGui() {
    }

    public static void run(MinecraftClient mc, Runnable body) {
        Window w = mc.getWindow();
        VertexSorter sorter = RenderSystem.getVertexSorting();
        RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, w.getFramebufferWidth(), w.getFramebufferHeight(), 0, 1000f, 21000f), VertexSorter.BY_Z);
        try {
            body.run();
        } finally {
            RenderSystem.setProjectionMatrix(new Matrix4f().setOrtho(0, (float) (w.getFramebufferWidth() / w.getScaleFactor()),
                (float) (w.getFramebufferHeight() / w.getScaleFactor()), 0, 1000f, 21000f), sorter);
        }
    }
}
