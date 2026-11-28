package com.smartbuilder.planner;

/** Pure geometry: voxel line of sight (DDA), click hit points, "nearest looking direction". */
public final class Geometry {
    private Geometry() {
    }

    /**
     * Is the straight line from the eye to the hit point free of blocking cells? Walks every cell the segment touches
     * (voxel DDA). The hit point lies on the boundary between the target cell and the clicked block; the segment is
     * shortened by a hair so the clicked block itself is not counted.
     *
     * <p>Stage 5: what a cell blocks is its real OUTLINE ({@link Outline}, the shape the game's crosshair ray hits): nothing for air, water and
     * lava, the whole cell for a cube, and for everything in between (a slab, a fence, a torch, bamboo, a button, dust...) the ray is tested
     * exactly against the boxes of that cell. (Before, a cell with no collision never blocked - so a click through a bamboo stem was planned and
     * refused in the game, LESSONS.md TC-8 - and one with a collision always did.)
     */
    public static boolean lineClear(Grid g, double ex, double ey, double ez, double hx, double hy, double hz) {
        return lineClear(g, ex, ey, ez, hx, hy, hz, NO_CELL, 0, 0);
    }

    /** "No cell is exempt" for {@link #lineClear(Grid, double, double, double, double, double, double, int, int, int)}. */
    public static final int NO_CELL = Integer.MIN_VALUE;

    /**
     * Like {@link #lineClear(Grid, double, double, double, double, double, double)}, but the cell (exX, exY, exZ) - the block being
     * clicked, when the hit point lies INSIDE it (a brewing stand's plate, a chest's side one pixel in) - does not count as blocking.
     * The cells the ray crosses before it are still checked, which is the point: the hopper under a brewing stand blocks a ray that
     * climbs into the plate's side even though the aim point itself is on the stand.
     */
    public static boolean lineClear(Grid g, double ex, double ey, double ez, double hx, double hy, double hz, int exX, int exY, int exZ) {
        double dx = ex - hx, dy = ey - hy, dz = ez - hz;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-9) return true;
        double k = 1e-4 / len;
        double tx = hx + dx * k, ty = hy + dy * k, tz = hz + dz * k; // end of the segment, just inside the eye side
        int cx = (int) Math.floor(ex), cy = (int) Math.floor(ey), cz = (int) Math.floor(ez);
        int endX = (int) Math.floor(tx), endY = (int) Math.floor(ty), endZ = (int) Math.floor(tz);
        double rx = tx - ex, ry = ty - ey, rz = tz - ez;
        int sx = rx > 0 ? 1 : -1, sy = ry > 0 ? 1 : -1, sz = rz > 0 ? 1 : -1;
        double tdx = rx == 0 ? Double.MAX_VALUE : Math.abs(1.0 / rx);
        double tdy = ry == 0 ? Double.MAX_VALUE : Math.abs(1.0 / ry);
        double tdz = rz == 0 ? Double.MAX_VALUE : Math.abs(1.0 / rz);
        double tmx = rx == 0 ? Double.MAX_VALUE : (sx > 0 ? cx + 1 - ex : ex - cx) * tdx;
        double tmy = ry == 0 ? Double.MAX_VALUE : (sy > 0 ? cy + 1 - ey : ey - cy) * tdy;
        double tmz = rz == 0 ? Double.MAX_VALUE : (sz > 0 ? cz + 1 - ez : ez - cz) * tdz;
        for (int guard = 0; guard < 200; guard++) {
            if (cellBlocks(g, cx, cy, cz, ex, ey, ez, rx, ry, rz) && !(cx == exX && cy == exY && cz == exZ)) return false;
            if (cx == endX && cy == endY && cz == endZ) return true;
            double m = Math.min(tmx, Math.min(tmy, tmz));
            if (m > 1.0) return true;
            // The ray may pass exactly through an edge or corner (a tie between axes). Then it touches every cell around that
            // edge, not just one: all of them must be clear, otherwise a grazing ray would be accepted here and be unreliable in
            // the game (the validator's exact test also counts touching as blocked).
            int nx = tmx <= m + TIE ? sx : 0, ny = tmy <= m + TIE ? sy : 0, nz = tmz <= m + TIE ? sz : 0;
            if ((nx != 0 ? 1 : 0) + (ny != 0 ? 1 : 0) + (nz != 0 ? 1 : 0) > 1) {
                for (int mask = 1; mask < 7; mask++) {
                    int ax = (mask & 1) != 0 ? nx : 0, ay = (mask & 2) != 0 ? ny : 0, az = (mask & 4) != 0 ? nz : 0;
                    if ((mask & 1) != 0 && nx == 0 || (mask & 2) != 0 && ny == 0 || (mask & 4) != 0 && nz == 0) continue;
                    if (cellBlocks(g, cx + ax, cy + ay, cz + az, ex, ey, ez, rx, ry, rz) && !(cx + ax == exX && cy + ay == exY && cz + az == exZ)) return false;
                }
            }
            if (nx != 0) { cx += nx; tmx += tdx; }
            if (ny != 0) { cy += ny; tmy += tdy; }
            if (nz != 0) { cz += nz; tmz += tdz; }
        }
        return false;
    }

    private static final double TIE = 1e-9;

    /**
     * Does the segment (from the eye, by the vector (rx, ry, rz)) meet something in cell (cx, cy, cz)? Free cells never, cubes always (the ray
     * is inside or touches the cell, that is why the caller asked), partial cells only if the segment touches one of their outline boxes.
     * Cells outside the box count as solid.
     */
    private static boolean cellBlocks(Grid g, int cx, int cy, int cz, double ex, double ey, double ez, double rx, double ry, double rz) {
        if (!g.in(cx, cy, cz)) return true;
        int i = g.idx(cx, cy, cz);
        byte c = g.los[i];
        if (c == Grid.LOS_FREE) return false;
        if (c == Grid.LOS_FULL) return true;
        return Outline.hits(g.partialBoxes(i), cx, cy, cz, ex, ey, ez, rx, ry, rz);
    }

    /**
     * The hit points to try when clicking the neighbour of target cell (tx,ty,tz) that lies in direction d: centre of the
     * shared face plus four points inset by 0.25, filtered by the required hit half. Result rows are {x,y,z}.
     */
    public static double[][] hitPoints(int tx, int ty, int tz, Face d, HitHalf half) {
        double cx = tx + 0.5 + 0.5 * d.dx, cy = ty + 0.5 + 0.5 * d.dy, cz = tz + 0.5 + 0.5 * d.dz;
        double[][] all;
        if (d.dy != 0) {
            all = new double[][]{{cx, cy, cz}, {cx - 0.25, cy, cz}, {cx + 0.25, cy, cz}, {cx, cy, cz - 0.25}, {cx, cy, cz + 0.25}};
        } else if (d.dx != 0) {
            all = new double[][]{{cx, cy, cz}, {cx, cy - 0.25, cz}, {cx, cy + 0.25, cz}, {cx, cy, cz - 0.25}, {cx, cy, cz + 0.25}};
        } else {
            all = new double[][]{{cx, cy, cz}, {cx, cy - 0.25, cz}, {cx, cy + 0.25, cz}, {cx - 0.25, cy, cz}, {cx + 0.25, cy, cz}};
        }
        if (half == HitHalf.ANY) return all;
        if (half == HitHalf.TOP && d == Face.DOWN) return new double[0][];     // clicking the top of the block below gives the bottom half
        if (half == HitHalf.BOTTOM && d == Face.UP) return new double[0][];    // clicking the underside gives the top half
        if (d.dy != 0) return all;
        double mid = ty + 0.5;
        int n = 0;
        double[][] keep = new double[all.length][];
        for (double[] p : all) {
            if (half == HitHalf.TOP ? p[1] > mid + 1e-9 : p[1] < mid - 1e-9) keep[n++] = p;
        }
        return java.util.Arrays.copyOf(keep, n);
    }

    /**
     * Does the click survive a hand that is a quarter degree off? The ray from the eye through the hit point is turned by
     * {@link PlayerModel#RAY_SHAKE_DEG} degrees to each side in yaw and in pitch (the four shaken rays); each must still meet the SAME
     * face rectangle (its plane at the hit point's coordinate along {@code side}, its extent {@code bounds}), within reach and with a free
     * line of sight - the test the executor's click solver applies to its own clicks.
     *
     * @param side   the clicked face of the neighbour (its normal points to the eye)
     * @param bounds {lo1, hi1, lo2, hi2}: the face rectangle over the two axes other than the normal's, in the order x, y, z (x/z for up and
     *               down, y/z for east and west, x/y for north and south), in absolute coordinates
     * @param exempt the neighbour's cell when the hit point lies inside it ({@link #NO_CELL} for x otherwise)
     */
    public static boolean rayStaysOnFace(Grid g, double ex, double ey, double ez, double hx, double hy, double hz, Face side, double[] bounds,
                                         double reach, int exX, int exY, int exZ) {
        double dx = hx - ex, dy = hy - ey, dz = hz - ez;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        if (horizontal < 1e-9 && Math.abs(dy) < 1e-9) return false;
        double yaw = Math.atan2(-dx, dz), pitch = -Math.atan2(dy, horizontal); // Minecraft: yaw 0 = south, pitch positive = down
        double s = Math.toRadians(PlayerModel.RAY_SHAKE_DEG);
        // Same four perturbations in the same order. Their constant offsets
        // need no temporary arrays for each ray check (JFR allocation profile).
        for (int i = 0; i < 4; i++) {
            double yawOffset = i < 2 ? (i == 0 ? s : -s) : 0;
            double pitchOffset = i >= 2 ? (i == 2 ? s : -s) : 0;
            double y2 = yaw + yawOffset, p2 = Math.max(-Math.PI / 2, Math.min(Math.PI / 2, pitch + pitchOffset));
            double cp = Math.cos(p2);
            double vx = Math.sin(-y2) * cp, vy = -Math.sin(p2), vz = Math.cos(-y2) * cp;
            double axisE, axisV, plane;
            if (side.dx != 0) { axisE = ex; axisV = vx; plane = hx; }
            else if (side.dy != 0) { axisE = ey; axisV = vy; plane = hy; }
            else { axisE = ez; axisV = vz; plane = hz; }
            if (Math.abs(axisV) < 1e-9) return false;
            double t = (plane - axisE) / axisV;
            if (t <= 0 || t > reach + 1e-6) return false; // never meets the face plane within reach
            double qx = ex + vx * t, qy = ey + vy * t, qz = ez + vz * t;
            double u = side.dx != 0 ? qy : qx, v = side.dz != 0 ? qy : qz;
            if (u < bounds[0] + 0.002 || u > bounds[1] - 0.002 || v < bounds[2] + 0.002 || v > bounds[3] - 0.002) return false;
            if (!lineClear(g, ex, ey, ez, qx, qy, qz, exX, exY, exZ)) return false;
        }
        return true;
    }

    /**
     * The hit points to try when clicking the neighbour (rules {@code nr}) of target cell (tx,ty,tz) that lies in direction d: the
     * cell face's 5 (or 13) points for a cube, and for a block that is not a cube points ON its real surfaces
     * ({@link #surfacePoints}), so the plan only promises clicks the game's ray can make.
     */
    public static double[][] clickPoints(int tx, int ty, int tz, Face d, HitHalf half, BlockRules nr, boolean full) {
        if (nr != null && nr.faces() != null) return surfacePoints(tx, ty, tz, d, half, nr.faces(), full);
        return full ? hitPointsFull(tx, ty, tz, d, half) : hitPoints(tx, ty, tz, d, half);
    }

    /**
     * Points on the exposed surfaces of the neighbour in direction d, from its {@link ClickFaces}: per surface rectangle its middle,
     * the middles of its halves and (thorough pass) four points near its corners; thin rectangles (a brewing stand's 2 px base plate) only
     * along their long side. Shallow surfaces first. The points lie INSIDE the neighbour's cell (at the surface's depth): the caller's
     * line of sight must not count that cell as blocking (see {@link #lineClear(Grid, double, double, double, double, double, double, int, int, int)}).
     * Filtered by the target's required hit half like {@link #hitPoints}.
     */
    public static double[][] surfacePoints(int tx, int ty, int tz, Face d, HitHalf half, ClickFaces faces, boolean full) {
        Face side = d.opposite(); // the neighbour's face that looks at the target
        double[] rects = faces.rects(side);
        if (rects.length == 0) return new double[0][];
        if (half == HitHalf.TOP && d == Face.DOWN) return new double[0][];     // clicking the top of the block below gives the bottom half
        if (half == HitHalf.BOTTOM && d == Face.UP) return new double[0][];    // clicking the underside gives the top half
        int nx = tx + d.dx, ny = ty + d.dy, nz = tz + d.dz;
        // shallow surfaces first
        Integer[] order = new Integer[rects.length / 5];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Double.compare(rects[a * 5], rects[b * 5]));
        double[][] out = new double[order.length * (full ? 9 : 5)][];
        int n = 0;
        double mid = ty + 0.5;
        for (int k : order) {
            double depth = rects[k * 5], u0 = rects[k * 5 + 1], u1 = rects[k * 5 + 2], v0 = rects[k * 5 + 3], v1 = rects[k * 5 + 4];
            double w = u1 - u0, h = v1 - v0;
            double[][] frac = {{0.5, 0.5}, {0.5, 0.2}, {0.5, 0.8}, {0.2, 0.5}, {0.8, 0.5}, {0.15, 0.15}, {0.15, 0.85}, {0.85, 0.15}, {0.85, 0.85}};
            for (int i = 0; i < (full ? frac.length : 5); i++) {
                if (i >= 1 && i <= 2 && h < 0.2) continue;              // too thin across v to offset along it
                if (i >= 3 && i <= 4 && w < 0.2) continue;              // too thin across u
                if (i >= 5 && (w < 0.2 || h < 0.2)) continue;
                double[] p = ClickFaces.point(nx, ny, nz, side, depth, u0 + frac[i][0] * w, v0 + frac[i][1] * h);
                if (d.dy == 0 && half == HitHalf.TOP && p[1] <= mid + 1e-9) continue;
                if (d.dy == 0 && half == HitHalf.BOTTOM && p[1] >= mid - 1e-9) continue;
                out[n++] = p;
            }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /** The game's "nearest looking direction" for a view vector: the face with the largest dot product (first wins ties). */
    public static Face nearestLook(double dx, double dy, double dz) {
        Face best = Face.DOWN;
        double bestDot = -Double.MAX_VALUE;
        for (Face f : Face.ALL) {
            double dot = dx * f.dx + dy * f.dy + dz * f.dz;
            if (dot > bestDot + 1e-12) {
                bestDot = dot;
                best = f;
            }
        }
        return best;
    }

    /**
     * The player's horizontal facing for a view vector (the game's {@code Direction.fromRotation(yaw)}): the dominant horizontal
     * axis. Null when both axes are (nearly) equal: a look at exactly 45 degrees is not reliable, so it counts as "no".
     */
    public static Face horizontalLook(double dx, double dz) {
        double a = Math.abs(dx), b = Math.abs(dz);
        if (a > b + 1e-3) return dx > 0 ? Face.EAST : Face.WEST;
        if (b > a + 1e-3) return dz > 0 ? Face.SOUTH : Face.NORTH;
        return null;
    }

    /**
     * The extra hit points of the thorough search: the 5 of {@link #hitPoints} plus 8 points 0.1 from the edges of the face (corners
     * and edge middles). Clicking close to the edge nearest to the player is what makes steep looks possible.
     */
    public static double[][] hitPointsFull(int tx, int ty, int tz, Face d, HitHalf half) {
        double[][] base = hitPoints(tx, ty, tz, d, half);
        if (half == HitHalf.TOP && d == Face.DOWN || half == HitHalf.BOTTOM && d == Face.UP) return base;
        double[][] out = java.util.Arrays.copyOf(base, base.length + 8);
        int n = base.length;
        double[] f = {0.1, 0.5, 0.9};
        for (double u : f) {
            for (double v : f) {
                if (u == 0.5 && v == 0.5) continue;
                double x, y, z;
                if (d.dy != 0) { x = tx + u; y = ty + (d.dy > 0 ? 1 : 0); z = tz + v; }
                else if (d.dx != 0) { x = tx + (d.dx > 0 ? 1 : 0); y = ty + u; z = tz + v; }
                else { x = tx + v; y = ty + u; z = tz + (d.dz > 0 ? 1 : 0); }
                if (d.dy == 0 && half == HitHalf.TOP && y <= ty + 0.5 + 1e-9) continue;
                if (d.dy == 0 && half == HitHalf.BOTTOM && y >= ty + 0.5 - 1e-9) continue;
                out[n++] = new double[]{x, y, z};
            }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /**
     * Does a view vector clearly point in direction {@code want} in the game's sense (the axis with the largest share wins,
     * Direction.getEntityFacingOrder)? "Clearly" = it beats both other axes by {@link PlayerModel#LOOK_MARGIN} of the vector length,
     * so rounding of yaw / pitch cannot flip it.
     */
    public static boolean looksClearly(Face want, double dx, double dy, double dz) {
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-9) return false;
        double c = dx * want.dx + dy * want.dy + dz * want.dz; // component along the wanted direction (must be positive)
        double o1, o2; // the other two axes
        if (want.dx != 0) { o1 = Math.abs(dy); o2 = Math.abs(dz); }
        else if (want.dy != 0) { o1 = Math.abs(dx); o2 = Math.abs(dz); }
        else { o1 = Math.abs(dx); o2 = Math.abs(dy); }
        double m = PlayerModel.LOOK_MARGIN * len;
        return c > o1 + m && c > o2 + m;
    }

    /**
     * Does the view vector clearly give the horizontal facing {@code want} (the game's Direction.fromRotation(yaw): the nearest of the
     * four horizontal directions)? Needs a real horizontal component, so looking straight down or up does not count.
     */
    public static boolean facesClearly(Face want, double dx, double dz) {
        double h = Math.sqrt(dx * dx + dz * dz);
        if (h < 0.05) return false;
        double c = dx * want.dx + dz * want.dz;
        double o = want.dx != 0 ? Math.abs(dz) : Math.abs(dx);
        return c > o + PlayerModel.LOOK_MARGIN * h;
    }

    /** Pitch of a view vector in degrees, the way a person says it: positive = looking up, negative = looking down. */
    public static double pitchUp(double dx, double dy, double dz) {
        return Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
    }
}
