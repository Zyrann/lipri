package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.validate.PlanValidator;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Stage 6 (task 3): Clear area {@code IN_THE_WAY}. FULL empties every cell of the schematic's boxes that holds terrain; IN_THE_WAY clears only the cells the
 * plan really NEEDS - where the player stands, where he walks, what he looks through, and the cells of the build itself - and leaves the rest of the
 * terrain in the box alone (a hillside the schematic is dug into keeps its hill).
 *
 * <h3>How, in plain words</h3>
 * <ol>
 * <li><b>The optimistic plan.</b> The build is planned once in a world where every clearable cell is already empty (a masked view of the real world, no
 *     clearing steps: it is cheap even for a mountain). That plan says where the player would stand, walk and look.</li>
 * <li><b>What it used</b> ({@link #usage}): for every step the cell it acts on, the cells of the player's body (feet, head, the jump), the cells of the
 *     walk between two stands, and every cell within {@value #RAY_PAD} of the line from the eye to the clicked point. Only the ones that really hold a block
 *     matter.</li>
 * <li><b>The real plan.</b> The build is planned again in the real world, required to clear exactly those cells ({@link PlanInput#clear}) and nothing
 *     else, and checked by the independent validator. If a block ends up MANUAL that the optimistic plan could place (the terrain that stayed changed
 *     something the optimistic plan did not see), the clearable cells around it join the set and it is planned again - at most {@value #MAX_ROUNDS} times;
 *     if that still is not enough, or the plan is rejected by the validator, the answer is the FULL plan (so IN_THE_WAY is never worse than FULL, only
 *     sometimes as expensive).</li>
 * </ol>
 * Every plan this returns has been through the validator, and every cell the real plan clears is one it is REQUIRED to clear ({@code clear}), so the
 * validator's "everything asked to be empty is empty" check covers it too.
 */
public final class InTheWay {
    private InTheWay() {
    }

    /** Extra reach of the "line of sight" cells around the eye-to-hit segment (the planner's own rays stray up to 0.25 from it; see Planner.TUBE). */
    static final double RAY_PAD = 0.3;
    static final int MAX_ROUNDS = 3;

    /**
     * What the plan for the given input came to.
     *
     * @param input       the input the plan was made for (with the cells IN_THE_WAY decided to clear as {@code clear}); validate against THIS one
     * @param plan        the plan
     * @param validation  the independent check of {@code plan} against {@code input}
     * @param cleared     how many cells that hold a block the plan clears (BREAK_WORLD CLEAR / COLLATERAL steps' cells and stays)
     * @param candidates  how many cells FULL would have had to clear (the clearable cells that hold something)
     * @param rounds      real plans made (1 = the first was enough)
     * @param fullPlan    the FULL plan was used (the rounds did not converge, or the mode is not IN_THE_WAY)
     * @param note        one sentence for the log
     */
    public record Result(PlanInput input, Plan plan, PlanValidator.Result validation, int cleared, int candidates, int rounds, boolean fullPlan, String note) {
    }

    /** Plans the build in whatever mode the config says (the entry point everything outside the planner's own tests calls). */
    public static Result plan(PlanInput in) {
        if (in.config().clearMode() != PlannerConfig.ClearMode.IN_THE_WAY) return plain(in, "Clear area is not IN_THE_WAY");
        Set<Pos> solid = holding(in);
        if (solid.isEmpty()) return plain(in, "IN_THE_WAY: nothing in the boxes holds a block, nothing to clear");

        // 1. the optimistic plan: every clearable cell is empty
        Set<Pos> mask = new HashSet<>(solid);
        Pos f = in.playerFeet();
        for (int dy = -2; dy <= 1; dy++) mask.remove(new Pos(f.x(), f.y() + dy, f.z())); // (never the ground the player stands on)
        PlanInput optimistic = new PlanInput(in.targets(), new MaskedWorld(in.world(), mask), in.playerFeet(), in.config(), in.temps(), in.breakVetoes(),
            List.of(), List.of(), in.keep(), in.fluid(), in.expectedFluids(), in.refillHome(), in.deferredConstruction(), in.moveVetoes());
        Plan opt = new Planner(optimistic).plan();
        Set<Pos> optimisticManual = manualCells(opt);
        Set<Pos> use = usage(opt, in, mask);

        // 2. the real plans
        Result last = null;
        for (int round = 1; round <= MAX_ROUNDS; round++) {
            PlanInput cand = in.withClear(new ArrayList<>(use));
            Plan plan = new Planner(cand).plan();
            PlanValidator.Result v = PlanValidator.validate(cand, plan);
            Set<Pos> extra = new LinkedHashSet<>(manualCells(plan));
            extra.removeAll(optimisticManual);
            int cleared = countCleared(plan);
            String note = "IN_THE_WAY: cleared " + cleared + " of " + solid.size() + " cell(s) that FULL would clear, in " + round + " round(s)";
            last = new Result(cand, plan, v, cleared, solid.size(), round, false, note);
            if (!v.ok()) break; // a plan the referee rejects: never grown further, FULL below
            if (extra.isEmpty()) return last;
            // the terrain that stayed is in the way of something the optimistic plan did not see: the cells around those blocks join
            int radius = 2 * round + 1;
            int before = use.size();
            for (Pos e : extra) {
                for (Pos c : mask) {
                    if (Math.abs(c.x() - e.x()) <= radius && Math.abs(c.y() - e.y()) <= radius && Math.abs(c.z() - e.z()) <= radius) use.add(c);
                }
            }
            if (use.size() == before) break; // nothing new to clear: another round would be the same plan
        }

        // 3. FULL: everything that holds something is cleared (the same answer the FULL setting gives)
        PlanInput full = in.withClear(new ArrayList<>(solid));
        Plan plan = new Planner(full).plan();
        PlanValidator.Result v = PlanValidator.validate(full, plan);
        Result fullResult = new Result(full, plan, v, countCleared(plan), solid.size(), MAX_ROUNDS + 1, true,
            "IN_THE_WAY: the plan for the cells it needs was not complete, so every cell FULL would clear is cleared (" + solid.size() + ")");
        if (last != null && last.validation().ok() && (!v.ok() || last.plan().stats().manual() < plan.stats().manual())) return last; // the rounds' plan is the better one
        return fullResult;
    }

    private static Result plain(PlanInput in, String note) {
        Plan plan = new Planner(in).plan();
        return new Result(in, plan, PlanValidator.validate(in, plan), countCleared(plan), in.clear().size(), 1, false, note);
    }

    /** The cells of the boxes that hold a block or a fluid now (the ones FULL would clear); the cells that are targets never count. */
    private static Set<Pos> holding(PlanInput in) {
        Set<Pos> targets = new HashSet<>();
        for (Target t : in.targets()) targets.add(t.pos());
        Set<Pos> out = new LinkedHashSet<>();
        for (Pos c : in.clearable()) {
            if (targets.contains(c) || in.keep().contains(c)) continue;
            if (in.world().stateAt(c.x(), c.y(), c.z()) != 0 || !in.world().rulesAt(c.x(), c.y(), c.z()).equals(BlockRules.AIR)) out.add(c);
        }
        for (Pos c : in.clear()) { // (cells the caller already requires stay required)
            if (!targets.contains(c) && !in.keep().contains(c) && (in.world().stateAt(c.x(), c.y(), c.z()) != 0 || !in.world().rulesAt(c.x(), c.y(), c.z()).equals(BlockRules.AIR))) out.add(c);
        }
        return out;
    }

    private static Set<Pos> manualCells(Plan p) {
        Set<Pos> out = new HashSet<>();
        for (PlanStep s : p.steps()) if (s.type() == StepType.MANUAL) out.add(s.pos());
        return out;
    }

    /** Cells of the world the plan breaks for its own sake (a cell to clear that a break step empties, or that stays with its reason). */
    private static int countCleared(Plan p) {
        Set<Pos> cells = new HashSet<>();
        for (PlanStep s : p.steps()) {
            if (s.type() == StepType.BREAK_WORLD && (s.breakKind() == Plan.BreakKind.CLEAR || s.breakKind() == Plan.BreakKind.COLLATERAL)) cells.add(s.pos());
        }
        return cells.size();
    }

    // ================================================================================================ what a plan uses

    /**
     * The cells among {@code candidates} that {@code plan} uses: the cell of every step, the body of the player at every stand (feet, head, the jump of a
     * pillar), the cells of the walk between two consecutive stands (a corridor one cell wide on each side, from the lowest feet to the highest head), and
     * every cell within {@link #RAY_PAD} of the segment from the eye to the point that was clicked. An over-estimate is harmless (a few cells cleared that
     * were not needed); an under-estimate is caught by the rounds.
     */
    static Set<Pos> usage(Plan plan, PlanInput in, Set<Pos> candidates) {
        Set<Pos> used = new LinkedHashSet<>();
        Pos prev = null;
        for (PlanStep s : plan.steps()) {
            if (s.type() == StepType.MANUAL || s.stand() == null) continue;
            add(used, candidates, s.pos());
            Pos st = s.stand();
            for (int dy = 1; dy <= (s.jump() ? 4 : 3); dy++) add(used, candidates, new Pos(st.x(), st.y() + dy, st.z()));
            if (prev != null && !prev.equals(st)) corridor(used, candidates, prev, st);
            prev = st;
            if (Double.isNaN(s.px()) || s.face() == null) continue;
            double feet = st.y() + topOf(in, st) + (s.jump() ? PlayerModel.PILLAR_FEET_ABOVE_FLOOR : 0);
            double ey = feet + (s.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
            ray(used, candidates, s.px(), ey, s.pz(), s.hx(), s.hy(), s.hz());
        }
        return used;
    }

    /** The height of the surface a stand cell offers (a full block 1.0, a slab 0.5): the world's block there, or a target that is built there. */
    private static double topOf(PlanInput in, Pos st) {
        for (Target t : in.targets()) if (t.pos().equals(st)) return t.rules().standableTop() > 0 ? t.rules().standableTop() : 1.0;
        double top = in.world().rulesAt(st.x(), st.y(), st.z()).standableTop();
        return top > 0 ? top : 1.0;
    }

    private static void add(Set<Pos> used, Set<Pos> candidates, Pos c) {
        if (candidates.contains(c)) used.add(c);
    }

    private static void corridor(Set<Pos> used, Set<Pos> candidates, Pos a, Pos b) {
        int dx = b.x() - a.x(), dz = b.z() - a.z();
        int n = Math.max(Math.abs(dx), Math.abs(dz));
        int y0 = Math.min(a.y(), b.y()) + 1, y1 = Math.max(a.y(), b.y()) + 3;
        for (int i = 0; i <= n; i++) {
            int x = n == 0 ? a.x() : a.x() + Math.round((float) dx * i / n), z = n == 0 ? a.z() : a.z() + Math.round((float) dz * i / n);
            for (int ox = -1; ox <= 1; ox++) {
                for (int oz = -1; oz <= 1; oz++) {
                    if (ox != 0 && oz != 0) continue;
                    for (int y = y0; y <= y1; y++) add(used, candidates, new Pos(x + ox, y, z + oz));
                }
            }
        }
    }

    /** Every candidate cell whose box (grown by {@link #RAY_PAD}) the segment from the eye to the hit point meets. */
    private static void ray(Set<Pos> used, Set<Pos> candidates, double ex, double ey, double ez, double hx, double hy, double hz) {
        int x0 = (int) Math.floor(Math.min(ex, hx)) - 1, x1 = (int) Math.floor(Math.max(ex, hx)) + 1;
        int y0 = (int) Math.floor(Math.min(ey, hy)) - 1, y1 = (int) Math.floor(Math.max(ey, hy)) + 1;
        int z0 = (int) Math.floor(Math.min(ez, hz)) - 1, z1 = (int) Math.floor(Math.max(ez, hz)) + 1;
        for (int y = y0; y <= y1; y++) {
            for (int z = z0; z <= z1; z++) {
                for (int x = x0; x <= x1; x++) {
                    Pos c = new Pos(x, y, z);
                    if (candidates.contains(c) && touches(ex, ey, ez, hx, hy, hz, x, y, z, RAY_PAD)) used.add(c);
                }
            }
        }
    }

    /** Does the segment a-b meet the unit cell (cx, cy, cz) grown by {@code pad} on every side? (Slab method, as {@code Planner.segmentTouchesBox}.) */
    static boolean touches(double ax, double ay, double az, double bx, double by, double bz, int cx, int cy, int cz, double pad) {
        double t0 = 0, t1 = 1;
        double[] a = {ax, ay, az}, d = {bx - ax, by - ay, bz - az};
        int[] c = {cx, cy, cz};
        for (int i = 0; i < 3; i++) {
            double lo = c[i] - pad, hi = c[i] + 1 + pad;
            if (Math.abs(d[i]) < 1e-12) {
                if (a[i] < lo || a[i] > hi) return false;
            } else {
                double u0 = (lo - a[i]) / d[i], u1 = (hi - a[i]) / d[i];
                if (u0 > u1) {
                    double tmp = u0;
                    u0 = u1;
                    u1 = tmp;
                }
                if (u0 > t0) t0 = u0;
                if (u1 < t1) t1 = u1;
                if (t0 > t1) return false;
            }
        }
        return true;
    }

    /** The real world with some cells read as empty (the optimistic plan's world). */
    private record MaskedWorld(WorldView real, Set<Pos> mask) implements WorldView {
        @Override
        public BlockRules rulesAt(int x, int y, int z) {
            return mask.contains(new Pos(x, y, z)) ? BlockRules.AIR : real.rulesAt(x, y, z);
        }

        @Override
        public int stateAt(int x, int y, int z) {
            return mask.contains(new Pos(x, y, z)) ? 0 : real.stateAt(x, y, z);
        }
    }
}
