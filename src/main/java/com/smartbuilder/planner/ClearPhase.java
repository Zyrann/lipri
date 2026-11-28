package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.BreakKind;
import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.Placer.Option;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stage 5: breaking blocks of the REAL world before anything is built. Two kinds of cell are emptied here:
 * <ul>
 * <li>a target cell that holds a DIFFERENT block (a stone where an observer goes): {@link BreakKind#WRONG} - the right block is placed
 *     afterwards by the ordinary plan;</li>
 * <li>a cell the schematic marks as AIR inside a placement box that holds terrain, a plant, a fluid...: {@link BreakKind#CLEAR}
 *     ("Clear area FULL"); plus, when they would fall into it, the blocks above ({@link BreakKind#COLLATERAL}).</li>
 * </ul>
 *
 * <p>The rules it keeps (each one is checked again by the independent validator):
 * <ul>
 * <li><b>Legit mining only, one block at a time</b> from a place the player can walk to, with an exposed face in reach and in clear sight
 *     ({@link Placer#findBreak}); never the block under his feet; and he must always be able to walk back to where he started (the same round-trip
 *     rule as everywhere else).</li>
 * <li><b>Top down.</b> A block that a gravity block (sand, gravel, concrete powder, an anvil) rests on is not broken before that block is gone,
 *     so nothing ever falls - not into the build, not on the player.</li>
 * <li><b>Nothing that stays is dropped.</b> A block that a correct target or something outside the clear set rests on / hangs on is not broken
 *     (a torch on it, sand on it): the cell stays and is reported.</li>
 * <li><b>Fluids never get released.</b> A block next to water or lava that is not going away is not broken. A fluid that lies completely inside the
 *     clear set is sealed cell by cell with a scaffold block (the crosshair ray goes through water, so the block goes in from the bank or the
 *     bottom), and the seals are taken down again, top first, when the whole body is sealed.</li>
 * </ul>
 * Nothing here loops for ever: every round breaks one block or ends the phase, and what cannot be done is reported with its reason.
 */
final class ClearPhase {
    /** How many candidates one round looks at (the highest / nearest first). */
    private static final int LOOK = 120;

    private final Planner p;
    private final Grid g;
    private final PlannerConfig cfg;
    /** Cells of the schematic that already hold their right block: never broken, and what rests on them stays (PlanInput.keep). */
    private final Set<Integer> keep = new HashSet<>();
    /** Cells still to empty, and why. Insertion order = the order they were found. */
    private final Map<Integer, BreakKind> todo = new LinkedHashMap<>();
    /** Cells of {@code todo} that hold a fluid: they are sealed, not broken. */
    private final Set<Integer> fluid = new HashSet<>();
    /** Cells that had to stay (with the reason), reported at the end. */
    private final Map<Integer, Plan.PlanStep> stays = new LinkedHashMap<>();
    /** Cells whose break was refused for now (something has to change first): asked again after every successful step. */
    private final Set<Integer> waiting = new HashSet<>();

    int broken, sealed;

    ClearPhase(Planner p) {
        this.p = p;
        this.g = p.g;
        this.cfg = p.cfg;
        for (Pos k : p.in.keep()) if (g.in(k.x(), k.y(), k.z())) keep.add(g.idx(k));
    }

    /** What could not be cleared (one MANUAL-style step per cell, reason and words); empty when everything went. */
    List<PlanStep> stays() {
        return new ArrayList<>(stays.values());
    }

    // ================================================================================================ the phase

    void run() {
        collect();
        if (todo.isEmpty()) return;
        p.log.add("CLEAR: " + count(BreakKind.WRONG) + " wrong block(s) in target cells, " + count(BreakKind.CLEAR) + " block(s) to clear inside the build box, "
            + count(BreakKind.COLLATERAL) + " more that would fall / drop into it" + (fluid.isEmpty() ? "" : ", " + fluid.size() + " fluid cell(s) to seal and break"));
        sealBodies();
        int guard = 0;
        while (!todo.isEmpty() && guard++ < 100_000 && !p.budgetGone()) {
            if (round()) {
                waiting.clear();
                continue;
            }
            if (viaPillar()) {
                waiting.clear();
                continue;
            }
            break;
        }
        // the seals of the fluids come down again (top first, every step checked like the end-of-plan cleanup): the phase leaves no scaffold behind
        if (p.g.tempCells > 0) p.fallbacks().cleanupTemps();
        for (Map.Entry<Integer, BreakKind> e : todo.entrySet()) {
            if (!stays.containsKey(e.getKey())) stay(e.getKey(), ManualReason.CLEAR_UNREACHABLE,
                "no place the player can walk to has a clear view of an exposed face of this block within reach (" + p.cfg.effectiveReach() + " blocks)"
                    + (p.budgetGone() ? "; the planning budget ran out" : ""));
        }
        if (!stays.isEmpty()) p.log.add("CLEAR: " + stays.size() + " cell(s) could not be cleared (see the plan: each has its reason)");
        g.commitAll(); // what the phase did is the new world; no decision of the build can undo it
    }

    private int count(BreakKind k) {
        int n = 0;
        for (BreakKind v : todo.values()) if (v == k) n++;
        return n;
    }

    // ================================================================================================ what to clear

    private void collect() {
        // 1. wrong blocks in target cells
        for (Target t : p.in.targets()) {
            int i = g.idx(t.pos());
            if (p.targetAt[i] != t || g.isAir(i) || g.stateOf(i) == t.stateId() || g.stateOf(i) == Grid.TEMP || g.stateOf(i) == Grid.DRY) continue;
            BlockRules r = g.rulesOf(i);
            if (r.replaceable()) continue; // placed straight into: no break (the world snapshot does not even show it as a block)
            if (!cfg.breakWrong()) continue; // the target becomes MANUAL(OCCUPIED): breaking wrong blocks is switched off
            if (!r.breakable()) {
                stay(i, ManualReason.UNBREAKABLE, unbreakableWords(r));
                continue;
            }
            todo.put(i, BreakKind.WRONG);
        }
        // 2. the cells the schematic wants empty
        if (cfg.clearMode() != PlannerConfig.ClearMode.OFF) {
            for (Pos c : p.in.clear()) {
                if (!g.in(c.x(), c.y(), c.z())) continue;
                int i = g.idx(c);
                if (p.targetAt[i] != null || keep.contains(i) || g.isAir(i) || g.stateOf(i) == Grid.TEMP || todo.containsKey(i)) continue;
                BlockRules r = g.rulesOf(i);
                if (!r.breakable() && !r.isFluid()) {
                    stay(i, ManualReason.UNBREAKABLE, unbreakableWords(r));
                    continue;
                }
                todo.put(i, BreakKind.CLEAR);
            }
        }
        if (todo.size() > cfg.maxClear()) {
            for (int i : new ArrayList<>(todo.keySet())) {
                stay(i, ManualReason.CLEAR_UNREACHABLE, "the plan would clear " + todo.size() + " cells, more than the limit of " + cfg.maxClear()
                    + " (setting max-clear): a mountain or an ocean is not something to dig out by accident; use Clear area IN_THE_WAY or OFF");
                todo.remove(i);
            }
            return;
        }
        // 3. what would fall or drop when its support goes, and 4. fluids
        spread();
        fluids();
    }

    private String unbreakableWords(BlockRules r) {
        return r.container() ? "a container that may hold items: it is never broken (turn on the setting that allows it)"
            : "it cannot be broken: it is unbreakable, or no tool in the inventory can mine it";
    }

    /**
     * Blocks that would fall or drop when a cell of the set is broken join it (a gravity block directly above, a torch / button / dust hanging on
     * it, ...), as long as they are not a correct target: then the cell has to stay.
     */
    private void spread() {
        ArrayDeque<Integer> queue = new ArrayDeque<>(todo.keySet());
        while (!queue.isEmpty()) {
            int c = queue.poll();
            if (!todo.containsKey(c)) continue;
            for (Face d : Face.ALL) {
                int n = g.neighbor(c, d);
                if (n < 0) continue;
                // a block the schematic will build at n (not there yet - clearing runs before any target is placed) depends on c exactly like an
                // already-placed one would: the plan is committed to building it, so c cannot be emptied out from under it
                if (g.isAir(n) && p.targetAt[n] != null) {
                    BlockRules pr = p.targetAt[n].rules();
                    boolean pFalls = d == Face.UP && pr.needsSupport();
                    boolean pHangs = pr.attachTo() != null && g.neighbor(n, pr.attachTo()) == c;
                    if (pFalls || pHangs) {
                        todo.remove(c);
                        fluid.remove(c);
                        stay(c, ManualReason.HOLDS_UP, "the schematic builds " + g.pos(n) + " " + (pFalls ? "resting on" : "hanging on") + " it: breaking it would leave that block with nothing to "
                            + (pFalls ? "rest on" : "hang on"));
                        break;
                    }
                    continue; // a pending target that does not depend on c is not an obstacle
                }
                if (g.isAir(n) || todo.containsKey(n) || g.stateOf(n) == Grid.TEMP) continue;
                BlockRules nr = g.rulesOf(n);
                boolean falls = d == Face.UP && nr.needsSupport();
                boolean hangs = nr.attachTo() != null && g.neighbor(n, nr.attachTo()) == c;
                if (!falls && !hangs) continue;
                Target t = p.targetAt[n];
                if (keep.contains(n) || (t != null && g.stateOf(n) == t.stateId())) { // a correct block of the build rests on it: it must not go
                    todo.remove(c);
                    fluid.remove(c);
                    stay(c, ManualReason.HOLDS_UP, "the correct block at " + g.pos(n) + " " + (falls ? "rests on" : "hangs on") + " it: breaking it would drop that block");
                    break;
                }
                if (t != null || !nr.breakable()) { // a wrong target block is in the set already; an unbreakable one cannot be added
                    if (!nr.breakable()) {
                        todo.remove(c);
                        fluid.remove(c);
                        stay(c, ManualReason.HOLDS_UP, "the block at " + g.pos(n) + " " + (falls ? "rests on" : "hangs on") + " it and cannot be broken itself");
                        break;
                    }
                    continue;
                }
                todo.put(n, BreakKind.COLLATERAL);
                queue.add(n);
            }
        }
    }

    /**
     * Fluids. A body of water or lava whose cells are ALL in the set is sealed and broken; one that continues outside the set is left alone, and so is
     * every cell next to it (breaking that cell would let it flow in). The check for "next to a fluid that stays" is made again at every step
     * ({@link #ready}); here the whole bodies are decided.
     */
    private void fluids() {
        Set<Integer> seen = new HashSet<>();
        for (int start : new ArrayList<>(todo.keySet())) {
            if (!todo.containsKey(start) || seen.contains(start) || !g.rulesOf(start).isFluid()) continue;
            // the connected body of fluid cells around it (any fluid cell of the world, in the box)
            List<Integer> body = new ArrayList<>();
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            queue.add(start);
            seen.add(start);
            boolean leaks = false;
            int outside = -1;
            while (!queue.isEmpty()) {
                int c = queue.poll();
                body.add(c);
                if (!todo.containsKey(c)) {
                    leaks = true;
                    outside = c;
                    continue; // (do not follow the body further out)
                }
                for (Face d : Face.ALL) {
                    int n = g.neighbor(c, d);
                    if (n < 0 || seen.contains(n) || g.isAir(n) || !g.rulesOf(n).isFluid()) continue;
                    seen.add(n);
                    queue.add(n);
                }
            }
            for (int c : body) {
                if (!todo.containsKey(c)) continue;
                if (leaks) {
                    todo.remove(c);
                    stay(c, ManualReason.WOULD_FLOOD, "the " + g.rulesOf(c).fluid().name().toLowerCase(java.util.Locale.ROOT) + " goes on outside the build box (at " + g.pos(outside)
                        + "): emptying this cell would let it flow back in");
                } else {
                    fluid.add(c);
                }
            }
        }
    }

    // ================================================================================================ sealing the fluids

    /**
     * Every body of fluid to remove is sealed WHOLE or not at all (LESSONS.md S5-16). Sealed cell by cell as the rounds come to them, a pond
     * whose last cells cannot be reached (walled in: each seal blocks the view of the next one) would be left half sealed, and the seals next
     * to the water that stays are taken down again by the end-of-phase cleanup - which lets that water flow out over the site. So the seals of a
     * body go in first, from the ground where a spot can see the cell and from the top of a pillar where none can; if a single cell of the body
     * cannot be sealed, everything done for the body is undone and it is left alone with its neighbours (WOULD_FLOOD, decided by the ordinary
     * rounds: a cell next to fluid that does not go away never comes out).
     */
    private void sealBodies() {
        Set<Integer> done = new HashSet<>();
        for (int start : new ArrayList<>(fluid)) {
            if (done.contains(start) || !fluid.contains(start)) continue;
            List<Integer> body = new ArrayList<>();
            ArrayDeque<Integer> queue = new ArrayDeque<>();
            queue.add(start);
            done.add(start);
            while (!queue.isEmpty()) {
                int c = queue.poll();
                body.add(c);
                for (Face d : Face.ALL) {
                    int n = g.neighbor(c, d);
                    if (n >= 0 && fluid.contains(n) && done.add(n)) queue.add(n);
                }
            }
            int mark = g.mark(), stepsBefore = p.steps.size(), curBefore = p.cur, tempsBefore = p.temps, sealedBefore = sealed;
            Map<Integer, BreakKind> todoBefore = new LinkedHashMap<>(todo);
            Set<Integer> fluidBefore = new HashSet<>(fluid);
            List<Integer> left = new ArrayList<>(body);
            boolean progress = true;
            while (!left.isEmpty() && progress) {
                progress = false;
                left.sort((a, b) -> g.y(a) != g.y(b) ? Integer.compare(g.y(b), g.y(a)) : Integer.compare(a, b));
                for (int c : left) {
                    if (seal(c) || p.fallbacks().sealWithPillar(c) && markSealed(c)) {
                        left.remove((Integer) c);
                        progress = true;
                        break;
                    }
                }
            }
            if (left.isEmpty()) continue;
            // walled in: undo every seal of this body, leave the water and everything that holds it in as it is
            undo(mark, stepsBefore, curBefore, tempsBefore);
            sealed = sealedBefore;
            todo.clear();
            todo.putAll(todoBefore);
            fluid.clear();
            fluid.addAll(fluidBefore);
            for (int c : body) {
                todo.remove(c);
                fluid.remove(c);
                stay(c, ManualReason.WOULD_FLOOD, "the " + g.rulesOf(c).fluid().name().toLowerCase(java.util.Locale.ROOT)
                    + " is walled in: no place the player can reach - not even the top of a pillar - can put a block into every cell of it, so it is left alone and so is everything next to it");
            }
        }
    }

    /** The bookkeeping {@link #seal} does for a cell sealed by the pillar macro. */
    private boolean markSealed(int c) {
        todo.remove(c);
        fluid.remove(c);
        sealed++;
        return true;
    }

    // ================================================================================================ one round

    /** Breaks (or seals) one cell. False when nothing can be done from where the player can go now. */
    private boolean round() {
        int px = g.x(p.cur), py = g.y(p.cur), pz = g.z(p.cur);
        List<Integer> order = new ArrayList<>(todo.keySet());
        // top first (a fall never happens), then the nearest to the player, then a fixed order (same input, same plan)
        order.sort((a, b) -> {
            int ya = g.y(a), yb = g.y(b);
            if (ya != yb) return Integer.compare(yb, ya);
            long da = dist2(a, px, py, pz), db = dist2(b, px, py, pz);
            return da != db ? Long.compare(da, db) : Integer.compare(a, b);
        });
        int looked = 0;
        for (int c : order) {
            if (looked >= LOOK) break;
            if (waiting.contains(c) || !todo.containsKey(c)) continue;
            looked++;
            if (fluid.contains(c)) {
                if (!sealReady(c)) continue;
                if (seal(c)) return true;
                continue;
            }
            String why = notReady(c);
            if (why != null) {
                if (why.startsWith("!")) { // for good: it cannot be broken without dropping or flooding something
                    todo.remove(c);
                    stay(c, why.contains("flow") ? ManualReason.WOULD_FLOOD : ManualReason.HOLDS_UP, why.substring(1));
                }
                continue;
            }
            Option o = p.placer.findBreak(c, p.cur);
            if (o == null) continue;
            if (breakWith(c, o, todo.get(c))) return true;
            waiting.add(c);
        }
        return false;
    }

    private static long dist2(int cell, int px, int py, int pz, Grid g) {
        long dx = g.x(cell) - px, dy = g.y(cell) - py, dz = g.z(cell) - pz;
        return dx * dx + dy * dy * 4 + dz * dz;
    }

    private long dist2(int cell, int px, int py, int pz) {
        return dist2(cell, px, py, pz, g);
    }

    /**
     * Is it safe to break block c now? Null = yes. A text starting with "!" = never (the cell stays); any other text = not yet (something else has to
     * go first, e.g. the sand above it).
     */
    private String notReady(int c) {
        for (Face d : Face.ALL) {
            int n = g.neighbor(c, d);
            if (n < 0 || g.isAir(n)) continue;
            BlockRules nr = g.rulesOf(n);
            // sand and gravel directly above, chains of them: they go first (they are in the set, top first)
            if (d == Face.UP && nr.needsSupport() && g.stateOf(n) != Grid.TEMP) return todo.containsKey(n) ? "the " + g.pos(n) + " block above it is broken first" : "!a block that stays (" + g.pos(n) + ") rests on it";
            if (nr.isFluid() && d != Face.DOWN) {
                if (!fluid.contains(n) && !todo.containsKey(n)) return "!" + nr.fluid().name().toLowerCase(java.util.Locale.ROOT) + " at " + g.pos(n) + " would flow into the cell it leaves and it is not going away";
                return "the " + nr.fluid().name().toLowerCase(java.util.Locale.ROOT) + " next to it is sealed first";
            }
            if (nr.attachTo() != null && g.neighbor(n, nr.attachTo()) == c && !todo.containsKey(n)) return "!" + g.pos(n) + " hangs on it";
        }
        return null;
    }

    private boolean sealReady(int c) {
        // fluid cells are sealed in any order; nothing above may be a gravity block that would fall through the seal's cell (not a thing: the seal is placed)
        return true;
    }

    // ------------------------------------------------------------------------------------------------ breaking

    private boolean breakWith(int c, Option o, BreakKind kind) {
        int mark = g.mark(), stepsBefore = p.steps.size(), curBefore = p.cur, tempsBefore = p.temps;
        int[] down = p.descendTo(o.stand()); // the only way to that spot may be down a scaffold pillar (a seal, a pillar)
        if (down == null) {
            undo(mark, stepsBefore, curBefore, tempsBefore);
            return false;
        }
        if (down.length > 0) {
            o = p.placer.findBreak(c, o.stand(), o.stand());
            if (o == null || g.isAir(c)) {
                undo(mark, stepsBefore, curBefore, tempsBefore);
                return false;
            }
        }
        int state = g.stateOf(c);
        g.clear(c);
        p.steps.add(p.worldStep(c, state, kind, o));
        p.cur = o.stand();
        p.reach.recompute(p.cur);
        if (p.reach.count() == 0 || !p.walk.valid(p.cur) || !p.escapeOk()) { // that would leave the player without a way home
            undo(mark, stepsBefore, curBefore, tempsBefore);
            return false;
        }
        todo.remove(c);
        broken++;
        return true;
    }

    private void undo(int mark, int stepsBefore, int curBefore, int tempsBefore) {
        g.rollback(mark);
        while (p.steps.size() > stepsBefore) p.removeLastStep();
        p.cur = curBefore;
        p.temps = tempsBefore;
        p.reach.recompute(p.cur);
    }

    // ------------------------------------------------------------------------------------------------ sealing a fluid

    /** Places a scaffold block INTO a cell of water or lava (the click goes to a solid neighbour: the ray passes through fluids). */
    private boolean seal(int c) {
        Option o = p.placer.find(c, Fallbacks.SCAFFOLD, p.cur, false, null, -1, true);
        if (o == null) return false;
        int mark = g.mark(), stepsBefore = p.steps.size(), curBefore = p.cur, tempsBefore = p.temps;
        int[] down = p.descendTo(o.stand());
        if (down == null) {
            undo(mark, stepsBefore, curBefore, tempsBefore);
            return false;
        }
        if (down.length > 0) {
            o = p.placer.find(c, Fallbacks.SCAFFOLD, o.stand(), false, null, o.stand(), true);
            if (o == null) {
                undo(mark, stepsBefore, curBefore, tempsBefore);
                return false;
            }
        }
        if (!p.canAddScaffold()) {
            undo(mark, stepsBefore, curBefore, tempsBefore);
            return false;
        }
        g.set(c, Grid.TEMP, Fallbacks.SCAFFOLD);
        p.steps.add(p.stepOf(StepType.PLACE_TEMP, c, Grid.TEMP, Phase.STRUCTURE, o));
        p.temps++;
        p.cur = o.jump() && p.walk.valid(c) ? c : o.stand();
        p.reach.recompute(p.cur);
        if (p.reach.count() == 0 || !p.escapeOk()) {
            undo(mark, stepsBefore, curBefore, tempsBefore);
            return false;
        }
        todo.remove(c);
        fluid.remove(c);
        sealed++;
        return true;
    }

    // ------------------------------------------------------------------------------------------------ nothing reachable: a pillar

    /**
     * No block of the set can be broken from where the player can walk: the highest one is tried from the top of a temporary pillar (the same
     * pillars the rest of the planner builds and takes down again).
     */
    private boolean viaPillar() {
        List<Integer> order = new ArrayList<>(todo.keySet());
        int px = g.x(p.cur), py = g.y(p.cur), pz = g.z(p.cur);
        order.sort((a, b) -> {
            long da = dist2(a, px, py, pz), db = dist2(b, px, py, pz);
            return da != db ? Long.compare(da, db) : Integer.compare(a, b);
        });
        int tried = 0;
        for (int c : order) {
            if (tried++ >= 12) break;
            if (fluid.contains(c)) { // a pond nothing on the ground can see into: the seal goes in from the top of a pillar
                if (p.fallbacks().sealWithPillar(c)) {
                    todo.remove(c);
                    fluid.remove(c);
                    sealed++;
                    return true;
                }
                continue;
            }
            if (notReady(c) != null) continue;
            if (p.fallbacks().breakWorldWithPillar(c, todo.get(c))) {
                todo.remove(c);
                broken++;
                return true;
            }
        }
        return false;
    }

    private void stay(int cell, ManualReason reason, String words) {
        stays.putIfAbsent(cell, PlanStep.manual(g.pos(cell), g.stateOf(cell), Phase.STRUCTURE, reason, words));
    }
}
