package com.smartbuilder.planner;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The simulated world: a dense box of cells (state id + interned {@link BlockRules}), with an undo journal so the planner
 * can try a placement, look at the consequences and roll it back.
 *
 * WHY dense arrays: the planner asks millions of "is this cell passable / standable" questions; array lookups are
 * an order of magnitude faster than maps. Cells outside the box are treated as solid unknown space (not walkable, not see-through).
 */
public final class Grid {
    public final int minX, minY, minZ, sx, sy, sz;
    /** index step for +1 in x, z and y. */
    public final int stepZ, stepY;
    public final int size;

    final int[] state;
    final short[] ruleIdx;
    /** per cell: player/LOS can pass through. */
    final boolean[] passable;
    /** per cell: standable surface height (0 = not standable). */
    final float[] stand;
    /**
     * per cell: what the crosshair ray meets in it - {@link #LOS_FREE}, {@link #LOS_FULL} (a whole cube) or {@link #LOS_PARTIAL} (part of the
     * cell: the boxes of the rules' outline are tested exactly, see {@link Geometry#lineClear}). Kept apart from {@code passable} on purpose: the
     * body and the ray see different shapes (a torch, bamboo, a button: the player walks through them, the ray hits them; a slab or a fence: the
     * player collides with them, the ray can pass above or beside them).
     */
    final byte[] los;
    public static final byte LOS_FREE = 0, LOS_FULL = 1, LOS_PARTIAL = 2;

    private final List<BlockRules> rules = new ArrayList<>();
    private final Map<BlockRules, Short> ruleIds = new HashMap<>();

    /** (target cell, stand cell) pairs the planner may not use to break the target ({@link BreakVeto}); null = none. */
    private java.util.Set<Long> breakVetoes;
    private java.util.Set<Long> moveVetoes;

    void vetoMove(int target, int stand) {
        if (moveVetoes == null) moveVetoes = new java.util.HashSet<>();
        moveVetoes.add((long) target * size + stand);
    }

    boolean moveVetoed(int target, int stand) {
        return moveVetoes != null && moveVetoes.contains((long) target * size + stand);
    }

    public void vetoBreak(int target, int stand) {
        if (breakVetoes == null) breakVetoes = new java.util.HashSet<>();
        breakVetoes.add((long) target * size + stand);
    }

    public boolean breakVetoed(int target, int stand) {
        return moveVetoed(target, stand) || breakVetoes != null && breakVetoes.contains((long) target * size + stand);
    }

    // undo journal: triples (index, oldState, oldRuleIdx)
    private int[] journal = new int[3 * 1024];
    private int journalLen;
    /** Every applied change, including undo: journal depth alone cannot identify two different lookahead branches. */
    private long revision;
    private long fluidRevision;

    long revision() {
        return revision;
    }

    /** Current-flow checks treat temporary scaffold as air, including during lookahead. */
    long fluidRevision() {
        return fluidRevision;
    }

    public Grid(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.sx = maxX - minX + 1;
        this.sy = maxY - minY + 1;
        this.sz = maxZ - minZ + 1;
        this.stepZ = sx;
        this.stepY = sx * sz;
        this.size = sx * sy * sz;
        this.state = new int[size];
        this.ruleIdx = new short[size];
        this.passable = new boolean[size];
        this.stand = new float[size];
        this.los = new byte[size];
        this.walkMask = new int[size];
        java.util.Arrays.fill(walkMask, -1);
        ruleId(BlockRules.AIR); // index 0 = air
        java.util.Arrays.fill(passable, true);
    }

    // ------------------------------------------------------------------ indexing

    public boolean in(int x, int y, int z) {
        return x >= minX && x < minX + sx && y >= minY && y < minY + sy && z >= minZ && z < minZ + sz;
    }

    public int idx(int x, int y, int z) {
        return ((y - minY) * sz + (z - minZ)) * sx + (x - minX);
    }

    public int idx(Pos p) {
        return idx(p.x(), p.y(), p.z());
    }

    public int x(int i) {
        return i % sx + minX;
    }

    public int z(int i) {
        return (i / sx) % sz + minZ;
    }

    public int y(int i) {
        return i / stepY + minY;
    }

    public Pos pos(int i) {
        return new Pos(x(i), y(i), z(i));
    }

    /** Cell index of the neighbour in direction f, or -1 if it is outside the box. */
    public int neighbor(int i, Face f) {
        int x = x(i) + f.dx, y = y(i) + f.dy, z = z(i) + f.dz;
        return in(x, y, z) ? idx(x, y, z) : -1;
    }

    // ------------------------------------------------------------------ rules

    private final java.util.IdentityHashMap<BlockRules, Short> identityIds = new java.util.IdentityHashMap<>();

    /** Per rule id: how the crosshair ray meets a cell holding it (see {@link #los}). */
    private byte[] losOfRule = new byte[16];

    public short ruleId(BlockRules r) {
        Short id = identityIds.get(r); // fast path: the same instance again and again (equal-but-different instances fall through)
        if (id != null) return id;
        id = ruleIds.get(r);
        if (id == null) {
            id = (short) rules.size();
            rules.add(r);
            ruleIds.put(r, id);
            if (id >= losOfRule.length) losOfRule = java.util.Arrays.copyOf(losOfRule, losOfRule.length * 2);
            losOfRule[id] = losClass(r);
        }
        identityIds.put(r, id);
        return id;
    }

    /** The ray class of a rule: free, a full cube, or part of the cell. */
    static byte losClass(BlockRules r) {
        Outline o = r.lineOfSightShape();
        return o.isEmpty() ? LOS_FREE : o.isFullCube() ? LOS_FULL : LOS_PARTIAL;
    }

    /** The outline boxes (six numbers each) of a cell whose ray class is {@link #LOS_PARTIAL}. */
    double[] partialBoxes(int i) {
        return rules.get(ruleIdx[i]).lineOfSightShape().raw();
    }

    public BlockRules rulesOf(int i) {
        return rules.get(ruleIdx[i]);
    }

    public int stateOf(int i) {
        return state[i];
    }

    public boolean isAir(int i) {
        return ruleIdx[i] == 0 || state[i] == FLOW;
    }

    public boolean isPassable(int i) {
        return passable[i];
    }

    public float standTop(int i) {
        return stand[i];
    }

    /** True if the cell blocks at least part of the crosshair ray (any solid or partial outline, or outside the box). Exact tests: {@link Geometry#lineClear}. */
    public boolean blocked(int x, int y, int z) {
        return !in(x, y, z) || los[idx(x, y, z)] != LOS_FREE;
    }

    /** A present block that can be clicked to place against. */
    public boolean clickable(int i) {
        return ruleIdx[i] != 0 && rules.get(ruleIdx[i]).clickable();
    }

    // ------------------------------------------------------------------ changes (journaled)

    /** Sets a cell WITHOUT journaling (initial fill). */
    public void fill(int i, int stateId, BlockRules r) {
        apply(i, stateId, ruleId(r));
    }

    /** Sets a cell and records the old value so {@link #rollback} can restore it. */
    public void set(int i, int stateId, BlockRules r) {
        if (journalLen + 3 > journal.length) journal = java.util.Arrays.copyOf(journal, journal.length * 2);
        journal[journalLen++] = i;
        journal[journalLen++] = state[i];
        journal[journalLen++] = ruleIdx[i];
        apply(i, stateId, ruleId(r));
    }

    public void clear(int i) {
        set(i, 0, BlockRules.AIR);
    }

    /** State id of a temporary (scaffold / helper) block. */
    public static final int TEMP = -1;
    /** Generated flow occupies walking space but can be replaced by a native placement. */
    public static final int FLOW = -3;
    public static final int DRY = -4;
    /** How many temporary blocks are in the world right now (kept up to date by every change, including rollbacks). */
    int tempCells;
    /** Where they are (kept up to date together with {@link #tempCells}). */
    final java.util.LinkedHashSet<Integer> tempSet = new java.util.LinkedHashSet<>();
    /** A macro's finished stair treads cannot be mined as its next helper pillar's descent route. */
    final java.util.BitSet noPillarDown = new java.util.BitSet();

    private void apply(int i, int stateId, short rid) {
        revision++;
        boolean waterChanged = rules.get(ruleIdx[i]).traits().waterlogged() != rules.get(rid).traits().waterlogged();
        int oldFluidRule = state[i] == TEMP ? 0 : ruleIdx[i];
        int newFluidRule = stateId == TEMP ? 0 : rid;
        if (oldFluidRule != newFluidRule) fluidRevision++;
        boolean wasLava = rules.get(ruleIdx[i]).traits().fluid() == Fluid.LAVA;
        boolean nowLava = rules.get(rid).traits().fluid() == Fluid.LAVA;
        if (wasLava != nowLava) lavaMargin(i, nowLava ? 1 : -1);
        if (state[i] == TEMP) {
            tempCells--;
            tempSet.remove(i);
        }
        if (stateId == TEMP) {
            tempCells++;
            tempSet.add(i);
        }
        state[i] = stateId;
        ruleIdx[i] = rid;
        los[i] = losOfRule[rid];
        BlockRules r = rules.get(rid);
        boolean p = r.passable();
        float s = (float) r.standableTop();
        if (p != passable[i] || s != stand[i] || waterChanged) {
            passable[i] = p;
            stand[i] = s;
            invalidateWalk(i);
        }
    }

    /**
     * Cached movement edges per stand (a bit mask, see {@link Walk}); -1 = not computed. WHY: the reachability search asks for the
     * edges of the same stands thousands of times between two changes of the world, and computing them is the planner's hot spot.
     */
    final int[] walkMask;
    private int[] lavaNear;

    boolean nearLava(int stand) { return lavaNear != null && lavaNear[stand] > 0; }

    private void lavaMargin(int cell, int delta) {
        if (lavaNear == null) lavaNear = new int[size];
        int x = x(cell), y = y(cell), z = z(cell);
        for (int dy = -4; dy <= 2; dy++) for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) {
            int xx = x + dx, yy = y + dy, zz = z + dz;
            if (in(xx, yy, zz)) lavaNear[idx(xx, yy, zz)] += delta;
        }
        // A lava change affects both ends of movement edges around this margin.
        // Lava is rare; invalidating once is safer than leaving stale route edges.
        java.util.Arrays.fill(walkMask, -1);
    }
    /** how far above / below a changed cell the stands whose edges could be affected can lie (set by {@link Walk}). */
    int walkUp = 5, walkDown = 4;

    private void invalidateWalk(int i) {
        int y = y(i), x = x(i), z = z(i);
        int y0 = Math.max(minY, y - walkDown), y1 = Math.min(minY + sy - 1, y + walkUp);
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx != 0 && dz != 0) continue; // only the cell's own column and the four next to it read this cell
                int xx = x + dx, zz = z + dz;
                if (xx < minX || xx >= minX + sx || zz < minZ || zz >= minZ + sz) continue;
                int base = idx(xx, y0, zz);
                for (int yy = y0; yy <= y1; yy++, base += stepY) walkMask[base] = -1;
            }
        }
    }

    /** Journal position to roll back to later. */
    public int mark() {
        return journalLen;
    }

    public void rollback(int mark) {
        while (journalLen > mark) {
            journalLen -= 3;
            apply(journal[journalLen], journal[journalLen + 1], (short) journal[journalLen + 2]);
        }
    }

    /** Cells whose content now differs from what they held at journal position {@code mark} (each cell once). */
    public int[] changedSince(int mark) {
        java.util.LinkedHashMap<Integer, int[]> first = new java.util.LinkedHashMap<>();
        for (int j = mark; j < journalLen; j += 3) first.putIfAbsent(journal[j], new int[]{journal[j + 1], journal[j + 2]});
        int[] out = new int[first.size()];
        int n = 0;
        for (java.util.Map.Entry<Integer, int[]> e : first.entrySet()) {
            int c = e.getKey();
            if (state[c] != e.getValue()[0] || ruleIdx[c] != e.getValue()[1]) out[n++] = c;
        }
        return java.util.Arrays.copyOf(out, n);
    }

    /** Forget the journal (keeps the current state as the new baseline). */
    public void commitAll() {
        journalLen = 0;
    }
}
