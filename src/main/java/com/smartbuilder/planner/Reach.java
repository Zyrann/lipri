package com.smartbuilder.planner;

import java.util.Arrays;

/**
 * The set of stands the player can walk to from where he is now (forward reachability over the {@link Walk} graph).
 * Kept as a stamped array so "is this stand reachable" is one array lookup.
 *
 * Supports a TENTATIVE recompute followed by {@link #revert()} (the planner tries a placement, looks at the resulting
 * reachable set, and undoes it if a remaining block would die) without recomputing the old set.
 */
public final class Reach {
    final Walk walk;
    int[] mark;
    private int[] prev;
    final int[] queue;
    private int[] prevQueue = new int[0];
    int stamp;
    private int prevStamp;
    private static int counter = 0; // never reused, so stale marks can never look valid
    int count;
    private int prevCount;
    int origin = -1;
    private int prevOrigin;
    /**
     * Where the player must always be able to get back to (the planner's ground anchor), or null. With a home, the set holds only
     * the stands he can get to AND get home from (see {@link Walk#reachHome}): a stand that would strand him is not "reachable".
     */
    java.util.function.IntSupplier home;

    public Reach(Walk walk, int cells) {
        this.walk = walk;
        this.mark = new int[cells];
        this.prev = new int[cells];
        this.queue = new int[cells];
    }

    /** Recomputes from stand {@code from}, remembering the previous set so it can be restored with {@link #revert()}. */
    public void recompute(int from) {
        prevQueue = Arrays.copyOf(queue, count); // the queue doubles as the node list; keep the old one for revert
        int[] m = mark; mark = prev; prev = m;
        prevStamp = stamp;
        prevCount = count;
        prevOrigin = origin;
        stamp = nextStamp();
        origin = from;
        count = compute(from, home == null ? -1 : home.getAsInt());
    }

    private int compute(int from, int h) {
        Grid g = walk.grid();
        if (h < 0) return walk.reach(from, mark, stamp, queue);
        return walk.reachHome(from, h, mark, stamp, queue, g.minX, g.minX + g.sx - 1, g.minY, g.minY + g.sy - 1, g.minZ, g.minZ + g.sz - 1);
    }

    /** Undoes the last {@link #recompute}. */
    public void revert() {
        int[] m = mark; mark = prev; prev = m;
        stamp = prevStamp;
        count = prevCount;
        origin = prevOrigin;
        System.arraycopy(prevQueue, 0, queue, 0, Math.min(count, prevQueue.length));
    }

    // (see computeBounded below)
    private static synchronized int nextStamp() {
        return ++counter;
    }


    /**
     * Scratch use (no undo information): a fresh reach set from {@code from}, limited to a box around a target, keeping only the
     * stands from which the player can get back to {@code back} (-1: no such condition).
     */
    public void computeBounded(int from, int back, int x0, int x1, int y0, int y1, int z0, int z1) {
        stamp = nextStamp();
        origin = from;
        count = back < 0 ? walk.reachIn(from, mark, stamp, queue, x0, x1, y0, y1, z0, z1)
            : walk.reachHome(from, back, mark, stamp, queue, x0, x1, y0, y1, z0, z1);
    }

    /** Drops every stand that {@code other} does not contain (no undo information: call right after a recompute). */
    public void retain(Reach other) {
        int n = 0;
        for (int i = 0; i < count; i++) {
            int s = queue[i];
            if (other.contains(s)) queue[n++] = s;
            else mark[s] = 0; // stamps start at 1, so 0 never looks valid
        }
        count = n;
    }

    public boolean contains(int stand) {
        return stand >= 0 && mark[stand] == stamp;
    }

    /** Was the stand reachable before the last {@link #recompute}? */
    public boolean wasContained(int stand) {
        return stand >= 0 && prev[stand] == prevStamp;
    }

    /** The stands that were reachable before the last {@link #recompute}. */
    public int[] prevNodes() {
        return prevQueue;
    }

    public int count() {
        return count;
    }

    /** The reachable stands (a copy; valid until the next change). */
    public int[] nodes() {
        return Arrays.copyOf(queue, count);
    }

    // ---- a snapshot of the reachable set before a multi-step macro (scaffold / helper), see Fallbacks
    private int[] baseMark;
    private int baseStamp;
    private int[] baseNodes = new int[0];

    /** Remembers the current reachable set so it can be compared with the set after a macro. */
    public void saveBase() {
        // Each macro replaces the previous baseline. Its private buffer never
        // escapes, so keep the snapshot without allocating a whole grid again.
        if (baseMark == null) baseMark = new int[mark.length];
        System.arraycopy(mark, 0, baseMark, 0, mark.length);
        baseStamp = stamp;
        baseNodes = Arrays.copyOf(queue, count);
    }

    public boolean baseContained(int stand) {
        return baseMark != null && stand >= 0 && baseMark[stand] == baseStamp;
    }

    public int[] baseNodes() {
        return baseNodes;
    }
}
