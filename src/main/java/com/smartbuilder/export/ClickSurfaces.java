package com.smartbuilder.export;

import com.smartbuilder.planner.ClickFaces;
import com.smartbuilder.planner.Face;
import net.minecraft.block.Block;
import net.minecraft.util.math.Box;
import net.minecraft.util.shape.VoxelShape;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns an outline shape (what the crosshair ray hits) into the planner's {@link ClickFaces}: for every side, the exposed surfaces as
 * rectangles with their depth inside the cell. Sampled on the 16 x 16 grid every vanilla shape lies on: for each grid cell of a side,
 * the outermost box covering it is the surface a ray coming from that side hits first; cells with the same depth are merged into
 * rectangles.
 *
 * <p>WHY: the plan used to aim at the middle of the CELL's face. For a brewing stand (a 2 px base plate and a thin rod) or a chest
 * (its sides are 1 px inside the cell) that point is in the air or on a different surface than the ray reaches, and the plan promised
 * clicks from spots where the game's raycast is blocked by the hopper below (NEW AUTO BREWER test: two blocks with no working click).
 */
final class ClickSurfaces {
    private static final int N = 16;
    /** Surfaces narrower than this (blocks) in either direction cannot be aimed at reliably: dropped. */
    private static final double MIN_SIZE = 1.0 / 16 - 1e-9;

    private ClickSurfaces() {
    }

    /** The click surfaces of an outline shape, or null when it is a full cube (all faces full and flush). */
    static ClickFaces of(VoxelShape shape) {
        if (shape.isEmpty() || Block.isShapeFullCube(shape)) return null;
        List<Box> boxes = shape.getBoundingBoxes();
        double[][] bySide = new double[6][];
        for (Face side : Face.ALL) bySide[side.ordinal()] = side(boxes, side);
        return ClickFaces.of(bySide);
    }

    private static double[] side(List<Box> boxes, Face side) {
        double[][] depth = new double[N][N];
        for (int i = 0; i < N; i++) {
            for (int j = 0; j < N; j++) {
                double u = (i + 0.5) / N, v = (j + 0.5) / N, best = Double.NaN;
                for (Box b : boxes) {
                    if (!covers(b, side, u, v)) continue;
                    double d = depthOf(b, side);
                    if (Double.isNaN(best) || d < best) best = d;
                }
                depth[i][j] = best;
            }
        }
        dropPockets(depth);
        // merge cells of the same depth into rectangles (rows first, then as many equal rows as possible)
        boolean[][] used = new boolean[N][N];
        List<double[]> rects = new ArrayList<>();
        for (int i = 0; i < N; i++) {
            for (int j = 0; j < N; j++) {
                if (used[i][j] || Double.isNaN(depth[i][j])) continue;
                double d = depth[i][j];
                int j2 = j;
                while (j2 + 1 < N && !used[i][j2 + 1] && same(depth[i][j2 + 1], d)) j2++;
                int i2 = i;
                while (i2 + 1 < N && rowMatches(depth, used, i2 + 1, j, j2, d)) i2++;
                for (int a = i; a <= i2; a++) for (int c = j; c <= j2; c++) used[a][c] = true;
                double u0 = (double) i / N, u1 = (double) (i2 + 1) / N, v0 = (double) j / N, v1 = (double) (j2 + 1) / N;
                if (u1 - u0 >= MIN_SIZE && v1 - v0 >= MIN_SIZE) rects.add(new double[]{d, u0, u1, v0, v1});
            }
        }
        double[] out = new double[rects.size() * 5];
        for (int k = 0; k < rects.size(); k++) System.arraycopy(rects.get(k), 0, out, k * 5, 5);
        return out;
    }

    /**
     * A surface sunk into a pocket - the inside floor of a composter, a hopper, a cauldron: shallower cells (the rim) on ALL four sides of it - can only be hit by a
     * ray that comes down through the opening. The grid assumes a ray straight along the face's axis; a player standing beside the block aims across the rim and the
     * game's raycast stops at the wall (Bone Bottem, found in the game 2026-10-03: the hopper on top of a composter was planned against the composter's inside floor
     * and every candidate hit its west wall - "NO_FACE" for ever). Such cells are not click surfaces; the rim is.
     */
    private static void dropPockets(double[][] depth) {
        boolean[][] pocket = new boolean[N][N];
        double step = 1.0 / N;
        for (int i = 0; i < N; i++) {
            for (int j = 0; j < N; j++) {
                double d = depth[i][j];
                if (Double.isNaN(d) || d < 2 * step - 1e-9) continue; // (sunk less than two pixels: a lip, not a pocket)
                boolean west = false, east = false, north = false, south = false;
                for (int k = i - 1; k >= 0 && !west; k--) west = !Double.isNaN(depth[k][j]) && depth[k][j] <= d - step + 1e-9;
                for (int k = i + 1; k < N && !east; k++) east = !Double.isNaN(depth[k][j]) && depth[k][j] <= d - step + 1e-9;
                for (int k = j - 1; k >= 0 && !north; k--) north = !Double.isNaN(depth[i][k]) && depth[i][k] <= d - step + 1e-9;
                for (int k = j + 1; k < N && !south; k++) south = !Double.isNaN(depth[i][k]) && depth[i][k] <= d - step + 1e-9;
                pocket[i][j] = west && east && north && south;
            }
        }
        for (int i = 0; i < N; i++) for (int j = 0; j < N; j++) if (pocket[i][j]) depth[i][j] = Double.NaN;
    }

    private static boolean rowMatches(double[][] depth, boolean[][] used, int i, int j0, int j1, double d) {
        for (int j = j0; j <= j1; j++) if (used[i][j] || !same(depth[i][j], d)) return false;
        return true;
    }

    private static boolean same(double a, double b) {
        return !Double.isNaN(a) && Math.abs(a - b) < 1e-9;
    }

    /** Does the box cover the point (u, v) of the side's projection? (east / west: u = y, v = z; up / down: u = x, v = z; north / south: u = x, v = y) */
    private static boolean covers(Box b, Face side, double u, double v) {
        return switch (side) {
            case EAST, WEST -> u >= b.minY && u <= b.maxY && v >= b.minZ && v <= b.maxZ;
            case UP, DOWN -> u >= b.minX && u <= b.maxX && v >= b.minZ && v <= b.maxZ;
            default -> u >= b.minX && u <= b.maxX && v >= b.minY && v <= b.maxY;
        };
    }

    /** How far the box's face on this side lies inside the cell, from the cell's boundary plane on that side. */
    private static double depthOf(Box b, Face side) {
        double d = switch (side) {
            case EAST -> 1 - b.maxX;
            case WEST -> b.minX;
            case UP -> 1 - b.maxY;
            case DOWN -> b.minY;
            case SOUTH -> 1 - b.maxZ;
            default -> b.minZ;
        };
        return Math.max(0, d);
    }
}
