package com.smartbuilder.planner;

import java.util.Arrays;

/**
 * Finds a legal way to place (or break) one block: a reachable stand, an exact player position inside it, standing or sneaking,
 * a neighbour to click, a face and a hit point such that the click is within reach, the face looks at the eye, the required
 * look direction / facing is met with a safety margin, and nothing blocks the line of sight.
 *
 * <p>Two passes. QUICK: the player in the middle of the stand, standing (sneaking only against chests and the like), 5 hit
 * points per face - enough for almost every block and cheap. THOROUGH: 9 positions inside the stand cell (a person can press
 * against any side of it), standing and sneaking eye heights, 13 hit points per face including points close to the edges.
 * That is how a person places a block that needs a steep look, e.g. an observer that must be placed while looking straight up
 * or down: sneak, stand right against the column, and click the nearest edge of the face.
 */
public final class Placer {

    /**
     * A legal click. {@code stand} is the floor cell, ({@code px}, {@code pz}) the exact centre of the player inside that cell.
     * {@code dir} points from the target cell to the clicked neighbour.
     */
    public record Option(int stand, double px, double pz, boolean jump, boolean sneak, int neighbor, Face dir, double hx, double hy, double hz,
                         boolean edge) {
        public Option(int stand, double px, double pz, boolean jump, boolean sneak, int neighbor, Face dir, double hx, double hy, double hz) {
            this(stand, px, pz, jump, sneak, neighbor, dir, hx, hy, hz, false);
        }
    }

    /** Crouch just over a full floor's edge to click its exposed side.
     * Yarn PlayerEntity.adjustMovementForSneaking preserves floor overlap.
     * Both columns must be clear throughout the short out-and-back approach. */
    Option findStairRiserFromEdge(int target, int floor) {
        if (g.moveVetoed(target, floor) || !reach.contains(floor) || !walk.valid(floor) || !g.rulesOf(floor).fullSolid() || !g.isAir(target)) return null;
        // Adding ordinary scaffold immediately under an overhang can change which block supplies friction mid-return.
        if (g.rulesOf(floor).traits().unusualSlipperiness()) return null;
        for (Face side : Face.HORIZONTAL) {
            if (g.neighbor(floor, side) != target) continue;
            for (int col : new int[]{floor, target}) {
                int feet = g.neighbor(col, Face.UP);
                int head = feet < 0 ? -1 : g.neighbor(feet, Face.UP);
                if (head < 0 || !g.isAir(feet) || !g.isAir(head)
                    || g.rulesOf(feet).traits().fluid() != Fluid.NONE || g.rulesOf(head).traits().fluid() != Fluid.NONE) return null;
            }
            double px = g.x(floor) + .5 + .62 * side.dx;
            double pz = g.z(floor) + .5 + .62 * side.dz;
            Face dir = side.opposite();
            BlockRules support = g.rulesOf(floor);
            double[][] hits = Geometry.clickPoints(g.x(target), g.y(target), g.z(target), dir, HitHalf.ANY, support, true);
            Option click = tryPoints(floor, px, walk.feet(floor) + PlayerModel.EYE_SNEAK, pz, dir, floor,
                hits, true, BlockRules.solid(), false, support);
            if (click != null) return new Option(floor, px, pz, false, true, floor, dir, click.hx(), click.hy(), click.hz(), true);
        }
        return null;
    }

    /** The new tread covers the top of its riser. Crouch along the side of
     * the previous tread to mine the exposed face without descending. */
    Option findStairRiserBreakFromEdge(int target, int floor) {
        if (!reach.contains(floor) || !walk.valid(floor) || !g.rulesOf(floor).fullSolid()
            || g.stateOf(target) != Grid.TEMP || g.breakVetoed(target, floor)) return null;
        int tx = g.x(target), ty = g.y(target), tz = g.z(target);
        if (ty != g.y(floor) || Math.abs(tx - g.x(floor)) + Math.abs(tz - g.z(floor)) != 1) return null;
        for (Face side : Face.HORIZONTAL) {
            if ((tx - g.x(floor)) * side.dx + (tz - g.z(floor)) * side.dz != 0) continue;
            int lip = g.neighbor(floor, side), openFace = g.neighbor(target, side);
            if (lip < 0 || openFace < 0 || !g.isAir(openFace) || !clearAbove(floor) || !clearAbove(lip)) continue;
            double px = g.x(floor) + .5 + .62 * side.dx, pz = g.z(floor) + .5 + .62 * side.dz;
            double ey = walk.feet(floor) + PlayerModel.EYE_SNEAK;
            for (double[] hit : Geometry.hitPointsFull(tx, ty, tz, side, HitHalf.ANY)) {
                if (validBreakRay(target, side, px, ey, pz, hit))
                    return new Option(floor, px, pz, false, true, target, side, hit[0], hit[1], hit[2], true);
            }
        }
        return null;
    }

    private boolean clearAbove(int floor) {
        int feet = g.neighbor(floor, Face.UP), head = feet < 0 ? -1 : g.neighbor(feet, Face.UP);
        return head >= 0 && g.isAir(feet) && g.isAir(head)
            && g.rulesOf(feet).traits().fluid() == Fluid.NONE && g.rulesOf(head).traits().fluid() == Fluid.NONE;
    }

    private final Grid g;
    private final Walk walk;
    private final Reach reach;
    private final double reachEff;
    private WalkDistance travel;
    private boolean orderByTravel;
    private long[] standKeys;
    private java.util.function.BiPredicate<Integer, Option> optionFilter = (target, option) -> true;

    /** Context-dependent stand safety, e.g. keeping the player outside a source's flow. */
    void setOptionFilter(java.util.function.BiPredicate<Integer, Option> filter) {
        optionFilter = filter;
    }

    public Placer(Grid g, Walk walk, Reach reach, double reachEff) {
        this.g = g;
        this.walk = walk;
        this.reach = reach;
        this.reachEff = reachEff;
    }

    double travelCost(int from, int to) {
        // Fallback probes create scratch placers but never score travel. Do not
        // allocate per-world distance arrays for those short-lived probes.
        if (travel == null) travel = new WalkDistance(g, walk);
        return travel.from(from, to);
    }

    /** A rare nearby detour: compare legal poses by the movement graph instead
     * of the straight line through the obstruction. Ordinary searches stay cheap. */
    Option findByTravel(int target, BlockRules rules, int from) {
        boolean previous = orderByTravel;
        orderByTravel = true;
        try {
            return find(target, rules, from, false, null);
        } finally { orderByTravel = previous; }
    }

    /** Blocks whose state depends on how the player looks always get the thorough pass when the quick one fails. */
    static boolean orientationBound(BlockRules r) {
        return r.requiredLook() != null || r.requiredYaw() != null || r.redstone().kind() == Redstone.Kind.TRAPDOOR;
    }

    /**
     * Finds a placement option for target cell {@code t}: quick pass, then the thorough pass for blocks whose state depends on the
     * look direction.
     *
     * @param optimistic  also accept a neighbour that is not there yet but is a remaining target ({@code planned[cell]} = its rules)
     * @param prefer      stand to prefer (the closest reachable stand to it wins), or -1
     */
    public Option find(int t, BlockRules tr, int prefer, boolean optimistic, BlockRules[] planned) {
        return find(t, tr, prefer, optimistic, planned, -1, false);
    }

    /** Like {@link #find} but only tries the given stand (which need not be in the reachable set, only valid). */
    public Option find(int t, BlockRules tr, int prefer, boolean optimistic, BlockRules[] planned, int onlyStand) {
        return find(t, tr, prefer, optimistic, planned, onlyStand, false);
    }

    /**
     * Only the quick pass (and jumping): for bookkeeping that runs very often and only needs a quick "is there an easy way now"
     * (waking up blocks near newly reachable stands). The thorough pass still runs when such a block is actually tried.
     */
    public Option findQuick(int t, BlockRules tr, int prefer, boolean optimistic, BlockRules[] planned) {
        if (g.stateOf(t) == Grid.DRY && tr.traits().waterlogged()) return findUse(t, prefer, -1);
        Option o = search(t, tr, prefer, optimistic, planned, -1, false);
        return o == null && !Planner.NAIVE ? jumpOption(t, tr) : o;
    }

    /** @param thorough run the thorough pass for every block (not only orientation-bound ones) if the quick pass finds nothing */
    public Option find(int t, BlockRules tr, int prefer, boolean optimistic, BlockRules[] planned, int onlyStand, boolean thorough) {
        if (g.stateOf(t) == Grid.DRY && tr.traits().waterlogged()) return findUse(t, prefer, onlyStand);
        nearMiss = false;
        Option o = search(t, tr, prefer, optimistic, planned, onlyStand, false);
        // a click that was in reach and in sight but only on a knife-edge: the thorough pass has more positions and hit points to try
        if (o == null && (thorough || orientationBound(tr) || nearMiss)) o = search(t, tr, prefer, optimistic, planned, onlyStand, true);
        if (o == null && !Planner.NAIVE && onlyStand < 0) o = jumpOption(t, tr);
        return o;
    }

    Option findOnNeighbor(int t, BlockRules tr, int prefer, int n) {
        Option click = search(t, tr, prefer, false, null, -1, true, n);
        if (click != null) return click;
        Option jump = jumpOption(t, tr);
        return jump != null && (n < 0 || jump.neighbor() == n) ? jump : null;
    }

    /**
     * Like {@link #find} from one stand that does not exist yet: the top of a planned scaffold pillar whose top block is cell f (the
     * feet one block above it). Nothing is simulated - the pillar's own blocks are not in the world, so a line of sight through them
     * is not noticed: the caller confirms a result by simulating that one pillar.
     */
    public Option findVirtual(int t, BlockRules tr, int f, boolean optimistic, BlockRules[] planned) {
        virtualFeet = g.y(f) + 1.0;
        try {
            if (g.stateOf(t) == Grid.DRY && tr.traits().waterlogged()) return findUse(t, f, f);
            Option o = search(t, tr, f, optimistic, planned, f, false);
            if (o == null && orientationBound(tr)) o = search(t, tr, f, optimistic, planned, f, true);
            return o;
        } finally {
            virtualFeet = Double.NaN;
        }
    }

    /** Set during {@link #findVirtual}: the feet height of the (virtual) only stand. */
    private double virtualFeet = Double.NaN;

    /** The last quick search saw a click that passed every test except {@link #steady} (see {@link #find}). */
    private boolean nearMiss;

    /** A bucket uses the installed block itself, from a possibly different pose
     * than its original placement. No placement-facing constraint applies. */
    private Option findUse(int target, int prefer, int onlyStand) {
        int x = g.x(target), y = g.y(target), z = g.z(target);
        BlockRules block = g.rulesOf(target);
        int[] stands = onlyStand >= 0
            ? (walk.valid(onlyStand) || !Double.isNaN(virtualFeet) ? new int[]{onlyStand} : new int[0])
            : candidateStands(x, y, z, prefer);
        for (int floor : stands) {
            if (g.moveVetoed(target, floor)) continue;
            double feet = Double.isNaN(virtualFeet) ? walk.feet(floor) : virtualFeet;
            for (int posture = 0; posture < 2; posture++) {
                boolean sneak = posture == 1;
                if (!sneak && (block.interactive() || walk.requiresSneak(floor))) continue;
                double eye = feet + (sneak ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
                for (Face side : Face.ALL) {
                    double[][] hits = block.faces() == null ? Geometry.hitPointsFull(x, y, z, side, HitHalf.ANY)
                        : Geometry.clickPoints(x + side.dx, y + side.dy, z + side.dz, side.opposite(), HitHalf.ANY, block, true);
                    for (double[] pose : poses(floor, x + 0.5, z + 0.5)) {
                        double px = g.x(floor) + pose[0], pz = g.z(floor) + pose[1];
                        if (Double.isNaN(virtualFeet) && walk.lowPassages() && !walk.poseClear(floor, px, pz, sneak)) continue;
                        for (double[] hit : hits) {
                            double dx = px - hit[0], dy = eye - hit[1], dz = pz - hit[2];
                            if (dx * side.dx + dy * side.dy + dz * side.dz <= 1e-9
                                || dx * dx + dy * dy + dz * dz > reachEff * reachEff) continue;
                            if (!clear(px, eye, pz, hit[0], hit[1], hit[2], target)
                                || !steady(px, eye, pz, hit[0], hit[1], hit[2], null, target, target, side, block, true)) continue;
                            Option option = new Option(floor, px, pz, false, sneak, target, side.opposite(), hit[0], hit[1], hit[2]);
                            if (optionFilter.test(target, option)) return option;
                        }
                    }
                }
            }
        }
        return null;
    }

    private Option search(int t, BlockRules tr, int prefer, boolean optimistic, BlockRules[] planned, int onlyStand, boolean full) {
        return search(t, tr, prefer, optimistic, planned, onlyStand, full, -1);
    }

    private Option search(int t, BlockRules tr, int prefer, boolean optimistic, BlockRules[] planned, int onlyStand,
                          boolean full, int onlyNeighbor) {
        // The current stand is always cheapest. Most rows can be built from it;
        // do not price hundreds of other stands before trying this zero-walk click.
        if (onlyStand < 0 && prefer >= 0 && reach.contains(prefer)) {
            Option here = search(t, tr, prefer, optimistic, planned, prefer, full, onlyNeighbor);
            if (here != null) return here;
        }
        int tx = g.x(t), ty = g.y(t), tz = g.z(t);
        int nd = 0;
        Face chestPartner = chestPartner(t, tr);
        BlockRules mergeLook = chestPartner == null ? tr : tr.withRequiredYaw(null);
        Face[] dirs = new Face[6];
        int[] nbs = new int[6];
        double[][][] pts = new double[6][][];
        boolean[] sneaks = new boolean[6];
        boolean[] inside = new boolean[6]; // the hit points lie inside the neighbour's own cell (a block that is not a cube)
        BlockRules[] nrs = new BlockRules[6];
        for (Face d : Face.ALL) {
            if (!tr.acceptsClickNeighbor(d)) continue;
            int n = g.neighbor(t, d);
            if (n < 0 || onlyNeighbor >= 0 && n != onlyNeighbor) continue;
            BlockRules nr = !g.isAir(n) ? g.rulesOf(n) : (optimistic && planned != null ? planned[n] : null);
            if (nr == null || !AquaticPlacement.clickableFor(tr, nr)) continue;
            nr = AquaticPlacement.placementNeighbor(tr, nr);
            if (chestPartner != null && nr.interactive() && d != chestPartner) continue;
            // a cube: the cell face's points; anything else: points ON its real surfaces (ClickFaces), so the plan never promises a click
            // at a point in the air beside a brewing stand or on a chest's side that the ray reaches somewhere else
            double[][] p = Geometry.clickPoints(tx, ty, tz, d, tr.hitHalf(), nr, full);
            // A slab or a stair is only half a block high: its side faces cover only its own half. (Stage 4 self-test: the plan clicked the
            // upper half of the side of a BOTTOM slab, a point in the air, to place a top slab next to it; the live solver rightly found
            // no click. Which half is the neighbour's own is the same 'hitHalf' the mapper sets for slabs and stairs.) Rules that carry
            // their real surfaces (ClickFaces) already say exactly that.
            if (nr.faces() == null && d.dy == 0 && !nr.fullSolid() && nr.standableTop() > 0 && nr.hitHalf() != HitHalf.ANY) p = sideFaceOf(p, ty, nr.hitHalf());
            if (p.length == 0) continue;
            dirs[nd] = d;
            nbs[nd] = n;
            pts[nd] = p;
            inside[nd] = nr.faces() != null;
            nrs[nd] = nr;
            sneaks[nd] = nr.interactive();
            nd++;
        }
        if (nd == 0) return null;

        boolean virtual = !Double.isNaN(virtualFeet);
        int[] cands = onlyStand >= 0 ? (virtual || walk.valid(onlyStand) ? new int[]{onlyStand} : new int[0]) : candidateStands(tx, ty, tz, prefer);
        boolean oriented = orientationBound(tr) && chestPartner == null;
        for (int f : cands) {
            if (g.moveVetoed(t, f)) continue;
            double feet = virtual ? virtualFeet : walk.feet(f);
            boolean nativeTrapdoor = walk.lowPassages() && tr.redstone().kind() == Redstone.Kind.TRAPDOOR && !tr.traits().waterlogged();
            if (!nativeTrapdoor && !tr.passable() && bodyContains(f, feet, tx, ty, tz)) continue;
            // A block that needs a steep look (or a facing) can only be placed from where the view to its cell can be that steep at
            // all: a cheap box test first, so the 9 x 2 x 13 combinations are not tried from spots that can never work.
            if (oriented && !lookPossible(tr, f, feet, tx, ty, tz)) continue;
            double[][] poses = full ? poses(f, tx + 0.5, tz + 0.5) : CENTRE;
            for (int i = 0; i < nd; i++) {
                for (int e = 0; e < 2; e++) {
                    boolean sneak = e == 1;
                    if (!virtual && walk.requiresSneak(f) && !sneak) continue;
                    if (chestPartner != null && sneak && dirs[i] != chestPartner) continue;
                    if (!full && sneak != (sneaks[i] || !virtual && walk.requiresSneak(f))) continue;
                    if (full && sneaks[i] && !sneak) continue;   // against a chest etc. the player must sneak
                    double ey = feet + (sneak ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
                    for (double[] pose : poses) {
                        double ex = g.x(f) + pose[0], ez = g.z(f) + pose[1];
                        if (!virtual && walk.lowPassages() && !walk.poseClear(f, ex, ez, sneak)) continue;
                        if (nativeTrapdoor && !trapdoorFits(tr, tx, ty, tz, ex, feet, ez, sneak)) continue;
                        BlockRules look = dirs[i] == chestPartner && sneak ? mergeLook : tr;
                        Option o = tryPoints(f, ex, ey, ez, dirs[i], nbs[i], pts[i], sneak, look, inside[i], nrs[i]);
                        if (o != null && optionFilter.test(t, o)) return o;
                    }
                }
            }
        }
        return null;
    }

    private static final double[][] CENTRE = {{0.5, 0.5}};

    private static boolean trapdoorFits(BlockRules rules, int x, int y, int z, double px, double feet, double pz, boolean sneak) {
        Outline shape = rules.traits().fluidCollision() == null ? rules.traits().outline() : rules.traits().fluidCollision();
        if (shape == null) return false;
        double half = PlayerModel.WIDTH / 2 + PlayerModel.EYE_SLACK;
        double top = feet + (sneak ? PlayerModel.HEIGHT_SNEAK : PlayerModel.HEIGHT) + PlayerModel.EYE_SLACK;
        double[] boxes = shape.raw();
        for (int i = 0; i < boxes.length; i += 6)
            if (px + half > x + boxes[i] && px - half < x + boxes[i + 3]
                && pz + half > z + boxes[i + 2] && pz - half < z + boxes[i + 5]
                && top > y + boxes[i + 1] && feet < y + boxes[i + 4]) return false;
        return true;
    }

    Face chestPartner(int t, BlockRules rules) {
        ChestPlacement chest = rules.traits().chest();
        if (chest == null || chest.partner() == null) return null;
        int cell = g.neighbor(t, chest.partner());
        if (cell < 0) return null;
        BlockRules other = !g.isAir(cell) ? g.rulesOf(cell) : null;
        ChestPlacement partner = other == null ? null : other.traits().chest();
        return chest.matches(partner) && (partner.partner() == null || partner.partner() == chest.partner().opposite())
            ? chest.partner() : null;
    }

    BlockRules rulesAtClick(int target, BlockRules rules, int neighbor, boolean sneak) {
        Face partner = chestPartner(target, rules);
        if (partner == null || !sneak) return rules;
        return g.neighbor(target, partner) == neighbor ? rules.withRequiredYaw(null) : null;
    }

    /** The points on a side face that lie on the half-height block next to the target: bottom half or top half, clear of the middle. */
    private static double[][] sideFaceOf(double[][] pts, int ty, HitHalf half) {
        double[][] keep = new double[pts.length][];
        int n = 0;
        for (double[] p : pts) {
            double rel = p[1] - ty;
            if (half == HitHalf.TOP ? rel >= 0.55 : rel <= 0.45) keep[n++] = p;
        }
        return java.util.Arrays.copyOf(keep, n);
    }

    /**
     * Can any eye position inside stand f (x/z 0.3..0.7 in the cell, eye 1.27..1.62 above the feet) look at any point of the target
     * cell with the look direction / facing the block needs? Interval bounds on the view vector: if even the best case fails, every
     * single combination fails too (so skipping the stand changes no result).
     */
    private boolean lookPossible(BlockRules tr, int f, double feet, int tx, int ty, int tz) {
        double fx = g.x(f), fz = g.z(f);
        // view vector v = point - eye, per axis as [lo, hi]
        double xl = tx - (fx + PlayerModel.POSE_MAX), xh = tx + 1 - (fx + PlayerModel.POSE_MIN);
        double yl = ty - (feet + PlayerModel.EYE_STAND), yh = ty + 1 - (feet + PlayerModel.EYE_SNEAK);
        double zl = tz - (fz + PlayerModel.POSE_MAX), zh = tz + 1 - (fz + PlayerModel.POSE_MIN);
        Face w = tr.requiredLook();
        if (w != null) {
            double along = w.dx != 0 ? (w.dx > 0 ? xh : -xl) : w.dy != 0 ? (w.dy > 0 ? yh : -yl) : (w.dz > 0 ? zh : -zl);
            double o1 = w.dx != 0 ? minAbs(yl, yh) : minAbs(xl, xh);
            double o2 = w.dz != 0 ? minAbs(yl, yh) : minAbs(zl, zh);
            if (along <= o1 || along <= o2) return false;
        }
        Face yaw = tr.requiredYaw();
        if (yaw != null) {
            double along = yaw.dx != 0 ? (yaw.dx > 0 ? xh : -xl) : (yaw.dz > 0 ? zh : -zl);
            double other = yaw.dx != 0 ? minAbs(zl, zh) : minAbs(xl, xh);
            if (along <= other) return false;
        }
        return true;
    }

    /** Smallest |v| for v in [lo, hi]. */
    private static double minAbs(double lo, double hi) {
        return lo > 0 ? lo : hi < 0 ? -hi : 0;
    }

    /**
     * The 9 positions inside stand f: the middle first, then the others, pressed towards (tx, tz) first. Precomputed orders (no
     * sorting): this runs for every stand of every thorough search.
     */
    private double[][] poses(int f, double tx, double tz) {
        if (g.rulesOf(f).hollow()) return CENTRE; // a hopper's bowl: the body only fits in the middle (its rim would wall the player in)
        int ox = order(g.x(f) + 0.5, tx), oz = order(g.z(f) + 0.5, tz);
        return POSE_ORDERS[ox * 3 + oz];
    }

    /** 0: the target is on the low side of the stand centre, 1: level with it, 2: on the high side. */
    private static int order(double centre, double target) {
        return target < centre - 0.25 ? 0 : target > centre + 0.25 ? 2 : 1;
    }

    /** POSE_ORDERS[ox * 3 + oz]: the middle first, then all others, the ones closest to the target side first. */
    private static final double[][][] POSE_ORDERS = new double[9][][];

    static {
        double lo = PlayerModel.POSES[1], mid = PlayerModel.POSES[0], hi = PlayerModel.POSES[2];
        double[][] axis = {{lo, mid, hi}, {mid, lo, hi}, {hi, mid, lo}}; // preferred order per side: low side -> lo first, ...
        for (int ox = 0; ox < 3; ox++) {
            for (int oz = 0; oz < 3; oz++) {
                double[][] out = new double[9][];
                out[0] = new double[]{mid, mid};
                int n = 1;
                for (double a : axis[ox]) for (double b : axis[oz]) if (!(a == mid && b == mid)) out[n++] = new double[]{a, b};
                POSE_ORDERS[ox * 3 + oz] = out;
            }
        }
    }

    /** Jump on the floor directly below the target and place it under the feet (pillar style). */
    Option jumpOption(int t, BlockRules tr) {
        if (tr.standableTop() <= 0 || tr.hitHalf() == HitHalf.TOP) return null;
        if (!tr.allowedClickFaces().isEmpty() && !tr.allowedClickFaces().contains(Face.DOWN)) return null;
        if (tr.requiredLook() != null && tr.requiredLook() != Face.DOWN) return null;
        int f = g.neighbor(t, Face.DOWN);
        if (f < 0 || g.isAir(f) || !g.rulesOf(f).clickable() || g.rulesOf(f).interactive()) return null;
        return pillarOption(f, true, tr.requiredYaw());
    }

    /** Placing a block directly on top of floor cell f while jumping (pillar). Target cell is the cell above f. */
    public Option pillarOption(int f) {
        return pillarOption(f, true);
    }

    /** @param requireReach false when the caller knows the player is standing on f (a pillar he just built) */
    public Option pillarOption(int f, boolean requireReach) {
        return pillarOption(f, requireReach, null);
    }

    /** @param yaw the horizontal facing the placed block needs (aim a quarter block towards it, so the look direction has that facing), or null */
    public Option pillarOption(int f, boolean requireReach, Face yaw) {
        int t = g.neighbor(f, Face.UP);
        if (t < 0 || g.moveVetoed(t, f) || !g.isAir(t) || (requireReach && !reach.contains(f))) return null;
        // the feet must get above the new block's top during the jump (apex ~1.25): only from a full-height floor
        if (g.stand[f] < 0.999f) return null;
        if (g.rulesOf(f).interactive()) return null; // clicking a chest / hopper etc. needs sneaking, which a jump-place cannot do
        double feet = g.y(f) + g.stand[f] + PlayerModel.PILLAR_FEET_ABOVE_FLOOR;
        if (!walk.columnClear(f, feet, feet)) return null;
        double ex = g.x(f) + 0.5, ez = g.z(f) + 0.5, ey = feet + PlayerModel.EYE_STAND;
        double hx = ex + (yaw == null ? 0 : 0.25 * yaw.dx), hy = g.y(f) + 1.0, hz = ez + (yaw == null ? 0 : 0.25 * yaw.dz);
        if (Math.sqrt((ey - hy) * (ey - hy) + (ex - hx) * (ex - hx) + (ez - hz) * (ez - hz)) > reachEff) return null;
        return new Option(f, ex, ez, true, false, f, Face.DOWN, hx, hy, hz);
    }

    /** A legal way to break the block at cell x: a reachable stand with line of sight to one of its exposed faces. */
    public Option findBreak(int x, int prefer) {
        return findBreak(x, prefer, -1);
    }

    /** @param onlyStand only this stand (need not be reachable), or -1 for every reachable stand */
    public Option findBreak(int x, int prefer, int onlyStand) {
        Option o = searchBreak(x, prefer, onlyStand, false);
        return o != null ? o : searchBreak(x, prefer, onlyStand, true);
    }

    /** Cleanup must try a legal click here before giving up an upper work area.
     * Existence checks and terrain clearing keep their cheaper ordinary search. */
    Option findBreakHereFirst(int target, int current) {
        if (reach.contains(current)) {
            Option here = findBreak(target, current, current);
            if (here != null) return here;
        }
        return findBreak(target, current);
    }

    private Option searchBreak(int x, int prefer, int onlyStand, boolean full) {
        int tx = g.x(x), ty = g.y(x), tz = g.z(x);
        int[] cands = onlyStand >= 0 ? (walk.valid(onlyStand) ? new int[]{onlyStand} : new int[0]) : candidateStands(tx, ty, tz, prefer);
        // Face points depend on this target and pass, not the standing spot.
        // Keep visibility/reach checks live; only reuse the immutable geometry
        // across candidates (native JFR: ~1 GB in hitPointsFull arrays).
        double[][][] facePoints = new double[Face.ALL.length][][];
        for (int f : cands) {
            if (f == x) continue; // breaking the block under one's own feet is handled by the caller
            if (g.breakVetoed(x, f)) continue; // the executor could not make this click from here in the game (BreakVeto)
            double feet = walk.feet(f);
            double[][] poses = full ? poses(f, tx + 0.5, tz + 0.5) : CENTRE;
            for (Face d : Face.ALL) {
                int m = g.neighbor(x, d);
                if (m < 0 || !g.passable[m]) continue;
                double[][] pts = facePoints[d.ordinal()];
                if (pts == null) facePoints[d.ordinal()] = pts = full
                    ? Geometry.hitPointsFull(tx, ty, tz, d, HitHalf.ANY) : Geometry.hitPoints(tx, ty, tz, d, HitHalf.ANY);
                for (int e = 0; e < (full ? 2 : 1); e++) {
                    boolean sneak = e == 1;
                    if (walk.requiresSneak(f) && !sneak) continue;
                    double ey = feet + (sneak ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
                    for (double[] pose : poses) {
                        double ex = g.x(f) + pose[0], ez = g.z(f) + pose[1];
                        if (walk.lowPassages() && !walk.poseClear(f, ex, ez, sneak)) continue;
                        for (double[] p : pts) {
                            if (validBreakRay(x, d, ex, ey, ez, p)) return new Option(f, ex, ez, false, sneak, x, d, p[0], p[1], p[2]);
                        }
                    }
                }
            }
        }
        return null;
    }

    private boolean validBreakRay(int target, Face face, double ex, double ey, double ez, double[] hit) {
        double vx = ex - hit[0], vy = ey - hit[1], vz = ez - hit[2];
        return vx * face.dx + vy * face.dy + vz * face.dz > 1e-9
            && Math.sqrt(vx * vx + vy * vy + vz * vz) <= reachEff
            && Geometry.lineClear(g, ex, ey, ez, hit[0], hit[1], hit[2])
            // The same face must still be hit with a quarter degree of aim variation.
            && steady(ex, ey, ez, hit[0], hit[1], hit[2], null, -1, target, face, null, true);
    }

    // ------------------------------------------------------------------ internals

    private Option tryPoints(int f, double ex, double ey, double ez, Face d, int n, double[][] points, boolean sneak, BlockRules tr, boolean inside,
                             BlockRules nr) {
        Face od = d.opposite(); // normal of the clicked face points from the neighbour towards the target
        int exempt = inside ? n : -1; // the neighbour itself does not block a ray to a point inside it
        for (double[] p : points) {
            double vx = ex - p[0], vy = ey - p[1], vz = ez - p[2];
            if (vx * od.dx + vy * od.dy + vz * od.dz <= 1e-9) continue;
            if (Math.sqrt(vx * vx + vy * vy + vz * vz) > reachEff) continue;
            if (tr.requiredLook() != null && !Geometry.looksClearly(tr.requiredLook(), -vx, -vy, -vz)) continue;
            Face yaw = tr.yawForClick(od);
            if (yaw != null && !Geometry.facesClearly(yaw, -vx, -vz)) continue;
            if (!clear(ex, ey, ez, p[0], p[1], p[2], exempt)) continue;
            if (!steady(ex, ey, ez, p[0], p[1], p[2], tr, exempt, n, od, nr, true)) {
                nearMiss = true;
                continue;
            }
            return new Option(f, ex, ez, false, sneak, n, d, p[0], p[1], p[2]);
        }
        return null;
    }

    /**
     * The click holds for every eye within {@link PlayerModel#EYE_SLACK} of the planned one (the eight corners of that box): the same
     * hit point is still within reach and in clear view, and the look direction / facing the block needs still wins by the margin. Without this the plan
     * can rest on a line that grazes a block's edge, which the real player - never exactly on the planned point - cannot repeat.
     * (The look is checked at the corners too: moving the eye by 0.05 turns the line to a point 4 blocks away by about 0.7 degrees.)
     */
    boolean steady(double ex, double ey, double ez, double hx, double hy, double hz, BlockRules tr) {
        return steady(ex, ey, ez, hx, hy, hz, tr, -1);
    }

    /** {@link Geometry#lineClear} with the clicked neighbour cell (index, or -1 for none) exempt: the hit point may lie inside it. */
    boolean clear(double ex, double ey, double ez, double hx, double hy, double hz, int exempt) {
        return exempt < 0 ? Geometry.lineClear(g, ex, ey, ez, hx, hy, hz)
            : Geometry.lineClear(g, ex, ey, ez, hx, hy, hz, g.x(exempt), g.y(exempt), g.z(exempt));
    }

    /** @param exempt the clicked neighbour's cell index when the hit point lies inside it (see {@link #clear}), else -1 */
    boolean steady(double ex, double ey, double ez, double hx, double hy, double hz, BlockRules tr, int exempt) {
        return steady(ex, ey, ez, hx, hy, hz, tr, exempt, -1, null, null);
    }

    /**
     * Also: the click survives a quarter degree of aim jitter ({@link Geometry#rayStaysOnFace}) - the same test the executor's click
     * solver applies. {@code neighbour}, {@code side} (the clicked face) and {@code nr} (its rules) describe what is clicked; -1 / null skips
     * that part (breaking a block, where the whole block is the target).
     */
    boolean steady(double ex, double ey, double ez, double hx, double hy, double hz, BlockRules tr, int exempt, int neighbour, Face side, BlockRules nr) {
        return steady(ex, ey, ez, hx, hy, hz, tr, exempt, neighbour, side, nr, false);
    }

    /**
     * @param sideways also run the quarter-degree shake test from the four corners of the sideways eye slack, not only from the planned eye:
     *                 for a NEW click (the search), where the executor must later find the click from wherever within a few hundredths of
     *                 the spot the walker stops. Not for re-checking a click already accepted (a witness), which runs very often: 60 % more
     *                 planning time on the 50 000 block farm when it did.
     */
    boolean steady(double ex, double ey, double ez, double hx, double hy, double hz, BlockRules tr, int exempt, int neighbour, Face side, BlockRules nr,
                   boolean sideways) {
        double s = PlayerModel.EYE_SLACK;
        for (int i = 0; i < 8; i++) {
            double x = ex + ((i & 1) == 0 ? -s : s), y = ey + ((i & 2) == 0 ? -s : s), z = ez + ((i & 4) == 0 ? -s : s);
            double vx = hx - x, vy = hy - y, vz = hz - z; // from the eye to the hit point
            // a click at the very end of the reach is on a knife-edge too: 0.05 further away and the game refuses it (Stage 4 farm test:
            // taking scaffold down from a spot 4.24 blocks from it, with the real player 0.03 off the planned point)
            if (vx * vx + vy * vy + vz * vz > reachEff * reachEff) return false;
            if (!clear(x, y, z, hx, hy, hz, exempt)) return false;
            if (tr == null) continue;
            if (tr.requiredLook() != null && !Geometry.looksClearly(tr.requiredLook(), vx, vy, vz)) return false;
            Face yaw = tr.yawForClick(side);
            if (yaw != null && !Geometry.facesClearly(yaw, vx, vz)) return false;
        }
        if (neighbour >= 0 && side != null) {
            double[] bounds = faceBounds(neighbour, side, hx, hy, hz, nr);
            int exX = exempt >= 0 ? g.x(exempt) : Geometry.NO_CELL, exY = exempt >= 0 ? g.y(exempt) : 0, exZ = exempt >= 0 ? g.z(exempt) : 0;
            // from the planned eye AND from the four corners of the sideways slack: the walker stops within a few hundredths of the planned
            // spot, never exactly on it, and the shake test must hold wherever in that square he stands (the executor refuses a click whose
            // shaken ray hits something else; a plan click that held at the centre only was found once in 5000 by the agreement test)
            for (int i = 0; i < (sideways ? 5 : 1); i++) {
                double x = i == 0 ? ex : ex + ((i & 1) != 0 ? s : -s), z = i == 0 ? ez : ez + ((i & 2) != 0 ? s : -s);
                if (!Geometry.rayStaysOnFace(g, x, ey, z, hx, hy, hz, side, bounds, reachEff, exX, exY, exZ)) return false;
            }
        }
        return true;
    }

    /**
     * The face rectangle the hit point is on: the whole cell face of a cube, or the {@link ClickFaces} rectangle that holds the point.
     * {lo1, hi1, lo2, hi2} as {@link Geometry#rayStaysOnFace} wants them.
     */
    private double[] faceBounds(int n, Face side, double hx, double hy, double hz, BlockRules nr) {
        int nx = g.x(n), ny = g.y(n), nz = g.z(n);
        double base1 = side.dx != 0 ? ny : nx, base2 = side.dz != 0 ? ny : nz;
        if (nr != null && nr.faces() != null) {
            double[] r = nr.faces().rects(side);
            for (int i = 0; i < r.length; i += 5) {
                double depth = r[i];
                double plane = switch (side) {
                    case EAST -> nx + 1 - depth;
                    case WEST -> nx + depth;
                    case UP -> ny + 1 - depth;
                    case DOWN -> ny + depth;
                    case SOUTH -> nz + 1 - depth;
                    default -> nz + depth;
                };
                double along = side.dx != 0 ? hx : side.dy != 0 ? hy : hz;
                double u = (side.dx != 0 ? hy : hx) - base1, v = (side.dz != 0 ? hy : hz) - base2;
                if (Math.abs(along - plane) < 1e-6 && u >= r[i + 1] - 1e-6 && u <= r[i + 2] + 1e-6 && v >= r[i + 3] - 1e-6 && v <= r[i + 4] + 1e-6) {
                    return new double[]{base1 + r[i + 1], base1 + r[i + 2], base2 + r[i + 3], base2 + r[i + 4]};
                }
            }
        }
        return new double[]{base1, base1 + 1, base2, base2 + 1};
    }

    /** Is the target cell inside the player's body when standing on f? (Only matters for blocks that collide.) */
    private boolean bodyContains(int f, double feet, int tx, int ty, int tz) {
        if (g.x(f) != tx || g.z(f) != tz) return false;
        int yf = g.y(f);
        int top = (int) Math.floor(feet + PlayerModel.HEIGHT - PlayerModel.EPS);
        return ty > yf && ty <= top;
    }

    /**
     * Reachable stands near the target, nearest to {@code prefer} first (or to the target when prefer < 0).
     * Only stands that could possibly be within reach are scanned: horizontally the stand centre may be at most reach + 0.5 from
     * the target cell's centre (the click point lies on the cell's boundary), vertically the eye (1.27 sneaking .. 1.62 standing
     * above the feet) has to be within reach of the cell's height range.
     */
    int[] candidateStands(int tx, int ty, int tz, int prefer) {
        int r = (int) Math.floor(reachEff + 0.5);
        int px = prefer >= 0 ? g.x(prefer) : tx, py = prefer >= 0 ? g.y(prefer) : ty, pz = prefer >= 0 ? g.z(prefer) : tz;
        // The JFR stand-search profile found repeated key arrays among the
        // largest allocations. A Placer belongs to one planning thread; keep
        // its sorting scratch while returning independent candidate arrays.
        long[] keys = standKeys == null ? new long[64] : standKeys;
        int n = 0;
        int x0 = Math.max(g.minX, tx - r), x1 = Math.min(g.minX + g.sx - 1, tx + r);
        int z0 = Math.max(g.minZ, tz - r), z1 = Math.min(g.minZ + g.sz - 1, tz + r);
        int y0 = Math.max(g.minY, (int) Math.ceil(ty - reachEff - PlayerModel.EYE_STAND - 1.0));
        int y1 = Math.min(g.minY + g.sy - 1, (int) Math.floor(ty + 1 + reachEff - PlayerModel.EYE_SNEAK));
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                int base = g.idx(x0, y, z);
                for (int x = x0; x <= x1; x++, base++) {
                    if (reach.mark[base] != reach.stamp) continue;
                    if (n == keys.length) keys = Arrays.copyOf(keys, n * 2);
                    long d2 = (long) (x - px) * (x - px) + (long) (y - py) * (y - py) * 4L + (long) (z - pz) * (z - pz);
                    long cost = orderByTravel ? Math.round(1024 * travelCost(prefer, base)) : d2;
                    keys[n++] = (cost << 32) | base;
                }
            }
        }
        standKeys = keys;
        Arrays.sort(keys, 0, n);
        int[] out = new int[n];
        for (int i = 0; i < n; i++) out[i] = (int) (keys[i] & 0xFFFFFFFFL);
        return out;
    }
}
