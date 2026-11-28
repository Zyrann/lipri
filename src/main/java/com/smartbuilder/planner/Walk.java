package com.smartbuilder.planner;

/**
 * The movement graph. A node is a STAND: identified by its FLOOR cell (the block under the feet). Edges: walk, step up
 * (auto-step 0.6), jump up one block, drop down at most {@code maxDrop}. No flying, no parkour gaps.
 * Edges are computed on the fly from the grid, so they are always consistent with the current world.
 *
 * Simplification (documented in the stage report): stands are cell centres; edge standing/sneaking is not modelled.
 */
public final class Walk {
    private static final double EPS = PlayerModel.EPS;

    private final Grid g;
    private final int maxDrop;
    private boolean lowPassages = true;

    public boolean lowPassages() { return lowPassages; }

    public void setLowPassages(boolean enabled) {
        if (lowPassages == enabled) return;
        lowPassages = enabled;
        java.util.Arrays.fill(g.walkMask, -1);
    }
    /** worst case number of edges from one node. */
    public final int maxEdges;

    public Walk(Grid g, int maxDrop) {
        this.g = g;
        this.maxDrop = maxDrop;
        this.maxEdges = 4 * (maxDrop + 3) + 1; // every height in every direction, plus pillaring down
        this.slots = maxDrop + 3; // dyf = +1 .. -(maxDrop+1)
        if (4 * slots > 31) throw new IllegalArgumentException("maxDrop too large for the edge cache");
        this.offsets = new int[4 * slots];
        for (int d = 0; d < 4; d++) {
            Face f = Face.HORIZONTAL[d];
            for (int s = 0; s < slots; s++) offsets[d * slots + s] = f.dx + f.dz * g.stepZ + (1 - s) * g.stepY;
        }
        g.walkUp = maxDrop + 2;
        g.walkDown = 4;
    }

    Grid grid() {
        return g;
    }

    /** Feet height when standing on floor cell f. */
    public double feet(int f) {
        return g.y(f) + g.stand[f];
    }

    /**
     * Are the cells of the column above floor f, from feet height eLo to eHi + player height, free? The floor cell itself
     * is skipped (a slab may stick into the body's cell). Outside the box counts as blocked.
     */
    public boolean columnClear(int f, double eLo, double eHi) {
        return columnClearHeight(f, g.y(f), eLo, eHi, PlayerModel.HEIGHT, false);
    }

    /** {@link #columnClear} when the caller already knows the floor's y (the coordinate maths is the hot spot of the whole planner). */
    private boolean columnClearY(int f, int yf, double eLo, double eHi) {
        return columnClearHeight(f, yf, eLo, eHi, PlayerModel.HEIGHT, false)
            || lowPassages && columnClearHeight(f, yf, eLo, eHi, PlayerModel.HEIGHT_SNEAK, false);
    }

    private boolean columnClearHeight(int f, int yf, double eLo, double eHi, double height, boolean ignoreTemps) {
        int cyLo = (int) Math.floor(eLo + EPS);
        int cyHi = (int) Math.floor(eHi + height - EPS);
        for (int cy = cyLo; cy <= cyHi; cy++) {
            if (cy == yf) continue;
            if (cy < g.minY || cy >= g.minY + g.sy) return false;
            int c = f + (cy - yf) * g.stepY;
            if (!g.passable[c] && !(ignoreTemps && g.state[c] == Grid.TEMP && !g.noPillarDown.get(c))
                && !dryTrapdoorClear(c, eLo, eHi + height, .2, .8, .2, .8)) return false;
        }
        return true;
    }

    /** {@link #columnClearY} for a column whose temporary blocks count as air. */
    private boolean columnClearIgnoringTemps(int f, int yf, double eLo, double eHi) {
        return columnClearHeight(f, yf, eLo, eHi, PlayerModel.HEIGHT, true)
            || lowPassages && columnClearHeight(f, yf, eLo, eHi, PlayerModel.HEIGHT_SNEAK, true);
    }

    /** Native dry trapdoor collision, including its thin upright edge. */
    private boolean dryTrapdoorClear(int c, double lo, double hi, double x0, double x1, double z0, double z1) {
        BlockRules r = g.rulesOf(c);
        if (r.redstone().kind() != Redstone.Kind.TRAPDOOR || r.traits().waterlogged()
            || r.traits().fluid() != Fluid.NONE) return false;
        Outline shape = r.traits().fluidCollision() == null ? r.traits().outline() : r.traits().fluidCollision();
        if (shape == null) return false;
        double[] b = shape.raw();
        if (!lowPassages && (b.length != 6 || b[0] != 0 || b[2] != 0 || b[3] != 1 || b[5] != 1 || b[1] < .8125))
            return false;
        for (int i = 0; i < b.length; i += 6)
            if (x1 > b[i] + EPS && x0 < b[i + 3] - EPS && z1 > b[i + 2] + EPS && z0 < b[i + 5] - EPS
                && hi > g.y(c) + b[i + 1] + EPS && lo < g.y(c) + b[i + 4] - EPS) return false;
        return true;
    }

    private boolean trapdoorsOnEdgeClear(int u, int v, double lo, double hi, double height) {
        if (!lowPassages) return true;
        double x0 = Math.min(g.x(u), g.x(v)) + .2, x1 = Math.max(g.x(u), g.x(v)) + .8;
        double z0 = Math.min(g.z(u), g.z(v)) + .2, z1 = Math.max(g.z(u), g.z(v)) + .8;
        boolean drop = feet(v) < feet(u) - PlayerModel.STEP - EPS;
        for (int side = 0; side < 2; side++) {
            int floor = side == 0 ? u : v;
            // Yarn Entity.adjustMovementForCollisions: the departure floor
            // supports the body until it leaves that column. Only the landing
            // column contains the lower part of the fall. Slime's upper exit
            // has dry plates below its glass departure floor, not in that body.
            double bottom = drop && side == 0 ? Math.max(lo, feet(u)) : lo;
            for (int y = (int) Math.floor(bottom + EPS); y <= (int) Math.floor(hi + height - EPS); y++) {
                if (y == g.y(floor) || y < g.minY || y >= g.minY + g.sy) continue;
                int c = floor + (y - g.y(floor)) * g.stepY;
                if (g.rulesOf(c).redstone().kind() != Redstone.Kind.TRAPDOOR) continue;
                if (!dryTrapdoorClear(c, bottom, hi + height, x0 - g.x(c), x1 - g.x(c), z0 - g.z(c), z1 - g.z(c))) return false;
            }
        }
        return true;
    }

    public boolean poseClear(int floor, double px, double pz, boolean sneak) {
        double feet = feet(floor), height = sneak ? PlayerModel.HEIGHT_SNEAK : PlayerModel.HEIGHT;
        for (int y = (int) Math.floor(feet + EPS); y <= (int) Math.floor(feet + height - EPS); y++) {
            if (y == g.y(floor)) continue;
            if (!g.in(g.x(floor), y, g.z(floor))) return false;
            int c = floor + (y - g.y(floor)) * g.stepY;
            if (descend && g.stateOf(c) == Grid.TEMP && !g.noPillarDown.get(c)) continue;
            if (!g.passable[c] && !dryTrapdoorClear(c, feet, feet + height,
                px - g.x(c) - .3, px - g.x(c) + .3, pz - g.z(c) - .3, pz - g.z(c) + .3)) return false;
        }
        return true;
    }

    /** The graph can use a low dry passage only while the native body crouches. */
    public boolean requiresSneak(int f) {
        if (!lowPassages) return false;
        double e = feet(f);
        return !columnClearHeight(f, g.y(f), e, e, PlayerModel.HEIGHT, descend);
    }

    public boolean sneakBetween(int from, int to) {
        double lo = Math.min(feet(from), feet(to)), hi = Math.max(feet(from), feet(to));
        if (hi - lo <= PlayerModel.STEP + EPS) lo = hi;
        if (feet(to) < feet(from) - PlayerModel.STEP - EPS)
            return requiresSneak(from) || !columnClearHeight(to, g.y(to), lo, hi, PlayerModel.HEIGHT, false);
        return !columnClearHeight(from, g.y(from), lo, hi, PlayerModel.HEIGHT, descend)
            || !columnClearHeight(to, g.y(to), lo, hi, PlayerModel.HEIGHT, false);
    }

    /** Can a player stand on floor cell f? */
    public boolean valid(int f) {
        if (f < 0 || g.stand[f] <= 0f || g.nearLava(f)) return false;
        int yf = g.y(f);
        double e = yf + g.stand[f];
        return columnClearY(f, yf, e, e);
    }

    /** Fills out[] with the floor cells reachable from stand u in one move; returns how many. */
    public int neighbors(int u, int[] out) {
        int m = g.walkMask[u];
        if (m < 0) {
            m = computeMask(u);
            g.walkMask[u] = m;
        }
        boolean temps = descend && g.tempCells > 0;
        // A stand whose head room is blocked only by temporary blocks in its own column can only have been reached by pillaring
        // down that column (breaking them): it moves like in the world without them.
        if (temps && headBlockedByOwnTemps(u)) m = computeMask(u, true);
        int n = 0;
        while (m != 0) {
            out[n++] = u + offsets[Integer.numberOfTrailingZeros(m)];
            m &= m - 1;
        }
        // Pillar down: standing on a temporary block, break it (looking straight down) and land on the block below it.
        if (temps && g.state[u] == Grid.TEMP && !g.noPillarDown.get(u)) {
            int below = u - g.stepY;
            if (g.y(u) > g.minY && g.stand[below] >= 0.999f) out[n++] = below;
        }
        return n;
    }

    /**
     * Walking only, or walking plus pillaring down temporary blocks (the default). The non-destructive graph tells where the
     * player can go without breaking anything; the full graph tells where he can get at all (the planner's invariant).
     */
    boolean descend = true;

    /** Stage 4: the walker's own graph is walking only (no pillaring down): call with false. */
    public void setDescend(boolean v) {
        descend = v;
    }

    /** Is stand u's head room blocked, and only by temporary blocks directly above it? */
    private boolean headBlockedByOwnTemps(int u) {
        if (g.stand[u] <= 0f) return false;
        int yf = g.y(u);
        double e = yf + g.stand[u];
        int cyLo = (int) Math.floor(e + EPS), cyHi = (int) Math.floor(e + PlayerModel.HEIGHT - EPS);
        boolean temp = false;
        for (int cy = cyLo; cy <= cyHi; cy++) {
            if (cy == yf) continue;
            if (cy < g.minY || cy >= g.minY + g.sy) return false;
            int c = u + (cy - yf) * g.stepY;
            if (g.passable[c]) continue;
            if (g.state[c] != Grid.TEMP || g.noPillarDown.get(c)) return false;
            temp = true;
        }
        return temp;
    }

    /**
     * The edges of stand u as a bit mask: bit (d * slots + (1 - dyf)) = "the stand in horizontal direction d, dyf cells
     * higher, can be walked / jumped / dropped to". Same order as the plain loops, so results are identical to computing them directly.
     */
    private int computeMask(int u) {
        return computeMask(u, false);
    }

    /** @param ignoreOwnTemps treat temporary blocks in u's own column as gone (the player broke them to get down to u) */
    private int computeMask(int u, boolean ignoreOwnTemps) {
        if (g.nearLava(u)) return 0;
        int mask = 0;
        int uy = g.y(u);
        int rest = u - (uy - g.minY) * g.stepY;
        int uz = rest / g.sx + g.minZ, ux = rest % g.sx + g.minX;
        double e1 = uy + g.stand[u];
        boolean uBowl = g.rulesOf(u).hollow();
        for (int d = 0; d < 4; d++) {
            Face f = Face.HORIZONTAL[d];
            int vx = ux + f.dx, vz = uz + f.dz;
            if (vx < g.minX || vx >= g.minX + g.sx || vz < g.minZ || vz >= g.minZ + g.sz) continue;
            int base = u + f.dx + f.dz * g.stepZ;
            for (int dyf = 1; dyf >= -maxDrop - 1; dyf--) {
                int vy = uy + dyf;
                if (vy < g.minY || vy >= g.minY + g.sy) continue;
                int v = base + dyf * g.stepY;
                if (g.stand[v] <= 0f || g.nearLava(v)) continue;
                double e2 = vy + g.stand[v];
                double diff = e2 - e1;
                if (diff > PlayerModel.JUMP + EPS) continue;
                // BOWLS (a composter, a hopper, a cauldron: the surface lies below a rim of full height, Traits.hollow): the body is inside the rim, so a bowl can only be
                // left sideways onto a surface at the rim's height or above (a jump up over the rim), can only be entered from the rim's height or above (a drop in), and two
                // bowls side by side are no walkway: the 0.25 wide wall between them is no place to cross (Bone Bottem's composters, found in the game 2026-10-03)
                boolean vBowl = g.rulesOf(v).hollow();
                if (uBowl && (vBowl || e2 < uy + 1.0 - EPS)) continue;
                if (vBowl && e1 < vy + 1.0 - EPS) continue;
                if (diff < -maxDrop - EPS) continue;
                // Crouching clips ledge departures and a low ceiling cannot
                // certify a normal jump arc. New low passages are level/steps.
                if (lowPassages && Math.abs(diff) > PlayerModel.STEP + EPS && sneakBetween(u, v)) continue;
                if (!columnClearY(v, vy, e2, e2)) continue; // v must be a valid stand (its own column free at standing height)
                double lo = Math.min(e1, e2), hi = Math.max(e1, e2);
                // Yarn Entity.adjustMovementForCollisions raises the body to
                // a collected step height before resolving horizontal motion.
                // Sweeping its lower foot height through the other column
                // incorrectly collides with the support below a thin floor
                // (notably the soul-sand / trapdoor elevator entrance).
                if (Math.abs(diff) <= PlayerModel.STEP + EPS) lo = hi;
                boolean ok;
                if (diff < -PlayerModel.STEP - EPS) {
                    ok = columnClearY(v, vy, lo, hi); // drop: only the landing column matters
                } else {
                    ok = (ignoreOwnTemps ? columnClearIgnoringTemps(u, uy, lo, hi) : columnClearY(u, uy, lo, hi)) && columnClearY(v, vy, lo, hi);
                }
                if (ok && trapdoorsOnEdgeClear(u, v, diff < -PlayerModel.STEP - EPS ? lo : hi, hi,
                    sneakBetween(u, v) ? PlayerModel.HEIGHT_SNEAK : PlayerModel.HEIGHT))
                    mask |= 1 << (d * slots + (1 - dyf));
            }
        }
        return mask;
    }

    private final int slots;
    private final int[] offsets;

    /**
     * Breadth-first search over stands from {@code start}. Visited nodes get {@code mark[node] = stamp}.
     * @return number of nodes reached (0 if start is not a valid stand)
     */
    public int reach(int start, int[] mark, int stamp, int[] queue) {
        if (!valid(start)) return 0;
        int head = 0, tail = 0;
        queue[tail++] = start;
        mark[start] = stamp;
        int[] nb = new int[maxEdges];
        while (head < tail) {
            int u = queue[head++];
            int k = neighbors(u, nb);
            for (int i = 0; i < k; i++) {
                int v = nb[i];
                if (mark[v] != stamp) {
                    mark[v] = stamp;
                    queue[tail++] = v;
                }
            }
        }
        return tail;
    }

    // ---- round trips: stands the player can get to AND come back from

    private int[] rtMark, rtPos, rtQueue = new int[0], rtStart = new int[0], rtRevStart = new int[0], rtFill = new int[0];
    private int[] rtEdges = new int[0], rtRev = new int[0], rtSeeds = new int[0], rtExit = new int[0];
    private int rtStamp;
    /** For each move bit: the bit of the same move backwards, or -1 (a drop of more than one block has no way back). */
    private int[] backBit;

    /**
     * The stands the player can walk to from {@code start} AND walk back to {@code home} from (walking, dropping and pillaring
     * down like {@link #reach}). A stand he could only get to by a one-way move (dropping into a walled room, onto a roof he
     * cannot get down from) is left out: standing there would strand him. Visited nodes get {@code mark[node] = stamp}.
     * Without a home ({@code home < 0}) this is {@link #reach}. Box limits as in {@link #reachIn} (pass the whole grid for none).
     *
     * <p>Fast in the usual case: first the TWO-WAY part is searched - stands linked to start by moves that can also be made
     * backwards (walking, stepping, jumping up one block, dropping one block). Every stand of it can get back to start, so it is
     * safe as soon as start can get home. Only the few stands reached through a one-way move (a drop of 2 or 3 blocks, pillaring
     * down, a move whose way back is blocked) get the full treatment: their moves are recorded and searched backwards.
     *
     * @return number of stands found (0 if home cannot be reached at all)
     */
    public int reachHome(int start, int home, int[] mark, int stamp, int[] queue, int x0, int x1, int y0, int y1, int z0, int z1) {
        if (!valid(start)) return 0;
        if (rtMark == null) {
            rtMark = new int[g.size];
            rtPos = new int[g.size];
            backBit = new int[4 * slots];
            for (int i = 0; i < backBit.length; i++) {
                int d = i / slots, sl = i % slots, dyf = 1 - sl;
                Face f = Face.HORIZONTAL[d];
                int od = -1;
                for (int j = 0; j < 4; j++) if (Face.HORIZONTAL[j].dx == -f.dx && Face.HORIZONTAL[j].dz == -f.dz) od = j;
                int back = 1 + dyf; // slot of the move -dyf
                backBit[i] = back >= 0 && back < slots ? od * slots + back : -1;
            }
        }
        int s = ++rtStamp;
        // the whole grid as the box (the usual case): no coordinate maths per move
        boolean boxed = x0 > g.minX || y0 > g.minY || z0 > g.minZ || x1 < g.minX + g.sx - 1 || y1 < g.minY + g.sy - 1 || z1 < g.minZ + g.sz - 1;
        // 1. the two-way part, straight into the result
        int head = 0, tail = 0, seeds = 0;
        queue[tail++] = start;
        mark[start] = stamp;
        boolean temps = descend && g.tempCells > 0;
        while (head < tail) {
            int u = queue[head++];
            int m = effectiveMask(u, temps);
            while (m != 0) {
                int bit = Integer.numberOfTrailingZeros(m);
                m &= m - 1;
                int v = u + offsets[bit];
                if (mark[v] == stamp) continue;
                if (boxed && !inBox(v, x0, x1, y0, y1, z0, z1)) continue;
                int bb = backBit[bit];
                if (bb >= 0 && ((effectiveMask(v, temps) >> bb) & 1) != 0) {
                    mark[v] = stamp;
                    queue[tail++] = v;
                } else {
                    rtSeeds = grow(rtSeeds, seeds + 1);
                    rtSeeds[seeds++] = v;
                }
            }
            if (temps && g.state[u] == Grid.TEMP) { // pillaring down: one way
                int below = u - g.stepY;
                if (g.y(u) > g.minY && g.stand[below] >= 0.999f && mark[below] != stamp && (!boxed || inBox(below, x0, x1, y0, y1, z0, z1))) {
                    rtSeeds = grow(rtSeeds, seeds + 1);
                    rtSeeds[seeds++] = below;
                }
            }
        }
        int twoWay = tail;
        // 2. the rest of the forward set: only reachable through one-way moves. Their moves are recorded (as visit-order indexes).
        int n = 0, e = 0;
        for (int i = 0; i < seeds; i++) {
            int v = rtSeeds[i];
            if (mark[v] == stamp || rtMark[v] == s) continue;
            rtMark[v] = s;
            rtQueue = grow(rtQueue, n + 1);
            rtPos[v] = n;
            rtQueue[n++] = v;
        }
        int[] nb = new int[maxEdges];
        int h = 0;
        while (h < n) {
            int u = rtQueue[h];
            rtStart = grow(rtStart, h + 2);
            rtExit = grow(rtExit, h + 1);
            rtExit[h] = 0;
            rtStart[h] = e;
            int k = neighbors(u, nb);
            rtEdges = grow(rtEdges, e + k);
            for (int i = 0; i < k; i++) {
                int v = nb[i];
                if (mark[v] == stamp) { // back into the two-way part: u can get back
                    rtExit[h] = 1;
                    continue;
                }
                if (rtMark[v] != s) {
                    if (boxed && !inBox(v, x0, x1, y0, y1, z0, z1)) continue;
                    rtMark[v] = s;
                    rtQueue = grow(rtQueue, n + 1);
                    rtPos[v] = n;
                    rtQueue[n++] = v;
                }
                rtEdges[e++] = rtPos[v];
            }
            h++;
        }
        rtStart = grow(rtStart, n + 1);
        rtStart[n] = e;
        if (home < 0) { // no condition: the whole forward set
            for (int i = 0; i < n; i++) {
                mark[rtQueue[i]] = stamp;
                queue[tail++] = rtQueue[i];
            }
            return tail;
        }
        boolean homeInTwoWay = mark[home] == stamp;
        if (!homeInTwoWay && rtMark[home] != s) { // he could never get back: nothing counts
            for (int i = 0; i < tail; i++) mark[queue[i]] = 0; // stamps start at 1, so 0 never looks valid
            return 0;
        }
        if (n == 0) return twoWay;
        // 3. backwards from the stands that can get back (a move into the two-way part, or home itself)
        rtRevStart = grow(rtRevStart, n + 1);
        rtFill = grow(rtFill, n + 1);
        java.util.Arrays.fill(rtRevStart, 0, n + 1, 0);
        for (int j = 0; j < e; j++) rtRevStart[rtEdges[j] + 1]++;
        for (int i = 0; i < n; i++) rtRevStart[i + 1] += rtRevStart[i];
        System.arraycopy(rtRevStart, 0, rtFill, 0, n + 1);
        rtRev = grow(rtRev, e);
        for (int ui = 0; ui < n; ui++) {
            for (int j = rtStart[ui]; j < rtStart[ui + 1]; j++) rtRev[rtFill[rtEdges[j]]++] = ui;
        }
        int first = tail;
        for (int i = 0; i < n; i++) {
            int u = rtQueue[i];
            if (rtExit[i] != 0 || u == home) {
                mark[u] = stamp;
                queue[tail++] = u;
            }
        }
        for (int q = first; q < tail; q++) {
            int vi = rtPos[queue[q]];
            for (int j = rtRevStart[vi]; j < rtRevStart[vi + 1]; j++) {
                int u = rtQueue[rtRev[j]];
                if (mark[u] != stamp) {
                    mark[u] = stamp;
                    queue[tail++] = u;
                }
            }
        }
        return tail;
    }

    private boolean inBox(int v, int x0, int x1, int y0, int y1, int z0, int z1) {
        int vx = g.x(v), vy = g.y(v), vz = g.z(v);
        return vx >= x0 && vx <= x1 && vy >= y0 && vy <= y1 && vz >= z0 && vz <= z1;
    }

    /** The move bits of stand u exactly as {@link #neighbors} uses them (pillaring down not included). */
    private int effectiveMask(int u, boolean temps) {
        int m = g.walkMask[u];
        if (m < 0) {
            m = computeMask(u);
            g.walkMask[u] = m;
        }
        if (temps && headBlockedByOwnTemps(u)) m = computeMask(u, true);
        return m;
    }

    private static int[] grow(int[] a, int need) {
        return a.length >= need ? a : java.util.Arrays.copyOf(a, Math.max(need, a.length * 2 + 16));
    }

    /** Like {@link #reach} but stands outside the box [x0..x1, y0..y1, z0..z1] are never entered (a cheap approximation for "near a target"). */
    public int reachIn(int start, int[] mark, int stamp, int[] queue, int x0, int x1, int y0, int y1, int z0, int z1) {
        if (!valid(start)) return 0;
        int head = 0, tail = 0;
        queue[tail++] = start;
        mark[start] = stamp;
        int[] nb = new int[maxEdges];
        while (head < tail) {
            int u = queue[head++];
            int k = neighbors(u, nb);
            for (int i = 0; i < k; i++) {
                int v = nb[i];
                if (mark[v] == stamp) continue;
                int vx = g.x(v), vy = g.y(v), vz = g.z(v);
                if (vx < x0 || vx > x1 || vy < y0 || vy > y1 || vz < z0 || vz > z1) continue;
                mark[v] = stamp;
                queue[tail++] = v;
            }
        }
        return tail;
    }

    /**
     * Can the player walk from {@code start} to {@code goal}? A breadth-first search that gives up after {@code maxNodes} stands
     * (then the answer is "don't know", reported as false). Used to skip a full reachability recompute when the player only
     * moved to a stand he can also come back from.
     */
    public boolean canWalk(int start, int goal, int[] mark, int stamp, int[] queue, int maxNodes) {
        if (start == goal) return true;
        if (!valid(start)) return false;
        int head = 0, tail = 0;
        queue[tail++] = start;
        mark[start] = stamp;
        int[] nb = new int[maxEdges];
        while (head < tail && tail < maxNodes) {
            int u = queue[head++];
            int k = neighbors(u, nb);
            for (int i = 0; i < k; i++) {
                int v = nb[i];
                if (mark[v] == stamp) continue;
                if (v == goal) return true;
                mark[v] = stamp;
                queue[tail++] = v;
            }
        }
        return false;
    }

    /**
     * Shortest route (fewest moves) from stand {@code from} to stand {@code to}: the stands visited, {@code from} first, or null if
     * there is none. Same moves as {@link #reach} (including pillaring down unless {@link #descend} is off).
     */
    public int[] path(int from, int to, int[] parent, int[] mark, int stamp, int[] queue) {
        if (!valid(from)) return null;
        int head = 0, tail = 0;
        queue[tail++] = from;
        mark[from] = stamp;
        parent[from] = -1;
        int[] nb = new int[maxEdges];
        while (head < tail) {
            int u = queue[head++];
            if (u == to) {
                int len = 0;
                for (int c = u; c >= 0; c = parent[c]) len++;
                int[] out = new int[len];
                for (int c = u, i = len - 1; c >= 0; c = parent[c], i--) out[i] = c;
                return out;
            }
            int k = neighbors(u, nb);
            for (int i = 0; i < k; i++) {
                int v = nb[i];
                if (mark[v] == stamp) continue;
                mark[v] = stamp;
                parent[v] = u;
                queue[tail++] = v;
            }
        }
        return null;
    }
}
