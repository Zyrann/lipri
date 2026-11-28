package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.BreakKind;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.Placer.Option;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.List;

/**
 * Stage 6 (task 2): the TEMPORARY PIT. A block that has to be placed while the player LOOKS UP (an upward observer, a downward piston or dropper) needs
 * the eyes BELOW the face that is clicked, and on flat ground every face is lower than the eyes: before this, such a block was left to the owner
 * ({@link Plan.ManualReason#ORIENTATION_IMPOSSIBLE}). What a person does is dig a hole next to it, stand in the hole and place the block from below,
 * then fill the hole again. That is exactly this macro, and it is planned - and later checked by the independent validator - like every other macro:
 * <ol>
 * <li>DIG one to three cells of ordinary ground, top layer first, each from a spot with a clear view ({@link BreakKind#OPEN} steps, never the block under
 *     the feet). A 2-deep pit always comes with a step, so the player can climb out again (the walk model only lets him jump 1 block);</li>
 * <li>PLACE the block from a stand inside the pit - if the pit exposes no face to click, with helper blocks first (the same helper columns as
 *     {@link Fallbacks}), which are taken down again;</li>
 * <li>RESTORE every dug cell with the block that was there ({@link StepType#RESTORE}), deepest first, each placement a normal click from a reachable
 *     stand with a way home. (In the real game the drop of the dug block is what goes back in: a grass block comes back as dirt - the executor logs
 *     every such difference.)</li>
 * </ol>
 * The macro is atomic: if any part fails (no view, no way out, no way to fill a cell) everything is rolled back and the next pit shape is tried. What it
 * never digs (each rule checked again by the validator): a cell of the schematic (a target, a cell to clear, a finished block), anything that is not plain
 * ground ({@link BlockRules#diggable}: ore, glass, chests, plants...), a cell next to water or lava (it would flow in), a cell with a gravity block above
 * it or a block hanging on it (it would fall or drop), a cell an observer watches, and a cell that shares a face with a redstone part already standing
 * (a block update there could start a machine).
 */
final class Pits {
    /** How far from the block a pit is looked for (horizontal cells). */
    private static final int RADIUS = 2;
    /** Pit shapes one block may try at most (each is a full simulation, so this bounds the time). */
    private static final int MAX_SHAPES = 40;
    /** All the pit attempts of one plan together may use this share of the planning time. */
    private static final double TIME_SHARE = 0.25;

    private final Planner p;
    private final Fallbacks f;
    private final Grid g;
    private BitSet schematicCells;
    private long spentNanos;
    /** Per block: why the last {@link #place} found nothing (for the MANUAL note of a block that stays for the owner). */
    private final java.util.Map<Integer, String> whyOf = new java.util.HashMap<>();

    /** Why no pit could place block t, or null when none was tried for it. */
    String noteFor(int t) {
        return whyOf.get(t);
    }

    Pits(Planner p, Fallbacks f) {
        this.p = p;
        this.f = f;
        this.g = p.g;
    }

    /** A cell that was dug: what has to go back into it. */
    private record Dug(int cell, int state, BlockRules rules) {
    }

    /** One pit: the cells to dig (in the order to dig them), and how much work it is (fewest cells, nearest to the block first). */
    private record Shape(int[] cells, double cost) {
    }

    /**
     * Tries to place target {@code t} from inside a temporary pit. True: t is placed, the pit is filled again and the plan stands in the same place
     * as after any other placement. False: nothing was changed (the reason is in {@link #why}).
     */
    boolean place(int t) {
        BlockRules tr = p.targetAt[t].rules();
        if (tr.requiredLook() != Face.UP) return false; // only a look UP is impossible from the ground (looking down at a face is always possible from above)
        if (!p.cfg.allowPits()) {
            whyOf.put(t, "the temporary pit technique is switched off (setting allow-pits)");
            return false;
        }
        long start = System.nanoTime();
        if (spentNanos > (long) (p.budgetNanos() * TIME_SHARE)) {
            whyOf.put(t, "the time set aside for temporary pits in this plan is used up");
            return false;
        }
        try {
            List<Shape> shapes = shapes(t, tr);
            if (shapes.isEmpty()) {
                whyOf.put(t, "no ordinary ground within " + RADIUS + " blocks can be dug safely (not next to water or lava, not under sand or gravel, not in a cell of the schematic, "
                    + "not next to a redstone part)");
                return false;
            }
            int tried = 0;
            for (Shape s : shapes) {
                if (p.budgetGone()) break;
                tried++;
                if (run(t, tr, s)) {
                    p.log.add("PIT: " + g.pos(t) + " was placed from a temporary pit (" + s.cells().length + " cell(s) dug, all put back)");
                    whyOf.remove(t);
                    return true;
                }
            }
            whyOf.put(t, "none of the " + tried + " pit shapes tried worked: the block could not be reached, seen, or the pit could not be climbed out of / filled again");
            return false;
        } finally {
            spentNanos += System.nanoTime() - start;
        }
    }

    // ------------------------------------------------------------------ what to dig

    private List<Shape> shapes(int t, BlockRules tr) {
        int tx = g.x(t), ty = g.y(t), tz = g.z(t);
        List<Shape> out = new ArrayList<>();
        for (int dz = -RADIUS; dz <= RADIUS; dz++) {
            for (int dx = -RADIUS; dx <= RADIUS; dx++) {
                int x = tx + dx, z = tz + dz;
                int s = surface(x, ty, z);
                if (s == Integer.MIN_VALUE) continue;
                double dist = Math.sqrt(dx * dx + dz * dz);
                for (int k = 1; k <= 2; k++) {
                    // the eyes (sneaking) must end up below the top of the block: otherwise no face of it can be clicked while looking up
                    if (s + 1 - k + PlayerModel.EYE_SNEAK >= ty + 1 - 0.05) continue;
                    if (dx == 0 && dz == 0 && k == 1) continue; // the body would be inside the block's own cell
                    int[] col = column(t, tr, x, s, z, k);
                    if (col == null) continue;
                    if (k == 1) {
                        out.add(new Shape(col, dist + 1));
                        continue;
                    }
                    for (Face d : Face.HORIZONTAL) { // the step: one cell up beside the deep one, so the player can jump out
                        int sx = x + d.dx, sz = z + d.dz;
                        if (surface(sx, ty, sz) != s) continue;
                        int[] step = column(t, tr, sx, s, sz, 1);
                        if (step == null) continue;
                        out.add(new Shape(new int[]{step[0], col[0], col[1]}, dist + 3 + 0.1 * (Math.abs(sx - tx) + Math.abs(sz - tz))));
                    }
                }
            }
        }
        out.sort(Comparator.comparingDouble(Shape::cost).thenComparingInt(sh -> sh.cells()[0]));
        return out.size() > MAX_SHAPES ? new ArrayList<>(out.subList(0, MAX_SHAPES)) : out;
    }

    /** The y of the ground the player would stand on in column (x, z) next to a block at height ty: the first block down from ty that is a valid stand. */
    private int surface(int x, int ty, int z) {
        for (int y = ty; y >= Math.max(g.minY + 1, ty - 4); y--) {
            if (!g.in(x, y, z)) return Integer.MIN_VALUE;
            int c = g.idx(x, y, z);
            if (g.isAir(c)) continue;
            return p.walk.valid(c) && g.stateOf(c) != Grid.TEMP ? y : Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }

    /** The k cells of column (x, z) from the surface s down, top first, if all of them may be dug and a solid floor lies under them; else null. */
    private int[] column(int t, BlockRules tr, int x, int s, int z, int k) {
        int[] cells = new int[k];
        for (int i = 0; i < k; i++) {
            if (!g.in(x, s - i, z)) return null;
            int c = g.idx(x, s - i, z);
            if (!diggable(c, t, tr)) return null;
            cells[i] = c;
        }
        if (!g.in(x, s - k, z)) return null;
        int floor = g.idx(x, s - k, z);
        BlockRules fr = g.rulesOf(floor);
        if (g.isAir(floor) || g.stateOf(floor) == Grid.TEMP || g.stand[floor] < 0.999f || !fr.fullSolid() || fr.isFluid()) return null;
        return cells;
    }

    /**
     * May cell c be dug for a pit? The rules of the class comment. (The validator asks the same questions of its own world, not of this one.)
     */
    private boolean diggable(int c, int t, BlockRules tr) {
        if (g.isAir(c) || g.stateOf(c) == Grid.TEMP) return false;
        BlockRules r = g.rulesOf(c);
        if (!r.diggable() || !r.fullSolid() || !r.breakable() || r.interactive() || r.container() || r.needsSupport() || r.isFluid()) return false;
        if (c == p.cur || isSchematicCell(c) || (p.redstone() != null && p.redstone().isWatched(c))) return false;
        if (tr.attachTo() != null && c == g.neighbor(t, tr.attachTo())) return false; // what the block hangs on stays
        if (tr.needsSupport() && c == g.neighbor(t, Face.DOWN)) return false;
        int x = g.x(c), y = g.y(c), z = g.z(c);
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    if (!g.in(x + dx, y + dy, z + dz)) continue;
                    int n = g.idx(x + dx, y + dy, z + dz);
                    if (g.isAir(n)) continue;
                    BlockRules nr = g.rulesOf(n);
                    if (nr.isFluid() || nr.traits().waterlogged()) return false; // it would flow into the hole
                    if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) == 1) { // the six cells that share a face with it
                        if (nr.redstone().updatesMatter()) return false; // a block update next to a piston, an observer, dust... could start it (a receiver, a hopper or a door, only re-reads its power)
                        if (dy == 1 && nr.needsSupport()) return false; // sand or gravel above: it would fall into the pit
                        if (nr.attachTo() != null && g.neighbor(n, nr.attachTo()) == c) return false; // a torch, a button, dust on it: it would drop
                    }
                }
            }
        }
        return true;
    }

    /** Cells of the schematic: a target, a cell to clear, a finished block. Never dug, whatever they hold now. */
    private boolean isSchematicCell(int c) {
        if (schematicCells == null) {
            schematicCells = new BitSet(g.size);
            for (Target t : p.in.targets()) mark(t.pos());
            for (Pos q : p.in.clear()) mark(q);
            for (Pos q : p.in.clearable()) mark(q);
            for (Pos q : p.in.keep()) mark(q);
        }
        return schematicCells.get(c);
    }

    private void mark(Pos q) {
        if (g.in(q.x(), q.y(), q.z())) schematicCells.set(g.idx(q));
    }

    // ------------------------------------------------------------------ one pit, as one atomic macro

    private boolean run(int t, BlockRules tr, Shape shape) {
        Planner.Decision d = p.beginDecision(t);
        f.beginMacro();
        List<Dug> dug = new ArrayList<>();
        for (int c : shape.cells()) {
            if (!dig(c, dug)) return f.abort(d, t);
        }
        if (!placeFromPit(t, tr)) return f.abort(d, t);
        if (!restoreAll(dug)) return f.abort(d, t);
        return f.finish(d, t);
    }

    /** Digs one cell of the pit from a spot with a clear view (never the block under the feet); the player must still have a way home. */
    private boolean dig(int cell, List<Dug> dug) {
        if (g.isAir(cell)) return false;
        int state = g.stateOf(cell);
        BlockRules rules = g.rulesOf(cell);
        if (!f.breakWorldCell(cell, BreakKind.OPEN)) return false;
        dug.add(new Dug(cell, state, rules));
        return f.ensureReach() && p.escapeOk();
    }

    /**
     * The block itself from a stand in the pit. If the pit shows no face to click (flat ground: the only neighbour of the block was the ground under it,
     * and that may be dug), a helper block goes next to it first - from wherever it can be placed - and is taken down again afterwards.
     */
    private boolean placeFromPit(int t, BlockRules tr) {
        Fallbacks.Snap s0 = f.snap();
        if (f.placeDirect(t, tr, true)) return true;
        f.restore(s0, t);
        List<List<Integer>> columns = new ArrayList<>();
        for (Face d : Face.ALL) {
            if (!tr.acceptsClickNeighbor(d)) continue;
            List<Integer> col = f.column(g.neighbor(t, d));
            if (col != null) columns.add(col);
        }
        columns.sort((a, b) -> Integer.compare(a.size(), b.size()));
        for (List<Integer> col : columns) {
            boolean ok = true;
            for (int h : col) {
                if (!f.placeAssisted(h, Fallbacks.SCAFFOLD, false)) {
                    ok = false;
                    break;
                }
            }
            if (ok && f.placeDirect(t, tr, true)) {
                for (int i = col.size() - 1; i >= 0 && ok; i--) ok = f.breakAssisted(col.get(i));
                if (ok) return true;
            }
            f.restore(s0, t);
        }
        return false;
    }

    /** Fills every dug cell again, deepest first; every placement is a normal click from a stand with a way home. False if one cell cannot be filled. */
    private boolean restoreAll(List<Dug> dug) {
        List<Dug> left = new ArrayList<>(dug);
        while (!left.isEmpty()) {
            left.sort(Comparator.comparingInt((Dug d) -> g.y(d.cell())).thenComparingInt(d -> -dist(d.cell())));
            boolean progress = false;
            for (Dug d : new ArrayList<>(left)) {
                Fallbacks.Snap s = f.snap();
                if (restoreOne(d) && f.ensureReach() && p.escapeOk()) {
                    left.remove(d);
                    progress = true;
                    break;
                }
                f.restore(s, -1);
            }
            if (!progress) return false;
        }
        return true;
    }

    private int dist(int cell) {
        return Math.abs(g.x(cell) - g.x(p.cur)) + Math.abs(g.z(cell) - g.z(p.cur));
    }

    private boolean restoreOne(Dug d) {
        if (!f.ensureReach()) return false;
        Option o = p.placer.find(d.cell(), d.rules(), p.cur, false, null, -1, true);
        if (o == null) return false;
        int[] down = p.descendTo(o.stand()); // (a pit next to a scaffold pillar: getting to the spot may mean breaking scaffold under the feet)
        if (down == null) return false;
        if (down.length > 0) {
            o = p.placer.find(d.cell(), d.rules(), o.stand(), false, null, o.stand(), true);
            if (o == null) return false;
        }
        g.set(d.cell(), d.state(), d.rules());
        p.steps.add(p.stepOf(StepType.RESTORE, d.cell(), d.state(), Phase.STRUCTURE, o));
        p.cur = o.jump() && p.walk.valid(d.cell()) ? d.cell() : o.stand();
        f.markStale();
        return true;
    }
}
