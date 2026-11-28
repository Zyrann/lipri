package com.smartbuilder.planner;

import java.util.Arrays;

/**
 * The OUTLINE shape of a block: the boxes the game's crosshair ray hits ({@code RaycastContext.ShapeType.OUTLINE}, the shape a player
 * "sees" around a block), in the block's own cell, in cell coordinates (0..1; a few blocks reach a little outside, like bamboo with its random
 * offset). Six numbers per box: x0, y0, z0, x1, y1, z1.
 *
 * <p>WHY this exists (LESSONS.md TC-8, Stage 5): the planner used to treat a cell as either free (no collision: bamboo, a torch, a button,
 * dust, a flower) or a full cube (everything with a collision). The crosshair does neither: a torch and a bamboo stem have an outline the ray hits
 * although the player walks through them, and a slab, a fence or a wall is only part of its cell, so a ray can pass above the slab or between
 * the fence posts. A click the plan promised through a bamboo was refused in the game ("in the way"), and clicks that were possible were never
 * planned. With the real outline in the line-of-sight test both agree with the game.
 *
 * <p>Water and lava have an EMPTY outline (the ray goes through them, a bucket aside); air has none either.
 */
public final class Outline {
    /** Nothing: the ray goes through. */
    public static final Outline EMPTY = new Outline(new double[0]);
    /** A whole cube. */
    public static final Outline FULL = new Outline(new double[]{0, 0, 0, 1, 1, 1});

    /** Touching a box counts as hitting it (a ray that only grazes an edge is not reliable in the game): the closed test. */
    private static final double TOL = 1e-9;

    private final double[] boxes;

    private Outline(double[] boxes) {
        this.boxes = boxes;
    }

    /** An outline of the given boxes, six numbers each (x0, y0, z0, x1, y1, z1). A single box that is a whole cube is {@link #FULL}. */
    public static Outline of(double... boxes) {
        if (boxes.length % 6 != 0) throw new IllegalArgumentException("an outline needs 6 numbers per box, got " + boxes.length);
        if (boxes.length == 0) return EMPTY;
        for (int i = 0; i < boxes.length; i += 6) {
            if (!(boxes[i] < boxes[i + 3] && boxes[i + 1] < boxes[i + 4] && boxes[i + 2] < boxes[i + 5])) {
                throw new IllegalArgumentException("a box needs min < max on every axis: " + Arrays.toString(Arrays.copyOfRange(boxes, i, i + 6)));
            }
        }
        if (boxes.length == 6 && boxes[0] == 0 && boxes[1] == 0 && boxes[2] == 0 && boxes[3] == 1 && boxes[4] == 1 && boxes[5] == 1) return FULL;
        return new Outline(boxes.clone());
    }

    public boolean isEmpty() {
        return boxes.length == 0;
    }

    public boolean isFullCube() {
        return this == FULL;
    }

    public int count() {
        return boxes.length / 6;
    }

    /** The raw numbers (six per box). Do not change the array. */
    public double[] raw() {
        return boxes;
    }

    /** A copy of the boxes as {@code [box][6]}. */
    public double[][] boxesCopy() {
        double[][] out = new double[count()][];
        for (int i = 0; i < out.length; i++) out[i] = Arrays.copyOfRange(boxes, i * 6, i * 6 + 6);
        return out;
    }

    /** The share of the cell's footprint (x / z) and height these boxes reach, as {minX, minY, minZ, maxX, maxY, maxZ}. */
    public double[] bounds() {
        double[] b = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        for (int i = 0; i < boxes.length; i += 6) {
            for (int a = 0; a < 3; a++) {
                b[a] = Math.min(b[a], boxes[i + a]);
                b[a + 3] = Math.max(b[a + 3], boxes[i + a + 3]);
            }
        }
        return b;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Outline other && Arrays.equals(boxes, other.boxes);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(boxes);
    }

    @Override
    public String toString() {
        return isEmpty() ? "Outline[empty]" : isFullCube() ? "Outline[full]" : "Outline" + Arrays.toString(boxes);
    }

    // ------------------------------------------------------------------------------------------------ the ray test

    /**
     * Does the segment from (ox, oy, oz) to (ox + dx, oy + dy, oz + dz) touch one of the boxes, placed in the cell (cx, cy, cz)? Exact (the slab
     * method), closed: a segment that only touches a box's face, edge or corner hits it.
     */
    public static boolean hits(double[] boxes, int cx, int cy, int cz, double ox, double oy, double oz, double dx, double dy, double dz) {
        for (int i = 0; i < boxes.length; i += 6) {
            if (hitsBox(boxes[i] + cx, boxes[i + 1] + cy, boxes[i + 2] + cz, boxes[i + 3] + cx, boxes[i + 4] + cy, boxes[i + 5] + cz, ox, oy, oz, dx, dy, dz)) {
                return true;
            }
        }
        return false;
    }

    /** The slab method for one box in world coordinates. */
    public static boolean hitsBox(double x0, double y0, double z0, double x1, double y1, double z1, double ox, double oy, double oz,
                                  double dx, double dy, double dz) {
        double tIn = 0, tOut = 1;
        // x
        if (Math.abs(dx) < 1e-12) {
            if (ox < x0 - TOL || ox > x1 + TOL) return false;
        } else {
            double a = (x0 - TOL - ox) / dx, b = (x1 + TOL - ox) / dx;
            if (a > b) {
                double t = a;
                a = b;
                b = t;
            }
            if (a > tIn) tIn = a;
            if (b < tOut) tOut = b;
            if (tIn > tOut) return false;
        }
        // y
        if (Math.abs(dy) < 1e-12) {
            if (oy < y0 - TOL || oy > y1 + TOL) return false;
        } else {
            double a = (y0 - TOL - oy) / dy, b = (y1 + TOL - oy) / dy;
            if (a > b) {
                double t = a;
                a = b;
                b = t;
            }
            if (a > tIn) tIn = a;
            if (b < tOut) tOut = b;
            if (tIn > tOut) return false;
        }
        // z
        if (Math.abs(dz) < 1e-12) {
            if (oz < z0 - TOL || oz > z1 + TOL) return false;
        } else {
            double a = (z0 - TOL - oz) / dz, b = (z1 + TOL - oz) / dz;
            if (a > b) {
                double t = a;
                a = b;
                b = t;
            }
            if (a > tIn) tIn = a;
            if (b < tOut) tOut = b;
            if (tIn > tOut) return false;
        }
        return true;
    }
}
