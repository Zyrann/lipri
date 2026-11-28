package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.Placer.Option;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The planner: builds the complete step list against a SIMULATED world before anything is touched in the real one.
 *
 * <h3>Idea in plain words</h3>
 * Every remaining block always holds a WITNESS: a stand the player can walk to, from which the block (or the neighbour it
 * will be clicked against) is within reach and in line of sight. A placement is only committed if, afterwards, every block
 * that had a witness still has one (the COMMIT RULE). Whatever cannot satisfy that goes through bounded backtracking, then
 * temporary scaffolds / helper blocks, then a MANUAL step with a precise reason. Nothing loops: every search has a budget.
 *
 * <h3>Efficiency</h3>
 * A commit only re-checks blocks near the changed cell (their rays and stands) plus blocks whose witness stand was lost
 * from the reachable set; the reachable set is recomputed only when the change touches it.
 */
public final class Planner {
    static final int TEMP_STATE = Grid.TEMP;
    /** Test hook: when true, rejected commits are explained in the plan log. */
    static boolean TRACE = false;
    /** Test hook: reproduces the OLD attempt (pure height-first order, no commit rule) so tests can show the failure it caused. */
    static boolean NAIVE = false;
    private static final int RAY = 6; // cells around a change whose witnesses could be affected

    final PlanInput in;
    final PlannerConfig cfg;
    final Grid g;
    final Walk walk;
    final Reach reach;
    final Placer placer;
    final PlacementPrecedence precedence;

    final Target[] targetAt;
    final boolean[] remaining;
    final BlockRules[] planned;
    final Option[] witness;
    final int[] witnessUse;
    /** Blocks with no direct witness that a temporary pillar can still reach (alive, but only via scaffold). */
    final boolean[] revivable;
    /** Pending targets whose access depends on a scaffold corridor, not a direct click. */
    private final Set<Integer> pillarUsers = new java.util.LinkedHashSet<>();

    private void setRevivable(int cell, boolean value) {
        revivable[cell] = value;
        if (value) pillarUsers.add(cell); else pillarUsers.remove(cell);
    }
    private Fallbacks fallbacks;

    Fallbacks fallbacks() {
        if (fallbacks == null) fallbacks = new Fallbacks(this);
        return fallbacks;
    }
    final int[] phaseCount = new int[Phase.values().length];
    int remainingCount;
    int cur;

    final List<PlanStep> steps = new ArrayList<>();
    final List<String> log = new ArrayList<>();
    int temps, overrides, backtracks, manual, checks;
    final long startNanos = System.nanoTime();
    private final long deadline;

    // ---- Stage 5 task 4: the fluid safety guard (FluidFlow). fluidEscapeNote() is the ONE oracle every commit path asks; it judges
    // the fluid against the FINISHED structure (see there), so its answer does not depend on when it is asked and both answers are
    // cached for good (an unsafe one only until a sealing block turns out to be MANUAL, see markManual). Detected mid-scan
    // (commitBest / commitCheapest, while `ready` is being iterated), an unsafe target is only QUEUED; drainFluidEscapes() turns
    // the queue into MANUAL steps where mutating `ready` and calling markManual (which itself wakes every parked candidate) is safe.
    private final java.util.Set<Integer> pendingFluidEscapes = new java.util.LinkedHashSet<>();
    private final java.util.Map<Integer, String> fluidUnsafe = new java.util.HashMap<>();
    private final Set<Integer> fluidConfirmedSafe = new HashSet<>();
    private int[] schematicBox; // minX, minY, minZ, maxX, maxY, maxZ (see insideSchematic)
    private Set<Integer> clearCellCache;
    private int[] fluidTargetCache;
    private java.util.BitSet fluidTargetBits;
    private final List<Target> waterPreparationTargets;
    private final List<Target> dryPreparationTargets;
    private final List<Target> concreteMachines;
    private final java.util.Map<Integer, Integer> dryTriedAt = new java.util.HashMap<>();
    private final java.util.BitSet concreteMachineAccess = new java.util.BitSet();
    private int concreteAccessVersion = -1;
    int preparingDry = -1;
    private int scaffoldBudget = 64;
    private boolean scaffoldBudgetReached;
    private boolean preferNearbyStands = true;

    boolean canAddScaffold() {
        if (g.tempCells < scaffoldBudget) return true;
        scaffoldBudgetReached = true;
        return false;
    }

    // candidates
    private final TreeSet<Long> ready = new TreeSet<>();
    private final long[] keyOf;
    private final boolean[] parked;
    private final int[] rejectedAt;
    /** Bumped whenever the simulated world, the player position or the witnesses change; a candidate rejected at the current value would be rejected again. */
    private int worldVersion;
    private final int[] rejectedWorld;
    private final int[] chunkVersion;
    private final int cx, cy, cz;
    private int version;
    private int startX, startZ;
    private final int[] seen;
    private int seenStamp;
    private final Set<Long> bans = new HashSet<>();

    // undo
    static final class Decision {
        int gridMark, stepsSize, curBefore, cell, logSize, overridesBefore;
        final List<int[]> restoredRemaining = new ArrayList<>();
        final List<Object[]> oldWitness = new ArrayList<>();
        java.util.BitSet concreteBefore;
    }

    private final ArrayList<Decision> decisions = new ArrayList<>();
    boolean lastRecomputed;
    private boolean macroCompare;

    public Planner(PlanInput in) {
        this.in = in;
        this.cfg = in.config();
        dryPreparationTargets = in.targets().stream().filter(t -> t.rules().traits().waterlogged()
            && t.rules().traits().dryPlacement() != null).toList();
        concreteMachines = in.targets().stream().filter(t -> t.rules().redstone().kind() == Redstone.Kind.DISPENSER).toList();
        // Water preparation runs between commits. Scanning every structural block
        // there turns an otherwise local planner into a quadratic whole-build scan.
        waterPreparationTargets = in.targets().stream().filter(t -> {
            WaterNeed need = t.rules().traits().waterNeed();
            return need == WaterNeed.FULL_CELL || need == WaterNeed.SOURCE;
        }).toList();
        int x0 = in.playerFeet().x(), x1 = x0, y0 = in.playerFeet().y() - 1, y1 = in.playerFeet().y(), z0 = in.playerFeet().z(), z1 = z0;
        // Both the starting floor and an optional refill floor belong to the
        // same bounds; recording the latter must not shift every grid ID.
        for (Target t : in.targets()) {
            Pos p = t.pos();
            x0 = Math.min(x0, p.x()); x1 = Math.max(x1, p.x());
            y0 = Math.min(y0, p.y()); y1 = Math.max(y1, p.y());
            z0 = Math.min(z0, p.z()); z1 = Math.max(z1, p.z());
        }
        // this build's scaffold from an earlier plan must be inside the grid, with the ground under it: otherwise the planner cannot see
        // it, cannot take it down (or pillar down it) and plans as if it were not there (Stage 4: a re-plan on a 8-high pillar)
        for (Pos p : in.temps()) {
            x0 = Math.min(x0, p.x()); x1 = Math.max(x1, p.x());
            y0 = Math.min(y0, p.y()); y1 = Math.max(y1, p.y());
            z0 = Math.min(z0, p.z()); z1 = Math.max(z1, p.z());
        }
        // the cells to clear (Stage 5) are part of the build's space too, with the terrain around them
        for (Pos p : in.clear()) {
            x0 = Math.min(x0, p.x()); x1 = Math.max(x1, p.x());
            y0 = Math.min(y0, p.y()); y1 = Math.max(y1, p.y());
            z0 = Math.min(z0, p.z()); z1 = Math.max(z1, p.z());
        }
        if (in.refillHome() != null) {
            Pos p = in.refillHome();
            x0 = Math.min(x0, p.x()); x1 = Math.max(x1, p.x());
            y0 = Math.min(y0, p.y()); y1 = Math.max(y1, p.y());
            z0 = Math.min(z0, p.z()); z1 = Math.max(z1, p.z());
        }
        int m = cfg.margin();
        g = new Grid(x0 - m, y0 - cfg.maxDrop() - 3, z0 - m, x1 + m, y1 + cfg.maxPillar() + 4, z1 + m);
        walk = new Walk(g, cfg.maxDrop());
        walk.setLowPassages(false);
        reach = new Reach(walk, g.size);
        placer = new Placer(g, walk, reach, cfg.effectiveReach());
        placer.setOptionFilter(this::canPourFrom);
        precedence = new PlacementPrecedence(this);
        for (BreakVeto v : in.breakVetoes()) {
            if (g.in(v.target().x(), v.target().y(), v.target().z()) && g.in(v.stand().x(), v.stand().y(), v.stand().z())) {
                g.vetoBreak(g.idx(v.target().x(), v.target().y(), v.target().z()), g.idx(v.stand().x(), v.stand().y(), v.stand().z()));
            }
        }
        for (MoveVeto v : in.moveVetoes()) {
            if (g.in(v.target().x(), v.target().y(), v.target().z()) && g.in(v.stand().x(), v.stand().y(), v.stand().z())) {
                g.vetoMove(g.idx(v.target().x(), v.target().y(), v.target().z()), g.idx(v.stand().x(), v.stand().y(), v.stand().z()));
            }
        }
        targetAt = new Target[g.size];
        remaining = new boolean[g.size];
        planned = new BlockRules[g.size];
        witness = new Option[g.size];
        witnessVerified = new boolean[g.size];
        witnessUse = new int[g.size];
        userHead = new int[g.size];
        userNext = new int[g.size];
        userPrev = new int[g.size];
        java.util.Arrays.fill(userHead, -1);
        revivable = new boolean[g.size];
        keyOf = new long[g.size];
        parked = new boolean[g.size];
        rejectedAt = new int[g.size];
        rejectedWorld = new int[g.size];
        java.util.Arrays.fill(rejectedWorld, -1);
        seen = new int[g.size];
        victimOf = new int[g.size];
        java.util.Arrays.fill(victimOf, -1);
        cx = (g.sx >> 3) + 3;
        cy = (g.sy >> 3) + 3;
        cz = (g.sz >> 3) + 3;
        chunkVersion = new int[cx * cy * cz];
        fx = (g.sx >> 2) + 3;
        fy = (g.sy >> 2) + 3;
        fz = (g.sz >> 2) + 3;
        fineVersion = new int[fx * fy * fz];
        deadline = startNanos + cfg.maxMillis() * 1_000_000L;
    }

    // ==================================================================== entry point

    /** For the tests of the redstone model: only the start-up, so the guard and the finished-structure view exist. */
    Planner initForTest() {
        init();
        return this;
    }

    public Plan plan() {
        init();
        while (remainingCount > 0) {
            if (budgetGone()) {
                giveUpAll();
                break;
            }
            preserveConcreteMachineAccess();
            if (prepareDryBlock(false)) continue;
            if (prepareAquaticWater()) continue;
            if (commitBest(true)) continue;
            if (prepareDryBlock()) continue;
            if (!deadEnd()) break;
        }
        // Second chance for the MANUAL blocks, in the final world: take the scaffolding down first, retry, and again as long as that
        // helps (scaffolding built while rescuing one block can stand in the way of the next; once it is down that one may work).
        if (!NAIVE) fallbacks().cleanupTemps();
        // Preserve the established standing-height construction order. A wider
        // crouched graph is a recovery tool for unfinished low passages.
        walk.setLowPassages(true);
        refillReach = null;
        refillRevision = -1;
        reach.recompute(cur);
        for (int round = 0; round < 4; round++) {
            int before = manual;
            // Cleanup can expose a cheap click. Try every such target before
            // spending the remaining rescue budget on a difficult helper macro.
            retryManuals(false, true);
            retryManuals(false);
            if (!NAIVE) fallbacks().cleanupTemps(); // scaffolding that stayed up comes down, the player ends on the ground
            retryManuals(false, true);
            if (manual == before || budgetGone()) break;
        }
        // Stage 6, redstone rule 4: TNT goes last of all - after the blocks the second-chance pass rescued too
        if (!NAIVE && cfg.confirmTnt()) {
            tntPass = true;
            try {
                retryManuals(true);
            } finally {
                tntPass = false;
            }
            retryManuals(false); // blocks that needed the TNT (rested on it) can be placed now
            fallbacks().cleanupTemps();
        }
        rediagnoseUnsafe();
        long ms = (System.nanoTime() - startNanos) / 1_000_000L;
        int placed = 0;
        for (PlanStep s : steps) if (s.type() == StepType.PLACE || s.type() == StepType.WATERLOG) placed++;
        Plan.Stats stats = new Plan.Stats(steps.size(), placed, temps, overrides, backtracks, manual, ms, checks);
        Plan result = new Plan(steps, stats, log, g.pos(startStand), g.pos(anchor));
        // Try a complete one-stack schedule first. A genuine need for more
        // scaffold must remain visible, rather than becoming an unjustified
        // "unreachable" label caused by the preferred material budget.
        if (scaffoldBudgetReached && manual > 0 && scaffoldBudget < Integer.MAX_VALUE && !Thread.currentThread().isInterrupted()) {
            // A speculative helper can hit the material cap even when every
            // final MANUAL is genuinely impossible. Do not repeat a whole valid
            // schedule solely because some discarded candidate wanted more dirt.
            // The referee keeps its own world, movement and ray implementation;
            // acceptance here cannot make the external replay less strict.
            if (com.smartbuilder.planner.validate.PlanValidator.validate(in, result).ok()) {
                log.add("SCAFFOLD BUDGET: the one-stack schedule independently validates; no unrestricted retry needed");
                var acceptedStats = new Plan.Stats(stats.steps(), stats.placed(), stats.temps(), stats.overrides(),
                    stats.backtracks(), stats.manual(), (System.nanoTime() - startNanos) / 1_000_000L, stats.candidateChecks());
                return new Plan(steps, acceptedStats, log, g.pos(startStand), g.pos(anchor));
            }
            Planner unconstrained = new Planner(in);
            unconstrained.scaffoldBudget = Integer.MAX_VALUE;
            unconstrained.preferNearbyStands = preferNearbyStands;
            Plan fallback = unconstrained.plan();
            var s = fallback.stats();
            var combined = new Plan.Stats(s.steps(), s.placed(), s.temps(), s.overrides(), s.backtracks(), s.manual(),
                ms + s.planningMillis(), checks + s.candidateChecks());
            fallback.log().add("SCAFFOLD BUDGET: a complete one-stack schedule was not found; reporting unrestricted access and material demand");
            return new Plan(fallback.steps(), combined, fallback.log(), fallback.startStand(), fallback.groundStand());
        }
        // Shorter approaches can visit the same surfaces in a different order.
        // If that ends in a scaffold-access cycle, retry the established stand
        // order once before accepting an unfinished cleanup. This is a fresh
        // simulated plan; no real-world placement has happened yet.
        if (preferNearbyStands && g.tempCells > 0 && !Thread.currentThread().isInterrupted()) {
            Planner ordinary = new Planner(in);
            ordinary.preferNearbyStands = false;
            ordinary.scaffoldBudget = scaffoldBudget;
            Plan reordered = ordinary.plan();
            java.util.Set<Pos> left = new java.util.HashSet<>(in.temps());
            for (PlanStep step : reordered.steps()) {
                if (step.type() == StepType.PLACE_TEMP) left.add(step.pos());
                else if (step.type() == StepType.BREAK_TEMP) left.remove(step.pos());
            }
            boolean recovered = left.isEmpty();
            Plan chosen = recovered ? reordered : result;
            var s = chosen.stats();
            var combined = new Plan.Stats(s.steps(), s.placed(), s.temps(), s.overrides(), s.backtracks(), s.manual(),
                ms + reordered.stats().planningMillis(), checks + reordered.stats().candidateChecks());
            var notes = new java.util.ArrayList<>(chosen.log());
            notes.add("CLEANUP REORDER: nearby stand order left " + g.tempCells + " temporary blocks; ordinary stand order "
                + (recovered ? "recovered complete cleanup" : "also left " + left.size() + " temporary blocks"));
            return new Plan(chosen.steps(), combined, notes, chosen.startStand(), chosen.groundStand());
        }
        return result;
    }

    /**
     * A block refused for a redstone reason whose gate has opened again by the end of the plan (what held it back was built after all) but which the
     * second-chance pass could not place either - a torch with nothing to hang on, a block with no face to click - is reported with its own reason, not
     * with a redstone rule that no longer applies (the independent check would rightly say the refusal is not justified).
     */
    private void rediagnoseUnsafe() {
        if (NAIVE) return;
        for (int i = 0; i < steps.size(); i++) {
            PlanStep s = steps.get(i);
            if (s.type() != StepType.MANUAL) continue;
            int t = g.idx(s.pos());
            if (targetAt[t] == null || !unfinishedCell(t)) continue;
            if (s.reason() == ManualReason.FLUID_ESCAPE) {
                // A later wall can make the pour safe while its physical click
                // still fails. Keep the actual final reason, not the old leak.
                fluidUnsafe.remove(t);
                fluidConfirmedSafe.remove(t);
                if (fluidEscapeNote(t) != null) continue;
                Fallbacks.Why why = fallbacks().diagnose(t);
                steps.set(i, PlanStep.manual(s.pos(), s.stateId(), s.phase(), why.reason(), why.note(), why.blockedBy()));
                continue;
            }
            if (s.reason() != ManualReason.UNSAFE_REDSTONE || rg == null) continue;
            if (targetAt[t].rules().redstone().kind() == Redstone.Kind.TNT && !cfg.confirmTnt()) continue; // (unconfirmed TNT stays what it is)
            boolean tnt = targetAt[t].rules().redstone().kind() == Redstone.Kind.TNT;
            boolean saved = tntPass, savedRetrying = retrying;
            tntPass = tnt; // (TNT is judged the way its own final pass judges it: blocks left to the owner do not hold it back)
            retrying = true; // (and so is every source: the second-chance pass has run, so blocks given up for now no longer hold it back)
            String held;
            try {
                held = redstoneNote(t);
            } finally {
                tntPass = saved;
                retrying = savedRetrying;
            }
            if (held != null) {
                if (!held.equals(s.note())) steps.set(i, PlanStep.manual(s.pos(), s.stateId(), s.phase(), s.reason(), held, s.blockedBy()));
                continue;
            }
            Fallbacks.Why w = fallbacks().diagnose(t);
            steps.set(i, PlanStep.manual(s.pos(), s.stateId(), s.phase(), w.reason(), w.note(), w.blockedBy()));
        }
    }

    /**
     * Second chance for every MANUAL block, in the FINAL world. A block that was given up on early (its neighbours were still
     * to be built, a scaffold spot was taken...) may be placeable once everything else is done. Repeats while it helps.
     */
    private void retryManuals(boolean tntPass) {
        retryManuals(tntPass, false);
    }

    private void retryManuals(boolean tntPass, boolean directOnly) {
        if (NAIVE) return; // the old attempt had no second chance
        retrying = true;
        directRetry = directOnly;
        boolean progress = true;
        while (progress && !budgetGone()) {
            progress = false;
            for (int i = 0; i < steps.size() && !budgetGone(); i++) {
                PlanStep s = steps.get(i);
                // FLUID_ESCAPE (LESSONS.md S5-7): a verdict on the FINISHED structure - retrying it without a new verdict only builds a scaffold pillar
                // to the fluid's spot for the guard to refuse again, and (worse) every such retry looked like progress, so the pass looped until the time
                // budget ran out: a 61-block plan came out as 514,940 steps. But the verdict may have been made while a wall block next to the fluid was
                // itself given up for a while (a hole lets the water out), and that hole was filled by this very pass (Bone Bottem, 2026-10-03: eight
                // trapdoors and a lava source "escaped" through holes that were rescued later, and the independent check disagreed): so a refused fluid
                // is judged AGAIN, once per state of the world, against the structure as it stands now, and only retried when that says it is safe.
                if (s.type() != StepType.MANUAL || s.reason() == ManualReason.OCCUPIED || s.reason() == ManualReason.BUDGET_EXCEEDED) continue;
                int t = g.idx(s.pos());
                // A source may first be labelled NO_LOS while a sealing wall is
                // itself manual. Once that wall is rescued, discard its old fluid
                // verdict too; the original diagnosis does not identify every gate.
                if (isFluidTarget(t) && !fluidSaferNow(t, i)) continue;
                if (targetAt[t] == null || !unfinishedCell(t) || stillHopeless(t, s)) continue;
                // TNT (Stage 6, redstone rule 4): only in its own pass at the very end, after everything else was rescued, and never without the owner's confirmation
                boolean isTnt = targetAt[t].rules().redstone().kind() == Redstone.Kind.TNT;
                if (isTnt != tntPass || (isTnt && !cfg.confirmTnt())) continue;
                // re-arm the block as the only remaining one
                worldVersion++; // (the redstone gate caches by world version, and what is remaining is part of it)
                remaining[t] = true;
                planned[t] = targetAt[t].rules();
                remainingCount++;
                phaseCount[targetAt[t].rules().phase().ordinal()]++;
                for (Face f : Face.ALL) {
                    int n = g.neighbor(t, f);
                    if (n >= 0 && remaining[n]) refresh(n);
                }
                refresh(t);
                unpark(t);
                bans.clear();
                // A recovered enclosure can expose a dry installation before
                // its final bucket click is possible. The second-chance pass
                // needs the same two-stage construction as the main loop.
                boolean installedDry = !directOnly && targetAt[t].rules().traits().dryPlacement() != null && prepareDryBlock();
                if (installedDry) progress = true;
                boolean ok = !fluidNotYet(t) && (commitBest(false) || !directOnly && fallbacks().rescue(t));
                if (ok && !remaining[t]) {
                    // "not remaining any more" is also what giving up on it AGAIN looks like (markManual appended a fresh MANUAL step
                    // for the same block): that is no rescue and must never count as progress, or the pass never ends
                    boolean marked = false;
                    for (int j = steps.size() - 1; j > i && !marked; j--) {
                        PlanStep later = steps.get(j);
                        marked = later.type() == StepType.MANUAL && later.pos().equals(s.pos());
                    }
                    steps.remove(s);
                    manual--;
                    i--;
                    if (!marked) progress = true;
                    continue;
                }
                // did not work: disarm again
                if (remaining[t]) {
                    worldVersion++;
                    if (keyOf[t] != 0) ready.remove(keyOf[t]);
                    keyOf[t] = 0;
                    parked[t] = false;
                    remaining[t] = false;
                    planned[t] = null;
                    remainingCount--;
                    phaseCount[targetAt[t].rules().phase().ordinal()]--;
                    setWitness(t, null);
                }
            }
        }
        retrying = false;
        directRetry = false;
        // a BLOCKED_BY block whose blocker was placed after all (above) has a stale reason: diagnose it again in the final world
        Set<Pos> stillManual = new HashSet<>();
        for (PlanStep s : steps) if (s.type() == StepType.MANUAL) stillManual.add(s.pos());
        for (int i = 0; i < steps.size(); i++) {
            PlanStep s = steps.get(i);
            if (s.type() != StepType.MANUAL || s.reason() != ManualReason.BLOCKED_BY) continue;
            if (stillManual.containsAll(s.blockedBy())) continue;
            int t = g.idx(s.pos());
            Fallbacks.Why w = fallbacks().diagnose(t);
            steps.set(i, PlanStep.manual(s.pos(), s.stateId(), s.phase(), w.reason(), w.note(), w.blockedBy()));
        }
    }


    private final java.util.Map<Integer, Integer> fluidReviewVersion = new java.util.HashMap<>();

    /**
     * A fluid was refused as FLUID_ESCAPE: judge it again against the structure as it stands now ({@link #finishedRulesAt}), forgetting the old verdict. True = it is safe
     * now. Still unsafe: the step's note is replaced by what the structure as it stands lets out (the report must name the escape of the final world, not of the moment
     * the block was first given up). Asked at most once per state of the world.
     */
    private boolean fluidSaferNow(int t, int stepIndex) {
        if (targetAt[t] == null || !unfinishedCell(t)) return false;
        Integer seen = fluidReviewVersion.get(t);
        if (seen != null && seen == worldVersion) return false; // already judged in this very world
        fluidReviewVersion.put(t, worldVersion);
        fluidUnsafe.remove(t);
        fluidConfirmedSafe.remove(t);
        String note = fluidEscapeNote(t);
        if (note == null) return true;
        PlanStep old = steps.get(stepIndex);
        if (!note.equals(old.note())) steps.set(stepIndex, PlanStep.manual(old.pos(), old.stateId(), old.phase(), ManualReason.FLUID_ESCAPE, note, old.blockedBy()));
        return false;
    }

    /**
     * A MANUAL block that cannot have become placeable: what it hangs on / rests on is still missing. (BLOCKED_BY alone is no proof:
     * a helper block may still give it another face, so those are retried.)
     */
    private boolean stillHopeless(int t, PlanStep s) {
        BlockRules r = targetAt[t].rules();
        if (r.attachTo() != null && r.traits().aquatic().soil() == AquaticPlacement.Soil.NONE) {
            int n = g.neighbor(t, r.attachTo());
            if (n < 0 || g.isAir(n) || !g.rulesOf(n).clickable()) return true;
        }
        if (r.needsSupport()) {
            int n = g.neighbor(t, Face.DOWN);
            if (n < 0 || g.isAir(n) || !g.rulesOf(n).fullSolid()) return true;
        }
        return false;
    }

    /** True during the second-chance pass (it may use the last part of the time budget). */
    /** The bounded final rescue pass; helper macros may temporarily use empty manual target cells. */
    boolean retrying;
    private boolean directRetry;

    boolean isRetrying() {
        return retrying;
    }
    private int startStand;

    int startStandForTest() {
        return startStand;
    }

    /** The whole planning time budget in nanoseconds (parts of it are set aside for the second-chance pass and for temporary pits). */
    long budgetNanos() {
        return deadline - startNanos;
    }

    boolean budgetGone() {
        if (Thread.currentThread().isInterrupted()) return true;
        // the main loop keeps the last fifth of the time for the second-chance pass over the MANUAL blocks
        // Keep the final twentieth for direct clicks exposed by cleanup. A
        // helper rescue must not consume the cheap final-world retry's budget.
        long end = retrying ? (directRetry ? deadline : startNanos + (deadline - startNanos) / 20 * 19)
            : startNanos + (deadline - startNanos) / 5 * 4;
        return steps.size() >= cfg.maxSteps() || System.nanoTime() > end;
    }

    // ==================================================================== init

    private void init() {
        // where the targets are: a replaceable block (grass, a flower, a snow layer) in a target cell is placed straight into, so the plan treats that cell
        // as free (Stage 5); every other block of the world is what it is
        java.util.Set<Long> targetCells = new java.util.HashSet<>();
        java.util.Map<Long, Integer> targetStates = new java.util.HashMap<>();
        for (Target t : in.targets()) {
            long key = cellKey(t.pos().x(), t.pos().y(), t.pos().z());
            targetCells.add(key);
            targetStates.put(key, t.stateId());
        }
        for (int i = 0; i < g.size; i++) {
            int x = g.x(i), y = g.y(i), z = g.z(i);
            BlockRules r = in.world().rulesAt(x, y, z);
            if (r != BlockRules.AIR && !r.equals(BlockRules.AIR)) {
                if (targetCells.contains(cellKey(x, y, z)) && r.isFluid()
                    && in.world().stateAt(x, y, z) != targetStates.get(cellKey(x, y, z))) {
                    g.fill(i, Grid.FLOW, r); // preserve real water depth for aquatic placement
                    continue;
                }
                if (r.replaceable() && targetCells.contains(cellKey(x, y, z))) continue;
                g.fill(i, in.world().stateAt(x, y, z), r);
            }
        }
        // scaffold left standing by an earlier plan of this build: scaffold again (usable, and taken down by the end)
        for (Pos p : in.temps()) {
            if (!g.in(p.x(), p.y(), p.z())) continue;
            int i = g.idx(p.x(), p.y(), p.z());
            if (!g.isAir(i)) g.set(i, TEMP_STATE, Fallbacks.SCAFFOLD);
        }
        // the cells of the build first (pillars and helpers never use them), what to do about them below
        for (Target t : in.targets()) {
            int i = g.idx(t.pos());
            if (targetAt[i] == null) targetAt[i] = t; // duplicate target position: first wins
            if (t.dryStateId() > 0 && g.stateOf(i) == t.dryStateId() && t.rules().traits().dryPlacement() != null)
                g.fill(i, Grid.DRY, t.rules().traits().dryPlacement());
        }
        try { startStand = findStartStand(); }
        catch (IllegalArgumentException blockedStanding) {
            walk.setLowPassages(true);
            startStand = findStartStand();
        }
        startX = g.x(startStand);
        startZ = g.z(startStand);
        cur = startStand;
        reach.recompute(cur);
        // the ground the player must always be able to return to: the start, or (if the build covers it) the nearest stands at its height.
        // A start ABOVE the ground (a re-plan while standing on the half-built build or on this build's scaffold) anchors to the ground below instead:
        // the lowest level with a real walking area, nearest stand first. Otherwise "home" would be the roof he happens to stand on.
        anchorFrom(startStand);
        // Stage 5: break what has to go before anything is built - wrong blocks in target cells, terrain in the schematic's air cells
        ClearPhase clearing = new ClearPhase(this);
        clearing.run();
        if (clearing.broken > 0 || clearing.sealed > 0) anchorFrom(cur); // the phase moved him and may have taken floors away
        for (PlanStep stay : clearing.stays()) {
            steps.add(stay);
            manual++;
        }
        for (Target t : in.targets()) {
            int i = g.idx(t.pos());
            if (targetAt[i] != t) continue; // (a duplicate: the first one is the target)
            if (!g.isAir(i) && g.stateOf(i) == TEMP_STATE) {
                // Stage 6: a scaffold block of an earlier plan stands in a cell of the build (a helper for a hopper that faces another hopper, cut off
                // by a re-plan in the middle of that step): it comes down first (below), then the block is placed like any other
                tempsInTargets.add(i);
            } else if (!g.isAir(i) && g.stateOf(i) != Grid.DRY) {
                if (g.stateOf(i) == t.stateId()) continue; // already built
                if (stayed(clearing, i)) continue; // said by the clear phase, with its own reason
                steps.add(PlanStep.manual(t.pos(), t.stateId(), t.rules().phase(), ManualReason.OCCUPIED,
                    cfg.breakWrong() ? "another block is already there" : "another block is already there and breaking wrong blocks is switched off (setting allow-break-wrong-blocks)"));
                manual++;
                continue;
            }
            if (t.rules().redstone().kind() == Redstone.Kind.TNT && !cfg.confirmTnt()) {
                // Stage 6, redstone rule 4: TNT is never placed without the owner's explicit `/sb start confirm-tnt`
                steps.add(PlanStep.manual(t.pos(), t.stateId(), t.rules().phase(), ManualReason.UNSAFE_REDSTONE,
                    "TNT is only placed after you type /sb start confirm-tnt (it is then placed last of all, and only where nothing nearby could power it)"));
                manual++;
                continue;
            }
            remaining[i] = true;
            planned[i] = t.rules();
            remainingCount++;
            phaseCount[t.rules().phase().ordinal()]++;
        }
        if (!NAIVE) precedence.findOpenings();
        rg = new RedstoneGuard(this); // (needs the remaining set above)
        rg.recordBaseline();
        for (int i = 0; i < g.size; i++) {
            if (!remaining[i]) continue;
            Option o = placer.find(i, targetAt[i].rules(), cur, true, planned);
            setWitness(i, o);
        }
        for (int i = 0; i < g.size; i++) {
            if (remaining[i] && witness[i] == null) {
                setRevivable(i, fallbacks().scaffoldFeasible(i, false)); // blocks that nothing reaches yet are woken up when a stand appears near them
                if (revivable[i]) fallbacks().commitPillar(i);
            }
        }
        for (int i = 0; i < g.size; i++) if (remaining[i]) refresh(i);
        for (int i : tempsInTargets) if (g.stateOf(i) == TEMP_STATE) fallbacks().takeDownPillar(i); // (a checked step of its own; if it fails the second-chance pass retries the block)
    }

    /** Cells of the build that hold a scaffold block of an earlier plan at the start (see {@link #init}). */
    private final List<Integer> tempsInTargets = new ArrayList<>();

    private static long cellKey(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
    }

    /** Did the clear phase already report the block in this cell (a MANUAL step of its own with the reason)? */
    private boolean stayed(ClearPhase c, int cell) {
        for (PlanStep s : c.stays()) if (s.pos().equals(g.pos(cell))) return true;
        return false;
    }

    /**
     * (Re)computes the ground the player must always be able to return to, from the stand {@code from}: the round-trip reachable set, the anchor
     * and the ground stands. Called at the start and again after the clear phase moved the player.
     */
    private void anchorFrom(int from) {
        int keep = startStand;
        startStand = from; // groundAnchor reads "where he is now"
        reach.home = null;
        reach.recompute(from);
        anchor = groundAnchor(reach.nodes());
        groundStands.clear();
        for (int s : reach.nodes()) {
            // never a scaffold block: it is taken down before the end, so it cannot be the place he always gets back to
            if (g.y(s) <= g.y(anchor) && g.stateOf(s) != TEMP_STATE) groundStands.add(s);
            if (groundStands.size() >= 256) break;
        }
        startStand = keep;
        // from now on "reachable" means: he can get there AND back to the ground (a stand that would strand him does not count)
        reach.home = this::anchor;
        reach.recompute(from);
    }

    /** A step that breaks a block of the real world (Stage 5): what it was, why, and the click that does it. */
    PlanStep worldStep(int cell, int stateId, Plan.BreakKind kind, Option o) {
        Pos stand = g.pos(o.stand());
        return new PlanStep(StepType.BREAK_WORLD, g.pos(cell), stateId, Phase.STRUCTURE, stand, o.px(), o.pz(), o.sneak(), o.jump(), null, o.dir(), o.hx(), o.hy(), o.hz(),
            null, "", List.of(), kind);
    }

    /** Stands on one level that make it "the ground" (a small pit or a ledge is not). */
    static final int GROUND_MIN_STANDS = 9;

    /**
     * The home stand: where the player must always be able to get back to. Normally the start itself (it is on the lowest level with at
     * least {@link #GROUND_MIN_STANDS} reachable stands, so plans from the ground are unchanged). A start ABOVE the ground (a re-plan in
     * the middle of a build, on the half-built build or on this build's own scaffold) has two candidates and the LOWER one wins:
     * <ul>
     * <li>the floor under the scaffold column he stands on - pillaring down it is a way home that always exists (it can be the natural
     *     ground, or a block of the build the scaffold rests on);</li>
     * <li>the reachable stand nearest to him on the lowest level with a real walking area (scaffold blocks never count: they are taken
     *     down before the end, so they cannot be the place he gets back to).</li>
     * </ul>
     * (Stage 4 farm test: with only the second rule the home became a scaffold block and its own cleanup was impossible; with only the
     * first it became a block of the build 5 above the ground, though the ground was reachable.)
     */
    private int groundAnchor(int[] nodes) {
        int under = startStand;
        while (g.stateOf(under) == TEMP_STATE && g.y(under) > g.minY && g.stand[under - g.stepY] >= 0.999f) under -= g.stepY;
        int chain = under != startStand && g.stateOf(under) != TEMP_STATE ? under : -1;

        java.util.Map<Integer, Integer> perLevel = new java.util.HashMap<>();
        for (int s : nodes) if (g.stateOf(s) != TEMP_STATE) perLevel.merge(g.y(s), 1, Integer::sum);
        int ground = Integer.MAX_VALUE;
        for (java.util.Map.Entry<Integer, Integer> e : perLevel.entrySet()) {
            if (e.getValue() >= GROUND_MIN_STANDS && e.getKey() < ground) ground = e.getKey();
        }
        int walking = -1;
        if (ground != Integer.MAX_VALUE && ground < g.y(startStand)) {
            long bestD = Long.MAX_VALUE;
            for (int s : nodes) {
                if (g.y(s) != ground || g.stateOf(s) == TEMP_STATE) continue;
                long dx = g.x(s) - g.x(startStand), dz = g.z(s) - g.z(startStand);
                long d = dx * dx + dz * dz;
                if (d < bestD) {
                    bestD = d;
                    walking = s;
                }
            }
        }
        if (chain >= 0 && (walking < 0 || g.y(chain) < g.y(walking))) {
            log.add("START ON SCAFFOLD: the player starts at " + g.pos(startStand) + "; home is the floor under it at " + g.pos(chain));
            return chain;
        }
        if (walking >= 0) {
            log.add("START ABOVE THE GROUND: the player starts at " + g.pos(startStand) + "; home is the ground at " + g.pos(walking));
            return walking;
        }
        return startStand;
    }

    private int findStartStand() {
        Pos f = in.playerFeet();
        // dy = 0: the player stands ON a low block that fills his own feet cell (a repeater, a comparator, a carpet, a bottom slab: his feet
        // are inside that cell, above the block's top), so the floor is that cell. (Stage 4 brewer test: "no valid stand" for a player
        // standing on a repeater.)
        for (int dy = 0; dy <= cfg.maxDrop() + 3; dy++) {
            if (!g.in(f.x(), f.y() - dy, f.z())) break;
            int s = g.idx(f.x(), f.y() - dy, f.z());
            if (walk.valid(s)) return s;
            if (dy > 0 && !g.isPassable(s)) break; // hit a solid block that is not a valid stand: stop looking
        }
        throw new IllegalArgumentException("The player start " + f + " has no valid stand (no standable floor with free head room below it).");
    }

    // ==================================================================== witnesses

    void setWitness(int t, Option o) {
        Option old = witness[t];
        if (old != null) {
            witnessUse[old.stand()]--;
            int p = userPrev[t], n = userNext[t];
            if (p >= 0) userNext[p] = n; else userHead[old.stand()] = n;
            if (n >= 0) userPrev[n] = p;
        }
        witness[t] = o;
        witnessVerified[t] = false; // a new click has not passed the full check yet (see witnessValid)
        if (o != null) {
            witnessUse[o.stand()]++;
            int h = userHead[o.stand()];
            userPrev[t] = -1;
            userNext[t] = h;
            if (h >= 0) userPrev[h] = t;
            userHead[o.stand()] = t;
        }
    }

    /** Per stand: linked list of the targets whose current witness stands there (so a lost stand finds its users without scanning). */
    private final int[] userHead, userNext, userPrev;

    /** Per target: its CURRENT witness has passed the full check of {@link #witnessValid} at least once (cleared by {@link #setWitness}). */
    private final boolean[] witnessVerified;

    private boolean witnessValid(int t) {
        return witnessValid(t, null);
    }

    /**
     * Is target t's stored click (its witness) still good in the world as it is now?
     *
     * @param changed the cells that just changed ({@link #applyAndVerify}), or null when unknown (check everything). LESSONS.md S5-14: the
     *                full check is 13 line-of-sight walks (the planned eye, the eight corners of the eye slack, the four shaken rays of the
     *                quarter-degree test) and this runs for EVERY remaining block within {@link #RAY} cells of every change - about a third of
     *                the planning time of the 50,000 block farm. A click that already passed the full check can only stop being good if
     *                (a) its stand is no longer reachable or its neighbour is no longer clickable - both still asked below, every time - or
     *                (b) a changed cell touches one of its rays; when no changed cell comes near the ray the answer is the same as it was
     *                (see {@link #changeMayTouch}), so the 13 walks are skipped. The result is exactly the one the full check gives.
     */
    private boolean witnessValid(int t, int[] changed) {
        Option w = witness[t];
        if (w == null || !reach.contains(w.stand())) return false;
        // Reachability may use crouching through a low ceiling. That does not
        // certify a stored standing click at the same floor cell.
        if (walk.lowPassages() && !walk.poseClear(w.stand(), w.px(), w.pz(), w.sneak())) return false;
        if (g.isAir(w.neighbor()) && requiresConcreteAccess(t)) return false;
        // An eye ray can remain clear while a new ceiling blocks the jumping
        // body. Revalidate the same vanilla jump pose before retaining it.
        if (w.jump() && !w.equals(placer.jumpOption(t, targetAt[t].rules()))) return false;
        if (g.stateOf(t) == Grid.DRY) {
            if (g.rulesOf(t).interactive() && !w.sneak()) return false;
            double eye = walk.feet(w.stand()) + (w.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
            return w.neighbor() == t && canPourFrom(t, w)
                && placer.clear(w.px(), eye, w.pz(), w.hx(), w.hy(), w.hz(), t)
                && placer.steady(w.px(), eye, w.pz(), w.hx(), w.hy(), w.hz(), null,
                    t, t, w.dir().opposite(), g.rulesOf(t));
        }
        BlockRules nr = !g.isAir(w.neighbor()) ? g.rulesOf(w.neighbor()) : planned[w.neighbor()];
        if (nr == null || !nr.clickable()) return false;
        if (nr.interactive() && !w.sneak()) return false;
        // Placing the first chest half changes the second half's valid clicks,
        // even when it does not touch the old witness's line of sight.
        BlockRules clickRules = placer.rulesAtClick(t, targetAt[t].rules(), w.neighbor(), w.sneak());
        if (clickRules == null) return false;
        double ex = w.px(), ez = w.pz();
        double ey = walk.feet(w.stand()) + (w.jump() ? PlayerModel.PILLAR_FEET_ABOVE_FLOOR : 0) + (w.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
        if (changed != null && witnessVerified[t] && !changeMayTouch(g, w, ex, ey, ez, changed)) return true;
        int exempt = nr.faces() != null ? w.neighbor() : -1; // the hit point lies inside a block that is not a cube
        boolean ok = placer.clear(ex, ey, ez, w.hx(), w.hy(), w.hz(), exempt)
            && placer.steady(ex, ey, ez, w.hx(), w.hy(), w.hz(), clickRules, exempt, w.jump() ? -1 : w.neighbor(), w.dir().opposite(), nr);
        witnessVerified[t] = ok;
        return ok;
    }

    /**
     * Could a change in one of the cells {@code changed} alter the line of sight of witness w (eye at ex, ey, ez)? Every ray the full
     * check of {@link #witnessValid} traces lies within {@link #TUBE} of the segment from the planned eye to the hit point:
     * the eye-slack corners start at most 0.03 * sqrt(3) = 0.052 from it and end in the same hit point; the four shaken rays start at
     * the planned eye and end where a look turned by 0.25 degrees meets the clicked face's plane, which is at most 2 * D * theta / a'
     * = 0.178 blocks from the hit point for a reach D <= 5 and a ray that meets the plane at a component a' >= 0.245 (a ray closer to
     * parallel with the face is never skipped: it could land anywhere on the face). A cell whose box (padded by TUBE) does not meet that
     * segment cannot be met by any of those rays. Errs only towards "yes" (a full check that finds nothing changed is merely slow).
     */
    static boolean changeMayTouch(Grid g, Option w, double ex, double ey, double ez, int[] changed) {
        double hx = w.hx(), hy = w.hy(), hz = w.hz();
        if (!w.jump()) { // the quarter-degree shake test runs for this click (a jump placement has no clicked-face test)
            Face side = w.dir().opposite();
            double dx = hx - ex, dy = hy - ey, dz = hz - ez;
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double along = Math.abs(side.dx != 0 ? dx : side.dy != 0 ? dy : dz);
            if (len < 1e-9 || along < 0.25 * len || len > 5.0) return true;
        }
        for (int c : changed) {
            if (c == w.stand()) return true; // the floor under the eye changed: the eye itself may have moved
            if (segmentTouchesBox(ex, ey, ez, hx, hy, hz, g.x(c), g.y(c), g.z(c), TUBE)) return true;
        }
        return false;
    }

    /** How far from the eye-to-hit segment any ray of the full witness check can stray (see {@link #changeMayTouch}), with a margin. */
    private static final double TUBE = 0.25;

    /** Does the segment a-b meet the unit cell (cx, cy, cz) grown by {@code pad} on every side? (Slab method.) */
    private static boolean segmentTouchesBox(double ax, double ay, double az, double bx, double by, double bz, int cx, int cy, int cz, double pad) {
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

    // ==================================================================== candidate order

    /** Sort key: phase, pending dependencies, height, enclosure (inside-out), distance from start, tie bit, cell. */
    private long key(int t) {
        if (NAIVE) return ((long) Math.min(1023, g.y(t) - g.minY) << 46) | (t & 0xFFFFFFFFL); // old attempt: lowest layer first, nothing else
        BlockRules r = targetAt[t].rules();
        int dep = 0;
        for (Face f : r.dependsOnNeighbors()) {
            int n = g.neighbor(t, f);
            if (n >= 0 && remaining[n]) dep++;
        }
        int enc = 0;
        for (Face f : Face.ALL) {
            int n = g.neighbor(t, f);
            if (n < 0) continue;
            if (!g.isAir(n) ? !g.isPassable(n) : (remaining[n] && !planned[n].passable())) enc++;
        }
        int yrel = Math.min(1023, g.y(t) - g.minY);
        int dist = Math.min(1023, Math.abs(g.x(t) - startX) + Math.abs(g.z(t) - startZ));
        long h = (t * 0x9E3779B97F4A7C15L + cfg.seed() * 0xC2B2AE3D27D4EB4FL) >>> 63;
        return ((long) r.phase().ordinal() << 58) | ((long) Math.min(dep, 3) << 56) | ((long) yrel << 46)
            | ((long) (6 - enc) << 43) | ((long) dist << 33) | (h << 32) | (t & 0xFFFFFFFFL);
    }

    /** Makes the candidate set consistent for cell t (call whenever t or a neighbour changed). */
    void refresh(int t) {
        long old = keyOf[t];
        boolean isReady = remaining[t] && prerequisitesMet(t);
        if (old != 0) ready.remove(old);
        if (!isReady) {
            keyOf[t] = 0;
            return;
        }
        parked[t] = false;
        long k = key(t);
        keyOf[t] = k;
        ready.add(k);
    }

    boolean prerequisitesMet(int t) {
        if (!precedence.ready(t)) return false;
        if (g.stateOf(t) == Grid.DRY && targetAt[t].rules().traits().waterlogged()) return true;
        if (!g.isAir(t)) return false;
        BlockRules r = targetAt[t].rules();
        if (!aquaticReady(t)) return false;
        if (r.attachTo() != null && r.traits().aquatic().soil() == AquaticPlacement.Soil.NONE) {
            int n = g.neighbor(t, r.attachTo());
            if (n < 0 || g.isAir(n) || !g.rulesOf(n).clickable() || g.stateOf(n) == TEMP_STATE) return false; // never hang it on scaffold: it would drop when the scaffold goes
        }
        if (r.needsSupport()) {
            int n = g.neighbor(t, Face.DOWN);
            if (n < 0 || g.isAir(n) || !g.rulesOf(n).fullSolid() || g.stateOf(n) == TEMP_STATE) return false; // nor rest a falling block on it
        }
        for (Face d : Face.ALL) {
            if (!r.acceptsClickNeighbor(d)) continue;
            int n = g.neighbor(t, d);
            if (n >= 0 && !g.isAir(n) && AquaticPlacement.clickableFor(r, g.rulesOf(n))) return true;
        }
        return false;
    }

    private boolean unfinishedCell(int t) {
        return g.isAir(t) || g.stateOf(t) == Grid.DRY && targetAt[t].rules().traits().waterlogged();
    }

    // ==================================================================== committing

    /** Tries candidates in priority order; commits the first that keeps everything alive. */
    boolean commitBest(boolean gated) {
        preserveConcreteMachineAccess();
        drainFluidEscapes(); // safe here (before `ready` is touched this call); never inside the scans below - see queueFluidEscape
        int curPhase = currentPhase();
        lastRejects = 0;
        if (!NAIVE && cfg.efficiency().window() > 1 && commitCheapest(gated, curPhase)) return true;
        java.util.Iterator<Long> it = ready.iterator();
        while (it.hasNext()) {
            long k = it.next();
            int t = (int) (k & 0xFFFFFFFFL);
            if (bans.contains(banKey(t))) {
                lastRejects++;
                continue;
            }
            if (rejectedWorld[t] == worldVersion) { // the very same world was already tried for this block: same answer
                lastRejects++;
                continue;
            }
            if (gated && recentlyRefused(t)) {
                lastRejects++;
                continue;
            }
            if (fluidEscapeNote(t) != null) {
                it.remove();
                parked[t] = true;
                queueFluidEscape(t);
                continue;
            }
            if (fluidNotYet(t)) { // sealed in the finished build but its walls are not up yet: not now (stays a candidate)
                lastRejects++;
                continue;
            }
            if (redstoneNotYet(t)) continue; // a hard redstone rule (RedstoneGuard): not now, and not a "rejection" either - it must not start backtracking
            BlockRules r = targetAt[t].rules();
            Option o = findNow(t, r);
            if (TRACE) log.add("TRY " + g.pos(t) + " option=" + (o == null ? "none" : "stand " + g.pos(o.stand()) + " -> " + g.pos(o.neighbor())));
            if (o == null) {
                it.remove(); // parked candidates leave the ordered set so they are not rescanned every time
                parked[t] = true;
                continue;
            }
            if (!cfg.phaseOverride() && r.phase().ordinal() > curPhase) return false;
            if (tryPlace(t, o)) {
                if (r.phase().ordinal() > curPhase && !remaining[t]) {
                    overrides++;
                    log.add("PHASE_OVERRIDE: placed " + g.pos(t) + " (" + r.phase() + ") before the remaining " + Phase.values()[curPhase]
                        + " blocks because none of them could be placed without cutting off other blocks");
                }
                return true;
            }
            int victim = lastVictim;
            victimOf[t] = victim;
            lastRejects++;
            rejectedAt[t] = ++version;
            rejectedWorld[t] = worldVersion;
            markVersion(t);
            // Placing t would kill block v: v has to come first. Try v right away instead of re-trying every other candidate that
            // is blocked by the same v (a sealed room's ceiling waiting for the torches inside it) once per step.
            if (victim >= 0 && cfg.phaseOverride() && promote(victim, curPhase, 3)) return true;
        }
        return false;
    }

    /** Once a dispenser has a real placement corridor, an imagined future
     * hopper face cannot justify walling that corridor shut. Preserve a real
     * click (or a scaffold to a real face) through the ordinary commit rule. */
    private void preserveConcreteMachineAccess() {
        if (concreteAccessVersion == worldVersion) return;
        concreteAccessVersion = worldVersion;
        for (Target target : concreteMachines) {
            int t = g.idx(target.pos());
            if (!remaining[t]) { concreteMachineAccess.clear(t); continue; }
            if (!prerequisitesMet(t)) continue;
            Option actual = placer.find(t, target.rules(), cur, false, null, -1, true);
            if (actual == null) continue;
            if (TRACE && !concreteMachineAccess.get(t)) log.add("CONCRETE ACCESS " + target.pos() + " at step " + steps.size()
                + " stand=" + g.pos(actual.stand()) + " click=" + g.pos(actual.neighbor()) + " option=" + actual);
            concreteMachineAccess.set(t);
            if (!actual.equals(witness[t])) setWitness(t, actual);
            setRevivable(t, false);
        }
    }

    boolean requiresConcreteAccess(int t) {
        return concreteMachineAccess.get(t) || needsLastOpening(t);
    }

    private boolean needsLastOpening(int t) {
        // An unbuilt face cannot be the only placement certificate left in a closed shaft.
        // Once that face goes in, it may also close the last approach to the work.
        int pendingWall = 0;
        for (Face face : Face.ALL) {
            int n = g.neighbor(t, face);
            if (n < 0) return false;
            if (!g.isAir(n)) {
                if (!g.rulesOf(n).lineOfSightShape().isFullCube()) return false;
            } else if (planned[n] == null || !planned[n].lineOfSightShape().isFullCube() || ++pendingWall > 1) {
                return false;
            }
        }
        return pendingWall == 1;
    }

    /**
     * A way to place t from where the player can go now: the quick search, and - when the block is known to be placeable (it holds a
     * witness, which may have come from the thorough search: other positions inside a stand, other hit points) - the thorough one too.
     * Otherwise a block kept alive by a thorough witness looks unplaceable to the quick search, is parked, and the plan seals it in.
     * Only in a re-plan in the middle of a build (its scaffold still stands): the plans of a fresh build are the ones the whole test
     * suite (fuzz, farm, perf) has proven, and this search takes some of them to another order (one fuzz case then ended with scaffold
     * it could no longer take down); a re-plan has to place what the earlier plan left, so it tries harder.
     */
    private Option findNow(int t, BlockRules r) {
        Option o = placer.find(t, r, cur, false, null);
        // A concrete certificate may use an edge hit or a sneaking eye that the
        // quick search omits. Use that already-validated click when protecting
        // the corridor asks this target to be placed before its enclosing wall.
        if (o == null && requiresConcreteAccess(t)) {
            boolean valid = witnessValid(t);
            if (TRACE) log.add("CONCRETE REUSE " + g.pos(t) + " valid=" + valid + " revivable=" + revivable[t] + " witness=" + witness[t]);
            if (valid) o = witness[t];
        }
        if (o == null && witness[t] != null && !in.temps().isEmpty()) o = placer.find(t, r, cur, false, null, -1, true);
        return nearbyOption(t, r, o);
    }

    /** Compare nearby approaches without mining a route or giving up the current platform. */
    private Option nearbyOption(int t, BlockRules r, Option original) {
        if (!preferNearbyStands || original == null || original.stand() == cur) return original;
        double direct = Math.hypot(g.x(original.stand()) - g.x(cur), g.z(original.stand()) - g.z(cur))
            + Math.abs(g.y(original.stand()) - g.y(cur));
        if (direct > 3.6) return original;
        Placer walking = placer;
        if (g.tempCells > 0) {
            refreshReach0();
            if (!reach0.contains(original.stand())) return original;
            walking = placer0;
        }
        boolean previous = walk.descend;
        walk.descend = false;
        try {
            double travel = walking.travelCost(cur, original.stand());
            if (travel <= direct + 3) return original;
            Option nearby = walking.findByTravel(t, r, cur);
            if (nearby != null && walking.travelCost(cur, nearby.stand()) + 1e-6 < travel
                && canWalkBack(nearby.stand(), cur)) return nearby;
            return original;
        } finally {
            walk.descend = previous;
        }
    }

    /**
     * The bounded look-ahead of the cost-based choice: the next few candidates of the same phase (in the usual order) are compared by
     * how much work each is for the player from where he is now - moving to another spot, walking, climbing, and above all breaking
     * scaffold under his feet to get down - plus a small cost for being further back in the usual order. The cheapest one that keeps
     * every other block alive is placed. So a player standing somewhere places everything he can reach from there before moving on.
     * Returns false if fewer than two candidates could be compared (the ordinary loop then does exactly the same as before).
     */
    private boolean commitCheapest(boolean gated, int curPhase) {
        PlannerConfig.Efficiency e = cfg.efficiency();
        if (g.tempCells > 0) refreshReach0();
        List<Integer> cells = new ArrayList<>();
        List<Option> opts = new ArrayList<>();
        List<Double> costs = new ArrayList<>();
        int phase = -1, rank = 0;
        List<Integer> noSpot = new ArrayList<>();
        List<Integer> fluidEscape = new ArrayList<>();
        // Continue a connected edge before scanning the fixed order from the
        // original starting point again. These are only preferences: every
        // candidate still passes all dependency, phase and commit checks below.
        java.util.LinkedHashSet<Long> frontier = new java.util.LinkedHashSet<>();
        if (!ready.isEmpty()) {
            int first = (int) (ready.first() & 0xFFFFFFFFL);
            for (int i = steps.size() - 1; i >= 0; i--) {
                PlanStep previous = steps.get(i);
                if (previous.type() != StepType.PLACE) continue;
                Pos last = previous.pos();
                int cell = g.idx(last.x(), last.y(), last.z());
                for (Face direction : Face.HORIZONTAL) {
                    int neighbor = g.neighbor(cell, direction);
                    if (neighbor >= 0 && remaining[neighbor] && ready.contains(keyOf[neighbor])
                        && g.y(neighbor) == g.y(first)
                        && (targetAt[neighbor].rules().fullSolid() || targetAt[neighbor].rules().redstone().kind() == Redstone.Kind.DUST)
                        && targetAt[neighbor].stateId() == previous.stateId()
                        && targetAt[neighbor].rules().phase() == targetAt[first].rules().phase()
                        && placer.find(neighbor, targetAt[neighbor].rules(), cur, false, null, cur) != null) frontier.add(keyOf[neighbor]);
                }
                break;
            }
        }
        // Chain lazily: copying the complete ready set after each placement is
        // quadratic on large schematics.
        java.util.Iterator<Long> nearby = frontier.iterator(), ordinary = ready.iterator();
        Iterable<Long> candidates = () -> new java.util.Iterator<>() {
            public boolean hasNext() { return nearby.hasNext() || ordinary.hasNext(); }
            public Long next() { return nearby.hasNext() ? nearby.next() : ordinary.next(); }
        };
        java.util.Set<Integer> seenCandidates = new java.util.HashSet<>();
        for (long k : candidates) {
            if (cells.size() >= e.window()) break;
            int t = (int) (k & 0xFFFFFFFFL);
            if (!seenCandidates.add(t)) continue;
            if (bans.contains(banKey(t)) || rejectedWorld[t] == worldVersion || (gated && recentlyRefused(t))) {
                rank++;
                continue;
            }
            int ph = targetAt[t].rules().phase().ordinal();
            if (phase < 0) phase = ph;
            else if (ph != phase) break; // never mix phases here: a later phase only comes first through the ordinary loop's override
            if (victimOf[t] >= 0 && remaining[victimOf[t]]) { // placing it cut off that block last time: that one comes first
                rank++;
                continue;
            }
            if (fluidEscapeNote(t) != null) {
                rank++;
                fluidEscape.add(t); // queueFluidEscape does not touch `ready`, so it is fine mid-for-each; the removal below is not
                queueFluidEscape(t);
                continue;
            }
            if (fluidNotYet(t)) {
                rank++;
                continue;
            }
            if (redstoneNotYet(t)) {
                rank++;
                continue;
            }
            BlockRules r = targetAt[t].rules();
            Option o = g.tempCells > 0 ? placer0.find(t, r, cur, false, null) : null; // a spot reachable without breaking anything first
            if (o == null) o = findNow(t, r);
            if (o == null) {
                rank++;
                noSpot.add(t); // parked like in the ordinary loop, so it is not searched again every step
                continue;
            }
            cells.add(t);
            opts.add(o);
            costs.add(cost(o, rank++));
        }
        for (int t : noSpot) {
            ready.remove(keyOf[t]);
            parked[t] = true;
        }
        for (int t : fluidEscape) {
            ready.remove(keyOf[t]);
            parked[t] = true;
        }
        if (cells.size() < 2) return false;
        if (!cfg.phaseOverride() && phase > curPhase) return false;
        Integer[] order = new Integer[cells.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Double.compare(costs.get(a), costs.get(b)));
        for (int i : order) {
            int t = cells.get(i);
            if (tryPlace(t, opts.get(i))) {
                if (phase > curPhase && !remaining[t]) {
                    overrides++;
                    log.add("PHASE_OVERRIDE: placed " + g.pos(t) + " (" + targetAt[t].rules().phase() + ") before the remaining " + Phase.values()[curPhase]
                        + " blocks because none of them could be placed without cutting off other blocks");
                }
                return true;
            }
            victimOf[t] = lastVictim;
            rejectedAt[t] = ++version;
            rejectedWorld[t] = worldVersion;
            markVersion(t);
        }
        return false;
    }

    /**
     * Per candidate: the block that placing it would have cut off when the look-ahead last tried it (-1 = none). The look-ahead skips
     * it until that block is placed - otherwise it tries (and pays the full check for) the same doomed placement at every step. Only
     * the look-ahead uses this; the ordinary loop still tries every candidate, so no plan is lost by it.
     */
    private final int[] victimOf;

    /** The look (unit vector from the eye to the hit point) of a click made by option o, or null if the option has none. */
    private double[] lookOf(Option o) {
        double ex = o.px(), ez = o.pz();
        double ey = walk.feet(o.stand()) + (o.jump() ? PlayerModel.PILLAR_FEET_ABOVE_FLOOR : 0) + (o.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
        return unit(o.hx() - ex, o.hy() - ey, o.hz() - ez);
    }

    /** The look of the last click already in the plan (a PLACE / PLACE_TEMP / BREAK_TEMP step with a spot), or null before the first. */
    private double[] lastLook() {
        for (int i = steps.size() - 1, seen = 0; i >= 0 && seen < 6; i--, seen++) {
            PlanStep st = steps.get(i);
            if (st.stand() == null || Double.isNaN(st.px()) || st.type() == StepType.MANUAL) continue;
            int f = g.in(st.stand().x(), st.stand().y(), st.stand().z()) ? g.idx(st.stand().x(), st.stand().y(), st.stand().z()) : -1;
            if (f < 0) continue;
            double ey = walk.feet(f) + (st.jump() ? PlayerModel.PILLAR_FEET_ABOVE_FLOOR : 0) + (st.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
            return unit(st.hx() - st.px(), st.hy() - ey, st.hz() - st.pz());
        }
        return null;
    }

    private static double[] unit(double x, double y, double z) {
        double len = Math.sqrt(x * x + y * y + z * z);
        return len < 1e-9 ? null : new double[]{x / len, y / len, z / len};
    }

    /** Degrees between two unit vectors. */
    static double angleDeg(double[] a, double[] b) {
        double dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot))));
    }

    /** Work for the player to do a step from option o (see {@link PlannerConfig.Efficiency}); rank = place in the usual order. */
    double cost(Option o, int rank) {
        PlannerConfig.Efficiency e = cfg.efficiency();
        double c = e.order() * rank;
        int s = o.stand();
        if (e.turn() > 0) {
            double[] prev = lastLook(), now = lookOf(o);
            if (prev != null && now != null) c += e.turn() * angleDeg(prev, now) * (s == cur ? 1.0 : 0.25);
        }
        if (s != cur) {
            c += e.stand() + e.walk() * placer.travelCost(cur, s) + e.height() * Math.abs(g.y(s) - g.y(cur));
        }
        if (needsDescent(s)) c += e.descend() * Math.max(1, g.y(cur) - g.y(s));
        else if (g.y(s) < g.y(cur) - 1 && !canWalkBack(s, cur)) {
            // a one-way drop (off a pillar top, down from a wall): the height is given up, and getting back up costs new scaffold
            c += e.descend() * (g.y(cur) - g.y(s));
        }
        return c;
    }

    /** Places the block that another candidate would have killed (and, if that fails too, the block that one would kill). */
    private boolean promote(int v, int curPhase, int depth) {
        if (!remaining[v] || keyOf[v] == 0 || bans.contains(banKey(v)) || rejectedWorld[v] == worldVersion) return false;
        // fluid-unsafe: leave v exactly as commitBest found it (still in `ready`, not parked) - the ordinary scan will reach it, find
        // the same (cached) answer and do the actual give-up there, where mutating `ready` and calling markManual is safe; this call is
        // still inside commitBest's own iteration of that same set.
        if (fluidEscapeNote(v) != null || fluidNotYet(v) || redstoneNotYet(v)) return false;
        BlockRules r = targetAt[v].rules();
        Option o = findNow(v, r);
        if (o == null) return false;
        if (tryPlace(v, o)) {
            if (r.phase().ordinal() > curPhase && !remaining[v]) {
                overrides++;
                log.add("PHASE_OVERRIDE: placed " + g.pos(v) + " (" + r.phase() + ") before the remaining " + Phase.values()[curPhase]
                    + " blocks because none of them could be placed without cutting off other blocks");
            }
            return true;
        }
        int next = lastVictim;
        rejectedAt[v] = ++version;
        rejectedWorld[v] = worldVersion;
        markVersion(v);
        return depth > 1 && next >= 0 && next != v && promote(next, curPhase, depth - 1);
    }

    private long banKey(int t) {
        return ((long) steps.size() << 32) | t;
    }

    void unpark(int t) {
        if (!parked[t]) return;
        parked[t] = false;
        if (keyOf[t] != 0) ready.add(keyOf[t]);
    }

    int currentPhase() {
        for (int i = 0; i < phaseCount.length; i++) if (phaseCount[i] > 0) return i;
        return phaseCount.length - 1;
    }

    private int chunkOf(int x, int y, int z) {
        return (((y - g.minY) >> 3) + 1) * cx * cz + (((z - g.minZ) >> 3) + 1) * cx + ((x - g.minX) >> 3) + 1;
    }

    /**
     * Was t refused by the commit rule, and nothing changed since close to it or to the block it would have cut off (within about 8
     * blocks)? Then trying it again would be refused again: skipped in the gated pass. (Not trying it can never make a plan wrong:
     * before any backtracking or fallback every candidate is tried again without this filter.)
     */
    private boolean recentlyRefused(int t) {
        if (rejectedAt[t] == 0) return false;
        if (fineNear(t) > rejectedAt[t]) return false;
        int v = victimOf[t];
        return v < 0 || !remaining[v] || fineNear(v) <= rejectedAt[t];
    }

    /** Change counters on a grid of 4-block chunks (for {@link #recentlyRefused}). */
    private final int[] fineVersion;
    private final int fx, fy, fz;

    private int fineOf(int x, int y, int z) {
        return (((y - g.minY) >> 2) + 1) * fx * fz + (((z - g.minZ) >> 2) + 1) * fx + ((x - g.minX) >> 2) + 1;
    }

    int fineNearVersion(int t) {
        return fineNear(t);
    }

    /** The newest change counter of the 4-block chunks around t (everything within 4 blocks, some up to 8). */
    private int fineNear(int t) {
        int best = 0, x = g.x(t), y = g.y(t), z = g.z(t);
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int xx = x + dx * 4, yy = y + dy * 4, zz = z + dz * 4;
                    if (xx < g.minX - 4 || zz < g.minZ - 4 || yy < g.minY - 4) continue;
                    int c = fineOf(xx, yy, zz);
                    if (c >= 0 && c < fineVersion.length) best = Math.max(best, fineVersion[c]);
                }
            }
        }
        return best;
    }

    void markVersion(int cell) {
        fineVersion[fineOf(g.x(cell), g.y(cell), g.z(cell))] = version + 1;
        chunkVersion[chunkOf(g.x(cell), g.y(cell), g.z(cell))] = ++version;
    }

    /** The newest change counter of the chunks around t (anything that changed near t since a given counter value?). */
    int nearVersion(int t) {
        int best = 0;
        int x = g.x(t), y = g.y(t), z = g.z(t);
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int xx = x + dx * 8, yy = y + dy * 8, zz = z + dz * 8;
                    if (xx < g.minX - 8 || zz < g.minZ - 8 || yy < g.minY - 8) continue;
                    int c = chunkOf(xx, yy, zz);
                    if (c >= 0 && c < chunkVersion.length) best = Math.max(best, chunkVersion[c]);
                }
            }
        }
        return best;
    }

    /** Current value of the change counter (see {@link #nearVersion}). */
    /** Counts every commit, undo and MANUAL (see {@link Fallbacks} back-off). */
    int worldVersionNow() {
        return worldVersion;
    }

    /** Something the candidates' cached answers depend on changed without a placement (a rule was relaxed): they are asked again. */
    void bumpWorldVersion() {
        worldVersion++;
    }

    int versionNow() {
        return version;
    }

    /**
     * For the fallbacks: place t with option o if the commit rule holds. BUG FOUND the same day task 4 was written: this is the ONLY
     * other place besides commitBest/commitCheapest/promote that ever calls the underlying tryPlace, so a fluid check added only to
     * the three commitBest-family call sites silently never ran for a target the fallbacks place (LESSONS.md S5-6). Called from
     * outside any `ready` iteration (handle()/rescue() run between commitBest calls, never during one), so markManual can be called
     * directly here. handle() has already refused every unsafe fluid before it gets this far (refuseUnsafeFluids), so this is the
     * last line of defence; true means "handled", which handle() counts as progress and the second-chance pass does NOT (see
     * retryManuals: giving up on a block again is not a rescue).
     */
    boolean placeIfSafe(int t, Option o) {
        String fluidNote = fluidEscapeNote(t);
        if (fluidNote != null) {
            markManual(t, ManualReason.FLUID_ESCAPE, fluidNote);
            return true;
        }
        if (fluidNotYet(t)) return false; // its walls are not up yet: not now
        if (redstoneNotYet(t)) return false; // a hard redstone rule: not now (handle() refuses it for good when nothing else is left)
        return tryPlace(t, o);
    }

    // ---- Stage 6: the hard redstone rules (RedstoneGuard). Like the fluid guard, ONE oracle asked at every commit path (R45): commitBest, commitCheapest,
    // promote, placeIfSafe and the fallbacks' placeWith all call redstoneNotYet(); a target the rules refuse for good is marked MANUAL(UNSAFE_REDSTONE).

    private RedstoneGuard rg;

    private Set<Integer> fluidRefusedCells = new HashSet<>();
    private int fluidRefusedAt = -1;

    /** Was the block at cell c given up on by the fluid guard (a named limit, MANUAL FLUID_ESCAPE)? Rebuilt when a block is given up or rescued. */
    boolean fluidRefused(int c) {
        if (fluidRefusedAt != manual) {
            Set<Integer> cells = new HashSet<>();
            for (PlanStep st : steps) if (st.type() == StepType.MANUAL && st.reason() == ManualReason.FLUID_ESCAPE) cells.add(g.idx(st.pos()));
            fluidRefusedCells = cells;
            fluidRefusedAt = manual;
        }
        return fluidRefusedCells.contains(c);
    }

    /** True during the final rescue pass of the TNT (Stage 6): every other block has had its second chance, so one left to the owner no longer holds TNT back. */
    boolean tntPass;

    RedstoneGuard redstone() {
        return rg;
    }

    /**
     * May a temporary block (scaffold, a helper, a pillar) go into cell c: it is empty, no part of the build, not a cell that an observer watches
     * (a block put there and taken away again would make the observer fire, even though the cell ends up as it was), and not a cell where the block
     * would carry power into a machine that must not fire yet (a scaffold block is a conductor).
     */
    boolean tempCellFree(int c) {
        Pos home = in.refillHome();
        if (home != null && g.x(c) == home.x() && g.z(c) == home.z() && g.y(c) >= home.y() && g.y(c) <= home.y() + 2) return false;
        return g.isAir(c) && targetAt[c] == null && !(rg != null && (rg.isWatched(c) || rg.scaffoldFires(c)));
    }

    /** Null when the hard redstone rules let target t be placed now; else why not (positions of the blocks involved). */
    String redstoneNote(int t) {
        if (targetAt[t].rules().redstone().isSource()) {
            for (int fluid : fluidTargetCells()) {
                if (fluid != t && g.stateOf(fluid) != targetAt[fluid].stateId())
                    return "a power source waits until every fluid is built (missing " + g.pos(fluid) + ")";
            }
        }
        return rg == null ? null : rg.gate(t);
    }

    boolean redstoneNotYet(int t) {
        return redstoneNote(t) != null;
    }

    /**
     * Gives up (MANUAL, UNSAFE_REDSTONE) on ONE of the given targets whose redstone gate does not open: the plan is at a dead end, so nothing else
     * can change it. The block is left out entirely - the rules say never to build it silently. Returns true if it marked one.
     */
    boolean refuseUnsafeRedstone(List<Integer> gated) {
        for (int t : gated) {
            if (!remaining[t]) continue;
            String note = redstoneNote(t);
            if (note == null) continue;
            markManual(t, ManualReason.UNSAFE_REDSTONE, note);
            return true;
        }
        return false;
    }

    /** Places target t with option o if the commit rule holds; otherwise leaves everything unchanged. */
    private boolean tryPlace(int t, Option o) {
        if (!precedence.ready(t)) return false;
        if (!aquaticReady(t)) return false;
        if (!canPourFrom(t, o)) return false;
        Traits fluidTraits = targetAt[t].rules().traits();
        if ((fluidTraits.waterlogged() || fluidTraits.fluid() == Fluid.WATER)
            && !refillAccessible(o.stand())) return fallbacks().placeWithRefillAccess(t, o);
        checks++;
        if (TRACE) log.add("TRYPLACE " + g.pos(t));
        Target tg = targetAt[t];
        Decision d = beginDecision(t);
        // the only way to that spot may be down a scaffold pillar: break it under the feet first (part of this decision)
        int[] down = descendTo(o.stand());
        if (down == null) {
            undoPartial(d);
            return false;
        }
        if (down.length > 0) {
            o = placer.find(t, tg.rules(), o.stand(), false, null, o.stand(), true); // the click again, in the world without those blocks
            if (o == null) {
                undoPartial(d);
                return false;
            }
        }
        boolean touch = down.length > 0 || touchesReach(t);
        simulateTarget(t);
        remaining[t] = false;
        int newCur = o.jump() && walk.valid(t) ? t : o.stand(); // after a jump placement the player stands on the new block
        if ((fluidTraits.waterlogged() || fluidTraits.fluid() == Fluid.WATER) && !refillAccessible(newCur)) {
            remaining[t] = true;
            undoPartial(d);
            return false;
        }
        int[] changed = g.changedSince(d.gridMark);
        if (changed.length > down.length + 1) touch = true;
        List<Object[]> updates = applyAndVerify(changed, touch, newCur, t);
        if (updates == null) {
            // Placed from that spot, the block walls the player in (e.g. he stood in a pocket under the build). The same block may be
            // fine from another spot: remember, in the world with the block, the spots that still have a way home.
            boolean retry = lastEscapeFail && !retryingSafe && computeSafeAfter();
            int blocker = retryingSafe ? -1 : lastTempBlocker;
            g.rollback(d.gridMark);
            while (steps.size() > d.stepsSize) removeLastStep();
            remaining[t] = true;
            if (lastRecomputed) reach.revert();
            if (blocker >= 0 && g.stateOf(blocker) == TEMP_STATE && fallbacks().takeDownPillar(blocker)) {
                // A scaffold pillar that this block would wall in is not needed badly enough: it comes down (a checked step of
                // its own - nothing that still needs it may die), then the block is tried again.
                Option again = placer.find(t, tg.rules(), cur, false, null, -1, true);
                if (again == null) return true; // the pillar is down (progress); the block waits for its turn
                retryingSafe = true;
                try {
                    tryPlace(t, again);
                } finally {
                    retryingSafe = false;
                }
                return true;
            }
            if (retry) {
                Option alt = safeOption(t, tg.rules());
                if (alt != null && alt.stand() != o.stand()) {
                    retryingSafe = true;
                    try {
                        return tryPlace(t, alt);
                    } finally {
                        retryingSafe = false;
                    }
                }
            }
            return false;
        }
        finishCommit(d, t, updates, newCur);
        for (int c : changed) markVersion(c); // scaffold broken on the way changed the world there too
        steps.add(stepOf(o.neighbor() == t ? StepType.WATERLOG : StepType.PLACE, t, tg.stateId(), tg.rules().phase(), o));
        return true;
    }

    /** Reserve both the dry installation and the later bucket ray before a lid
     * can close either. This remains a pending fluid target until WATERLOG. */
    private boolean prepareDryBlock() {
        return prepareDryBlock(true);
    }

    private boolean prepareDryBlock(boolean allowScaffold) {
        for (Target target : dryPreparationTargets) {
            int t = g.idx(target.pos());
            if (!remaining[t] || !g.isAir(t) || !precedence.ready(t) || bans.contains(banKey(t))
                || dryTriedAt.getOrDefault(t, -1) == worldVersion) continue;
            if (redstoneNotYet(t) || fluidEscapeNote(t) != null) continue;
            BlockRules dry = target.rules().traits().dryPlacement();
            Option option;
            preparingDry = t;
            try { option = placer.find(t, dry, cur, false, null, -1, true); }
            finally { preparingDry = -1; }
            if (allowScaffold || option != null) dryTriedAt.put(t, worldVersion);
            if (option == null) {
                // A reserved future wet click may need a short access pillar.
                // Install its solid part while that corridor is still open.
                if (allowScaffold && (witness[t] != null || retrying) && fallbacks().prepareDry(t, dry)) return true;
                continue;
            }
            Decision decision = beginDecision(t);
            int[] down = descendTo(option.stand());
            if (down == null) { undoPartial(decision); continue; }
            if (down.length > 0) {
                preparingDry = t;
                try { option = placer.find(t, dry, option.stand(), false, null, option.stand(), true); }
                finally { preparingDry = -1; }
                if (option == null) { undoPartial(decision); continue; }
            }
            g.set(t, Grid.DRY, dry);
            int next = option.jump() && walk.valid(t) ? t : option.stand();
            int[] changed = g.changedSince(decision.gridMark);
            List<Object[]> updates = applyAndVerify(changed, true, next, t);
            Option bucket = updates == null ? null : placer.find(t, target.rules(), next, false, null, -1, true);
            boolean pillar = updates != null && bucket == null && fallbacks().scaffoldFeasible(t);
            if (updates == null || bucket == null && !pillar) {
                String refusal = updates == null ? "would lose " + (lastVictim < 0 ? "safe access" : g.pos(lastVictim))
                    : "no later bucket click";
                undoPartial(decision);
                reach.recompute(cur);
                if (TRACE) log.add("DRY REFUSED " + target.pos() + ": " + refusal);
                continue;
            }
            updates.add(new Object[]{t, bucket});
            steps.add(stepOf(StepType.PLACE_DRY, t, target.stateId(), dry.phase(), option));
            finishCommitNoTarget(decision, changed, updates, next);
            refresh(t);
            log.add("DRY INSTALL: " + target.pos() + "; bucket access reserved until its enclosure is complete");
            return true;
        }
        return false;
    }

    // ---- choosing a spot the player can still leave after the placement

    boolean aquaticReady(int t) {
        if (targetAt[t] == null) return true;
        return AquaticPlacement.ready(targetAt[t].rules(), g.pos(t), at ->
            g.in(at.x(), at.y(), at.z()) ? g.rulesOf(g.idx(at)) : BlockRules.AIR);
    }

    private boolean prepareAquaticWater() {
        if (waterPreparationTargets.isEmpty()) return false;
        BlockRules water = FlowHazards.rules(Fluid.WATER).withTraits(
            FlowHazards.rules(Fluid.WATER).traits().withFluid(Fluid.WATER, 0));
        for (Target target : waterPreparationTargets) {
            int t = g.idx(target.pos());
            WaterNeed need = target.rules().traits().waterNeed();
            if (!remaining[t] || !precedence.ready(t) || (need != WaterNeed.FULL_CELL && need != WaterNeed.SOURCE)
                || !g.isAir(t)) continue;
            Traits actual = g.rulesOf(t).traits();
            if (actual.fluid() == Fluid.WATER && (actual.fluidLevel() == 0 || need == WaterNeed.FULL_CELL && actual.fluidLevel() >= 8)) continue;
            if (fluidEscapeNote(t) != null || fluidNotYet(t) || redstoneNotYet(t)) continue;
            Option option = findNow(t, water);
            if (option == null || option.jump() || !canPourFrom(t, option) || !refillAccessible(option.stand())) {
                if (fallbacks().prepareWater(t, water)) return true;
                continue;
            }
            Decision decision = beginDecision(t);
            int[] down = descendTo(option.stand());
            if (down == null) { undoPartial(decision); continue; }
            if (down.length > 0) {
                option = placer.find(t, water, option.stand(), false, null, option.stand(), true);
                if (option == null) { undoPartial(decision); continue; }
            }
            simulateTarget(t);
            g.set(t, Grid.FLOW, water);
            if (!refillAccessible(option.stand())) { undoPartial(decision); continue; }
            int[] changed = g.changedSince(decision.gridMark);
            List<Object[]> updates = applyAndVerify(changed, true, option.stand(), -1);
            if (updates == null) {
                undoPartial(decision);
                if (lastRecomputed) reach.revert();
                continue;
            }
            finishCommitNoTarget(decision, changed, updates, option.stand());
            steps.add(stepOf(StepType.PREPARE_WATER, t, target.stateId(), Phase.FLUIDS, option));
            refresh(t);
            unpark(t);
            return true;
        }
        return false;
    }

    /** The same target/flow simulation for ordinary commits AND helper/pillar macros. */
    void simulateTarget(int t) {
        Target target = targetAt[t];
        g.set(t, target.stateId(), target.rules());
        if (!isFluidTarget(t)) return;
        Traits traits = target.rules().traits();
        Fluid kind = traits.waterlogged() ? Fluid.WATER : traits.fluid();
        BlockRules hazard = FlowHazards.rules(kind);
        Pos origin = target.pos();
        // The envelope reserves walking space; it does not certify a plant's water level.
        for (long encoded : FluidFlow.simulate(fluidCells(t, false), kind, origin.x(), origin.y(), origin.z(), p -> false).reached()) {
            Pos at = FluidFlow.decode(encoded);
            if (!g.in(at.x(), at.y(), at.z())) continue;
            int cell = g.idx(at);
            if (g.isAir(cell)) g.set(cell, Grid.FLOW, hazard);
        }
    }

    /** A pour cannot begin from a stand in its own flow, including an assisted placement. */
    private record PourFlow(long revision, FluidFlow.Result result) { }
    private final java.util.Map<Integer, PourFlow> pourFlows = new java.util.HashMap<>();
    private final java.util.Map<Integer, PourFlow> finishedPourFlows = new java.util.HashMap<>();
    private Reach refillReach;
    private long refillRevision = -1;
    private int refillHomeCell = -1;

    boolean refillAccessible(int stand) {
        // A carried bucket still needs a dry exit after the pour. Without a
        // marked refill source, reserve a walking return to the starting area.
        int home = in.refillHome() == null ? anchor() : g.idx(in.refillHome());
        if (home < 0) return true;
        if (refillReach == null) {
            Walk dry = new Walk(g, cfg.maxDrop());
            dry.setLowPassages(walk.lowPassages());
            dry.setDescend(false);
            refillReach = new Reach(dry, g.size);
        }
        if (refillRevision != g.revision() || refillHomeCell != home) {
            refillReach.home = () -> home;
            refillReach.recompute(home);
            refillRevision = g.revision();
            refillHomeCell = home;
        }
        return refillReach.contains(stand);
    }

    int[] refillStands() {
        refillAccessible(cur);
        return refillReach == null ? NONE : refillReach.nodes();
    }

    private FluidFlow.Result pourFlow(int t, Fluid kind) {
        PourFlow cached = pourFlows.get(t);
        if (cached != null && cached.revision() == g.fluidRevision()) return cached.result();
        Pos origin = targetAt[t].pos();
        FluidFlow.Result result = FluidFlow.simulate(fluidCells(t, false), kind, origin.x(), origin.y(), origin.z(), p -> false);
        pourFlows.put(t, new PourFlow(g.fluidRevision(), result));
        return result;
    }

    boolean canPourFrom(int t, Option o) {
        if (preparingDry == t) return true;
        if (!isFluidTarget(t)) return true;
        Traits traits = targetAt[t].rules().traits();
        Fluid kind = traits.waterlogged() ? Fluid.WATER : traits.fluid();
        FluidFlow.Result flow = pourFlow(t, kind);
        if (g.stateOf(t) == Grid.DRY && !flow.safe()) {
            PourFlow known = finishedPourFlows.get(t);
            if (known == null || known.revision() != g.fluidRevision()) {
                Pos origin = targetAt[t].pos();
                flow = FluidFlow.simulate(fluidCells(t, true), kind, origin.x(), origin.y(), origin.z(), p -> false);
                finishedPourFlows.put(t, new PourFlow(g.fluidRevision(), flow));
            } else flow = known.result();
        }
        // Optimistic witnesses may be searched before walls exist. The commit gates
        // already refuse that pour; testing thousands of speculative wet cells for
        // each eye pose would consume the planner budget before those walls are built.
        if (!flow.safe()) return true;
        double feet = g.stand[o.stand()] > 0 ? walk.feet(o.stand()) : g.y(o.stand()) + 1;
        double pad = kind == Fluid.LAVA ? 2 : 0;
        for (long encoded : flow.reached()) {
            Pos wet = FluidFlow.decode(encoded);
            if (o.px() + PlayerModel.WIDTH / 2 > wet.x() - pad && o.px() - PlayerModel.WIDTH / 2 < wet.x() + 1 + pad
                && o.pz() + PlayerModel.WIDTH / 2 > wet.z() - pad && o.pz() - PlayerModel.WIDTH / 2 < wet.z() + 1 + pad
                && feet + PlayerModel.HEIGHT > wet.y() - pad && feet < wet.y() + 1 + pad) {
                if (TRACE)
                    log.add("POUR_REJECT " + g.pos(t) + " stand=" + g.pos(o.stand()) + " wet=" + wet + " kind=" + kind);
                return false;
            }
        }
        return true;
    }

    private boolean retryingSafe;
    /** Stands from which the player can get back to the ground in the world AFTER a placement (see {@link #computeSafeAfter}). */
    private Reach safeAfter;
    private Placer safePlacer;

    /**
     * With the new block in the grid: the stands the player can get to from the ground and back (all of them can get home). Call
     * before undoing the placement; then {@link #safeOption} finds a way to place it from one of those that he can also get to now.
     */
    boolean computeSafeAfter() {
        int a = anchor();
        if (a < 0 || !walk.valid(a)) return false;
        if (safeAfter == null) {
            safeAfter = new Reach(walk, g.size);
            safePlacer = new Placer(g, walk, safeAfter, cfg.effectiveReach());
            safePlacer.setOptionFilter(this::canPourFrom);
        }
        safeAfter.home = () -> a;
        safeAfter.recompute(a);
        return safeAfter.count() > 0;
    }

    /** A way to place t (world without it again) from a stand that is reachable now and still has a way home once t is there. */
    Option safeOption(int t, BlockRules r) {
        safeAfter.retain(reach);
        return safePlacer.find(t, r, cur, false, null, -1, true);
    }

    /** Undoes grid changes and steps of a decision that never got to the commit check (nothing else was touched). */
    private void undoPartial(Decision d) {
        g.rollback(d.gridMark);
        while (steps.size() > d.stepsSize) removeLastStep();
    }

    // ==================================================================== scaffold pillars that stay up (pillar down = walking)

    /** The same walk graph without pillaring down: where the player can go WITHOUT breaking anything. */
    private Reach reach0;
    Placer placer0;
    private long reach0Revision = -1;
    private int reach0Cur = -1, reach0MainStamp = -1;
    private boolean reach0LowPassages;
    private int[] pathParent, pathMark, pathQueue;
    private int pathStamp;
    static final int[] NONE = new int[0];

    /** Recomputes the non-destructive reachable set from the player's position. */
    void refreshReach0() {
        if (reach0 == null) {
            reach0 = new Reach(walk, g.size);
            placer0 = new Placer(g, walk, reach0, cfg.effectiveReach());
        }
        if (reach0Revision == g.revision() && reach0Cur == cur && reach0MainStamp == reach.stamp
            && reach0LowPassages == walk.lowPassages()) return;
        boolean previous = walk.descend;
        walk.descend = false;
        try {
            reach0.recompute(cur);
        } finally {
            walk.descend = previous;
        }
        reach0Revision = g.revision();
        reach0Cur = cur;
        reach0MainStamp = reach.stamp;
        reach0LowPassages = walk.lowPassages();
        reach0.retain(reach); // and he must be able to get back to the ground from there (that may need pillaring down)
    }

    /** Would getting to stand s mean breaking temporary blocks under the player's feet? ({@link #refreshReach0} must be current.) */
    boolean needsDescent(int s) {
        return g.tempCells > 0 && reach0 != null && !reach0.contains(s);
    }

    /**
     * Before a step done from stand s: if the only way there is down a scaffold pillar, the player breaks the pillar blocks under his
     * feet (BREAK_BELOW steps; the blocks leave the world). Returns the cells broken (empty if none), or null if s is unreachable.
     */
    int[] descendTo(int s) {
        if (s == cur || g.tempCells == 0) return NONE;
        refreshReach0();
        if (reach0.contains(s)) return NONE;
        if (pathParent == null) {
            pathParent = new int[g.size];
            pathMark = new int[g.size];
            pathQueue = new int[g.size];
        }
        int[] path = walk.path(cur, s, pathParent, pathMark, ++pathStamp, pathQueue);
        if (path == null) return null;
        for (int i = 1; i < path.length; i++) {
            int floor = path[i - 1];
            if (path[i] == floor - g.stepY && g.stateOf(floor) == TEMP_STATE && g.moveVetoed(floor, floor)) return null;
        }
        int[] broken = new int[path.length];
        int n = 0;
        for (int i = 1; i < path.length; i++) {
            int a = path[i - 1], b = path[i];
            if (b == a - g.stepY && g.stateOf(a) == TEMP_STATE) {
                steps.add(stepOf(StepType.BREAK_TEMP, a, TEMP_STATE, Phase.STRUCTURE, underfoot(a)));
                temps++;
                g.clear(a);
                broken[n++] = a;
            }
        }
        return Arrays.copyOf(broken, n);
    }

    /** Breaking the block the player stands on: looking straight down at its top. */
    Option underfoot(int a) {
        return new Option(a, g.x(a) + 0.5, g.z(a) + 0.5, false, false, a, Face.UP, g.x(a) + 0.5, g.y(a) + 1.0, g.z(a) + 0.5);
    }

    // ---- never stranded: the player must always be able to get back to the ground (walking and pillaring down)

    private int anchor = -1;
    private final List<Integer> groundStands = new ArrayList<>();

    /** A stand at the start's height the player must always be able to get back to; -1 if the build covered all of them. */
    int anchor() {
        if (anchor >= 0 && !coveredForGood(anchor) && walk.valid(anchor)) return anchor;
        anchor = -1;
        // A descent may leave its bottom few scaffold blocks behind after a
        // legal sideways drop. Prefer clear ground beside that column over a
        // "home" point still physically underneath it.
        for (int s : groundStands) {
            if (!coveredForGood(s) && walk.valid(s)) { anchor = s; return anchor; }
        }
        for (int s : groundStands) {
            if (!coveredForGood(s)) {
                anchor = s;
                break;
            }
        }
        return anchor;
    }

    /** A stand made unusable by something other than temporary blocks (a temp can be pillared down, a target stays). */
    private boolean coveredForGood(int s) {
        if (g.stand[s] <= 0f) return true;
        int yf = g.y(s);
        for (int dy = 1; dy <= 2; dy++) {
            if (yf + dy >= g.minY + g.sy) return true;
            int c = s + dy * g.stepY;
            if (!g.passable[c] && g.stateOf(c) != TEMP_STATE) return true;
        }
        return false;
    }

    boolean escapeOk() {
        int a = anchor();
        return a < 0 || reach.contains(a);
    }

    /**
     * After the grid changed at {@code changed}: recompute reach if needed, then check that every LIVE block still has a
     * witness. Returns the witness updates to apply, or null if a live block would die.
     */
    List<Object[]> applyAndVerify(int[] changed, boolean touch, int newCur, int ignoreCell) {
        return applyAndVerify(changed, touch, newCur, ignoreCell, false);
    }

    /** @param macro compare with the reachable set saved before the macro ({@link Reach#saveBase}) instead of the previous recompute */
    /** The block whose death made the last applyAndVerify fail (-1 if it failed for another reason or did not fail). */
    int lastVictim = -1;

    /** The last {@link #applyAndVerify} failed because the player could not get back to the ground (not because a block died). */
    boolean lastEscapeFail;

    /** The scaffold block that the last {@link #applyAndVerify} found walled in (-1: that was not why it failed). */
    int lastTempBlocker = -1;

    List<Object[]> applyAndVerify(int[] changed, boolean touch, int newCur, int ignoreCell, boolean macro) {
        lastVictim = -1;
        lastEscapeFail = false;
        lastTempBlocker = -1;
        macroCompare = macro;
        // Stage 6, redstone rule 1: a block that a standing observer watches is never changed again - by a target, scaffold that goes in it, or a break
        if (rg != null && rg.changesFrozen(changed)) {
            if (TRACE) log.add("REJECT: a cell that a standing observer watches would change (" + g.pos(changed[0]) + ")");
            return null;
        }
        if (NAIVE) { // the old attempt: no look-ahead, just make sure the player still has somewhere to stand
            if (touch || newCur != cur) {
                lastRecomputed = true;
                reach.recompute(newCur);
                if (reach.count() == 0) return null;
            }
            return new ArrayList<>();
        }
        // A move to a stand the player can also walk back from leaves the reachable set unchanged (nothing else changed near it):
        // then the full recompute is skipped. If the way back is not found quickly, do the full recompute (always correct).
        boolean recomputed = touch || (newCur != cur && !canWalkBack(newCur, cur));
        lastRecomputed = recomputed;
        if (recomputed) {
            reach.recompute(newCur);
            if (reach.count() == 0) { if (TRACE) log.add("REJECT: no valid stand after changing " + g.pos(changed[0])); return null; }
            if (!escapeOk()) {
                if (TRACE) log.add("REJECT: the player could not get back to the ground after changing " + g.pos(changed[0]));
                lastEscapeFail = true;
                return null;
            }
        }
        int vs = ++seenStamp;
        List<Integer> affected = new ArrayList<>();
        for (int c : changed) collectNear(c, vs, affected, RAY, RAY + 2, RAY);
        if (recomputed) {
            for (int f : macro ? reach.baseNodes() : reach.prevNodes()) {
                if (reach.contains(f) || witnessUse[f] <= 0) continue;
                collectUsers(f, vs, affected);
            }
        }
        // A target can be many blocks above its certified pillar base. Nearby
        // target/ray checks and direct-witness users do not cover that base.
        // Recheck only indexed pillar users whose corridor or base changed.
        for (int t : pillarUsers) {
            if (remaining[t] && seen[t] != vs && !fallbacks().pillarUnaffected(t, changed)) {
                seen[t] = vs;
                affected.add(t);
            }
        }
        List<Object[]> updates = new ArrayList<>();
        for (int t : affected) {
            if (t == ignoreCell || !remaining[t]) continue;
            if (witness[t] == null && revivable[t] && fallbacks().pillarUnaffected(t, changed)) continue; // still alive by the same pillar
            if (witnessValid(t, changed)) continue;
            boolean optimistic = !requiresConcreteAccess(t);
            if (witness[t] == null && !revivable[t]) continue; // dormant: nothing can place it yet; unparkGained wakes it up when a stand appears
            Option o = placer.find(t, targetAt[t].rules(), newCur, optimistic, optimistic ? planned : null);
            if (o == null) {
                if (witness[t] != null || revivable[t]) {
                    // A speculative pillar cannot replace the last reachable opening in a nearly closed shaft.
                    // Other blocks remain live when a temporary pillar can reach them.
                    boolean feas = !needsLastOpening(t) && fallbacks().scaffoldFeasible(t);
                    if (feas) {
                        updates.add(new Object[]{t, null});
                        continue;
                    }
                    Option full = placer.find(t, targetAt[t].rules(), newCur, optimistic, optimistic ? planned : null, -1, true); // last check before calling it dead: every position and eye height
                    if (full != null) {
                        updates.add(new Object[]{t, full});
                        continue;
                    }
                    if (TRACE) log.add("REJECT: changing " + g.pos(changed[0]) + " would kill " + g.pos(t));
                    lastVictim = t;
                    return null; // a live block would die
                }
                continue;
            }
            updates.add(new Object[]{t, o});
        }
        if (!tempsStayRemovable(changed, recomputed)) return null;
        return updates;
    }


    /**
     * Every temporary block must stay removable, exactly like every remaining target must stay placeable: either the player can walk to
     * the top of the scaffold pillar it belongs to and pillar down, or some reachable spot sees one of its faces. Checked after every
     * change (all temps when the reachable set changed, else those near the change). Without this a scaffold block could get walled in
     * by later blocks and stay in the build forever.
     */
    private boolean tempsStayRemovable(int[] changed, boolean recomputed) {
        if (g.tempCells == 0 || NAIVE) return true;
        for (int c : new ArrayList<>(g.tempSet)) {
            if (!recomputed && !near(c, changed)) continue;
            if (!tempRemovable(c)) {
                if (TRACE) log.add("REJECT: the temporary block at " + g.pos(c) + " could no longer be taken down");
                lastTempBlocker = c;
                return false;
            }
        }
        return true;
    }

    private boolean near(int c, int[] changed) {
        for (int x : changed) {
            if (Math.abs(g.x(x) - g.x(c)) <= RAY && Math.abs(g.z(x) - g.z(c)) <= RAY && Math.abs(g.y(x) - g.y(c)) <= RAY + 2) return true;
        }
        return false;
    }

    /** Can temporary block c still be taken down (see {@link #tempsStayRemovable})? */
    boolean tempRemovable(int c) {
        // pillar down: the temps above it form a column whose top the player can reach; he breaks his way down through c
        int top = c;
        while (true) {
            int up = top + g.stepY;
            if (g.y(top) + 1 >= g.minY + g.sy || g.stateOf(up) != TEMP_STATE) break;
            top = up;
        }
        int below = c - g.stepY;
        boolean landing = g.y(c) > g.minY && (g.stand[below] >= 0.999f || g.stateOf(below) == TEMP_STATE);
        if (landing && walk.valid(top) && reach.contains(top)) return true;
        return placer.findBreak(c, cur) != null; // or break it from a spot that sees one of its faces
    }
    private void collectNear(int c, int vs, List<Integer> out, int rx, int ry, int rz) {
        int x = g.x(c), y = g.y(c), z = g.z(c);
        for (int yy = Math.max(g.minY, y - ry); yy <= Math.min(g.minY + g.sy - 1, y + ry); yy++) {
            for (int zz = Math.max(g.minZ, z - rz); zz <= Math.min(g.minZ + g.sz - 1, z + rz); zz++) {
                int base = g.idx(Math.max(g.minX, x - rx), yy, zz);
                for (int xx = Math.max(g.minX, x - rx); xx <= Math.min(g.minX + g.sx - 1, x + rx); xx++, base++) {
                    if (remaining[base] && seen[base] != vs) {
                        seen[base] = vs;
                        out.add(base);
                    }
                }
            }
        }
    }

    /**
     * Remaining blocks that a player standing on floor cell f could reach at all: up to 5 cells sideways, from 4 below to 7 above
     * (eye 1.27 .. 2.72 above the floor with jumping, reach 4.5 plus the cell size). Used to wake blocks near a newly reachable stand.
     */
    private void collectAround(int f, int vs, List<Integer> out) {
        int x = g.x(f), y = g.y(f), z = g.z(f);
        for (int yy = Math.max(g.minY, y - 4); yy <= Math.min(g.minY + g.sy - 1, y + 7); yy++) {
            for (int zz = Math.max(g.minZ, z - 5); zz <= Math.min(g.minZ + g.sz - 1, z + 5); zz++) {
                int base = g.idx(Math.max(g.minX, x - 5), yy, zz);
                for (int xx = Math.max(g.minX, x - 5); xx <= Math.min(g.minX + g.sx - 1, x + 5); xx++, base++) {
                    if (remaining[base] && seen[base] != vs) {
                        seen[base] = vs;
                        out.add(base);
                    }
                }
            }
        }
    }

    private void collectUsers(int stand, int vs, List<Integer> out) {
        for (int t = userHead[stand]; t >= 0; t = userNext[t]) {
            if (remaining[t] && seen[t] != vs) {
                seen[t] = vs;
                out.add(t);
            }
        }
    }

    private int[] backMark, backQueue;
    private int backStamp;
    private static final int BACK_LIMIT = 800;

    /** Is the old position reachable from the new one (so the reachable set stays the same after the move)? */
    private boolean canWalkBack(int from, int to) {
        if (!reach.contains(from) || !reach.contains(to)) return false;
        if (backMark == null) {
            backMark = new int[g.size];
            backQueue = new int[BACK_LIMIT + walk.maxEdges + 4];
        }
        return walk.canWalk(from, to, backMark, ++backStamp, backQueue, BACK_LIMIT);
    }

    /** Could a change at cell c alter the reachable set? (Only if some reachable stand is close by.) */
    boolean touchesReach(int c) {
        int x = g.x(c), y = g.y(c), z = g.z(c);
        for (int dyy = -4; dyy <= cfg.maxDrop() + 2; dyy++) {
            int yy = y + dyy;
            if (yy < g.minY || yy >= g.minY + g.sy) continue;
            for (Face f : COLUMNS) {
                int xx = x + f.dx, zz = z + f.dz;
                if (g.in(xx, yy, zz) && reach.contains(g.idx(xx, yy, zz))) return true;
            }
        }
        return false;
    }

    private static final Face[] COLUMNS = {Face.UP, Face.NORTH, Face.SOUTH, Face.WEST, Face.EAST}; // UP = the column itself (dx=dz=0)

    // ==================================================================== decisions and undo

    Decision beginDecision(int cell) {
        Decision d = new Decision();
        d.gridMark = g.mark();
        d.stepsSize = steps.size();
        d.curBefore = cur;
        d.logSize = log.size();
        d.overridesBefore = overrides;
        d.cell = cell;
        d.concreteBefore = (java.util.BitSet) concreteMachineAccess.clone();

        return d;
    }

    /** Commits a decision that placed no target (a scaffold pillar taken down): witnesses, position, undo record. */
    void finishCommitNoTarget(Decision d, int[] changed, List<Object[]> updates, int newCur) {
        worldVersion++;
        for (Object[] u : updates) {
            int c = (Integer) u[0];
            d.oldWitness.add(new Object[]{c, witness[c], revivable[c]});
            setWitness(c, (Option) u[1]);
            setRevivable(c, u[1] == null);
            if (u[1] == null) fallbacks().commitPillar(c); else fallbacks().forgetPillar(c);
        }
        cur = newCur;
        for (int c : changed) markVersion(c);
        unparkGained();
        decisions.add(d);
    }

    void finishCommit(Decision d, int t, List<Object[]> updates, int newCur) {
        worldVersion++;
        for (Object[] u : updates) {
            int c = (Integer) u[0];
            d.oldWitness.add(new Object[]{c, witness[c], revivable[c]});
            setWitness(c, (Option) u[1]);
            setRevivable(c, u[1] == null);
            if (u[1] == null) fallbacks().commitPillar(c); else fallbacks().forgetPillar(c);
        }
        d.oldWitness.add(new Object[]{t, witness[t], revivable[t]});
        setWitness(t, null);
        setRevivable(t, false);
        d.restoredRemaining.add(new int[]{t});
        phaseCount[targetAt[t].rules().phase().ordinal()]--;
        remainingCount--;
        cur = newCur;
        markVersion(t);
        if (keyOf[t] != 0) {
            ready.remove(keyOf[t]);
            keyOf[t] = 0;
        }
        for (Face f : Face.ALL) {
            int n = g.neighbor(t, f);
            if (n >= 0 && remaining[n]) refresh(n);
        }
        precedence.refreshReleased(t);
        unparkGained();
        decisions.add(d);

    }

    /** New reachable stands may make parked / dead blocks placeable: wake up the ones nearby. */
    void unparkGained() {
        if (!lastRecomputed) return;
        // one stamp for the whole call: a block near several new stands is looked at once (the search uses the whole reachable set anyway)
        int vs = ++seenStamp;
        List<Integer> near = new ArrayList<>();
        for (int f : reach.nodes()) {
            if (macroCompare ? reach.baseContained(f) : reach.wasContained(f)) continue;
            near.clear();
            collectAround(f, vs, near); // only blocks a player on f could possibly reach
            for (int t : near) {
                unpark(t);
                if (witness[t] == null) {
                    Option o = placer.findQuick(t, targetAt[t].rules(), cur, true, planned);

                    if (o != null) {
                        setWitness(t, o);
                        setRevivable(t, false);
                    }
                }
            }
        }
    }

    /** Undoes the most recent decision and bans it as the next choice at that point. */
    boolean undoLast() {
        if (decisions.isEmpty()) return false;
        Decision d = decisions.remove(decisions.size() - 1);
        concreteMachineAccess.clear();
        concreteMachineAccess.or(d.concreteBefore);
        worldVersion++;
        Set<Integer> touched = new HashSet<>();
        for (int i = d.oldWitness.size() - 1; i >= 0; i--) {
            Object[] w = d.oldWitness.get(i);
            setWitness((Integer) w[0], (Option) w[1]);
            setRevivable((Integer) w[0], (Boolean) w[2]);
            touched.add((Integer) w[0]);
            fallbacks().forgetPillar((Integer) w[0]);
        }
        for (int[] r : d.restoredRemaining) {
            remaining[r[0]] = true;
            phaseCount[targetAt[r[0]].rules().phase().ordinal()]++;
            remainingCount++;
            touched.add(r[0]);
        }
        for (int c : g.changedSince(d.gridMark)) markVersion(c); // cached verdicts near what is undone expire
        g.rollback(d.gridMark);
        while (steps.size() > d.stepsSize) removeLastStep();
        while (log.size() > d.logSize) log.remove(log.size() - 1); // notes about an undone decision (PHASE_OVERRIDE...) are void
        overrides = d.overridesBefore;
        cur = d.curBefore;
        reach.recompute(cur);
        bans.removeIf(b -> (b >>> 32) > d.stepsSize);
        bans.add(((long) d.stepsSize << 32) | d.cell);
        for (int t : touched) {
            for (Face f : Face.ALL) {
                int n = g.neighbor(t, f);
                if (n >= 0 && remaining[n]) refresh(n);
            }
            precedence.refreshReleased(t);
            refresh(t);
            parked[t] = false;
        }
        return true;
    }

    void removeLastStep() {
        PlanStep s = steps.remove(steps.size() - 1);
        if (s.type() == StepType.PLACE_TEMP || s.type() == StepType.BREAK_TEMP) temps--;
        if (s.type() == StepType.MANUAL) manual--;
    }

    // ==================================================================== dead ends

    /** No candidate could be committed: backtrack, then fall back. Returns false only if nothing more can be done. */
    private boolean deadEnd() {
        if (commitBest(false)) return true;

        // Backtrack only when candidates exist that were rejected by the commit rule (an ordering problem). If nothing is
        // placeable at all (unreachable / floating blocks) undoing earlier decisions cannot help: go straight to fallbacks.
        int k = 0;
        while (lastRejects > 0 && k < cfg.backtrackDepth() && backtracks < cfg.maxBacktracks() && !decisions.isEmpty() && !budgetGone()) {
            undoLast();
            backtracks++;
            k++;
            if (commitBest(false)) return true;
        }
        if (k > 0) log.add("BACKTRACK: undid " + k + " decision(s) and still found no feasible next block");
        bans.clear();
        if (k > 0 && commitBest(false)) return true;
        return fallbacks().handle();
    }

    /** Number of candidates the last {@link #commitBest} scan had to reject (tried and refused, or skipped as known-rejected). */
    int lastRejects;

    /**
     * Null when target t is safe to place as it stands (or is not a fluid at all): the fast path for every ordinary block, one
     * {@code traits()} read. Otherwise the note {@link #drainFluidEscapes} will report it with (CLAUDE.md task 4: "report FLUID_ESCAPE
     * with the exact escape cells and whether they are inside or outside the schematic box").
     *
     * <p>The flow is judged against the FINISHED structure, never the half-built grid (LESSONS.md S5-7): a target still to be built counts
     * as its own block, scaffold and cells about to be cleared count as air. Judged against the grid as it happens to be, a fluid asked
     * about early - in the first scan, before the walls round it exist - would be refused for walls the plan is about to build, and one
     * asked about late could differ; this way the answer is the same whenever it is asked, so every commit path may ask, and both
     * answers are cached (the flood-fill is the expensive part: LESSONS.md S5-7 found the same answer being recomputed ~100000 times).
     */
    String fluidEscapeNote(int t) {
        if (!isFluidTarget(t)) return null;
        if (fluidConfirmedSafe.contains(t)) return null;
        String known = fluidUnsafe.get(t);
        if (known != null) return known;
        BlockRules r = targetAt[t].rules();
        Traits tr = r.traits();
        boolean waterlog = tr.waterlogged();
        if (tr.fluid() == Fluid.NONE && !waterlog) return null;
        Fluid kind = waterlog ? Fluid.WATER : tr.fluid(); // only water waterlogs a block in vanilla
        Pos origin = targetAt[t].pos();
        FluidFlow.Cells cells = fluidCells(t, true);
        FluidFlow.Result result = FluidFlow.simulate(cells, kind, origin.x(), origin.y(), origin.z(), this::insideSchematic);
        if (result.safe()) {
            fluidConfirmedSafe.add(t);
            return null;
        }
        StringBuilder note = new StringBuilder(kind == Fluid.LAVA ? "lava" : "water").append(" would escape to: ");
        // the cells inside the box first: those are the ones that damage the schematic itself
        List<FluidFlow.Escape> ordered = new ArrayList<>(result.escapes());
        ordered.sort(java.util.Comparator.comparing((FluidFlow.Escape e) -> !e.insideSchematic()));
        int shown = 0;
        for (FluidFlow.Escape e : ordered) {
            if (shown > 0) note.append(", ");
            note.append(e.pos()).append(e.insideSchematic() ? " (inside the schematic box)" : " (outside the schematic box)");
            if (++shown >= 8) {
                if (ordered.size() > shown) note.append(", and ").append(ordered.size() - shown).append(" more");
                break;
            }
        }
        String text = note.toString();
        fluidUnsafe.put(t, text);
        return text;
    }

    /**
     * The world as {@link FluidFlow} sees it around target {@code origin}: the FINISHED structure ({@code finished}: see {@link #fluidEscapeNote})
     * or the grid exactly as it is now ({@link #fluidNotYet}). The origin cell itself is always the fluid block's own shape.
     */
    private FluidFlow.Cells fluidCells(int origin, boolean finished) {
        return fluidCells(origin, finished, false);
    }

    private FluidFlow.Cells fluidCells(int origin, boolean finished, boolean intended) {
        Traits sourceTraits = targetAt[origin].rules().traits();
        Fluid kind = sourceTraits.waterlogged() ? Fluid.WATER : sourceTraits.fluid();
        return new FluidFlow.Cells() {
            private BlockRules rulesAt(int x, int y, int z) {
                int i = g.idx(x, y, z);
                if (i == origin) return targetAt[i].rules();
                // A temporary wall will be removed, including the gap before its
                // permanent replacement. It cannot certify a source's enclosure.
                if (!finished && !intended && g.stateOf(i) == TEMP_STATE) return BlockRules.AIR;
                return intended ? intendedRulesAt(i) : finished ? finishedRulesAt(i) : g.rulesOf(i);
            }

            @Override
            public boolean in(int x, int y, int z) {
                return g.in(x, y, z);
            }

            @Override
            public Outline outlineAt(int x, int y, int z) {
                return rulesAt(x, y, z).fluidShape();
            }

            @Override
            public boolean fillable(int x, int y, int z) {
                // vanilla FlowableFluid.canFill for FLOWING fluid: air and blocks with no collision (torch, dust, lever, rail...: washed away) and cells that
                // already hold fluid; never a waterloggable block (flowing water does not waterlog anything) - see FluidFlow.flowCanEnter
                return FluidFlow.flowCanEnter(rulesAt(x, y, z));
            }

            @Override
            public boolean fluidExpected(int x, int y, int z) {
                if (!g.in(x, y, z)) return false;
                int i = g.idx(x, y, z);
                ExpectedFluid expected = in.expectedFluids().get(new Pos(x, y, z));
                if (expected != null) return expected.permits(kind);
                if (flowingFluidCell(i)) return true; // the schematic's own flowing water / lava (not a target: only the source is placed)
                Target other = targetAt[i];
                if (other != null) {
                    Traits ot = other.rules().traits();
                    return ot.fluid() == kind || kind == Fluid.WATER && ot.waterlogged();
                }
                Traits gt = g.rulesOf(i).traits();
                return gt.fluid() == kind || kind == Fluid.WATER && gt.waterlogged();
            }
        };
    }

    private final java.util.Map<Integer, Boolean> permanentFluidEscapes = new java.util.HashMap<>();

    /** A fluid refused even with EVERY intended target present cannot be rescued by completing another wall later. */
    boolean permanentFluidEscape(int t) {
        if (!isFluidTarget(t)) return false;
        return permanentFluidEscapes.computeIfAbsent(t, cell -> {
            Traits tr = targetAt[cell].rules().traits();
            Pos origin = targetAt[cell].pos();
            Fluid kind = tr.waterlogged() ? Fluid.WATER : tr.fluid();
            return !FluidFlow.simulate(fluidCells(cell, true, true), kind, origin.x(), origin.y(), origin.z(), this::insideSchematic).safe();
        });
    }

    /** Grid cells where the schematic wants FLOWING fluid ({@link PlanInput#fluid}), built on first use. */
    private java.util.BitSet flowingFluidIdx;

    private boolean flowingFluidCell(int i) {
        if (flowingFluidIdx == null) {
            flowingFluidIdx = new java.util.BitSet(g.size);
            for (Pos c : in.fluid()) if (g.in(c.x(), c.y(), c.z())) flowingFluidIdx.set(g.idx(c));
        }
        return i >= 0 && flowingFluidIdx.get(i);
    }

    private final java.util.Map<Integer, Integer> fluidNowVersion = new java.util.HashMap<>();
    private final Set<Integer> fluidNowUnsafe = new HashSet<>();
    private final java.util.Map<Integer, int[]> fluidFeeders = new java.util.HashMap<>();

    /** Generated cells must settle after every intended source whose envelope can feed them. */
    String pendingFluidAt(int cell) {
        ExpectedFluid expected = in.expectedFluids().get(g.pos(cell));
        if (expected == null || targetAt[cell] != null) return null;
        int[] feeders = fluidFeeders.computeIfAbsent(cell, watched -> {
            List<Integer> result = new ArrayList<>();
            for (int source : fluidTargetCells()) {
                Traits traits = targetAt[source].rules().traits();
                Fluid kind = traits.waterlogged() ? Fluid.WATER : traits.fluid();
                if (!expected.permits(kind)) continue;
                Pos origin = targetAt[source].pos();
                FluidFlow.Result flow = FluidFlow.simulate(fluidCells(source, true, true), kind,
                    origin.x(), origin.y(), origin.z(), p -> false);
                for (long encoded : flow.reached()) if (FluidFlow.decode(encoded).equals(g.pos(watched))) {
                    result.add(source);
                    break;
                }
            }
            return result.stream().mapToInt(Integer::intValue).toArray();
        });
        for (int source : feeders) if (remaining[source] || g.stateOf(source) != targetAt[source].stateId())
            return "the fluid at " + g.pos(cell) + " still depends on the source at " + g.pos(source);
        if (g.rulesOf(cell).traits().fluid() != expected.kind()) return "the generated fluid at " + g.pos(cell) + " is not fed yet";
        return null;
    }

    /**
     * True while target t's fluid would still escape in the world AS IT IS NOW, although {@link #fluidEscapeNote} finds it sealed in the
     * FINISHED structure: the blocks that seal it are not built yet. The water of a waterlogged block (or a source) is released the moment it
     * is placed - the executor fills the block right after placing it - so a fluid placed before its walls floods the site, however sealed the
     * finished build is (LESSONS.md S5-15: the in-game waterlogged scenario put the slab first - inside-out order, its four walls "enclose" it -
     * and 58 cells of water ran over the build). Such a fluid is not refused, only NOT YET: it stays a candidate and is asked again after every
     * placement (the answer is kept per world version). By the time only fluids and given-up blocks remain, this and the finished structure agree.
     */
    boolean fluidNotYet(int t) {
        if (!isFluidTarget(t)) return false;
        Traits tr = targetAt[t].rules().traits();
        if (tr.fluid() == Fluid.LAVA && !unfilledWaterTargets().isEmpty()) return true;
        Integer v = fluidNowVersion.get(t);
        if (v != null && v == worldVersion) return fluidNowUnsafe.contains(t);
        if (tr.fluid() != Fluid.LAVA) for (int dependent : dryDependencies(t)) {
            if (!g.isAir(dependent)) continue;
            fluidNowVersion.put(t, worldVersion);
            fluidNowUnsafe.add(t);
            if (TRACE) log.add("POUR_CONSTRUCTION " + g.pos(t) + " reserves access for dry block " + g.pos(dependent));
            return true;
        }
        Fluid kind = tr.waterlogged() ? Fluid.WATER : tr.fluid();
        Pos origin = targetAt[t].pos();
        FluidFlow.Result actual = pourFlow(t, kind);
        boolean unsafe = !actual.safe();
        if (!unsafe && kind == Fluid.WATER) for (long encoded : actual.reached()) {
            Pos wet = FluidFlow.decode(encoded);
            int cell = g.idx(wet);
            if (cell == t || !g.isAir(cell) || targetAt[cell] == null) continue;
            Traits pending = targetAt[cell].rules().traits();
            if (pending.waterlogged() && pending.dryPlacement() != null) {
                // Flow does not install or waterlog a missing solid block. It
                // can occupy its approach first and make that installation
                // impossible, particularly in a sealed elevator.
                unsafe = true;
                if (TRACE) log.add("POUR_CONSTRUCTION " + origin + " waits for dry block " + wet);
                break;
            }
        }
        if (TRACE && unsafe) log.add("POUR_ENCLOSURE " + origin + " escapes=" + actual.escapes().stream().limit(6).toList());
        fluidNowVersion.put(t, worldVersion);
        if (unsafe) fluidNowUnsafe.add(t);
        else fluidNowUnsafe.remove(t);
        return unsafe;
    }

    List<Pos> unfilledWaterTargets() {
        List<Pos> missing = new ArrayList<>();
        for (Target target : in.targets()) {
            Traits traits = target.rules().traits();
            if ((traits.fluid() == Fluid.WATER || traits.waterlogged()) && g.stateOf(g.idx(target.pos())) != target.stateId())
                missing.add(target.pos());
        }
        return missing;
    }

    private final java.util.Map<Integer, int[]> dryDependencyCache = new java.util.HashMap<>();

    /** A source at the bottom of an elevator can flood the way INTO a dry
     * component above it, even though its own flow never travels upwards. */
    private int[] dryDependencies(int origin) {
        return dryDependencyCache.computeIfAbsent(origin, ignored -> {
            java.util.Set<Integer> water = new java.util.HashSet<>();
            for (int cell : fluidTargetCells()) {
                Traits tr = targetAt[cell].rules().traits();
                if (tr.waterlogged() || tr.fluid() == Fluid.WATER) water.add(cell);
            }
            var visited = new java.util.HashSet<Integer>();
            var queue = new java.util.ArrayDeque<Integer>();
            var pending = new java.util.ArrayList<Integer>();
            queue.add(origin); visited.add(origin);
            while (!queue.isEmpty()) {
                int cell = queue.remove();
                if (cell != origin && targetAt[cell].rules().traits().dryPlacement() != null) pending.add(cell);
                for (Face direction : Face.ALL) {
                    int neighbor = g.neighbor(cell, direction);
                    if (water.contains(neighbor) && visited.add(neighbor)) queue.add(neighbor);
                }
            }
            return pending.stream().mapToInt(Integer::intValue).toArray();
        });
    }

    /**
     * What cell i will hold once the build is finished, for {@link #fluidEscapeNote}: a target still to be built counts as its own block, scaffold
     * comes down and cells to clear are dug out (air), a target given up on (MANUAL) is a hole; anything else is what is there now.
     */
    BlockRules finishedRulesAt(int i) {
        Target planned = targetAt[i];
        if (planned != null && remaining[i]) return planned.rules();
        if (g.stateOf(i) == TEMP_STATE || clearedLater(i)) return BlockRules.AIR;
        return g.rulesOf(i);
    }

    /**
     * The structure the schematic asks for, as the redstone rules see it (Stage 6): every target counts as built - a block that was given up on too, because
     * the owner completes it by hand, and one that was only given up on for a while (the second-chance pass rescues it after the sources are in) -
     * scaffold and cells to clear are air, everything else is what is there. Unlike {@link #finishedRulesAt}, a hole does not open and close the path
     * of the power, so what a source feeds does not depend on when it is asked.
     */
    BlockRules intendedRulesAt(int i) {
        Target t = targetAt[i];
        if (t != null) return t.rules();
        if (g.stateOf(i) == TEMP_STATE || clearedLater(i)) return BlockRules.AIR;
        return g.rulesOf(i);
    }

    /** Is cell i one of the cells the plan must empty (Stage 5 terrain to clear)? */
    private boolean clearedLater(int i) {
        if (clearCellCache == null) {
            Set<Integer> s = new HashSet<>();
            for (Pos p : in.clear()) if (g.in(p.x(), p.y(), p.z())) s.add(g.idx(p.x(), p.y(), p.z()));
            clearCellCache = s;
        }
        return clearCellCache.contains(i);
    }

    /** Every target that puts fluid into the world (a source, or a waterlogged block): the only ones the guard ever has to judge. */
    private int[] fluidTargetCells() {
        if (fluidTargetCache == null) {
            List<Integer> cells = new ArrayList<>();
            for (Target tg : in.targets()) {
                Traits tr = tg.rules().traits();
                if (tr.fluid() == Fluid.NONE && !tr.waterlogged()) continue;
                int i = g.idx(tg.pos());
                if (targetAt[i] == tg) cells.add(i); // a duplicate position: the first target wins everywhere else too
            }
            fluidTargetCache = cells.stream().mapToInt(Integer::intValue).toArray();
            fluidTargetBits = new java.util.BitSet(g.size);
            for (int c : fluidTargetCache) fluidTargetBits.set(c);
        }
        return fluidTargetCache;
    }

    /** Does target t put fluid into the world (a source, or a waterlogged block)? One bit read: the check every candidate scan pays for the 99.99 % that do not. */
    private boolean isFluidTarget(int t) {
        fluidTargetCells();
        return fluidTargetBits.get(t);
    }

    /**
     * Gives up (MANUAL, FLUID_ESCAPE) on every remaining fluid target whose flow would escape, queued ones included. True if it marked
     * any. For the fallbacks' {@code handle()} to call FIRST: it is the one place that sees a fluid target no ordinary scan has reached
     * (its neighbours still to build), and once it has run no scaffold pillar or helper block is ever built for a fluid that will be
     * refused anyway. Must not run while {@code ready} is being iterated (markManual wakes every parked candidate).
     */
    boolean refuseUnsafeFluids() {
        boolean any = drainFluidEscapes();
        for (int t : fluidTargetCells()) {
            if (!remaining[t]) continue;
            String note = fluidEscapeNote(t);
            if (note == null) continue;
            markManual(t, ManualReason.FLUID_ESCAPE, note);
            any = true;
        }
        return any;
    }

    /**
     * Is p inside the schematic's box: the bounding box of every block the schematic puts down or leaves in place (targets, the finished
     * parts of this build, cells to clear)? An air cell in the middle of the build counts too - it is exactly where a leak does the most
     * damage - which is why this is a box and not the set of cells that happen to hold a target.
     */
    boolean insideSchematic(Pos p) {
        int[] b = schematicBounds();
        return p.x() >= b[0] && p.x() <= b[3] && p.y() >= b[1] && p.y() <= b[4] && p.z() >= b[2] && p.z() <= b[5];
    }

    int[] schematicBounds() {
        if (schematicBox == null) {
            int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
            for (Target t : in.targets()) grow(b, t.pos());
            for (Pos c : in.clear()) grow(b, c);
            for (Pos c : in.clearable()) grow(b, c);
            for (Pos c : in.keep()) grow(b, c);
            schematicBox = b;
        }
        return schematicBox;
    }

    private static void grow(int[] b, Pos p) {
        b[0] = Math.min(b[0], p.x());
        b[1] = Math.min(b[1], p.y());
        b[2] = Math.min(b[2], p.z());
        b[3] = Math.max(b[3], p.x());
        b[4] = Math.max(b[4], p.y());
        b[5] = Math.max(b[5], p.z());
    }

    /** Detected during a `ready` scan (commitBest / commitCheapest): removed from `ready` there (iterator-safe there and only there),
     * finished off here once the scan itself has finished - markManual wakes every parked candidate (unparkAll), which must never
     * happen while `ready` is still being iterated. */
    private void queueFluidEscape(int t) {
        pendingFluidEscapes.add(t);
    }

    /** Makes every queued unsafe fluid MANUAL. True if that marked any. */
    private boolean drainFluidEscapes() {
        if (pendingFluidEscapes.isEmpty()) return false;
        List<Integer> batch = new ArrayList<>(pendingFluidEscapes);
        pendingFluidEscapes.clear();
        boolean any = false;
        for (int t : batch) {
            if (!remaining[t]) continue;
            markManual(t, ManualReason.FLUID_ESCAPE, fluidUnsafe.get(t));
            any = true;
        }
        return any;
    }

    private void giveUpAll() {
        drainFluidEscapes(); // otherwise a fluid escape queued just before the budget ran out would be mislabelled BUDGET_EXCEEDED below
        // Bulk version: nothing will be planned any more, so no candidate bookkeeping is needed (doing it block by block was quadratic).
        for (int t = 0; t < g.size; t++) {
            if (!remaining[t]) continue;
            Target tg = targetAt[t];
            steps.add(PlanStep.manual(tg.pos(), tg.stateId(), tg.rules().phase(), ManualReason.BUDGET_EXCEEDED, "planning budget (time or steps) ran out"));
            manual++;
            remaining[t] = false;
            planned[t] = null;
            remainingCount--;
            phaseCount[tg.rules().phase().ordinal()]--;
            setWitness(t, null);
        }
        ready.clear();
        decisions.clear();
        worldVersion++;
    }

    /** Marks target t as manual and removes it from the remaining set (its absence may kill others; they are handled next). */
    void markManual(int t, ManualReason reason, String note) {
        markManual(t, reason, note, List.of());
    }

    void markManual(int t, ManualReason reason, String note, List<Pos> blockedBy) {
        fallbacks().forgetPillarsNear(t);
        fluidConfirmedSafe.clear(); // a block given up on is a hole in the finished structure: a fluid judged sealed may not be any more
        worldVersion++;
        Target tg = targetAt[t];
        steps.add(PlanStep.manual(tg.pos(), tg.stateId(), tg.rules().phase(), reason, note, blockedBy));
        manual++;
        remaining[t] = false;
        planned[t] = null;
        remainingCount--;
        phaseCount[tg.rules().phase().ordinal()]--;
        setWitness(t, null);
        if (keyOf[t] != 0) {
            ready.remove(keyOf[t]);
            keyOf[t] = 0;
        }
        for (Face f : Face.ALL) {
            int n = g.neighbor(t, f);
            if (n >= 0 && remaining[n]) {
                refresh(n);
                if (witness[n] != null && !witnessValid(n)) {
                    setWitness(n, placer.find(n, targetAt[n].rules(), cur, true, planned));
                }
            }
        }
        // the manual block's absence may leave decisions undoable-to-nowhere: drop the undo stack (it refers to older worlds)
        decisions.clear();
        markVersion(t);
        unparkAll();
    }

    /** Wakes every parked candidate (used after non-local changes such as removals). */
    void unparkAll() {
        for (int t = 0; t < g.size; t++) unpark(t);
        Arrays.fill(rejectedAt, 0);
    }

    /** All ready candidates in order (for the fallbacks). */
    List<Integer> readyCells() {
        List<Integer> out = new ArrayList<>();
        for (Long k : ready) out.add((int) (k & 0xFFFFFFFFL));
        return out;
    }

    PlanStep stepOf(StepType type, int cell, int stateId, Phase phase, Option o) {
        Pos stand = g.pos(o.stand());
        Pos nb = type == StepType.BREAK_TEMP ? null : g.pos(o.neighbor());
        Face face = type == StepType.BREAK_TEMP ? o.dir() : o.dir().opposite();
        return new PlanStep(type, g.pos(cell), stateId, phase, stand, o.px(), o.pz(), o.sneak(), o.jump(), nb, face, o.hx(), o.hy(), o.hz(),
            null, "", List.of(), null, o.edge());
    }
}
