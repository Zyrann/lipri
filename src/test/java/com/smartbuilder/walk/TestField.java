package com.smartbuilder.walk;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Grid;
import com.smartbuilder.planner.Walk;

import java.util.Arrays;

/**
 * A small test world for the walker: a rectangle of columns, each with a floor top height (0 = ground level; a column raised by
 * n has top n; a hole has none). The same data becomes the planner's {@link Grid} (what the route is planned on) and the
 * {@link PlayerSim}'s heightfield (what the simulated player really collides with), so a route the planner accepts is judged by an
 * independent physics model.
 */
final class TestField implements Terrain {
    static final double VOID = -1000;
    static final double WALL = 1000;

    final int minX, minZ, sx, sz;
    /** top height of each column's floor; VOID = nothing, >= 500 = a wall of full height. */
    final double[] top;
    /** damage marker: 1 = hazard (touching it counts against the walker). */
    final byte[] hazard;

    TestField(int minX, int minZ, int sx, int sz) {
        this.minX = minX;
        this.minZ = minZ;
        this.sx = sx;
        this.sz = sz;
        this.top = new double[sx * sz];
        this.hazard = new byte[sx * sz];
        Arrays.fill(top, 0.0);
    }

    boolean in(int x, int z) {
        return x >= minX && x < minX + sx && z >= minZ && z < minZ + sz;
    }

    private int i(int x, int z) {
        return (z - minZ) * sx + (x - minX);
    }

    double topAt(int x, int z) {
        return in(x, z) ? top[i(x, z)] : VOID;
    }

    boolean hazardAt(int x, int z) {
        return in(x, z) && hazard[i(x, z)] != 0;
    }

    TestField set(int x, int z, double t) {
        top[i(x, z)] = t;
        return this;
    }

    TestField rect(int x0, int z0, int x1, int z1, double t) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) if (in(x, z)) top[i(x, z)] = t;
        return this;
    }

    TestField hazardRect(int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                if (!in(x, z)) continue;
                hazard[i(x, z)] = 1;
                top[i(x, z)] = VOID; // never standable, like lava
            }
        }
        return this;
    }

    // ---- Terrain (the walker's edge guard)

    @Override
    public boolean supported(double x, double z, double feetY) {
        double t = topAt((int) Math.floor(x), (int) Math.floor(z));
        return t >= feetY - 0.6 - 1e-6 && t <= feetY + 0.6 + 1e-6;
    }

    @Override
    public boolean clearMove(MoveState from, double dx, double dz) {
        // Mirror the live adapter's conservative swept-body check. Otherwise a
        // correction search can plan through walls that PlayerSim then collides with.
        int x0 = (int) Math.floor(Math.min(from.x(), from.x() + dx) - Physics.HALF_WIDTH + 1e-7);
        int x1 = (int) Math.floor(Math.max(from.x(), from.x() + dx) + Physics.HALF_WIDTH - 1e-7);
        int z0 = (int) Math.floor(Math.min(from.z(), from.z() + dz) - Physics.HALF_WIDTH + 1e-7);
        int z1 = (int) Math.floor(Math.max(from.z(), from.z() + dz) + Physics.HALF_WIDTH - 1e-7);
        double step = from.onGround() ? com.smartbuilder.planner.PlayerModel.STEP : 0;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            if (topAt(x, z) > from.y() + step + 1e-6) return false;
        }
        return true;
    }

    // ---- the planner's world

    /** The grid the route is built on: floor blocks from y = -4 up to each column's top (a fractional top is a slab). */
    Grid grid() {
        int maxTop = 8;
        Grid g = new Grid(minX, -5, minZ, minX + sx - 1, maxTop + 4, minZ + sz - 1);
        for (int x = minX; x < minX + sx; x++) {
            for (int z = minZ; z < minZ + sz; z++) {
                double t = top[i(x, z)];
                if (t <= VOID / 2) continue;
                int full = (int) Math.floor(t + 1e-9);
                if (t >= 500) {
                    for (int y = -4; y <= maxTop; y++) g.fill(g.idx(x, y, z), 1, BlockRules.solid());
                    continue;
                }
                for (int y = -4; y < full; y++) g.fill(g.idx(x, y, z), 1, BlockRules.solid());
                if (t - full > 1e-6) g.fill(g.idx(x, full, z), 2, BlockRules.bottomSlab());
            }
        }
        return g;
    }

    /** The floor cell of a column (the block under the feet standing there). */
    int floorCell(Grid g, int x, int z) {
        double t = topAt(x, z);
        int y = (int) Math.ceil(t - 1e-9) - 1;
        return g.idx(x, y, z);
    }

    Route route(int sxCell, int szCell, int gxCell, int gzCell, double gx, double gz) {
        Grid g = grid();
        Walk w = new Walk(g, 3);
        return RouteBuilder.build(g, w, floorCell(g, sxCell, szCell), floorCell(g, gxCell, gzCell), gx, gz, null);
    }
}
