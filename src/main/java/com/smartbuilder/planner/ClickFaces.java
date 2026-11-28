package com.smartbuilder.planner;

import java.util.Arrays;

/**
 * The parts of a block's outline that a click (the crosshair ray) can really hit, side by side: the surfaces of a hopper, a brewing
 * stand, a chest or a stair are not the flat, flush faces of a cube, and a click aimed at "the middle of the face" of the cell may
 * pass beside the block or land on a different part than the plan assumed. Zero Minecraft imports: the exporter computes these from the
 * real outline shape, the planner only reads them.
 *
 * <p>For every side of the block (the side the clicked face looks to) a list of rectangles. Each rectangle is
 * {@code depth, u0, u1, v0, v1}: {@code depth} = how far the surface lies inside the cell, measured from the cell's boundary plane on
 * that side (0 = flush with the cell's face, 0.0625 = a chest's side, 0.875 = the top of a brewing stand's base plate); {@code u} and
 * {@code v} are the two other coordinates inside the cell (0..1): for the sides east / west {@code u = y, v = z}, for up / down
 * {@code u = x, v = z}, for north / south {@code u = x, v = y}. Only surfaces that are not hidden behind another part of the same
 * block are listed. No rectangle on a side = nothing to click from that side. A block WITHOUT this data ({@code null} in
 * {@link BlockRules}) has full, flush faces (a cube).
 */
public final class ClickFaces {
    private static final double[] NONE = new double[0];

    /** rects[side.ordinal()], 5 numbers per rectangle. */
    private final double[][] rects;
    private final int hash;

    private ClickFaces(double[][] rects) {
        this.rects = rects;
        this.hash = Arrays.deepHashCode(rects);
    }

    /** @param bySide six arrays indexed by {@link Face#ordinal()}, 5 numbers per rectangle (null = none) */
    public static ClickFaces of(double[][] bySide) {
        double[][] copy = new double[6][];
        for (int i = 0; i < 6; i++) {
            double[] r = bySide == null || i >= bySide.length || bySide[i] == null ? NONE : bySide[i];
            if (r.length % 5 != 0) throw new IllegalArgumentException("a side holds 5 numbers per rectangle: " + r.length);
            copy[i] = r.length == 0 ? NONE : r.clone();
        }
        return new ClickFaces(copy);
    }

    /** The rectangles of one side, 5 numbers each (depth, u0, u1, v0, v1). Never null; do not modify. */
    public double[] rects(Face side) {
        return rects[side.ordinal()];
    }

    /** Can anything be clicked from this side? */
    public boolean any(Face side) {
        return rects[side.ordinal()].length > 0;
    }

    /** The point (x, y, z) of surface coordinates (u, v) on a rectangle of {@code side} of the block in cell (cx, cy, cz). */
    public static double[] point(int cx, int cy, int cz, Face side, double depth, double u, double v) {
        return switch (side) {
            case EAST -> new double[]{cx + 1 - depth, cy + u, cz + v};
            case WEST -> new double[]{cx + depth, cy + u, cz + v};
            case UP -> new double[]{cx + u, cy + 1 - depth, cz + v};
            case DOWN -> new double[]{cx + u, cy + depth, cz + v};
            case SOUTH -> new double[]{cx + u, cy + v, cz + 1 - depth};
            case NORTH -> new double[]{cx + u, cy + v, cz + depth};
        };
    }

    /**
     * Is the point on a surface of {@code side} of the block in cell (cx, cy, cz)? (For the independent validator.) {@code eps} is the
     * tolerance in blocks.
     */
    public boolean contains(int cx, int cy, int cz, Face side, double hx, double hy, double hz, double eps) {
        double[] r = rects[side.ordinal()];
        for (int i = 0; i < r.length; i += 5) {
            double depth = r[i], u0 = r[i + 1], u1 = r[i + 2], v0 = r[i + 3], v1 = r[i + 4];
            double u, v, plane;
            switch (side) {
                case EAST -> { plane = cx + 1 - depth; u = hy - cy; v = hz - cz; if (Math.abs(hx - plane) > eps) continue; }
                case WEST -> { plane = cx + depth; u = hy - cy; v = hz - cz; if (Math.abs(hx - plane) > eps) continue; }
                case UP -> { plane = cy + 1 - depth; u = hx - cx; v = hz - cz; if (Math.abs(hy - plane) > eps) continue; }
                case DOWN -> { plane = cy + depth; u = hx - cx; v = hz - cz; if (Math.abs(hy - plane) > eps) continue; }
                case SOUTH -> { plane = cz + 1 - depth; u = hx - cx; v = hy - cy; if (Math.abs(hz - plane) > eps) continue; }
                default -> { plane = cz + depth; u = hx - cx; v = hy - cy; if (Math.abs(hz - plane) > eps) continue; }
            }
            if (u >= u0 - eps && u <= u1 + eps && v >= v0 - eps && v <= v1 + eps) return true;
        }
        return false;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof ClickFaces c && Arrays.deepEquals(rects, c.rects);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public String toString() {
        StringBuilder b = new StringBuilder("ClickFaces{");
        for (Face f : Face.ALL) {
            double[] r = rects(f);
            if (r.length > 0) b.append(f).append(r.length / 5).append(' ');
        }
        return b.append('}').toString();
    }
}
