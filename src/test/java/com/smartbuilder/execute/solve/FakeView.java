package com.smartbuilder.execute.solve;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.Geometry;
import com.smartbuilder.planner.HitHalf;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * A tiny stand-in for the live world in re-solver tests: full blocks and bottom slabs in a map, an exact ray/box raycast, and a
 * placement check that follows the game's rules for the target's {@link BlockRules} (the look axis with the largest share, the
 * nearest horizontal facing, the clicked side, the hit height) - the same rules ORIENTATION.md proves in the real game.
 */
final class FakeView implements LiveView, ClickSolver.Interactive {
    private final Map<Long, double[]> boxes = new HashMap<>();
    private final Set<Long> interactive = new HashSet<>();
    /** Rules of the target currently being placed (the "wanted state"). */
    BlockRules wanted = BlockRules.solid();
    /** Player feet box, to refuse placing into the player. */
    double[] player;
    /** The chest rule: sneaking against the SIDE of an opener (a neighbouring chest) takes the facing from it, whatever the yaw. */
    boolean sneakMergeIgnoresYaw;

    static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) y & 0xFFF) << 26 | ((long) z & 0x3FFFFFF);
    }

    /** The boxes the raycast tests, rebuilt only after the world changed (the raycast runs thousands of times per test). */
    private java.util.List<double[]> allBoxes;

    FakeView block(int x, int y, int z) {
        boxes.put(key(x, y, z), new double[]{x, y, z, x + 1, y + 1, z + 1});
        allBoxes = null;
        return this;
    }

    /** Takes the block at this cell away (a scaffold block that was broken). */
    FakeView remove(int x, int y, int z) {
        boxes.remove(key(x, y, z));
        parts.remove(key(x, y, z));
        interactive.remove(key(x, y, z));
        allBoxes = null;
        return this;
    }

    FakeView slab(int x, int y, int z) {
        boxes.put(key(x, y, z), new double[]{x, y, z, x + 1, y + 0.5, z + 1});
        allBoxes = null;
        return this;
    }

    /** Yarn TrapdoorBlock.OPEN_BOTTOM_SHAPE (used while OPEN=false): the native three-pixel plate. */
    FakeView bottomTrapdoor(int x, int y, int z) {
        boxes.put(key(x, y, z), new double[]{x, y, z, x + 1, y + 3 / 16.0, z + 1});
        allBoxes = null;
        return this;
    }

    FakeView chest(int x, int y, int z) {
        boxes.put(key(x, y, z), new double[]{x + 0.0625, y, z + 0.0625, x + 0.9375, y + 0.875, z + 0.9375});
        interactive.add(key(x, y, z));
        allBoxes = null;
        return this;
    }

    /** The parts of a block whose outline is several boxes (relative to the cell); the bounding box is what {@link #box} reports. */
    private final Map<Long, java.util.List<double[]>> parts = new HashMap<>();

    /** A brewing stand: a 14 x 2 x 14 base plate and a 2 x 14 x 2 rod (Minecraft 1.21.1 BrewingStandBlock.SHAPE). */
    FakeView brewingStand(int x, int y, int z) {
        double[] base = {x + 1 / 16.0, y, z + 1 / 16.0, x + 15 / 16.0, y + 2 / 16.0, z + 15 / 16.0};
        double[] rod = {x + 7 / 16.0, y + 2 / 16.0, z + 7 / 16.0, x + 9 / 16.0, y + 14 / 16.0, z + 9 / 16.0};
        boxes.put(key(x, y, z), new double[]{base[0], y, base[2], base[3], rod[4], base[5]});
        parts.put(key(x, y, z), java.util.List.of(base, rod));
        interactive.add(key(x, y, z));
        allBoxes = null;
        return this;
    }

    @Override
    public double[][] boxes(int x, int y, int z) {
        java.util.List<double[]> p = parts.get(key(x, y, z));
        if (p != null) return p.toArray(new double[0][]);
        double[] b = boxes.get(key(x, y, z));
        return b == null ? new double[0][] : new double[][]{b};
    }

    /** Ground: full blocks from x0..x1, z0..z1 at height y. */
    FakeView floor(int x0, int x1, int y, int z0, int z1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) block(x, y, z);
        return this;
    }

    @Override
    public boolean clickable(int x, int y, int z) {
        return boxes.containsKey(key(x, y, z));
    }

    @Override
    public double[] box(int x, int y, int z) {
        return boxes.get(key(x, y, z));
    }

    @Override
    public boolean opensWhenClicked(int x, int y, int z) {
        return interactive.contains(key(x, y, z));
    }

    @Override
    public RayHit raycast(double ex, double ey, double ez, double px, double py, double pz, double maxDistance) {
        double dx = px - ex, dy = py - ey, dz = pz - ez;
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        dx /= len;
        dy /= len;
        dz /= len;
        RayHit best = null;
        double bestT = Math.min(maxDistance, len);
        if (allBoxes == null) {
            allBoxes = new java.util.ArrayList<>();
            for (Map.Entry<Long, double[]> e : boxes.entrySet()) {
                java.util.List<double[]> p = parts.get(e.getKey());
                if (p != null) allBoxes.addAll(p);
                else allBoxes.add(e.getValue());
            }
        }
        java.util.List<double[]> all = allBoxes;
        for (double[] b : all) {
            double t0 = 0, t1 = bestT;
            Face entry = null;
            double[] o = {ex, ey, ez}, d = {dx, dy, dz};
            boolean miss = false;
            for (int a = 0; a < 3 && !miss; a++) {
                if (Math.abs(d[a]) < 1e-12) {
                    if (o[a] < b[a] || o[a] > b[a + 3]) miss = true;
                    continue;
                }
                double ta = (b[a] - o[a]) / d[a], tb = (b[a + 3] - o[a]) / d[a];
                Face fa = a == 0 ? Face.WEST : a == 1 ? Face.DOWN : Face.NORTH; // entering the min side
                if (ta > tb) {
                    double tmp = ta;
                    ta = tb;
                    tb = tmp;
                    fa = fa.opposite(); // entering the max side
                }
                if (ta > t0) {
                    t0 = ta;
                    entry = fa;
                }
                t1 = Math.min(t1, tb);
                if (t0 > t1) miss = true;
            }
            if (miss || entry == null || t0 >= bestT) continue;
            bestT = t0;
            int x = (int) Math.floor(b[0] + 1e-6), y = (int) Math.floor(b[1] + 1e-6), z = (int) Math.floor(b[2] + 1e-6);
            best = new RayHit(x, y, z, entry, ex + dx * t0, ey + dy * t0, ez + dz * t0);
        }
        return best;
    }

    @Override
    public boolean placesWanted(int tx, int ty, int tz, int cx, int cy, int cz, Face side, double hx, double hy, double hz,
                                float yaw, float pitch, boolean sneak) {
        if (cx + side.dx != tx || cy + side.dy != ty || cz + side.dz != tz) return false;
        if (boxes.containsKey(key(tx, ty, tz))) return false;
        if (player != null && player[0] < tx + 1 && player[3] > tx && player[1] < ty + 1 && player[4] > ty && player[2] < tz + 1 && player[5] > tz) return false;
        Face d = side.opposite(); // from the target to the clicked block
        if (!wanted.allowedClickFaces().isEmpty() && !wanted.allowedClickFaces().contains(d)) return false;
        double[] v = ClickSolver.dir(yaw, pitch);
        if (wanted.requiredLook() != null && Geometry.nearestLook(v[0], v[1], v[2]) != wanted.requiredLook()) return false;
        boolean merge = sneakMergeIgnoresYaw && sneak && side.horizontal() && interactive.contains(key(cx, cy, cz));
        if (wanted.requiredYaw() != null && !merge && Geometry.horizontalLook(v[0], v[2]) != wanted.requiredYaw()) return false;
        if (wanted.hitHalf() != HitHalf.ANY) {
            boolean top = side == Face.DOWN || (side != Face.UP && hy - ty > 0.5);
            if (top != (wanted.hitHalf() == HitHalf.TOP)) return false;
        }
        return true;
    }
}
