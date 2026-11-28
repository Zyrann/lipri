package com.smartbuilder.planner.validate;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.PlayerModel;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * The validator's own movement physics: the player is an axis-aligned box (0.6 x 1.8) that is moved through the world in
 * small sampled steps and tested against real collision boxes of the cells. Deliberately written differently from the
 * planner's column-clearance formulas, so a bug in one is not silently copied into the other.
 */
final class Motion {
    private static final double E = 1e-6;
    private final VWorld w;
    private final int maxDrop;

    Motion(VWorld w, int maxDrop) {
        this.w = w;
        this.maxDrop = maxDrop;
    }

    /** Does a player with feet at (px, py, pz) intersect any block? */
    boolean collides(double px, double py, double pz) {
        return collides(px, py, pz, false);
    }

    boolean collides(double px, double py, double pz, boolean crouch) {
        double height = crouch ? PlayerModel.HEIGHT_SNEAK : PlayerModel.HEIGHT;
        // Most replay queries precede any lava. Avoid allocating HashSet's
        // iterator for that empty case (869 sampled MB in Bone's native JFR).
        if (!w.lava.isEmpty()) for (var cell : w.lava) if (px + PlayerModel.WIDTH / 2 > cell.x() - 2
            && px - PlayerModel.WIDTH / 2 < cell.x() + 3 && pz + PlayerModel.WIDTH / 2 > cell.z() - 2
            && pz - PlayerModel.WIDTH / 2 < cell.z() + 3 && py + height > cell.y() - 2 && py < cell.y() + 3) return true;
        int x0 = (int) Math.floor(px - PlayerModel.WIDTH / 2 + E), x1 = (int) Math.floor(px + PlayerModel.WIDTH / 2 - E);
        int z0 = (int) Math.floor(pz - PlayerModel.WIDTH / 2 + E), z1 = (int) Math.floor(pz + PlayerModel.WIDTH / 2 - E);
        int y0 = (int) Math.floor(py + E), y1 = (int) Math.floor(py + height - E);
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    BlockRules rule = w.rules(x, y, z);
                    if (rule.redstone().kind() == com.smartbuilder.planner.Redstone.Kind.TRAPDOOR
                        && !rule.traits().waterlogged() && rule.traits().fluid() == com.smartbuilder.planner.Fluid.NONE) {
                        var nativeShape = rule.traits().fluidCollision() == null ? rule.traits().outline() : rule.traits().fluidCollision();
                        if (nativeShape != null) {
                            double[] boxes = nativeShape.raw();
                            for (int n = 0; n < boxes.length; n += 6)
                                if (px + .3 > x + boxes[n] + E && px - .3 < x + boxes[n + 3] - E
                                    && pz + .3 > z + boxes[n + 2] + E && pz - .3 < z + boxes[n + 5] - E
                                    && py + height > y + boxes[n + 1] + E && py < y + boxes[n + 4] - E) return true;
                            continue;
                        }
                    }
                    // Native dry trapdoor boxes were handled above. Keep the
                    // same generic height interval in scalars: a two-double
                    // array per solid cell caused hundreds of sampled MB in
                    // native replay, without carrying any persistent state.
                    double top = rule.standableTop();
                    boolean passable = rule.passable();
                    if (passable && !(top > 0)) continue;
                    double lo = !passable && !rule.fullSolid() && top >= 1.0 ? 0.5 : 0.0;
                    double hi = top > 0 ? top : 1.0;
                    if (py + height > y + lo + E && py < y + hi - E) return true;
                }
            }
        }
        return false;
    }

    /** Height of the standing surface on floor cell (x,y,z), or NaN if it cannot be stood on (NOT -1: underground heights are negative). */
    double surface(int x, int y, int z) {
        BlockRules r = w.rules(x, y, z);
        if (r.standableTop() <= 0) return Double.NaN;
        return y + r.standableTop();
    }

    /** Can the player stand on floor cell (x,y,z) without intersecting anything? */
    boolean standOk(int x, int y, int z) {
        double e = surface(x, y, z);
        return !Double.isNaN(e) && !collides(x + 0.5, e, z + 0.5, true);
    }

    /** Can the player be at feet height e above the floor cell's centre (used for jumping to place a pillar block)? */
    boolean freeAt(int x, double e, int z) {
        return !collides(x + 0.5, e, z + 0.5);
    }

    private boolean slide(int ux, int uz, int vx, int vz, double e, boolean crouch) {
        for (int i = 0; i <= 5; i++) {
            double t = i / 5.0;
            if (collides(ux + 0.5 + (vx - ux) * t, e, uz + 0.5 + (vz - uz) * t, crouch)) return false;
        }
        return true;
    }

    private boolean vertical(int x, int z, double from, double to, boolean crouch) {
        int n = (int) Math.ceil(Math.abs(to - from) / 0.1) + 1;
        for (int i = 0; i <= n; i++) {
            double e = from + (to - from) * i / n;
            if (collides(x + 0.5, e, z + 0.5, crouch)) return false;
        }
        return true;
    }

    /** Can the player move from stand u to the neighbouring stand v in one move (walk, step, jump or drop)? */
    boolean edge(int ux, int uy, int uz, int vx, int vy, int vz) {
        if (!standOk(ux, uy, uz) || !standOk(vx, vy, vz)) return false;
        double eu = surface(ux, uy, uz), ev = surface(vx, vy, vz);
        double d = ev - eu;
        if (d > PlayerModel.JUMP + E || d < -maxDrop - E) return false;
        // bowls (see Walk.computeMask): left only onto a surface at the rim's height or above, entered only from the rim's height or above, never bowl to bowl
        boolean uBowl = w.rules(ux, uy, uz).hollow(), vBowl = w.rules(vx, vy, vz).hollow();
        if (uBowl && (vBowl || ev < uy + 1.0 - E)) return false;
        if (vBowl && eu < vy + 1.0 - E) return false;
        for (boolean crouch : new boolean[]{false, true}) {
            if (crouch && Math.abs(d) > PlayerModel.STEP + E) continue;
            if (d > PlayerModel.STEP + E) {
                if (vertical(ux, uz, eu, ev, crouch) && slide(ux, uz, vx, vz, ev, crouch)) return true;
            } else if (d >= -PlayerModel.STEP - E) {
                if (slide(ux, uz, vx, vz, Math.max(eu, ev), crouch)) return true;
            } else if (slide(ux, uz, vx, vz, eu, crouch) && vertical(vx, vz, eu, ev, crouch)) return true;
        }
        return false;
    }

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static long key(int x, int y, int z) {
        return ((long) (x + 1_000_000) << 42) | ((long) (y + 4096) << 26) | (z + 1_000_000);
    }

    /** Stands one move away from (x,y,z). */
    List<int[]> neighbours(int x, int y, int z) {
        List<int[]> out = new ArrayList<>();
        for (int[] d : DIRS) {
            for (int dy = 1; dy >= -maxDrop - 1; dy--) {
                int vx = x + d[0], vy = y + dy, vz = z + d[1];
                if (!w.inside(vx, vy, vz)) continue;
                if (edge(x, y, z, vx, vy, vz)) out.add(new int[]{vx, vy, vz});
            }
        }
        return out;
    }

    /** Is stand b reachable from stand a? (A* over stands, bounded.) */
    boolean reachable(int[] a, int[] b) {
        if (a[0] == b[0] && a[1] == b[1] && a[2] == b[2]) return true;
        record Node(int[] p, double f) {
        }
        PriorityQueue<Node> open = new PriorityQueue<>((p, q) -> Double.compare(p.f, q.f));
        Map<Long, Double> best = new HashMap<>();
        open.add(new Node(a, h(a, b)));
        best.put(key(a[0], a[1], a[2]), 0.0);
        int expanded = 0;
        while (!open.isEmpty() && expanded++ < 200_000) {
            Node n = open.poll();
            int[] p = n.p();
            double g = best.get(key(p[0], p[1], p[2]));
            if (n.f() > g + h(p, b) + 1e-9) continue;
            if (p[0] == b[0] && p[1] == b[1] && p[2] == b[2]) return true;
            for (int[] q : neighbours(p[0], p[1], p[2])) {
                double ng = g + 1;
                Double old = best.get(key(q[0], q[1], q[2]));
                if (old == null || ng < old) {
                    best.put(key(q[0], q[1], q[2]), ng);
                    open.add(new Node(q, ng + h(q, b)));
                }
            }
        }
        return false;
    }

    private static double h(int[] p, int[] b) {
        return Math.abs(p[0] - b[0]) + Math.abs(p[2] - b[2]);
    }

    /** Every stand reachable from {@code start} inside the world box (for the "truly impossible" check). */
    Set<Long> reachableSet(int[] start, int limit) {
        Set<Long> seen = new HashSet<>();
        ArrayDeque<int[]> q = new ArrayDeque<>();
        seen.add(key(start[0], start[1], start[2]));
        q.add(start);
        while (!q.isEmpty() && seen.size() < limit) {
            int[] p = q.poll();
            for (int[] n : neighbours(p[0], p[1], p[2])) {
                if (seen.add(key(n[0], n[1], n[2]))) q.add(n);
            }
        }
        return seen;
    }

    /**
     * The stands reachable from {@code start} from which the player can also walk back down to the ground (a stand at height
     * {@code groundY} or lower). A plan may only use those: a stand he cannot come back from strands him.
     */
    Set<Long> roundTripSet(int[] start, int groundY, int limit) {
        java.util.Map<Long, List<Long>> from = new java.util.HashMap<>(); // stand -> the stands that move to it
        Set<Long> seen = new HashSet<>();
        ArrayDeque<int[]> q = new ArrayDeque<>();
        seen.add(key(start[0], start[1], start[2]));
        q.add(start);
        while (!q.isEmpty() && seen.size() < limit) {
            int[] p = q.poll();
            long kp = key(p[0], p[1], p[2]);
            for (int[] n : neighbours(p[0], p[1], p[2])) {
                long kn = key(n[0], n[1], n[2]);
                from.computeIfAbsent(kn, k -> new ArrayList<>()).add(kp);
                if (seen.add(kn)) q.add(n);
            }
        }
        Set<Long> back = new HashSet<>();
        ArrayDeque<Long> b = new ArrayDeque<>();
        for (long k : seen) {
            if (unkey(k)[1] <= groundY) {
                back.add(k);
                b.add(k);
            }
        }
        while (!b.isEmpty()) {
            for (long pk : from.getOrDefault(b.poll(), List.of())) if (back.add(pk)) b.add(pk);
        }
        return back;
    }

    static int[] unkey(long k) {
        return new int[]{(int) ((k >> 42) & 0x1FFFFF) - 1_000_000, (int) ((k >> 26) & 0xFFFF) - 4096, (int) (k & 0x3FFFFFF) - 1_000_000};
    }

    /** Where does a player standing in column (x,z) land if the floor at y vanishes? Returns the new floor cell, or null. */
    int[] landing(int x, int y, int z) {
        for (int dy = 1; dy <= maxDrop + 1; dy++) {
            int fy = y - dy;
            if (standOk(x, fy, z)) return new int[]{x, fy, z};
        }
        return null;
    }
}
