package com.smartbuilder.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.smartbuilder.config.Rgba;
import com.smartbuilder.config.ShapeMode;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/**
 * Boxes drawn into the world: the debug outlines of missing / wrong blocks and the builder's own standing-spot / click-point / target boxes
 * (MIGRATION.md section 2.6; it replaced Meteor's {@code Renderer3D}).
 *
 * <p>One instance per frame, handed to every listener of {@code Ev.WORLD_BOXES} (which runs in Fabric's {@code WorldRenderEvents.LAST}: all world drawing is done, the
 * game's model-view matrix is already the camera's view, the hand and the GUI come after). The boxes are collected as camera-relative vertices - the way vanilla
 * draws its own block outline ({@code WorldRenderer.drawBlockOutline}: the vertex is {@code blockPos - cameraPos}, so a float keeps its precision far from the
 * origin) - and drawn in two calls at the end: faint faces (quads) and the 12 edges (lines) of every box, through the {@code position_color} shader with blending
 * on and the DEPTH TEST OFF, so an outline shows through terrain (that is what Meteor's renderer did, and what a builder wants to see).
 *
 * <p>The vertices wait in two reused arrays (a frame of 2000 outlines is 96 000 vertices: no allocation per frame), because the game's {@link Tessellator} has ONE
 * builder that must be finished before the next one starts.
 */
public final class Boxes {
    private final double camX, camY, camZ;

    // reused every frame (the render thread is the only user, and only one Boxes is alive at a time)
    private static float[] quadXyz = new float[3 * 4096];
    private static int[] quadRgba = new int[4096];
    private static int quadCount;
    private static float[] lineXyz = new float[3 * 4096];
    private static int[] lineRgba = new int[4096];
    private static int lineCount;

    public Boxes(Vec3d camera) {
        this.camX = camera.x;
        this.camY = camera.y;
        this.camZ = camera.z;
        quadCount = 0;
        lineCount = 0;
    }

    /** The whole block at {@code pos}. */
    public void box(BlockPos pos, Rgba side, Rgba line, ShapeMode mode) {
        box(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1, side, line, mode);
    }

    /** The box between two corners, in world coordinates. */
    public void box(double x1, double y1, double z1, double x2, double y2, double z2, Rgba side, Rgba line, ShapeMode mode) {
        float ax = (float) (x1 - camX), ay = (float) (y1 - camY), az = (float) (z1 - camZ);
        float bx = (float) (x2 - camX), by = (float) (y2 - camY), bz = (float) (z2 - camZ);
        if (mode != ShapeMode.LINES) faces(ax, ay, az, bx, by, bz, argb(side));
        if (mode != ShapeMode.SIDES) edges(ax, ay, az, bx, by, bz, argb(line));
    }

    /** Draws everything collected (nothing when nothing was added). */
    public void draw() {
        if (quadCount == 0 && lineCount == 0) return;
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        if (quadCount > 0) {
            RenderSystem.disableCull(); // a face is seen from either side
            BufferBuilder b = Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR);
            emit(b, quadXyz, quadRgba, quadCount);
            BufferRenderer.drawWithGlobalProgram(b.end());
            RenderSystem.enableCull();
        }
        if (lineCount > 0) {
            BufferBuilder b = Tessellator.getInstance().begin(VertexFormat.DrawMode.DEBUG_LINES, VertexFormats.POSITION_COLOR);
            emit(b, lineXyz, lineRgba, lineCount);
            BufferRenderer.drawWithGlobalProgram(b.end());
        }
        RenderSystem.disableBlend();
        RenderSystem.enableDepthTest();
    }

    private static void emit(BufferBuilder b, float[] xyz, int[] rgba, int n) {
        for (int i = 0; i < n; i++) {
            int c = rgba[i];
            b.vertex(xyz[i * 3], xyz[i * 3 + 1], xyz[i * 3 + 2]).color((c >> 16) & 255, (c >> 8) & 255, c & 255, c >>> 24);
        }
    }

    private static int argb(Rgba c) {
        return c.argb();
    }

    private static void q(float x, float y, float z, int c) {
        if (quadCount == quadRgba.length) {
            quadXyz = java.util.Arrays.copyOf(quadXyz, quadXyz.length * 2);
            quadRgba = java.util.Arrays.copyOf(quadRgba, quadRgba.length * 2);
        }
        quadXyz[quadCount * 3] = x;
        quadXyz[quadCount * 3 + 1] = y;
        quadXyz[quadCount * 3 + 2] = z;
        quadRgba[quadCount++] = c;
    }

    private static void l(float x, float y, float z, int c) {
        if (lineCount == lineRgba.length) {
            lineXyz = java.util.Arrays.copyOf(lineXyz, lineXyz.length * 2);
            lineRgba = java.util.Arrays.copyOf(lineRgba, lineRgba.length * 2);
        }
        lineXyz[lineCount * 3] = x;
        lineXyz[lineCount * 3 + 1] = y;
        lineXyz[lineCount * 3 + 2] = z;
        lineRgba[lineCount++] = c;
    }

    private static void faces(float x1, float y1, float z1, float x2, float y2, float z2, int c) {
        q(x1, y1, z1, c); q(x2, y1, z1, c); q(x2, y1, z2, c); q(x1, y1, z2, c); // bottom
        q(x1, y2, z1, c); q(x1, y2, z2, c); q(x2, y2, z2, c); q(x2, y2, z1, c); // top
        q(x1, y1, z1, c); q(x1, y2, z1, c); q(x2, y2, z1, c); q(x2, y1, z1, c); // north
        q(x1, y1, z2, c); q(x2, y1, z2, c); q(x2, y2, z2, c); q(x1, y2, z2, c); // south
        q(x1, y1, z1, c); q(x1, y1, z2, c); q(x1, y2, z2, c); q(x1, y2, z1, c); // west
        q(x2, y1, z1, c); q(x2, y2, z1, c); q(x2, y2, z2, c); q(x2, y1, z2, c); // east
    }

    private static void edge(float x1, float y1, float z1, float x2, float y2, float z2, int c) {
        l(x1, y1, z1, c);
        l(x2, y2, z2, c);
    }

    private static void edges(float x1, float y1, float z1, float x2, float y2, float z2, int c) {
        edge(x1, y1, z1, x2, y1, z1, c); edge(x2, y1, z1, x2, y1, z2, c); edge(x2, y1, z2, x1, y1, z2, c); edge(x1, y1, z2, x1, y1, z1, c); // bottom ring
        edge(x1, y2, z1, x2, y2, z1, c); edge(x2, y2, z1, x2, y2, z2, c); edge(x2, y2, z2, x1, y2, z2, c); edge(x1, y2, z2, x1, y2, z1, c); // top ring
        edge(x1, y1, z1, x1, y2, z1, c); edge(x2, y1, z1, x2, y2, z1, c); edge(x2, y1, z2, x2, y2, z2, c); edge(x1, y1, z2, x1, y2, z2, c); // pillars
    }
}
