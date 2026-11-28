package com.smartbuilder.planner.validate;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.ClickFaces;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.HitHalf;
import com.smartbuilder.planner.PlayerModel;
import com.smartbuilder.planner.Pos;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.smartbuilder.planner.validate.PlanValidator.PlacementAccess.*;

/**
 * "Truly impossible?" check for MANUAL steps, done in the FINAL world with the validator's own code. It answers: could a
 * legal player still place this block now, standing anywhere reachable (also jumping to place directly above a floor), or by
 * first placing one helper block next to it, or from the top of one temporary pillar? Every stand is tried with 9 player
 * positions inside the cell, standing and sneaking, and 13 click points per face (own code, see {@link Run2} for the look rules).
 * If a way exists, the planner gave up too early and the plan fails validation.
 * (Helper COLUMNS of several blocks and pillar + helper combinations are not searched here; the planner searches those itself.)
 */
final class Oracle {
    // Independent replay of Yarn TrapdoorBlock.getPlacementState's two branches.
    static boolean acceptsNeighbor(BlockRules rules, Face direction) {
        if (rules.redstone().kind() == com.smartbuilder.planner.Redstone.Kind.TRAPDOOR && direction.dy != 0) {
            return direction == (rules.hitHalf() == HitHalf.BOTTOM ? Face.DOWN : Face.UP);
        }
        return rules.allowedClickFaces().isEmpty() || rules.allowedClickFaces().contains(direction);
    }

    static Face yawForNeighbor(BlockRules rules, Face direction) {
        if (direction.dy != 0 && rules.redstone().kind() == com.smartbuilder.planner.Redstone.Kind.TRAPDOOR) {
            for (Face face : rules.allowedClickFaces()) if (face.dy == 0) return face;
        }
        return rules.requiredYaw();
    }

    /** Independent replay of ChestBlock's matching single-neighbor merge branch. */
    static Face chestPartner(VWorld world, Pos target, BlockRules rules) {
        var chest = rules.traits().chest();
        if (chest == null || chest.partner() == null) return null;
        Pos pos = target.offset(chest.partner());
        if (world.isEmpty(pos.x(), pos.y(), pos.z())) return null;
        var other = world.rules(pos.x(), pos.y(), pos.z()).traits().chest();
        return other != null && other.facing() == chest.facing() && other.trapped() == chest.trapped()
            && (other.partner() == null || other.partner() == chest.partner().opposite()) ? chest.partner() : null;
    }

    private static final BlockRules SCAFFOLD = BlockRules.solid();
    private static final double EPS = 1e-6;

    private final VWorld w;
    private final Motion m;
    private final int[] start;
    private final double reach;
    private final Set<Pos> targetCells;
    private final int maxPillar;

    /** Height of the ground the player started on: every way found must let him get back down to it. */
    private final int groundY;

    /** Stage 6: cells a helper block or a pillar must not use (a block that an observer watches: taking the helper away again would make it fire). */
    private final java.util.function.Predicate<Pos> noScaffold;

    Oracle(VWorld w, Motion m, int[] start, int groundY, double reach, Set<Pos> targetCells, int maxPillar) {
        this(w, m, start, groundY, reach, targetCells, maxPillar, null);
    }

    Oracle(VWorld w, Motion m, int[] start, int groundY, double reach, Set<Pos> targetCells, int maxPillar, java.util.function.Predicate<Pos> noScaffold) {
        this.noScaffold = noScaffold;
        this.groundY = groundY;
        this.maxPillar = maxPillar;
        this.w = w;
        this.m = m;
        this.start = start;
        this.reach = reach;
        this.targetCells = targetCells;
    }

    private List<int[]> stands() {
        List<int[]> out = new ArrayList<>();
        for (long k : m.roundTripSet(start, groundY, 300_000)) out.add(Motion.unkey(k)); // stands he can also come back from
        return out;
    }

    /** Stage 5: could a legal player still break the block at c (an exposed face in reach and in sight from a stand he can walk to and back from)? */
    boolean couldBreak(Pos c) {
        return breakable(c, stands());
    }

    /** Null if the block truly cannot be placed; otherwise a description of one legal way. */
    String couldPlace(Pos t, BlockRules tr) {
        if (!w.isEmpty(t.x(), t.y(), t.z())) return null;
        List<int[]> stands = stands();
        String direct = direct(t, tr, stands);
        if (direct != null) return direct;
        String pillar = pillar(t, tr, stands);
        if (pillar != null) return pillar;
        if (tr.attachTo() != null || tr.needsSupport()) return null;
        for (Face f : Face.values()) {
            Pos h = t.offset(f);
            if (!w.isEmpty(h.x(), h.y(), h.z()) || targetCells.contains(h)) continue;
            if (noScaffold != null && noScaffold.test(h)) continue;
            if (direct(h, SCAFFOLD, stands) == null) continue;
            w.set(h.x(), h.y(), h.z(), -1, SCAFFOLD, true);
            String via = direct(t, tr, stands());
            if (via != null) {
                // the helper must come off again afterwards (no temporary block may stay in the build): with the target in place,
                // some reachable stand needs a clear view of an exposed face of the helper
                w.set(t.x(), t.y(), t.z(), -2, tr, true);
                boolean removable = breakable(h, stands());
                w.clear(t.x(), t.y(), t.z());
                if (!removable) via = null;
            }
            w.clear(h.x(), h.y(), h.z());
            if (via != null) return "with a helper block at " + h + ": " + via;
        }
        return null;
    }

    /**
     * A temporary pillar on a reachable floor cell (the player jumps and places blocks under himself, then stands on top): could the
     * top stand place the block? Only heights whose eye can be within reach are tried. (Pillars are checked for the direct view from
     * the top; walking on from the top is not searched here.) Not started on chests, hoppers and the like: clicking those needs sneaking.
     */
    private String pillar(Pos t, BlockRules tr, List<int[]> stands) {
        if (!prerequisites(t, tr)) return null; // support / attachment must come from real blocks: a pillar block will be gone
        double radius = reach + 0.9;
        for (int[] s : stands) {
            double dx = s[0] - t.x(), dz = s[2] - t.z();
            double horizontal2 = dx * dx + dz * dz;
            if (horizontal2 > radius * radius) continue;
            if (w.isEmpty(s[0], s[1], s[2]) || w.rules(s[0], s[1], s[2]).interactive()) continue;
            double w2 = Math.sqrt(radius * radius - horizontal2);
            int kmin = Math.max(1, (int) Math.ceil(t.y() + 0.5 - w2 - s[1] - 1 - PlayerModel.EYE_STAND));
            int kmax = Math.min(maxPillar, (int) Math.floor(t.y() + 0.5 + w2 - s[1] - 1 - PlayerModel.EYE_STAND));
            String found = null;
            int built = 0;
            for (int k = 1; k <= kmax; k++) {
                Pos cell = new Pos(s[0], s[1] + k, s[2]);
                if (!w.isEmpty(cell.x(), cell.y(), cell.z()) || targetCells.contains(cell) || (noScaffold != null && noScaffold.test(cell))) break;
                w.set(cell.x(), cell.y(), cell.z(), -1, SCAFFOLD, true);
                built = k;
                if (k >= kmin) {
                    String d = direct(t, tr, List.of(new int[]{s[0], s[1] + k, s[2]}), false);
                    if (d != null) {
                        found = "on a " + k + "-block pillar at " + new Pos(s[0], s[1], s[2]) + ": " + d;
                        break;
                    }
                }
            }
            for (int k = 1; k <= built; k++) w.clear(s[0], s[1] + k, s[2]);
            if (found != null) return found;
        }
        return null;
    }

    /** Could the block at h be broken from some reachable stand (exposed face in reach and in sight, any position / eye height)? */
    private boolean breakable(Pos h, List<int[]> stands) {
        for (int[] s : stands) {
            if (Math.abs(s[0] - h.x()) > 7 || Math.abs(s[2] - h.z()) > 7 || Math.abs(s[1] - h.y()) > 9) continue;
            double feet = m.surface(s[0], s[1], s[2]);
            if (Double.isNaN(feet)) continue;
            for (Face d : Face.values()) {
                Pos n = h.offset(d);
                if (!w.rules(n.x(), n.y(), n.z()).passable()) continue;
                for (double[] p : points(h, d, HitHalf.ANY)) {
                    for (double eye : EYES) {
                        for (double a : POSE) {
                            for (double b : POSE) {
                                double ex = s[0] + a, ey = feet + eye, ez = s[2] + b;
                                if (m.collides(ex, feet, ez, eye == PlayerModel.EYE_SNEAK)) continue;
                                double vx = ex - p[0], vy = ey - p[1], vz = ez - p[2];
                                if (vx * d.dx + vy * d.dy + vz * d.dz <= EPS) continue;
                                if (Math.sqrt(vx * vx + vy * vy + vz * vz) > reach + EPS) continue;
                                if (sight(ex, ey, ez, p[0], p[1], p[2])) return true;
                            }
                        }
                    }
                }
            }
        }
        return false;
    }

    private boolean prerequisites(Pos t, BlockRules tr) {
        if (tr.needsSupport()) {
            Pos b = t.offset(Face.DOWN);
            if (w.isEmpty(b.x(), b.y(), b.z()) || !w.rules(b.x(), b.y(), b.z()).fullSolid()) return false;
        }
        if (tr.attachTo() != null) {
            Pos a = t.offset(tr.attachTo());
            if (w.isEmpty(a.x(), a.y(), a.z()) || !w.rules(a.x(), a.y(), a.z()).clickable()) return false;
        }
        return true;
    }

    private String direct(Pos t, BlockRules tr, List<int[]> stands) {
        return direct(t, tr, stands, true);
    }

    /** Player centre positions tried inside a stand cell (fractions of the cell; the hitbox is 0.6 wide). */
    private static final double[] POSE = {0.5, 0.31, 0.69};
    private static final double[] EYES = {PlayerModel.EYE_STAND, PlayerModel.EYE_SNEAK};

    Map<Face, PlanValidator.PlacementAccess> placementAccess(Pos t, BlockRules tr) {
        var result = new EnumMap<Face, PlanValidator.PlacementAccess>(Face.class);
        List<int[]> reachable = start == null ? List.of() : stands();
        Face partner = chestPartner(w, t, tr);
        for (Face d : Face.values()) {
            Pos n = t.offset(d);
            BlockRules nr = w.rules(n.x(), n.y(), n.z());
            List<double[]> hits = acceptsNeighbor(tr, d) && !w.isEmpty(n.x(), n.y(), n.z()) && nr.clickable()
                ? surfacePoints(t, d, tr.hitHalf(), nr.faces()) : List.of();
            var access = hits.isEmpty() ? NO_CLICK_FACE : !prerequisites(t, tr) ? MISSING_SUPPORT : NO_REACHABLE_STAND;
            if (access == NO_REACHABLE_STAND) {
                access = inspectStands(t, tr, d, nr, partner, hits, reachable);
            }
            result.put(d, access);
        }
        return Map.copyOf(result);
    }

    private PlanValidator.PlacementAccess inspectStands(Pos t, BlockRules tr, Face d, BlockRules nr,
            Face partner, List<double[]> hits, List<int[]> reachable) {
        Pos n = t.offset(d);
        Face normal = d.opposite();
        int[] exempt = nr.faces() == null ? null : new int[]{n.x(), n.y(), n.z()};
        var access = NO_REACHABLE_STAND;
        for (int[] s : reachable) {
            if (Math.abs(s[0] - t.x()) > 6 || Math.abs(s[2] - t.z()) > 6 || Math.abs(s[1] - t.y()) > 7) continue;
            double surface = m.surface(s[0], s[1], s[2]);
            for (double eye : EYES) {
                boolean sneak = eye == PlayerModel.EYE_SNEAK;
                if (nr.interactive() && !sneak || partner != null && sneak && d != partner) continue;
                for (double a : POSE) for (double b : POSE) {
                    double ex = s[0] + a, ez = s[2] + b;
                    if (m.collides(ex, surface, ez, sneak)) continue;
                    double half = PlayerModel.WIDTH / 2;
                    double height = sneak ? PlayerModel.HEIGHT_SNEAK : PlayerModel.HEIGHT;
                    double feet = surface;
                    if (!tr.passable() && ex + half > t.x() && ex - half < t.x() + 1
                        && ez + half > t.z() && ez - half < t.z() + 1 && feet < t.y() + 1
                        && feet + height > t.y()) {
                        if (d != Face.DOWN || s[0] != t.x() || s[2] != t.z() || s[1] != t.y() - 1
                            || a != .5 || b != .5) continue;
                        feet += PlayerModel.PILLAR_FEET_ABOVE_FLOOR;
                        if (feet < t.y() + 1 || m.collides(ex, feet, ez, sneak)) continue;
                    }
                    double ey = feet + eye;
                    for (double[] p : hits) {
                        double dx = p[0] - ex, dy = p[1] - ey, dz = p[2] - ez;
                        if (dx * normal.dx + dy * normal.dy + dz * normal.dz >= -EPS
                            || dx * dx + dy * dy + dz * dz > reach * reach) continue;
                        if (access == NO_REACHABLE_STAND) access = NO_LINE_OF_SIGHT;
                        if (!Sight.clear((x, y, z) -> Sight.shapeOf(w.rules(x, y, z)), ex, ey, ez,
                            p[0], p[1], p[2], exempt)) continue;
                        access = WRONG_ORIENTATION;
                        if (tr.requiredLook() != null && !Run2.look(tr.requiredLook(), dx, dy, dz, Run2.ORACLE_MARGIN)) continue;
                        Face yaw = partner == d && sneak ? null : yawForNeighbor(tr, d);
                        if (yaw == null || Run2.yaw(yaw, dx, dz, Run2.ORACLE_YAW_LIMIT)) return LEGAL_CLICK;
                    }
                }
            }
        }
        return access;
    }

    private static List<double[]> surfacePoints(Pos t, Face d, HitHalf half, ClickFaces faces) {
        if (faces == null) return points(t, d, half);
        if (half == HitHalf.TOP && d == Face.DOWN || half == HitHalf.BOTTOM && d == Face.UP) return List.of();
        Pos n = t.offset(d);
        Face side = d.opposite();
        double[] rectangles = faces.rects(side);
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < rectangles.length; i += 5) {
            for (double[] uv : FACE_POINTS) {
                double u = rectangles[i + 1] + uv[0] * (rectangles[i + 2] - rectangles[i + 1]);
                double v = rectangles[i + 3] + uv[1] * (rectangles[i + 4] - rectangles[i + 3]);
                double[] p = ClickFaces.point(n.x(), n.y(), n.z(), side, rectangles[i], u, v);
                if (d.horizontal() && (half == HitHalf.TOP && p[1] <= t.y() + .5 + EPS
                    || half == HitHalf.BOTTOM && p[1] >= t.y() + .5 - EPS)) continue;
                out.add(p);
            }
        }
        return out;
    }

    /** @param allowJump also try "jump on the floor cell and place the block above it" (not allowed on a temporary pillar: the player would be left standing on the block) */
    private String direct(Pos t, BlockRules tr, List<int[]> stands, boolean allowJump) {
        if (!prerequisites(t, tr)) return null;
        for (int[] s : stands) {
            if (Math.abs(s[0] - t.x()) > 7 || Math.abs(s[2] - t.z()) > 7 || s[1] > t.y() + 3 || s[1] < t.y() - 9) continue;
            double e = m.surface(s[0], s[1], s[2]);
            for (Face d : Face.values()) {
                if (!acceptsNeighbor(tr, d)) continue;
                Pos n = t.offset(d);
                BlockRules nr = w.rules(n.x(), n.y(), n.z());
                if (w.isEmpty(n.x(), n.y(), n.z()) || !nr.clickable()) continue;
                for (double eye : EYES) {
                    boolean sneak = eye == PlayerModel.EYE_SNEAK;
                    if (nr.interactive() && !sneak) continue; // clicking a chest etc. without sneaking would open it
                    for (double a : POSE) {
                        for (double b : POSE) {
                            double px = s[0] + a, pz = s[2] + b;
                            if (m.collides(px, e, pz, sneak)) continue;
                            if (clickWorks(t, tr, d, px, e + eye, pz, e, s[0], s[2], false)) {
                                return String.format(java.util.Locale.ROOT, "from stand %s (player at %.2f, %.2f%s) clicking %s", new Pos(s[0], s[1], s[2]), px, pz, sneak ? ", sneaking" : "", n);
                            }
                        }
                    }
                }
            }
            // pillar-style: jump on the floor cell and place the cell directly above it
            if (allowJump && t.x() == s[0] && t.z() == s[2] && t.y() == s[1] + 1 && (tr.allowedClickFaces().isEmpty() || tr.allowedClickFaces().contains(Face.DOWN))) {
                double feet = e + PlayerModel.PILLAR_FEET_ABOVE_FLOOR;
                if (m.freeAt(s[0], feet, s[2]) && clickWorks(t, tr, Face.DOWN, s[0] + 0.5, feet + PlayerModel.EYE_STAND, s[2] + 0.5, feet, s[0], s[2], true)) {
                    return "jumping on " + new Pos(s[0], s[1], s[2]);
                }
            }
        }
        return null;
    }

    private boolean clickWorks(Pos t, BlockRules tr, Face d, double ex, double ey, double ez, double feet, int sx, int sz, boolean jump) {
        Face partner = chestPartner(w, t, tr);
        boolean sneak = Math.abs(ey - feet - PlayerModel.EYE_SNEAK) < EPS;
        if (partner != null && sneak && d != partner) return false;
        for (double[] p : points(t, d, tr.hitHalf())) {
            double vx = ex - p[0], vy = ey - p[1], vz = ez - p[2];
            Face normal = d.opposite();
            if (vx * normal.dx + vy * normal.dy + vz * normal.dz <= EPS) continue;
            if (Math.sqrt(vx * vx + vy * vy + vz * vz) > reach + EPS) continue;
            if (tr.requiredLook() != null && !Run2.look(tr.requiredLook(), -vx, -vy, -vz, Run2.ORACLE_MARGIN)) continue;
            Face clickYaw = partner == d && sneak ? null : yawForNeighbor(tr, d);
            if (clickYaw != null && !Run2.yaw(clickYaw, -vx, -vz, Run2.ORACLE_YAW_LIMIT)) continue;
            if (!tr.passable() && !jump && sx == t.x() && sz == t.z() && feet + PlayerModel.HEIGHT > t.y() + EPS && feet < t.y() + 1 - EPS) continue;
            if (!sight(ex, ey, ez, p[0], p[1], p[2])) continue;
            return true;
        }
        return false;
    }

    private boolean sight(double ex, double ey, double ez, double hx, double hy, double hz) {
        return Sight.clear((x, y, z) -> Sight.shapeOf(w.rules(x, y, z)), ex, ey, ez, hx, hy, hz);
    }

    /** Where on a face the oracle clicks (fractions across the face): the middle, a cross at a quarter, and points 0.1 from the edges. */
    private static final double[][] FACE_POINTS = {
        {0.5, 0.5}, {0.25, 0.5}, {0.75, 0.5}, {0.5, 0.25}, {0.5, 0.75},
        {0.1, 0.1}, {0.1, 0.5}, {0.1, 0.9}, {0.5, 0.1}, {0.5, 0.9}, {0.9, 0.1}, {0.9, 0.5}, {0.9, 0.9}};

    /** Points on the face between target cell t and its neighbour in direction d, filtered by the half the click must hit. */
    private static List<double[]> points(Pos t, Face d, HitHalf half) {
        List<double[]> out = new ArrayList<>();
        if (half == HitHalf.TOP && d == Face.DOWN) return out;
        if (half == HitHalf.BOTTOM && d == Face.UP) return out;
        for (double[] uv : FACE_POINTS) {
            double x, y, z;
            if (d.dy != 0) { x = t.x() + uv[0]; y = t.y() + (d.dy > 0 ? 1 : 0); z = t.z() + uv[1]; }
            else if (d.dx != 0) { x = t.x() + (d.dx > 0 ? 1 : 0); y = t.y() + uv[0]; z = t.z() + uv[1]; }
            else { x = t.x() + uv[1]; y = t.y() + uv[0]; z = t.z() + (d.dz > 0 ? 1 : 0); }
            if (d.dy == 0 && half == HitHalf.TOP && y <= t.y() + 0.5 + EPS) continue;
            if (d.dy == 0 && half == HitHalf.BOTTOM && y >= t.y() + 0.5 - EPS) continue;
            out.add(new double[]{x, y, z});
        }
        return out;
    }

    /**
     * The validator's look rules, written from the game's code (Direction.getEntityFacingOrder: the axis with the largest share of
     * the view vector; Direction.fromRotation: the nearest horizontal direction by yaw angle). {@code margin} is how clearly the
     * wanted direction must win: the replay accepts a little less than the planner demands (so every legal planner step passes),
     * the "truly impossible" oracle demands a little more (so any way it finds is one the planner would accept too).
     */
    static final class Run2 {
        static final double REPLAY_MARGIN = 0.01, ORACLE_MARGIN = 0.03;
        /** Yaw: degrees the horizontal view may be away from the wanted direction (exactly 45 would be the game's boundary). */
        static final double REPLAY_YAW_LIMIT = 44.6, ORACLE_YAW_LIMIT = 43.8;

        static boolean look(Face want, double dx, double dy, double dz, double margin) {
            double[] c = {Math.abs(dx), Math.abs(dy), Math.abs(dz)};
            int axis = want.dx != 0 ? 0 : want.dy != 0 ? 1 : 2;
            double signed = axis == 0 ? dx * want.dx : axis == 1 ? dy * want.dy : dz * want.dz;
            if (signed <= 0) return false;
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            for (int i = 0; i < 3; i++) if (i != axis && c[axis] <= c[i] + margin * len) return false;
            return true;
        }

        static boolean yaw(Face want, double dx, double dz, double limitDegrees) {
            double h = Math.sqrt(dx * dx + dz * dz);
            if (h < 0.05) return false; // looking (almost) straight up or down: the facing is not decided by the view
            double cos = (dx * want.dx + dz * want.dz) / h;
            return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos)))) < limitDegrees;
        }

        /** For messages: the horizontal direction the view is closest to. */
        static Face nearestYaw(double dx, double dz) {
            return Math.abs(dx) > Math.abs(dz) ? (dx > 0 ? Face.EAST : Face.WEST) : (dz > 0 ? Face.SOUTH : Face.NORTH);
        }
    }
}
