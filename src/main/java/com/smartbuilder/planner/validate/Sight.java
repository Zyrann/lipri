package com.smartbuilder.planner.validate;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Outline;

/**
 * The validator's own line-of-sight test: exact segment-versus-box intersection (slab method), written separately from the
 * planner's voxel walk.
 *
 * WHY exact and "closed": a ray that only grazes the edge or corner of a solid block is not reliable in the real game
 * (floating point, server-side raycasts), so it counts as BLOCKED here, and the planner treats exact ties the same way.
 * The old sampled check (a point every 2 cm) let such grazing rays slip through and disagreed with the planner.
 *
 * <p>Stage 5: a cell blocks what its real OUTLINE covers ({@link Outline}: the shape the game's crosshair ray hits), not the whole cell or
 * nothing. A bamboo stem, a torch, a button or dust blocks a ray that passes through its small box; a slab, a fence or a wall lets a ray through
 * above / beside its parts; water and lava never block. This is the same fact the planner uses (the rules carry the outline) but the geometry
 * below is this checker's own code: every cell the segment can touch is looked at with a plain loop over the boxes.
 */
final class Sight {
    private static final double TOL = 1e-9;
    /** The end of the segment is pulled back by this much so the clicked block itself (the hit point lies on its face) does not count. */
    private static final double HAIR = 1e-4;

    /** The boxes of one cell (six numbers each, x0 y0 z0 x1 y1 z1 in cell coordinates), or null when the ray passes through it. */
    interface Cells {
        double[] shape(int x, int y, int z);
    }

    private static final double[] FULL = {0, 0, 0, 1, 1, 1};

    private Sight() {
    }

    /** What the ray meets in a cell holding these rules: the rules' outline, else a cube if the block is not passable and nothing if it is. */
    static double[] shapeOf(BlockRules r) {
        Outline o = r.outline();
        if (o == null) return r.passable() ? null : FULL;
        return o.isEmpty() ? null : o.raw();
    }

    static boolean clear(Cells w, double ex, double ey, double ez, double hx, double hy, double hz) {
        return clear(w, ex, ey, ez, hx, hy, hz, null);
    }

    /**
     * Like {@link #clear(Cells, double, double, double, double, double, double)}; {@code exempt} (or null) is the clicked block's cell
     * {x, y, z}: the hit point may lie inside it (a brewing stand's plate, a chest's side), so that one cell does not block. Every other
     * cell the segment touches still does.
     */
    static boolean clear(Cells w, double ex, double ey, double ez, double hx, double hy, double hz, int[] exempt) {
        double dx = hx - ex, dy = hy - ey, dz = hz - ez;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-9) return true;
        double keep = (len - HAIR) / len;
        dx *= keep;
        dy *= keep;
        dz *= keep;
        double x1 = ex + dx, y1 = ey + dy, z1 = ez + dz;
        int x0 = (int) Math.floor(Math.min(ex, x1) - TOL), xe = (int) Math.floor(Math.max(ex, x1) + TOL);
        int y0 = (int) Math.floor(Math.min(ey, y1) - TOL), ye = (int) Math.floor(Math.max(ey, y1) + TOL);
        int z0 = (int) Math.floor(Math.min(ez, z1) - TOL), ze = (int) Math.floor(Math.max(ez, z1) + TOL);
        for (int y = y0; y <= ye; y++) {
            for (int z = z0; z <= ze; z++) {
                for (int x = x0; x <= xe; x++) {
                    double[] shape = w.shape(x, y, z);
                    if (shape == null) continue;
                    if (exempt != null && x == exempt[0] && y == exempt[1] && z == exempt[2]) continue;
                    if (touches(ex, ey, ez, dx, dy, dz, x, y, z, shape)) return false;
                }
            }
        }
        return true;
    }

    /** Does the segment start + s*d (s in 0..1) touch one of the boxes of the cell at (cx,cy,cz)? Closed: touching counts. */
    private static boolean touches(double ox, double oy, double oz, double dx, double dy, double dz, int cx, int cy, int cz, double[] boxes) {
        double[] o = {ox, oy, oz}, d = {dx, dy, dz}, base = {cx, cy, cz};
        for (int b = 0; b < boxes.length; b += 6) {
            double tIn = 0, tOut = 1;
            boolean hit = true;
            for (int a = 0; a < 3 && hit; a++) {
                double min = base[a] + boxes[b + a] - TOL, max = base[a] + boxes[b + a + 3] + TOL;
                if (Math.abs(d[a]) < 1e-12) {
                    if (o[a] < min || o[a] > max) hit = false;
                } else {
                    double t1 = (min - o[a]) / d[a], t2 = (max - o[a]) / d[a];
                    if (t1 > t2) {
                        double t = t1;
                        t1 = t2;
                        t2 = t;
                    }
                    tIn = Math.max(tIn, t1);
                    tOut = Math.min(tOut, t2);
                    if (tIn > tOut) hit = false;
                }
            }
            if (hit) return true;
        }
        return false;
    }
}
