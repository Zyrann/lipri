package com.smartbuilder.planner;

import com.smartbuilder.planner.Placer.Option;
import com.smartbuilder.planner.Plan.ManualReason;
import com.smartbuilder.planner.Plan.StepType;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * What the planner does when no block can be committed normally, in the order of CLAUDE.md:
 * <ol>
 * <li>the thorough click search (every position inside a stand, standing and sneaking, clicks near face edges);</li>
 * <li>a temporary PILLAR to stand on (the player jumps and places blocks under himself, then clicks from the top);</li>
 * <li>temporary HELPER blocks next to the block: a column from the ground up to a free cell beside / below it, so the block gets a
 *     face to be clicked against (floating blocks, or blocks whose existing faces give the wrong look direction). Blocks that
 *     another stuck block would click against are helped first (top-down: build the block above, click its underside);</li>
 * <li>a MANUAL step for one ROOT block with a precise reason. Blocks that only fail because of a MANUAL block get BLOCKED_BY.</li>
 * </ol>
 * Each macro is atomic: it is checked as a whole (the world after it must keep every previously alive block alive) and rolled
 * back completely if any part fails. A helper stays only when another real click uses it and the ordinary access/removal checks
 * accept it; otherwise its macro removes it. A standing pillar can be reused too. Every scaffold block still standing comes down at the end
 * ({@link #cleanupTemps}), so no temporary block is ever left in the build.
 */
final class Fallbacks {
    static final BlockRules SCAFFOLD = BlockRules.solid();
    /** Bases looked at for one pillar search (bounded, so a fallback can never take unbounded time). */
    private static final int PILLAR_TRIES = 40;

    private final Planner p;
    private final Grid g;
    /** Per target: the chunk version at which its helper / pillar search last failed (0 = never). Retried only when something near it changed. */
    private final int[] failedAt, failedWorld, failures;
    /** Stage 6: the temporary pit (a block that must be placed looking UP, from a hole next to it). */
    private final Pits pits;

    Fallbacks(Planner p) {
        this.p = p;
        this.g = p.g;
        this.knownPillar = new long[p.g.size];
        this.committedPillar = new long[p.g.size];
        this.failedAt = new int[p.g.size];
        this.failedWorld = new int[p.g.size];
        this.failures = new int[p.g.size];
        this.feasFailedAt = new int[p.g.size];
        this.pits = new Pits(p, this);
    }

    /** Per block: the change counter when its pillar searches (direct and access) last failed (0 = never). */
    private final int[] feasFailedAt;

    // ================================================================== entry points

    /** Makes progress (places something or marks a block manual). Returns false only if nothing remains. */
    boolean handle() {
        if (p.remainingCount == 0) return false;
        // CLAUDE.md task 4: a fluid that would escape is refused (MANUAL, FLUID_ESCAPE) before anything else is tried for it - a scaffold
        // pillar or helper block built to reach a spot for a placement the guard will refuse anyway is wasted work in the plan, and
        // the player would climb it for nothing (LESSONS.md S5-7)
        if (p.refuseUnsafeFluids()) return true;
        List<Integer> remaining = remainingCells();

        if (Planner.NAIVE) { // old attempt: no scaffolds / helper blocks here, so the failure of its ordering is visible
            int first = remaining.get(0);
            mark(first, diagnose(first));
            return true;
        }
        List<Integer> stuck = new ArrayList<>();
        // Stage 6: a block a hard redstone rule holds back is not "stuck" (no pillar or helper fixes that): it waits, and is refused for good only when
        // nothing else can be done (below)
        List<Integer> gated = new ArrayList<>();
        // 1. something to click exists, but no reachable stand can use it: every position / eye height, a pillar, helper blocks
        for (int t : remaining) {
            if (p.budgetGone()) return true; // outer planner loop records the budget refusal
            if (!p.prerequisitesMet(t)) continue;
            if (p.redstoneNotYet(t)) {
                gated.add(t);
                continue;
            }
            Why hopeless = lookUpImpossible(t, p.targetAt[t].rules());
            if (hopeless != null) {
                // Stage 6: a block that must be placed looking UP, with no face to click from below on flat ground: a temporary pit next to it, placed
                // from inside, filled again (Pits); only if that finds nothing is it left to the owner
                if (pits.place(t)) return true;
                mark(t, hopeless);
                return true;
            }
            if (knownFailure(t)) { stuck.add(t); continue; } // nothing changed near it since the last full attempt
            if (tryDirect(t)) return true;
            if (extendInheritedLanding(t)) return true;
            if (scaffold(t) || (!commitRejected && support(t))) return true;
            if (p.targetAt[t].rules().requiredLook() == Face.UP && pits.place(t)) return true; // (a look-up block whose faces are all hidden, not just too high)
            noteFailure(t);
            stuck.add(t);
        }
        // 2. nothing to click next to it yet: helper blocks. Blocks that other stuck blocks would click go first.
        for (int t : supportOrder(remaining)) {
            if (p.budgetGone()) return true;
            if (p.prerequisitesMet(t)) continue;
            if (p.redstoneNotYet(t)) {
                if (!gated.contains(t)) gated.add(t);
                continue;
            }
            if (knownFailure(t)) { stuck.add(t); continue; }
            if (support(t)) return true;
            noteFailure(t);
            stuck.add(t);
        }
        // 3. blocks that could be placed, but every one of them would cut off / enclose other blocks
        if (stuck.isEmpty()) {
            for (int t : p.readyCells()) {
                if (p.redstoneNotYet(t)) continue;
                if (p.placer.find(t, p.targetAt[t].rules(), p.cur, false, null) == null) continue;
                p.markManual(t, ManualReason.ENCLOSED, "placing it would cut off or enclose other blocks that still have to be built, and no scaffold could fix that", List.of());
                return true;
            }
        }
        // 3b. Stage 6: only blocks that a hard redstone rule holds back are left: nothing else can change that, so one is refused for good
        // (UNSAFE_REDSTONE, with the exact blocks involved) - the rest may open up once it is out of the way
        if (stuck.isEmpty() && !gated.isEmpty() && p.refuseUnsafeRedstone(gated)) return true;
        // 3c. Stage 6: a helper block in a still-empty cell of the build (see supportLenient) before any block is given up on
        for (int t : stuck) {
            if (p.budgetGone()) return true;
            if (p.redstoneNotYet(t)) continue;
            if (supportLenient(t)) return true;
        }
        // 3d. Stage 6: before a block is given up on - the whole-build form of "power sources last" (RedstoneGuard.lastNote) is given up once for this plan if it
        // is what holds a source back; a block that needs that source (as its only click neighbour) may then be placed after all
        if (p.redstone() != null && p.redstone().relaxLast(stuck)) {
            p.bumpWorldVersion();
            return true;
        }
        // 4. give up on ONE block: the root of the problem, so the others can be retried with it out of the way
        markRoot(stuck.isEmpty() ? remaining : stuck);
        return true;
    }

    /**
     * Every way to place one specific block (used by the second-chance pass on MANUAL blocks, once per block): the same searches as
     * the main loop but without the caps on how many pillar bases are looked at, so nothing the validator's own search would find is
     * missed.
     */
    boolean rescue(int t) {
        if (p.budgetGone()) return false;
        if (p.redstoneNotYet(t)) return false; // a hard redstone rule (Stage 6): no pillar or helper block changes that
        complete = true;
        try {
            if (tryDirect(t)) return true;
            if (restoreReturnStep(t)) return true;
            if (extendInheritedLanding(t)) return true;
            commitRejected = false;
            return (p.prerequisitesMet(t) && scaffold(t)) || (!commitRejected && support(t)) || pits.place(t) || supportLenient(t);
        } finally {
            complete = false;
        }
    }

    /** Set during {@link #rescue}: no cap on the pillar bases searched. */
    private boolean complete;

    private Reach forwardAccess;
    private Placer forwardPlacer;
    private long forwardRevision = -1;
    private int forwardOrigin = -1;

    /** A legal click behind a one-way drop needs a stair back, not a taller
     * pillar outside the room. Search one real, removable step before giving
     * up; the original ground anchor and every macro commit guard still apply. */
    private boolean restoreReturnStep(int target) {
        BlockRules rules = p.targetAt[target].rules();
        // A route repair cannot supply a gravity block's permanent support or
        // an attachment with disposable scaffold (the normal direct gate).
        if (!p.prerequisitesMet(target) || rules.traits().fluid() != Fluid.NONE
            || rules.traits().waterlogged() || !ensureReach()) return false;
        if (forwardAccess == null) {
            forwardAccess = new Reach(p.walk, g.size);
            forwardPlacer = new Placer(g, p.walk, forwardAccess, p.cfg.effectiveReach());
        }
        if (forwardRevision != g.revision() || forwardOrigin != p.cur) {
            forwardAccess.recompute(p.cur);
            forwardRevision = g.revision();
            forwardOrigin = p.cur;
        }
        Option missed = forwardPlacer.find(target, rules, p.cur, false, null, -1, true);
        if (missed == null || p.reach.contains(missed.stand())) return false;
        int floor = missed.stand();
        List<Integer> candidates = new ArrayList<>();
        for (int dy = -2; dy <= 1; dy++) for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++) {
            int x = g.x(floor) + dx, y = g.y(floor) + dy, z = g.z(floor) + dz;
            if (!g.in(x, y, z)) continue;
            int cell = g.idx(x, y, z);
            if (p.tempCellFree(cell) && headRoom(cell) && g.rulesOf(cell).traits().fluid() == Fluid.NONE) candidates.add(cell);
        }
        candidates.sort(java.util.Comparator.<Integer>comparingInt(c -> Math.abs(g.x(c) - g.x(floor))
            + Math.abs(g.z(c) - g.z(floor)) + 2 * Math.abs(g.y(c) - g.y(floor))).thenComparingInt(Integer::intValue));
        int attempts = 0;
        for (int cell : candidates) {
            if (++attempts > 128 || p.budgetGone()) break;
            Option step = p.placer.find(cell, SCAFFOLD, p.cur, false, null, -1, true);
            if (step == null || step.jump()) continue;
            Planner.Decision decision = p.beginDecision(target);
            p.reach.saveBase();
            if (placeWith(cell, SCAFFOLD, false, step) && ensureReach()) {
                Option click = p.placer.find(target, rules, p.cur, false, null, -1, true);
                if (click != null && placeWith(target, rules, true, click)) {
                    if (finish(decision, target)) {
                        p.log.add("RETURN STEP: " + g.pos(cell) + " preserves ground access for " + g.pos(target));
                        return true;
                    }
                    continue; // finish already rolled the macro back
                }
            }
            abort(decision, target);
        }
        return false;
    }

    private List<Integer> remainingCells() {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < g.size; i++) if (p.remaining[i]) out.add(i);
        return out;
    }

    /** A replan can extend an upper landing it already owns instead of
     * building another column from ground level. Try only short dry runs. */
    private boolean extendInheritedLanding(int target) {
        BlockRules rules = p.targetAt[target].rules();
        if ((p.in.temps().isEmpty() && p.in.keep().isEmpty()) || !p.prerequisitesMet(target) || p.anchor() < 0
            || rules.traits().fluid() != Fluid.NONE || rules.traits().waterlogged() || !ensureReach()) return false;
        int ground = g.y(p.anchor());
        List<Integer> landings = new ArrayList<>();
        for (int floor : p.reach.nodes()) {
            if (g.y(floor) >= ground + 3 && Math.abs(g.y(floor) + 2 - g.y(target)) <= 4
                && Math.abs(g.x(floor) - g.x(target)) + Math.abs(g.z(floor) - g.z(target)) <= 8
                && g.rulesOf(floor).fullSolid()) landings.add(floor);
        }
        landings.sort(java.util.Comparator.<Integer>comparingInt(floor -> Math.abs(g.x(floor) - g.x(target))
            + Math.abs(g.z(floor) - g.z(target)) + 2 * Math.abs(g.y(floor) + 2 - g.y(target))).thenComparingInt(Integer::intValue));
        int limit = Math.min(8, landings.size());
        for (int index = 0; index < limit && !p.budgetGone(); index++) for (Face side : Face.HORIZONTAL) {
            int floor = landings.get(index), end = floor;
            int first = g.neighbor(end, side);
            if (first < 0 || !p.tempCellFree(first)) continue;
            Option edge = p.placer.findStairRiserFromEdge(first, end);
            if (edge == null) continue;
            Planner.Decision decision = p.beginDecision(target);
            p.reach.saveBase();
            boolean rolledBack = false;
            for (int length = 1; length <= 3; length++) {
                int next = g.neighbor(end, side);
                if (next < 0 || !p.tempCellFree(next)) break;
                if (length > 1) edge = p.placer.findStairRiserFromEdge(next, end);
                if (edge == null || !placeWith(next, SCAFFOLD, false, edge) || !ensureReach() || !p.reach.contains(next)) break;
                end = next;
                p.cur = end;
                Option click = p.placer.find(target, rules, end, false, null, end, true);
                if (click == null || !placeWith(target, rules, true, click)) continue;
                if (finish(decision, target)) {
                    p.log.add("LANDING EXTENSION: " + length + " scaffold blocks from " + g.pos(floor) + " for " + g.pos(target));
                    return true;
                }
                rolledBack = true;
                break;
            }
            if (!rolledBack) abort(decision, target);
            commitRejected = false;
        }
        return false;
    }

    /** The thorough click search from the reachable stands; placed only if the commit rule agrees. */
    private boolean tryDirect(int t) {
        if (!p.prerequisitesMet(t)) return false;
        Option o = p.placer.find(t, p.targetAt[t].rules(), p.cur, false, null, -1, true);
        return o != null && p.placeIfSafe(t, o);
    }

    /**
     * Skip a block whose full helper / pillar search failed recently: nothing changed near it since, or fewer world changes happened
     * than its back-off allows (every failure doubles the wait, so a hopeless block costs a few searches, not one per placement).
     * Correctness does not depend on this: the second-chance pass at the end retries every MANUAL block without it.
     */
    private boolean knownFailure(int t) {
        if (failedAt[t] == 0) return false;
        if (p.nearVersion(t) <= failedAt[t]) return true;
        return p.worldVersionNow() - failedWorld[t] < (1 << Math.min(failures[t], 16));
    }

    private void noteFailure(int t) {
        failedAt[t] = p.versionNow();
        failedWorld[t] = p.worldVersionNow();
        failures[t]++;
    }

    /**
     * A block that must be placed while looking UP needs the player's eyes BELOW its top (every point that can be clicked to place it
     * lies on the block's own cell). Stages 2-5 never dig, so the lowest floor near it only rises. If even the lowest floor within
     * reach puts the eyes (sneaking) above its top, no ordering, pillar or helper can ever fix it: a root problem, found in O(area).
     */
    private Why lookUpImpossible(int t, BlockRules r) {
        if (r.requiredLook() != Face.UP) return null;
        int tx = g.x(t), ty = g.y(t), tz = g.z(t);
        int rad = (int) Math.ceil(p.cfg.effectiveReach()) + 1;
        double minEye = Double.MAX_VALUE;
        for (int z = Math.max(g.minZ, tz - rad); z <= Math.min(g.minZ + g.sz - 1, tz + rad); z++) {
            for (int x = Math.max(g.minX, tx - rad); x <= Math.min(g.minX + g.sx - 1, tx + rad); x++) {
                for (int y = g.minY; y <= ty; y++) {
                    int c = g.idx(x, y, z);
                    if (g.isAir(c) || g.stand[c] <= 0f) continue;
                    minEye = Math.min(minEye, y + g.stand[c] + PlayerModel.EYE_SNEAK);
                    break; // the lowest floor of this column
                }
            }
        }
        if (minEye < ty + 1 - 0.05) return null;
        String eye = minEye == Double.MAX_VALUE ? "nowhere to stand" : "the lowest spot in reach puts the eyes at y=" + fmt(minEye) + " (sneaking)";
        return new Why(ManualReason.ORIENTATION_IMPOSSIBLE, "its state needs the player to look UP while clicking, so the eyes must be below its top (y=" + (ty + 1) + "); " + eye
            + ". Every face it could be clicked on is lower than the eyes. Fix by hand: dig a 1-block hole right next to it, stand in it sneaking and click the underside of the block above it (or build the whole thing 1 block higher)", List.of(), true);
    }

    /**
     * Order for the helper-block pass: first the blocks that some stuck block would click against (build those, then the stuck block
     * can be placed against them - e.g. the block above an observer that has to be placed while looking up), then all others bottom-up.
     */
    private List<Integer> supportOrder(List<Integer> remaining) {
        Set<Integer> out = new LinkedHashSet<>();
        for (int t : remaining) {
            Option w = p.witness[t];
            if (w != null && p.remaining[w.neighbor()] && g.isAir(w.neighbor())) out.add(w.neighbor());
        }
        out.addAll(remaining);
        return new ArrayList<>(out);
    }

    // ================================================================== pillar scaffold (a stand higher up)

    private boolean scaffold(int t) {
        BlockRules tr = p.targetAt[t].rules();
        if (Planner.TRACE) p.log.add("SCAFFOLD SEARCH " + g.pos(t) + " complete=" + complete + " known=" + knownPillar[t] + " committed=" + committedPillar[t]);
        if (connectExistingWaterStand(t, tr)) return true;
        // pass 1: a pillar whose top stand sees the block directly. pass 2 (deeper, wider): a pillar that only gives ACCESS,
        // e.g. next to the equator of a dome, so the player can walk on the built structure up to the block.
        if (scaffoldPass(t, tr, complete ? 6 : 4, false) || (!commitRejected && scaffoldPass(t, tr, 9, true))) return true;
        return buildCommittedPillar(t, tr);
    }

    /** Discover the upper click before building its two-way access. A tall
     * one-way pillar built only to discover that click would be mined away
     * again before constructing the return stairs. */
    private boolean connectExistingWaterStand(int target, BlockRules rules) {
        if ((!rules.traits().waterlogged() && rules.traits().fluid() != Fluid.WATER)
            || p.in.keep().isEmpty() || p.anchor() < 0 || !ensureReach()) return false;
        int x = g.x(target), y = g.y(target), z = g.z(target);
        if (y - g.y(p.anchor()) < 8) return false;
        List<Integer> candidates = new ArrayList<>();
        for (int dz = -4; dz <= 4; dz++) for (int dx = -4; dx <= 4; dx++) for (int dy = -5; dy <= 1; dy++) {
            if (!g.in(x + dx, y + dy, z + dz)) continue;
            int floor = g.idx(x + dx, y + dy, z + dz);
            if (g.rulesOf(floor).fullSolid() && p.walk.valid(floor) && !p.reach.contains(floor)) candidates.add(floor);
        }
        candidates.sort(java.util.Comparator.<Integer>comparingInt(floor -> Math.abs(g.x(floor) - x)
            + Math.abs(g.y(floor) + 2 - y) + Math.abs(g.z(floor) - z)).thenComparingInt(Integer::intValue));
        int attempts = 0;
        for (int floor : candidates) {
            if (p.budgetGone()) break;
            Option click = p.placer.find(target, rules, p.cur, false, null, floor, true);
            if (click == null || !p.canPourFrom(target, click)) continue;
            if (placeWithRefillAccess(target, click)) {
                p.log.add("REFILL LANDING: connected existing stand " + g.pos(floor) + " for " + g.pos(target));
                return true;
            }
            if (++attempts == 4) break;
        }
        return false;
    }

    /** A rejected tentative wall can clear the scratch cache without changing
     * the committed world. Its certified route must outlive that failed probe,
     * even when the bounded cost search does not revisit the same base. */
    private boolean buildCommittedPillar(int target, BlockRules rules) {
        long certificate = committedPillar[target];
        if (certificate == 0 || !ensureReach() || complete && p.budgetGone()) return false;
        int base = (int) (certificate >> 8), height = (int) (certificate & HEIGHT_BITS);
        if (!p.reach.contains(base) || !columnFree(base, height)) return false;
        if (!geometryWorks(target, rules, base, height, false, (certificate & ACCESS_BIT) != 0)) return false;
        if (Planner.TRACE) p.log.add("COMMITTED PILLAR " + g.pos(target) + " base=" + g.pos(base) + " height=" + height);
        Planner.Decision decision = p.beginDecision(target);
        p.reach.saveBase();
        commitRejected = false;
        if (withPillar(base, height, () -> placeDirect(target, rules, true), true)) return finish(decision, target);
        return abort(decision, target);
    }

    /** Connect an upper work surface to the ground with ordinary jumpable steps, not a one-way pillar. */
    private boolean refillStairs(int requiredStand) {
        if (!ensureReach()) return false;
        List<Integer> ordered = new ArrayList<>();
        for (int stand : p.reach.nodes()) {
            if (p.walk.valid(stand) && !p.refillAccessible(stand)) ordered.add(stand);
        }
        if (!p.reach.contains(requiredStand) && p.walk.valid(requiredStand) && !p.refillAccessible(requiredStand)) ordered.add(requiredStand);
        ordered.sort(java.util.Comparator.comparingInt(top -> Math.abs(g.x(top) - g.x(requiredStand))
            + Math.abs(g.z(top) - g.z(requiredStand)) + 2 * Math.abs(g.y(top) - g.y(requiredStand))));
        if (ordered.size() > 32) ordered = new ArrayList<>(ordered.subList(0, 32));
        if (Planner.TRACE) p.log.add("REFILL ACCESS " + g.pos(requiredStand) + " existing landings=" + ordered.size());
        int attempts = 0;
        // maxPillar bounds an unsupported vertical pillar. A return staircase is
        // walked both ways and can connect a taller build to the certified home.
        for (int top : ordered) for (int[] route : stairRoutes(top)) {
            int base = route[0], height = route.length - 1;
            if (!ensureReach() || !p.reach.contains(base)) continue;
            boolean clear = true;
            for (int step = 1; step <= height && clear; step++) {
                int tread = route[step], riser = tread - g.stepY;
                clear = (g.rulesOf(tread).fullSolid() || g.rulesOf(riser).fullSolid() || p.tempCellFree(riser))
                    && (g.rulesOf(tread).fullSolid() || p.tempCellFree(tread)) && headRoom(tread)
                    && g.rulesOf(tread).traits().fluid() == Fluid.NONE;
            }
            if (!clear) continue;
            if (Planner.TRACE) p.log.add("REFILL TRY " + g.pos(base) + " -> " + g.pos(top) + " height=" + height);
            if (++attempts > 80 || p.budgetGone()) return false;
            Snap before = snap();
            boolean built = true;
            java.util.BitSet previousProtection = (java.util.BitSet) g.noPillarDown.clone();
            for (int cell : p.refillStands()) if (g.stateOf(cell) == Grid.TEMP) g.noPillarDown.set(cell);
            // Descend the access pillar first, then build from the ground onto
            // an EXISTING upper landing. A floating horizontal bridge cannot be
            // promised from a floor-centre pose: its outward face is out of sight.
            if (built) {
                if (p.descendTo(base) == null) {
                    if (Planner.TRACE) p.log.add("REFILL FAILED descending to " + g.pos(base));
                    built = false;
                }
                else {
                    p.cur = base;
                    stale = true;
                    built = ensureReach();
                    if (!built && Planner.TRACE) p.log.add("REFILL FAILED ground reach from " + g.pos(base)
                        + " valid=" + p.walk.valid(base) + " home=" + (p.anchor() < 0 ? "none" : g.pos(p.anchor())));
                }
            }
            for (int i = 1; i < route.length; i++) {
                g.noPillarDown.set(route[i]);
                g.noPillarDown.set(route[i] - g.stepY);
            }
            try {
                for (int step = 1; step <= height && built; step++) {
                    int tread = route[step], riser = tread - g.stepY;
                    int previous = route[step - 1];
                    String part = "riser";
                    // Existing treads need only a walking connection. Building
                    // under them wastes material and can hide the very face a
                    // shared return staircase is supposed to reuse.
                    boolean constructionRiser = !g.rulesOf(tread).fullSolid() && !g.rulesOf(riser).fullSolid();
                    if (constructionRiser) {
                        Option edge = p.placer.findStairRiserFromEdge(riser, previous);
                        built = edge == null ? placeAssisted(riser, SCAFFOLD, false) : placeWith(riser, SCAFFOLD, false, edge);
                    }
                    if (built) part = "tread";
                    if (built && !g.rulesOf(tread).fullSolid()) built = placeAssisted(tread, SCAFFOLD, false);
                    // The riser supplied a real placement face. Retaining it
                    // hides its own sides between adjacent treads, so remove it
                    // with a certified break while building. Floating solid
                    // treads remain jumpable and visible for later cleanup.
                    if (built && constructionRiser) {
                        part = "construction riser removal";
                        built = breakStairRiser(riser, previous);
                    }
                    if (built) part = "walking connection";
                    if (built) built = ensureReach() && p.walk.valid(tread) && p.reach.contains(tread);
                    if (built) p.cur = tread;
                    else if (Planner.TRACE) p.log.add("REFILL FAILED " + part + " at " + g.pos(tread)
                        + " cur=" + g.pos(p.cur) + " valid=" + p.walk.valid(tread) + " reachable=" + p.reach.contains(tread));
                }
                if (built && p.refillAccessible(requiredStand)) {
                    p.log.add("REFILL STAIRS: " + height + " walkable steps from " + g.pos(base) + " to " + g.pos(top));
                    return true;
                }
                if (built && Planner.TRACE) p.log.add("REFILL FAILED return certificate at " + g.pos(requiredStand));
            } finally {
                g.noPillarDown.clear();
                g.noPillarDown.or(previousProtection);
            }
            restore(before, -1);
        }
        return false;
    }

    /** Prefer clearing a construction riser from its previous tread. */
    private boolean breakStairRiser(int riser, int previous) {
        if (ensureReach()) {
            Option edge = p.placer.findStairRiserBreakFromEdge(riser, previous);
            if (edge != null) {
                Snap before = snap();
                int[] down = p.descendTo(previous);
                if (down != null && down.length == 0) {
                    g.clear(riser);
                    p.steps.add(p.stepOf(StepType.BREAK_TEMP, riser, Planner.TEMP_STATE, Phase.STRUCTURE, edge));
                    p.temps++;
                    p.cur = previous;
                    stale = true;
                    return true;
                }
                restore(before, -1);
            }
        }
        return breakAssisted(riser);
    }

    /** Ground-to-landing candidates, straight first then two outside turns. */
    private List<int[]> stairRoutes(int top) {
        List<int[]> routes = new ArrayList<>();
        java.util.BitSet goals = new java.util.BitSet();
        for (int floor : p.refillStands()) if (g.rulesOf(floor).fullSolid() && p.walk.valid(floor)) goals.set(floor);
        int[] extension = RefillStairSearch.find(g, top, goals, floor -> !g.nearLava(floor) && headRoom(floor)
            && g.rulesOf(floor).traits().fluid() == Fluid.NONE
            && (g.rulesOf(floor).fullSolid() || p.tempCellFree(floor)
                && !p.in.expectedFluids().containsKey(g.pos(floor))), 20_000);
        if (extension.length > 1) routes.add(extension);
        int limit = g.y(top) - g.minY - 1;
        int[] box = p.schematicBounds();
        List<List<Pos>> paths = new ArrayList<>();
        for (Face direction : Face.HORIZONTAL) {
            List<Pos> straight = new ArrayList<>();
            for (int down = 0; down <= limit; down++) straight.add(new Pos(g.x(top) + direction.dx * down,
                g.y(top) - down, g.z(top) + direction.dz * down));
            paths.add(straight);
            for (boolean clockwise : new boolean[]{false, true}) paths.add(OutsideStairPath.departing(g.pos(top),
                box[0] - 1, box[2] - 1, box[3] + 1, box[5] + 1, direction, clockwise, limit));
        }
        for (int height = 1; height <= limit; height++) {
            for (List<Pos> path : paths) {
                if (path.size() <= height) continue;
                int[] route = new int[height + 1];
                boolean inside = true;
                for (int i = 0; i <= height; i++) {
                    Pos at = path.get(height - i);
                    if (!g.in(at.x(), at.y(), at.z())) { inside = false; break; }
                    route[i] = g.idx(at);
                }
                if (inside && p.walk.valid(route[0]) && p.refillAccessible(route[0])) routes.add(route);
            }
        }
        return routes;
    }

    boolean placeWithRefillAccess(int target, Option wanted) {
        Planner.Decision decision = p.beginDecision(target);
        p.reach.saveBase();
        if (refillStairs(wanted.stand()) && ensureReach()) {
            Option refreshed = p.placer.find(target, p.targetAt[target].rules(), p.cur, false, null, wanted.stand(), true);
            if (refreshed != null && placeWith(target, p.targetAt[target].rules(), true, refreshed)
                && p.refillAccessible(p.cur)) return finish(decision, target);
        }
        return abort(decision, target);
    }

    private boolean scaffoldPass(int t, BlockRules tr, int radius, boolean deep) {
        commitRejected = false;
        valueFor = t; // this pillar stays up: prefer the one that also opens the most of the rest of the build
        return forEachPillar(t, radius, deep ? 80 : PILLAR_TRIES, deep, (b, k) -> geometryWorks(t, tr, b, k, false, deep), (b, k) -> {
            if (Planner.TRACE) p.log.add("SCAFFOLD geometry ok for " + g.pos(t) + " base " + g.pos(b) + " k=" + k + (deep ? " (access)" : ""));
            Planner.Decision d = p.beginDecision(t);
            stale = false;
            p.reach.saveBase();
            if (withPillar(b, k, () -> placeDirect(t, tr, true), true)) return finish(d, t); // the pillar stays up; finish rolls back itself if the commit rule says no
            return abort(d, t);
        });
    }

    /** A test that a pillar of height k on base b would allow something (geometry only; the caller simulates and rolls back). */
    private interface PillarTest {
        boolean works(int b, int k);
    }

    /**
     * Walks the (base, height) pairs nearest first - only reachable bases that are not chests etc., and only the heights whose eye
     * could be within reach of the cell (closed-form range) unless {@code deep} - and returns true as soon as {@code test} and then
     * {@code action} both succeed for one of them.
     */
    private boolean forEachPillar(int cell, int radius, int maxBases, boolean deep, PillarTest test, PillarTest action) {
        if (complete && p.budgetGone()) return false;
        if (!ensureReach()) return false; // inside a macro the reachable set may be out of date
        if (g.tempCells > 0) p.refreshReach0();
        PlannerConfig.Efficiency e = p.cfg.efficiency();
        int tx = g.x(cell), ty = g.y(cell), tz = g.z(cell);
        double reachR = p.cfg.effectiveReach() + 0.9;
        List<double[]> bases = new ArrayList<>(); // {cost, base, kmin, kmax}
        for (int y = Math.max(g.minY, ty - p.cfg.maxPillar() - 3); y <= Math.min(g.minY + g.sy - 1, ty + 2); y++) {
            for (int z = Math.max(g.minZ, tz - radius); z <= Math.min(g.minZ + g.sz - 1, tz + radius); z++) {
                for (int x = Math.max(g.minX, tx - radius); x <= Math.min(g.minX + g.sx - 1, tx + radius); x++) {
                    int b = g.idx(x, y, z);
                    if (!p.reach.contains(b) || g.rulesOf(b).interactive()) continue; // never start a pillar on a chest / hopper / door
                    int kmin = 1, kmax = p.cfg.maxPillar();
                    double dh2 = (double) (x - tx) * (x - tx) + (double) (z - tz) * (z - tz);
                    if (!deep) { // the eye (sneaking 1.27 .. standing 1.62 above the feet) must be within reach of the cell
                        if (dh2 > reachR * reachR) continue;
                        double w = Math.sqrt(reachR * reachR - dh2);
                        kmin = Math.max(1, (int) Math.ceil(ty + 0.5 - w - y - 1 - PlayerModel.EYE_STAND));
                        kmax = Math.min(kmax, (int) Math.floor(ty + 0.5 + w - y - 1 - PlayerModel.EYE_SNEAK));
                        if (kmin > kmax) continue;
                    }
                    // cost: new scaffold blocks (a base high up - the top of a pillar that is already standing, the top of the build -
                    // needs fewer), then getting there from where the player is; closeness to the block breaks ties
                    double cost = e.newTemp() * kmin + moveCost(b) + 0.01 * Math.sqrt(dh2) + 0.001 * Math.abs(y - ty);
                    bases.add(new double[]{cost, b, kmin, kmax});
                }
            }
        }
        bases.sort((a, b) -> a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
        if (Planner.TRACE) p.log.add("PILLAR BASES " + g.pos(cell) + " deep=" + deep + " count=" + bases.size());
        int valued = valueFor;
        valueFor = -1;
        java.util.Set<Long> done = new java.util.HashSet<>();
        if (valued >= 0) {
            // A witness can use a future neighbor. It does not mean the target
            // can be built from the current world. Score newly usable clicks,
            // so a shared pillar wins over separate pillars for each column.
            newlyReachable = new java.util.BitSet(g.size);
            for (Target target : p.in.targets()) {
                int targetCell = g.idx(target.pos());
                if (!p.remaining[targetCell]) continue;
                // Keep optimistic dependency value for components that cannot
                // be clicked until their supports are built. For structure,
                // distinguish that promise from a click available right now.
                if (p.witness[targetCell] == null || target.rules().fullSolid()
                    && target.rules().phase() == Phase.STRUCTURE && p.prerequisitesMet(targetCell)
                    && p.placer.findQuick(targetCell, target.rules(), p.cur, false, null) == null) newlyReachable.set(targetCell);
            }
            // A pillar that stays up: among the few cheapest ones that work, prefer the one whose top also opens the most of the rest of
            // the build (blocks nothing can place now) - e.g. one right next to a wall the player can then walk on. Every extra block
            // it opens is worth OPEN_WEIGHT of a new scaffold block.
            List<double[]> cands = new ArrayList<>(); // {score, base, height}
            int looked = 0;
            scan:
            for (double[] bb : bases) {
                if (complete && p.budgetGone()) return false;
                if (looked++ >= maxBases) break;
                int b = (int) bb[1], kmin = (int) bb[2], kmax = (int) bb[3];
                long useful = deep ? accessHeights(b) : -1L;
                if (useful == 0) continue;
                int floor = b, first = -1;
                // the lowest height that works on this base, and up to two blocks more (a taller pillar may open more of the build,
                // e.g. reach the top of a wall the player can then walk on)
                for (int k = 1; k <= kmax && (first < 0 || k <= first + 2); k++) {
                    if (complete && p.budgetGone()) return false;
                    int c = g.neighbor(floor, Face.UP);
                    if (c < 0 || !p.tempCellFree(c)) break;
                    floor = c;
                    if (k < kmin) continue;
                    if (deep && (g.y(b) + k + 1 < ty - 3 || (k < 64 && (useful & (1L << k)) == 0))) continue;
                    if (!test.works(b, k)) continue;
                    if (first < 0) first = k;
                    double score = bb[0] + e.newTemp() * (k - kmin) - e.newTemp() * OPEN_WEIGHT * opens(b, k, valued);
                    cands.add(new double[]{score, b, k});
                    if (cands.size() >= VALUED_PILLARS) break scan;
                }
            }
            cands.sort((a, b) -> a[0] != b[0] ? Double.compare(a[0], b[0]) : a[1] != b[1] ? Double.compare(a[1], b[1]) : Double.compare(a[2], b[2]));
            for (double[] c : cands) {
                if (complete && p.budgetGone()) return false;
                int b = (int) c[1], k = (int) c[2];
                done.add(((long) b << 8) | k);
                if (action.works(b, k)) return true;
                if (commitRejected) return false;
            }
        }
        int tried = 0;
        for (double[] bb : bases) {
            if (complete && p.budgetGone()) return false;
            if (!complete && tried++ >= maxBases) break;
            int b = (int) bb[1], kmin = (int) bb[2], kmax = (int) bb[3];
            long useful = deep ? accessHeights(b) : -1L; // an access pillar only helps at heights next to a stand he cannot reach now
            if (useful == 0) continue;
            int floor = b;
            for (int k = 1; k <= kmax; k++) {
                if (complete && p.budgetGone()) return false;
                int c = g.neighbor(floor, Face.UP);
                if (c < 0 || !p.tempCellFree(c)) break;
                floor = c;
                if (k < kmin) continue;
                if (deep && g.y(b) + k + 1 < ty - 3) continue; // too low to give access to anything near the cell
                if (deep && k < 64 && (useful & (1L << k)) == 0) continue;
                if (done.contains(((long) b << 8) | k)) continue; // tried above already
                if (test.works(b, k) && action.works(b, k)) return true;
                if (commitRejected) return false; // the macro worked but the RESULT breaks another block: no other pillar changes that
            }
        }
        return false;
    }

    /** Set by {@link #scaffoldPass} for the next {@link #forEachPillar}: the block the pillar is for (-1: plain cheapest-first order). */
    private int valueFor = -1;
    /** How many working pillars are compared by what they open (bounded: each costs a small walk search). */
    private static final int VALUED_PILLARS = 20;
    /** What each block a pillar opens is worth, as a fraction of one new scaffold block. */
    private static final double OPEN_WEIGHT = 0.15;
    private java.util.BitSet newlyReachable;

    /**
     * How many remaining blocks that nothing can place now (other than {@code except}) a player could place from the top of a k-high
     * pillar on base b, or from where he can walk to from there and back (simulated, then rolled back).
     */
    private int opens(int b, int k, int except) {
        int mark = g.mark();
        int f = b;
        for (int j = 0; j < k; j++) {
            f = g.neighbor(f, Face.UP);
            g.set(f, Planner.TEMP_STATE, SCAFFOLD);
        }
        int n = 0;
        if (p.walk.valid(f)) {
            if (scratch == null) {
                scratch = new Reach(p.walk, g.size);
                scratchPlacer = new Placer(g, p.walk, scratch, p.cfg.effectiveReach());
            }
            int fx = g.x(f), fy = g.y(f), fz = g.z(f), r = 6;
            scratch.computeBounded(f, f, fx - r, fx + r, fy - 4, fy + 4, fz - r, fz + r);
            int rr = r + 4;
            for (int y = Math.max(g.minY, fy - 4); y <= Math.min(g.minY + g.sy - 1, fy + 6); y++) {
                for (int z = Math.max(g.minZ, fz - rr); z <= Math.min(g.minZ + g.sz - 1, fz + rr); z++) {
                    for (int x = Math.max(g.minX, fx - rr); x <= Math.min(g.minX + g.sx - 1, fx + rr); x++) {
                        int u = g.idx(x, y, z);
                        if (u == except || !p.remaining[u] || !newlyReachable.get(u)) continue;
                        if (scratchPlacer.findQuick(u, p.targetAt[u].rules(), f, true, p.planned) != null) n++;
                    }
                }
            }
        }
        g.rollback(mark);
        return n;
    }

    /** What getting to stand b costs the player from where he is (walking, climbing, pillaring down), as in the candidate choice. */
    private double moveCost(int b) {
        PlannerConfig.Efficiency e = p.cfg.efficiency();
        if (b == p.cur) return 0;
        double dx = g.x(b) - g.x(p.cur), dz = g.z(b) - g.z(p.cur);
        double c = e.stand() + e.walk() * Math.sqrt(dx * dx + dz * dz) + e.height() * Math.abs(g.y(b) - g.y(p.cur));
        if (p.needsDescent(b)) c += e.descend() * Math.max(1, g.y(p.cur) - g.y(b));
        return c;
    }

    /**
     * Could a temporary pillar reach block t at all? (Geometry only, nothing is committed.) Used by the commit rule: a block
     * whose direct witness disappears is still ALIVE if a scaffold can reach it. {@code optimistic}: the neighbour to click
     * may still be a remaining target.
     */
    boolean scaffoldFeasible(int t) {
        return scaffoldFeasible(t, true);
    }

    /** @param access also look for access pillars (skipped at the start, where blocks without any spot yet are dormant anyway) */
    boolean scaffoldFeasible(int t, boolean access) {
        BlockRules tr = p.targetAt[t].rules();
        boolean optimistic = !p.requiresConcreteAccess(t);
        int tx = g.x(t), ty = g.y(t), tz = g.z(t);
        // first re-check the pillar that worked last time (one geometry test instead of a whole search)
        long known = knownPillar[t];
        if (known != 0) {
            int kb = (int) (known >> 8), kk = (int) (known & HEIGHT_BITS);
            boolean columnFree = p.reach.contains(kb);
            int f = kb;
            for (int j = 0; j < kk && columnFree; j++) {
                f = g.neighbor(f, Face.UP);
                columnFree = f >= 0 && p.tempCellFree(f);
            }
            if (columnFree && geometryWorks(t, tr, kb, kk, optimistic, (known & ACCESS_BIT) != 0)) return true;
            knownPillar[t] = 0;
        }
        // The pillar searches are the most expensive liveness check. A block for which they failed is not searched again until
        // something near it was committed (the final second-chance pass checks everything in full). Skipping them can only make the
        // planner more careful (the block counts as dead, the step that would cost it is refused), never accept a wrong step.
        if (access && !p.isRetrying() && feasFailedAt[t] != 0 && p.fineNearVersion(t) <= feasFailedAt[t]) return false;
        // Search: for each reachable base, only the pillar heights whose top stand can be within reach of t at all
        // (closed-form range, so most of the heights are never simulated), building each pillar one block at a time.
        double reachR = p.cfg.effectiveReach() + 0.9; // farthest a hit point can be from the centre of the target cell
        List<long[]> bases = new ArrayList<>();
        for (int y = Math.max(g.minY, ty - p.cfg.maxPillar() - 3); y <= Math.min(g.minY + g.sy - 1, ty + 2); y++) {
            for (int z = Math.max(g.minZ, tz - 4); z <= Math.min(g.minZ + g.sz - 1, tz + 4); z++) {
                for (int x = Math.max(g.minX, tx - 4); x <= Math.min(g.minX + g.sx - 1, tx + 4); x++) {
                    int b = g.idx(x, y, z);
                    if (!p.reach.contains(b) || g.rulesOf(b).interactive()) continue;
                    double dh2 = (double) (x - tx) * (x - tx) + (double) (z - tz) * (z - tz);
                    if (dh2 > reachR * reachR) continue;
                    double w = Math.sqrt(reachR * reachR - dh2);
                    int kmin = Math.max(1, (int) Math.ceil(ty + 0.5 - w - y - 1 - PlayerModel.EYE_STAND));
                    int kmax = Math.min(p.cfg.maxPillar(), (int) Math.floor(ty + 0.5 + w - y - 1 - PlayerModel.EYE_SNEAK));
                    if (kmin > kmax) continue;
                    bases.add(new long[]{(long) dh2 * 64 + Math.abs(y - ty), b, kmin, kmax});
                }
            }
        }
        bases.sort((a, b) -> Long.compare(a[0], b[0]));
        int tried = 0;
        for (long[] bb : bases) {
            if (tried++ >= 60) break;
            int b = (int) bb[1], kmin = (int) bb[2], kmax = (int) bb[3];
            int f = b;
            for (int k = 1; k <= kmax; k++) {
                f = g.neighbor(f, Face.UP);
                if (f < 0 || !p.tempCellFree(f)) break;
                if (k < kmin || !headRoom(f)) continue;
                // the top of a k-high pillar as a virtual stand first (nothing written to the world); only a hit is simulated for real
                if (p.placer.findVirtual(t, tr, f, optimistic, optimistic ? p.planned : null) == null) continue;
                if (geometryWorks(t, tr, b, k, optimistic, false)) {
                    knownPillar[t] = ((long) b << 8) | k;
                    return true;
                }
            }
        }
        if (!access) return false;
        boolean ok = accessFeasible(t, tr, optimistic);
        if (!ok) feasFailedAt[t] = Math.max(1, p.versionNow());
        return ok;
    }

    /** Low bits of a packed pillar: its height; the bit above: "access pillar" (the block is placed from a stand walked to from its top). */
    private static final int HEIGHT_BITS = 0x7F, ACCESS_BIT = 0x80;
    /** (base, height) pairs one liveness check may simulate for access pillars (each one is a small bounded walk search). */
    private static final int ACCESS_TRIES = 24;

    /**
     * An ACCESS pillar: a short pillar the player climbs to step onto a spot he cannot get to otherwise (a gap left in a wall, the top of
     * a wall, a roof), places t from somewhere he can walk to from there, comes back to the pillar and pillars down. The fallbacks build
     * exactly this (their "access" pass), so the commit rule must count it too: without it, two blocks that are each placed from a
     * different such spot looked like they killed each other (the player can only be at one of them at a time).
     * Only heights that put the pillar top next to a stand that is NOT reachable now are tried - a pillar that gives no new stand
     * cannot give access to anything.
     */
    private boolean accessFeasible(int t, BlockRules tr, boolean optimistic) {
        int tx = g.x(t), ty = g.y(t), tz = g.z(t);
        int r = 5;
        List<long[]> cand = new ArrayList<>(); // {distance key, base, height}
        for (int y = Math.max(g.minY, ty - p.cfg.maxPillar() - 3); y <= Math.min(g.minY + g.sy - 1, ty + 2); y++) {
            for (int z = Math.max(g.minZ, tz - r); z <= Math.min(g.minZ + g.sz - 1, tz + r); z++) {
                for (int x = Math.max(g.minX, tx - r); x <= Math.min(g.minX + g.sx - 1, tx + r); x++) {
                    int b = g.idx(x, y, z);
                    if (!p.reach.contains(b) || g.rulesOf(b).interactive()) continue;
                    long key = ((long) (x - tx) * (x - tx) + (long) (z - tz) * (z - tz)) * 64 + Math.abs(y - ty);
                    for (Face d : Face.HORIZONTAL) {
                        int nx = x + d.dx, nz = z + d.dz;
                        if (!g.in(nx, y, nz)) continue;
                        // stands beside the column that the top of a k-high pillar could jump onto or step down to (up to 3 lower)
                        for (int vy = y + 1; vy <= Math.min(g.minY + g.sy - 1, y + p.cfg.maxPillar() + 1); vy++) {
                            int v = g.idx(nx, vy, nz);
                            if (p.reach.contains(v) || !p.walk.valid(v)) continue;
                            int k = (int) Math.ceil(p.walk.feet(v) - PlayerModel.JUMP - (y + g.stand[b]) - 1e-6);
                            k = Math.max(1, k);
                            if (k > p.cfg.maxPillar() || g.y(b) + k + 1 < ty - 3) continue;
                            cand.add(new long[]{key, b, k});
                        }
                    }
                }
            }
        }
        cand.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : a[2] != b[2] ? Long.compare(a[2], b[2]) : Long.compare(a[1], b[1]));
        int tried = 0;
        long last = -1;
        for (long[] c : cand) {
            int b = (int) c[1], k = (int) c[2];
            long id = ((long) b << 8) | k;
            if (id == last) continue; // the same pillar found through two neighbours
            last = id;
            if (tried++ >= ACCESS_TRIES) break;
            if (!columnFree(b, k)) continue;
            if (geometryWorks(t, tr, b, k, optimistic, true)) {
                knownPillar[t] = id | ACCESS_BIT;
                return true;
            }
        }
        return false;
    }

    /** Could a player stand on a scaffold block placed in (free) cell f: the two cells above it are free? */
    private boolean headRoom(int f) {
        int a = f + g.stepY, b2 = a + g.stepY;
        return g.y(f) + 2 < g.minY + g.sy && g.passable[a] && g.passable[b2];
    }

    /**
     * The pillar heights (bit k) on base b whose top the player could step or drop from onto a valid stand beside the column that he
     * cannot reach now - the only heights at which an access pillar opens anything new.
     */
    private long accessHeights(int b) {
        long bits = 0;
        int x = g.x(b), y = g.y(b), z = g.z(b);
        for (Face d : Face.HORIZONTAL) {
            int nx = x + d.dx, nz = z + d.dz;
            if (!g.in(nx, y, nz)) continue;
            for (int vy = y + 1; vy <= Math.min(g.minY + g.sy - 1, y + p.cfg.maxPillar() + 1); vy++) {
                int v = g.idx(nx, vy, nz);
                if (p.reach.contains(v) || !p.walk.valid(v)) continue;
                double feetV = p.walk.feet(v);
                // tops from which v is a jump up of at most 1 or a drop of at most 3
                for (int k = 1; k <= Math.min(63, p.cfg.maxPillar()); k++) {
                    double top = y + g.stand[b] + k; // feet on the k-th scaffold block (full blocks)
                    if (feetV - top <= PlayerModel.JUMP + 1e-6 && top - feetV <= p.cfg.maxDrop() + 1e-6) bits |= 1L << k;
                }
            }
        }
        return bits;
    }

    /** Are the k cells above base b free cells (air, not part of the build) for a pillar? */
    private boolean columnFree(int b, int k) {
        int f = b;
        for (int j = 0; j < k; j++) {
            f = g.neighbor(f, Face.UP);
            if (f < 0 || !p.tempCellFree(f)) return false;
        }
        return true;
    }

    /** Per target: the (base cell, height) of a pillar that recently worked, packed as base << 8 | [access bit] | height. */
    private final long[] knownPillar;

    // ---- committed pillars: an O(1) "is this block still alive?" answer for blocks that only a scaffold pillar can reach

    /** Per target: a pillar (base << 8 | height) verified in the COMMITTED world (a tentative world that was rolled back never counts); 0 = none. */
    private final long[] committedPillar;

    /** The pillar just verified for t belongs to the world that is now being committed. */
    void commitPillar(int t) {
        committedPillar[t] = knownPillar[t];
    }

    void forgetPillar(int t) {
        committedPillar[t] = 0;
    }

    /** Forget the committed pillars of every block around cell c (something they may depend on changed in a way not tracked cell by cell). */
    void forgetPillarsNear(int c) {
        int x = g.x(c), y = g.y(c), z = g.z(c);
        for (int yy = Math.max(g.minY, y - 20); yy <= Math.min(g.minY + g.sy - 1, y + 6); yy++) {
            for (int zz = Math.max(g.minZ, z - 8); zz <= Math.min(g.minZ + g.sz - 1, z + 8); zz++) {
                for (int xx = Math.max(g.minX, x - 8); xx <= Math.min(g.minX + g.sx - 1, x + 8); xx++) {
                    committedPillar[g.idx(xx, yy, zz)] = 0;
                }
            }
        }
    }

    /**
     * True if block t's committed pillar cannot have been affected by a change at the given cells: its base is still reachable and
     * none of the changed cells lies in the box that contains the pillar column and the line of sight up to t. Then t is still alive
     * and no geometry has to be re-simulated (this check used to dominate the running time on large builds).
     */
    boolean pillarUnaffected(int t, int[] changed) {
        long known = committedPillar[t];
        if (known == 0 || (known & ACCESS_BIT) != 0) return false; // an access pillar depends on stands around it: always re-check
        int kb = (int) (known >> 8), kk = (int) (known & HEIGHT_BITS);
        if (!p.reach.contains(kb)) return false;
        int bx = g.x(kb), by = g.y(kb), bz = g.z(kb), tx = g.x(t), ty = g.y(t), tz = g.z(t);
        int x0 = Math.min(bx, tx) - 1, x1 = Math.max(bx, tx) + 1;
        int z0 = Math.min(bz, tz) - 1, z1 = Math.max(bz, tz) + 1;
        int y0 = Math.min(by, ty) - 1, y1 = Math.max(by + kk + 4, ty + 1);
        for (int c : changed) {
            int cx = g.x(c), cy = g.y(c), cz = g.z(c);
            if (cx >= x0 && cx <= x1 && cz >= z0 && cz <= z1 && cy >= y0 && cy <= y1) return false;
        }
        return true;
    }

    /** Would a stand on top of a k-high pillar on base b be able to place t (cell with rules tr)? (Simulated, then rolled back.) */
    private boolean geometryWorks(int t, BlockRules tr, int b, int k, boolean optimistic, boolean deep) {
        int mark = g.mark();
        int f = b;
        for (int j = 0; j < k; j++) {
            f = g.neighbor(f, Face.UP);
            g.set(f, Planner.TEMP_STATE, SCAFFOLD);
        }
        boolean ok = p.walk.valid(f) && p.placer.find(t, tr, f, optimistic, optimistic ? p.planned : null, f, true) != null;
        if (!ok && deep && p.walk.valid(f)) {
            // "access" pillar: does the pillar top let the player WALK to a stand that can place t?
            // (A separate reach set, so the planner's own reach/undo state is untouched.)
            if (scratch == null) {
                scratch = new Reach(p.walk, g.size);
                scratchPlacer = new Placer(g, p.walk, scratch, p.cfg.effectiveReach());
            }
            int r = 8;
            // only stands he can come back to the pillar from: it is his way down again
            scratch.computeBounded(f, f, g.x(t) - r, g.x(t) + r, g.y(t) - 9, g.y(t) + 6, g.z(t) - r, g.z(t) + r);
            ok = scratchPlacer.find(t, tr, f, optimistic, optimistic ? p.planned : null, -1, true) != null;
        }
        g.rollback(mark);
        return ok;
    }

    /** Would a stand on top of a k-high pillar on base b see an exposed face of cell c to break it? */
    private boolean breakGeometryWorks(int c, int b, int k) {
        int mark = g.mark();
        int f = b;
        for (int j = 0; j < k; j++) {
            f = g.neighbor(f, Face.UP);
            g.set(f, Planner.TEMP_STATE, SCAFFOLD);
        }
        boolean ok = p.walk.valid(f) && p.placer.findBreak(c, f, f) != null;
        g.rollback(mark);
        return ok;
    }

    private Reach scratch;
    private Placer scratchPlacer;

    private boolean withPillar(int b, int k, BooleanSupplier action) {
        return withPillar(b, k, action, false);
    }

    /**
     * Inside the current macro: jump-builds a k-high pillar on base b, runs {@code action} (from its top, or from anywhere the
     * player can walk to from there), then breaks the pillar again - unless {@code persist}: then it stays up, the player keeps using
     * it for the next blocks and pillars down it when he has to (see Planner.descendTo).
     */
    private boolean withPillar(int b, int k, BooleanSupplier action, boolean persist) {
        if (!ensureReach() || !p.reach.contains(b)) return false;
        if (p.descendTo(b) == null) return false; // getting to the base may mean pillaring down first
        stale = true;
        int[] cells = new int[k];
        int floor = b;
        for (int j = 0; j < k; j++) {
            // the player is standing on `floor` (b is reachable now; later floors are the pillar he just built), so no reach search is needed
            if (j == 0) p.cur = b;
            Option po = p.placer.pillarOption(floor, false);
            if (po == null) return false;
            int cell = g.neighbor(floor, Face.UP);
            if (!p.canAddScaffold()) return false;
            g.set(cell, Planner.TEMP_STATE, SCAFFOLD);
            p.steps.add(p.stepOf(StepType.PLACE_TEMP, cell, Planner.TEMP_STATE, Phase.STRUCTURE, po));
            p.temps++;
            cells[j] = cell;
            floor = cell;
            if (!p.walk.valid(cell)) return false;
            p.cur = cell;
            stale = true;
        }
        if (!action.getAsBoolean()) return false;
        if (persist) return true;
        for (int j = k - 1; j >= 0; j--) {
            if (!breakTemp(cells[j])) return false;
        }
        return true;
    }

    /** The planner's reach set is recomputed lazily inside macros (the pillar steps do not need it). */
    private boolean stale;

    /** A macro of another class (the pit) starts: the reach set is current, and the macro's own steps are compared with it. */
    void beginMacro() {
        stale = false;
        p.reach.saveBase();
    }

    /** A step of another class's macro changed the player's spot or the world: the reach set has to be recomputed before it is used again. */
    void markStale() {
        stale = true;
    }

    boolean ensureReach() {
        if (stale) {
            p.reach.recompute(p.cur);
            stale = false;
        }
        return p.reach.count() > 0;
    }

    // ================================================================== helper blocks (a face to click)

    /**
     * Temporary support for block t: a helper block in a free (non-target) cell next to it, in a direction it may be clicked from.
     * If that cell has nothing to be placed against either, the helper becomes the top of a column built up from the first solid
     * block below it. Then t is placed against the helper (from the ground, sneaking, from a pillar - whatever works), and the
     * helpers are broken again, top first. Shortest columns are tried first.
     */
    private boolean support(int t) {
        BlockRules tr = p.preparingDry == t ? p.targetAt[t].rules().traits().dryPlacement() : p.targetAt[t].rules();
        if (tr.attachTo() != null || tr.needsSupport()) return false; // it would fall / lose its attachment when the helper goes
        commitRejected = false;
        return supportPass(t, tr, false);
    }

    /**
     * Stage 6, the very last resort before a block is given up on ({@link #handle}, {@link #rescue}): a helper block may stand in a cell of the build that
     * is still empty, and is taken down again before that block is placed. Two hoppers that face each other (a hopper clock) need it: a hopper's facing is
     * the opposite of the side clicked, so whichever goes first needs a helper where the other one will be. Only columns that really use such a cell are
     * new; the others failed in {@link #support}. (Kept out of {@link #support} on purpose: it would change plans that never needed it.)
     */
    /** Test hook: switches the last-resort helper-in-a-pending-cell pass off. */
    static boolean LENIENT = true;
    /** How many last-resort helper macros one plan may try (each is a full simulation). */
    private static final int MAX_LENIENT_TRIES = 300;
    private int lenientTries;
    private final java.util.Map<Integer, Integer> rescueHelperTries = new java.util.HashMap<>();

    private boolean supportLenient(int t) {
        if (!LENIENT) return false;
        BlockRules tr = p.preparingDry == t ? p.targetAt[t].rules().traits().dryPlacement() : p.targetAt[t].rules();
        if (tr.attachTo() != null || tr.needsSupport()) return false;
        // only a block whose facing comes from the side it is clicked on (a hopper, a shulker box, a wall-mounted thing) needs a helper exactly where its
        // neighbour will be; any other block simply waits for that neighbour (a random 2400-block structure spent 35 s of its plan on the others)
        if (tr.allowedClickFaces().isEmpty()) return false;
        // Early lookahead can exhaust the shared heuristic budget before the
        // finished-world rescue pass ever sees a hopper pair. Reserve at most
        // three thorough attempts per target between cleanup passes that remove
        // obstructions; the plan's time budget still bounds the entire pass.
        if (p.retrying && (complete || p.preparingDry == t)) {
            int tries = rescueHelperTries.getOrDefault(t, 0);
            if (tries >= 3) return false;
            rescueHelperTries.put(t, tries + 1);
        } else {
            if (lenientTries >= MAX_LENIENT_TRIES) return false;
            lenientTries++;
        }
        commitRejected = false;
        lenientCells = true;
        try {
            return supportPass(t, tr, true);
        } finally {
            lenientCells = false;
        }
    }

    /** Set during {@link #supportLenient}: a cell of the build that is still empty may hold a helper block for a while. */
    private boolean lenientCells;

    private boolean supportPass(int t, BlockRules tr, boolean onlyThroughPendingCells) {
        List<List<Integer>> columns = new ArrayList<>();
        for (Face d : Face.ALL) {
            if (!tr.acceptsClickNeighbor(d)) continue;
            int socket = g.neighbor(t, d);
            List<Integer> col = column(socket);
            if (!onlyThroughPendingCells && (!p.in.temps().isEmpty() || !p.in.keep().isEmpty()) && (col == null || col.size() > 4)) {
                addSideSupports(socket, columns);
            }
            if (col == null) continue;
            if (onlyThroughPendingCells && col.stream().noneMatch(c -> p.targetAt[c] != null)) continue;
            columns.add(col);
        }
        columns.sort((a, b) -> Integer.compare(a.size(), b.size()));
        commitRejected = false;
        for (List<Integer> col : columns) {
            if (runSupport(t, tr, col)) {
                if (col.size() > 1 && col.get(1) != col.getFirst() + g.stepY) {
                    p.log.add("SIDE SUPPORT: " + col.size() + " scaffold blocks attached to an existing upper face for " + g.pos(t));
                }
                return true;
            }
            if (commitRejected) return false; // same result whichever column: the finished block itself breaks another block
            if (Planner.TRACE) p.log.add("SUPPORT failed for " + g.pos(t) + " via " + g.pos(col.get(col.size() - 1)) + " (" + col.size() + " helpers): " + why);
        }
        return false;
    }

    /** Prefer a short arm attached to a reachable high face over building a
     * helper column all the way up from the ground in a replan. */
    private void addSideSupports(int socket, List<List<Integer>> supports) {
        if (!freeCell(socket) || !ensureReach()) return;
        for (Face side : Face.HORIZONTAL) {
            List<Integer> arm = new ArrayList<>();
            int cell = socket;
            for (int length = 1; length <= 3 && freeCell(cell); length++) {
                arm.addFirst(cell);
                int anchor = g.neighbor(cell, side);
                if (anchor < 0) break;
                if (!g.isAir(anchor)) {
                    if (g.rulesOf(anchor).clickable() && p.placer.find(cell, SCAFFOLD, p.cur, false, null, -1, true) != null) {
                        supports.add(arm);
                    }
                    break;
                }
                cell = anchor;
            }
        }
    }

    private boolean freeCell(int c) {
        if (c < 0) return false;
        if (p.tempCellFree(c)) return true;
        // (the last-resort pass of support(): an empty cell of the build that a hard redstone rule does not protect)
        // In the rescue pass another target may have been marked manual too.
        // It is still an empty cell: a helper placed AND removed by this atomic
        // macro can unlock mutually-facing hoppers without changing that target.
        return lenientCells && p.targetAt[c] != null && (p.remaining[c] || p.retrying) && g.isAir(c)
            && !(p.redstone() != null && (p.redstone().isWatched(c) || p.redstone().scaffoldFires(c)));
    }

    /** The helper cells for support cell s, bottom first: just [s] if it can be placed against something, else s plus the free cells below it. */
    List<Integer> column(int s) {
        if (!freeCell(s)) return null;
        for (Face f : Face.ALL) {
            int n = g.neighbor(s, f);
            if (n >= 0 && !g.isAir(n) && g.rulesOf(n).clickable()) return List.of(s);
        }
        List<Integer> col = new ArrayList<>();
        int c = s;
        while (true) {
            if (!freeCell(c) || col.size() >= p.cfg.maxPillar()) return null;
            col.add(0, c);
            int below = g.neighbor(c, Face.DOWN);
            if (below < 0) return null;
            if (!g.isAir(below)) return g.rulesOf(below).clickable() ? col : null;
            c = below;
        }
    }

    private boolean runSupport(int t, BlockRules tr, List<Integer> col) {
        // A short common helper column can itself be the construction pillar.
        // Dropping to an existing stand afterward must leave the helper intact;
        // otherwise use the established assisted construction below.
        if (!lenientCells && p.preparingDry < 0 && col.size() > 1 && col.size() <= p.cfg.maxDrop()
            && col.get(1) == col.getFirst() + g.stepY
            && hasSharedHelperTarget(t, col)) {
            Planner.Decision d = p.beginDecision(t);
            stale = false;
            p.reach.saveBase();
            int base = g.neighbor(col.get(0), Face.DOWN);
            boolean built = base >= 0 && withPillar(base, col.size(), () -> placeDirect(t, tr, true), true);
            for (int helper : col) built &= g.stateOf(helper) == Planner.TEMP_STATE;
            if (built && usefulSharedHelper(t, col)) {
                if (finish(d, t)) return true;
            } else abort(d, t);
            commitRejected = false;
        }
        if (!lenientCells && col.size() > 1 && col.size() <= 4) {
            if (runSupport(t, tr, col, true, true)) return true;
            commitRejected = false;
        }
        return runSupport(t, tr, col, true, false);
    }

    private boolean runSupport(int t, BlockRules tr, List<Integer> col, boolean allowReuse, boolean retainAccess) {
        Planner.Decision d = p.beginDecision(t);
        stale = false;
        p.reach.saveBase();
        for (int h : col) {
            if (!placeAssisted(h, SCAFFOLD, false, retainAccess)) return abort(d, t);
        }
        if (!placeAssisted(t, tr, true)) return abort(d, t);
        if (allowReuse && usefulSharedHelper(t, col)) {
            if (finish(d, t)) return true;
            // A retained helper must pass every ordinary commit/removal check.
            // finish rolled back the failed decision; retry the original atomic
            // build-and-remove macro rather than losing an otherwise legal click.
            commitRejected = false;
            return runSupport(t, tr, col, false, retainAccess);
        }
        for (int i = col.size() - 1; i >= 0; i--) {
            if (!breakAssisted(col.get(i))) return abort(d, t);
        }
        return finish(d, t);
    }

    /** Retain a helper only for another actual click it already enables. Never
     * retain a borrowed target cell or a cell a standing observer watches. */
    private boolean usefulSharedHelper(int placed, List<Integer> column) {
        if (lenientCells || p.preparingDry >= 0 || !ensureReach()) return false;
        for (int helper : column)
            if (p.targetAt[helper] != null || p.redstone() != null && p.redstone().isWatched(helper)) return false;
        for (int helper : column) for (Face face : Face.ALL) {
            int next = g.neighbor(helper, face);
            if (next < 0 || next == placed || !p.remaining[next] || p.targetAt[next] == null) continue;
            BlockRules rules = p.targetAt[next].rules();
            if (!rules.acceptsClickNeighbor(face.opposite())) continue;
            Option click = p.placer.findQuick(next, rules, p.cur, false, null);
            if (click != null && column.contains(click.neighbor())) return true;
        }
        return false;
    }

    private boolean hasSharedHelperTarget(int placed, List<Integer> column) {
        for (int helper : column) if (p.targetAt[helper] != null) return false;
        for (int helper : column) for (Face face : Face.ALL) {
            int next = g.neighbor(helper, face);
            if (next >= 0 && next != placed && p.remaining[next] && p.targetAt[next] != null
                && p.targetAt[next].rules().acceptsClickNeighbor(face.opposite())) return true;
        }
        return false;
    }

    // ================================================================== shared macro pieces

    /** Places a cell (target or helper) from the reachable stands, or else from the top of a temporary pillar. */
    boolean placeAssisted(int cell, BlockRules r, boolean isTarget) {
        return placeAssisted(cell, r, isTarget, false);
    }

    /** Keep the construction access pillar while extending a helper column;
     * the enclosing macro certifies every retained block and final cleanup. */
    private boolean placeAssisted(int cell, BlockRules r, boolean isTarget, boolean retainAccess) {
        if (placeDirect(cell, r, isTarget)) return true;
        return forEachPillar(cell, 4, PILLAR_TRIES, false, (b, k) -> geometryWorks(cell, r, b, k, false, false), (b, k) -> {
            Snap s = snap();
            if (withPillar(b, k, () -> placeDirect(cell, r, isTarget), retainAccess)) return true;
            restore(s, isTarget ? cell : -1);
            return false;
        });
    }

    /** Places a cell with a click from a reachable stand (every position and eye height, or jumping onto the block below it). */
    private int preparingWater = -1;

    /** Dry installation is construction, not a pour. Keep the target pending
     * and certify a separate bucket click after the assisted approach. */
    boolean prepareDry(int cell, BlockRules dry) {
        Planner.Decision decision = p.beginDecision(cell);
        p.reach.saveBase();
        stale = false;
        p.preparingDry = cell;
        boolean installed;
        try { installed = placeAssisted(cell, dry, true); }
        finally { p.preparingDry = -1; }
        if (installed && ensureReach() && finishDry(decision, cell)) return true;
        abort(decision, -1);
        p.preparingDry = cell;
        try { return p.retrying && dryLanding(cell, dry) || support(cell) || supportLenient(cell); }
        finally { p.preparingDry = -1; }
    }

    /** A side platform can connect a legal-height ascent pillar to a higher
     * existing work surface. It is constructed with real clicks, then retained
     * only if the final bucket access and removal checks both accept it. */
    private boolean dryLanding(int target, BlockRules dry) {
        List<Integer> floors = new ArrayList<>();
        for (int y = g.y(target) - 2; y < g.y(target); y++)
            for (int z = g.z(target) - 3; z <= g.z(target) + 3; z++)
                for (int x = g.x(target) - 3; x <= g.x(target) + 3; x++) {
                    if (!g.in(x, y, z)) continue;
                    int floor = g.idx(x, y, z), below = g.neighbor(floor, Face.DOWN);
                    if (!p.tempCellFree(floor) || below < 0 || !g.rulesOf(below).clickable()) continue;
                    floors.add(floor);
                }
        floors.sort(java.util.Comparator.comparingInt(floor -> Math.abs(g.x(floor) - g.x(target))
            + Math.abs(g.z(floor) - g.z(target)) + Math.abs(g.y(floor) - g.y(target))));
        int attempts = 0;
        for (int floor : floors) {
            if (++attempts > 12 || p.budgetGone()) break;
            Planner.Decision decision = p.beginDecision(target);
            stale = false;
            p.reach.saveBase();
            valueFor = -1;
            boolean built = placeDirect(floor, SCAFFOLD, false)
                || forEachPillar(floor, 4, PILLAR_TRIES, false,
                    (base, height) -> geometryWorks(floor, SCAFFOLD, base, height, false, false),
                    (base, height) -> {
                        Snap before = snap();
                        if (withPillar(base, height, () -> placeDirect(floor, SCAFFOLD, false), true)) return true;
                        restore(before, -1);
                        return false;
                    });
            boolean installed = built && ensureReach()
                && (placeDirect(target, dry, true) || dryHelpersFromLanding(target, dry));
            if (installed && finishDry(decision, target)) return true;
            abort(decision, -1);
            if (Planner.TRACE) p.log.add("DRY LANDING " + g.pos(target) + " floor=" + g.pos(floor)
                + " built=" + built + " installed=" + installed);
        }
        return false;
    }

    /** The work surface and the clickable helper are separate requirements.
     * Build and remove the helper inside the same decision as the landing, so
     * the usual final access and scaffold-removal checks cover the whole job. */
    private boolean dryHelpersFromLanding(int target, BlockRules dry) {
        boolean previous = lenientCells;
        lenientCells = true;
        try {
            for (Face face : Face.ALL) {
                if (!dry.acceptsClickNeighbor(face)) continue;
                List<Integer> helpers = column(g.neighbor(target, face));
                if (helpers == null || helpers.size() > 3) continue;
                Snap before = snap();
                boolean ok = true;
                for (int helper : helpers) if (!placeAssisted(helper, SCAFFOLD, false)) { ok = false; break; }
                boolean supported = ok;
                if (ok) ok = placeDirect(target, dry, true);
                boolean installed = ok;
                for (int i = helpers.size() - 1; ok && i >= 0; i--) ok = breakAssisted(helpers.get(i));
                if (ok && ensureReach()) return true;
                if (Planner.TRACE) p.log.add("DRY LANDING HELPERS " + g.pos(target) + " via="
                    + g.pos(helpers.get(helpers.size() - 1)) + " supported=" + supported + " installed=" + installed
                    + " removed=" + ok + " cur=" + g.pos(p.cur));
                restore(before, target);
            }
            return false;
        } finally { lenientCells = previous; }
    }

    private boolean finishDry(Planner.Decision decision, int cell) {
        if (!ensureReach()) return abort(decision, -1);
        int[] changed = g.changedSince(decision.gridMark);
        List<Object[]> updates = p.applyAndVerify(changed, true, p.cur, cell, true);
        int previous = p.preparingDry;
        p.preparingDry = -1;
        Option bucket;
        boolean pillar;
        try {
            bucket = updates == null ? null : p.placer.find(cell, p.targetAt[cell].rules(), p.cur, false, null, -1, true);
            pillar = updates != null && bucket == null && scaffoldFeasible(cell);
        } finally { p.preparingDry = previous; }
        if (updates == null || bucket == null && !pillar) {
            if (Planner.TRACE) p.log.add("DRY CERTIFICATE " + g.pos(cell) + " updates=" + (updates != null)
                + " bucket=" + (bucket != null) + " pillar=" + pillar + " escape=" + p.lastEscapeFail
                + " victim=" + (p.lastVictim < 0 ? "none" : g.pos(p.lastVictim))
                + " temp=" + (p.lastTempBlocker < 0 ? "none" : g.pos(p.lastTempBlocker)) + " cur=" + g.pos(p.cur));
            return abort(decision, -1);
        }
        updates.add(new Object[]{cell, bucket});
        p.finishCommitNoTarget(decision, changed, updates, p.cur);
        p.refresh(cell);
        p.log.add("DRY INSTALL: " + g.pos(cell) + "; assisted access, bucket reserved");
        return true;
    }

    /** A checked scaffold macro exposes the real face for the bucket first. */
    boolean prepareWater(int cell, BlockRules water) {
        Planner.Decision decision = p.beginDecision(cell);
        p.reach.saveBase();
        stale = false;
        preparingWater = cell;
        try {
            if (!placeAssisted(cell, water, true)) return abort(decision, cell);
            int[] changed = g.changedSince(decision.gridMark);
            List<Object[]> updates = p.applyAndVerify(changed, true, p.cur, -1, true);
            if (updates == null) return abort(decision, cell);
            p.finishCommitNoTarget(decision, changed, updates, p.cur);
            p.unparkAll();
            return true;
        } finally { preparingWater = -1; }
    }

    boolean placeDirect(int cell, BlockRules r, boolean isTarget) {
        if (!ensureReach()) return false;
        Option o = p.placer.find(cell, r, p.cur, false, null, -1, true);
        if (o == null) return false;
        Snap before = snap();
        if (placeWith(cell, r, isTarget, o)) {
            // placed from that spot, the block walls the player in: try a spot that still has a way home once the block is there
            if (ensureReach()) return true;
            boolean retry = p.computeSafeAfter();
            restore(before, isTarget ? cell : -1);
            if (!retry || !ensureReach()) return false;
            Option alt = p.safeOption(cell, r);
            if (alt == null || alt.stand() == o.stand()) return false;
            return placeWith(cell, r, isTarget, alt) && ensureReach();
        }
        return false;
    }

    /** The click of {@link #placeDirect} with option o (getting down to its stand first if it is down a pillar). */
    private boolean placeWith(int cell, BlockRules r, boolean isTarget, Option o) {
        // BUG FOUND the day task 4 was written (LESSONS.md S5-6): this is a FOURTH place that commits a real target, entirely separate
        // from tryPlace/promote/placeIfSafe (it is how the fallback macros - helper blocks, a temporary pillar - finish the placement
        // they built the scaffolding for) - a fluid check added only to the other three never ran for the real brewer's waterlogged
        // trapdoor at all. A pure REFUSAL, no state touched: the macros around this call snapshot and restore the grid, steps and
        // remaining[] and treat true as "placed" - an earlier version marked the block MANUAL here and returned true, which is exactly
        // what made the second-chance pass loop (LESSONS.md S5-7). Giving up on the block properly is handle()'s first step
        // (refuseUnsafeFluids), which runs before any macro gets this far; this is only the last line of defence.
        if (isTarget && !p.precedence.ready(cell)) return false;
        if (isTarget && (p.redstoneNotYet(cell) || p.preparingDry != cell
            && (p.fluidEscapeNote(cell) != null || p.fluidNotYet(cell)))) {
            if (Planner.TRACE)
                p.log.add("POUR_GATE " + g.pos(cell) + " escape=" + p.fluidEscapeNote(cell)
                    + " enclosure=" + p.fluidNotYet(cell) + " redstone=" + p.redstoneNote(cell));
            return false;
        }
        if (isTarget && !p.canPourFrom(cell, o)) return false;
        if (isTarget && preparingWater != cell && !p.aquaticReady(cell)) return false;
        if (preparingWater == cell && o.jump()) return false;
        if (isTarget && (r.traits().waterlogged() || r.traits().fluid() == Fluid.WATER)
            && !p.refillAccessible(o.stand())) {
            int stand = o.stand();
            if (!refillStairs(stand) || !ensureReach()) return false;
            o = p.placer.find(cell, r, p.cur, false, null, stand, true);
            if (o == null) return false;
        }
        int[] down = p.descendTo(o.stand()); // the spot may be down a scaffold pillar
        if (down == null) return false;
        if (down.length > 0) {
            o = p.placer.find(cell, r, o.stand(), false, null, o.stand(), true); // the click again, without those blocks
            if (o == null) return false;
        }
        if (isTarget) {
            Target tg = p.targetAt[cell];
            if (p.preparingDry == cell) {
                g.set(cell, Grid.DRY, r);
                p.steps.add(p.stepOf(StepType.PLACE_DRY, cell, tg.stateId(), r.phase(), o));
            } else if (preparingWater == cell) {
                p.simulateTarget(cell);
                g.set(cell, Grid.FLOW, r);
                p.steps.add(p.stepOf(StepType.PREPARE_WATER, cell, tg.stateId(), r.phase(), o));
            } else {
                p.simulateTarget(cell);
                p.remaining[cell] = false;
                p.steps.add(p.stepOf(o.neighbor() == cell ? StepType.WATERLOG : StepType.PLACE, cell, tg.stateId(), r.phase(), o));
            }
        } else {
            if (!p.canAddScaffold()) return false;
            g.set(cell, Planner.TEMP_STATE, SCAFFOLD);
            p.steps.add(p.stepOf(StepType.PLACE_TEMP, cell, Planner.TEMP_STATE, Phase.STRUCTURE, o));
            p.temps++;
        }
        // After a jump placement the player stands ON the new block. (Getting this wrong - thinking he was still on the block
        // below, whose head room the new block now fills - made every later step of the macro fail: LESSONS.md, RC8.)
        p.cur = o.jump() && p.walk.valid(cell) ? cell : o.stand();
        stale = true;
        if (isTarget && (r.traits().waterlogged() || r.traits().fluid() == Fluid.WATER) && !p.refillAccessible(p.cur)) return false;
        return true;
    }

    /** Breaks a temporary block from where the player can walk, or else from the top of a temporary pillar. */
    boolean breakAssisted(int cell) {
        Snap s0 = snap();
        if (breakTemp(cell)) return true;
        restore(s0, -1);
        return forEachPillar(cell, 4, PILLAR_TRIES, false, (b, k) -> breakGeometryWorks(cell, b, k), (b, k) -> {
            Snap s = snap();
            if (withPillar(b, k, () -> breakTemp(cell))) return true;
            restore(s, -1);
            return false;
        });
    }

    /**
     * Stage 5: breaks a block of the REAL world that nothing reaches from the ground (a clear cell high up, or deep in a hill) from the top of a
     * temporary pillar. The pillar is taken down again by the same macro; the player ends where the pillar's base is. Nothing is left behind if any
     * part fails.
     */
    boolean breakWorldWithPillar(int cell, Plan.BreakKind kind) {
        Snap s0 = snap();
        stale = true;
        boolean ok = forEachPillar(cell, 4, PILLAR_TRIES, false, (b, k) -> breakGeometryWorks(cell, b, k), (b, k) -> {
            Snap s = snap();
            if (withPillar(b, k, () -> breakWorldCell(cell, kind)) && ensureReach() && p.escapeOk()) return true;
            restore(s, -1);
            return false;
        });
        if (!ok) restore(s0, -1);
        return ok;
    }

    /**
     * Stage 5 (LESSONS.md S5-16): puts a scaffold block INTO a fluid cell that no spot on the ground can click - a pond walled in on every side,
     * whose inside can only be seen from above - from the top of a temporary pillar (the same macro a helper block uses). The block stays (the
     * clearing phase takes it down again with its other seals); the pillar comes down again. Nothing is left behind if any part fails.
     */
    boolean sealWithPillar(int cell) {
        Snap s0 = snap();
        stale = true;
        boolean ok = placeAssisted(cell, SCAFFOLD, false) && ensureReach() && p.escapeOk();
        if (!ok) restore(s0, -1);
        return ok;
    }

    /** Breaks the real block in {@code cell} from a stand the player can walk to (never the block under his feet). */
    boolean breakWorldCell(int cell, Plan.BreakKind kind) {
        if (!ensureReach() || g.isAir(cell)) return false;
        Option bo = p.placer.findBreak(cell, p.cur);
        if (bo == null || bo.stand() == cell) return false;
        if (p.descendTo(bo.stand()) == null || g.isAir(cell)) return false; // the way to that spot may be down a scaffold pillar
        int state = g.stateOf(cell);
        g.clear(cell);
        p.steps.add(p.worldStep(cell, state, kind, bo));
        p.cur = bo.stand();
        stale = true;
        return p.walk.valid(p.cur);
    }

    private boolean breakTemp(int cell) {
        Option bo;
        int below = g.neighbor(cell, Face.DOWN);
        if (p.cur == cell && !g.moveVetoed(cell, cell) && p.walk.valid(cell) && below >= 0 && g.stand[below] >= 0.999f) {
            // A pillar step can be mined underfoot only with its next floor
            // immediately below. A floating tread needs a side click.
            bo = p.underfoot(cell);
        } else {
            if (!ensureReach()) return false;
            bo = cleaning ? p.placer.findBreakHereFirst(cell, p.cur) : p.placer.findBreak(cell, p.cur);
            if (bo == null) return false;
            if (p.descendTo(bo.stand()) == null) return false;
            if (g.stateOf(cell) != Planner.TEMP_STATE) { // the way down to that spot went through this very block: it is broken already
                p.cur = bo.stand();
                stale = true;
                return p.walk.valid(p.cur);
            }
        }
        int landing = bo.stand() == cell ? below : bo.stand();
        g.clear(cell);
        p.steps.add(p.stepOf(StepType.BREAK_TEMP, cell, Planner.TEMP_STATE, Phase.STRUCTURE, bo));
        p.temps++;
        if (landing < 0 || !p.walk.valid(landing)) return false;
        p.cur = landing;
        stale = true;
        return true;
    }

    /** A point inside the current macro to roll back to (grid, steps, player position). */
    record Snap(int gridMark, int steps, int cur) {
    }

    Snap snap() {
        return new Snap(g.mark(), p.steps.size(), p.cur);
    }

    void restore(Snap s, int target) {
        g.rollback(s.gridMark());
        while (p.steps.size() > s.steps()) p.removeLastStep();
        if (target >= 0) p.remaining[target] = true;
        p.cur = s.cur();
        stale = true;
    }

    /**
     * Set when a macro got all the way through but the commit rule refused the result (placing the block kills another block). After a
     * macro the world differs from before only at the block itself, so trying another pillar / helper column would give the same answer.
     */
    private boolean commitRejected;

    boolean finish(Planner.Decision d, int t) {
        if (p.preparingDry == t) return finishDry(d, t);
        // Check everything the macro changed: the target, retained shared
        // helpers/pillars, and scaffold broken on the way.
        int[] changed = g.changedSince(d.gridMark);
        List<Object[]> updates = p.applyAndVerify(changed, true, p.cur, t, true);
        if (updates == null) {
            // Only a target-only change is independent of the chosen approach.
            // A retained pillar, or scaffold mined on the way to it, can remove
            // another target's stand. A different base must still be tried.
            commitRejected = p.lastVictim >= 0;
            for (int c : changed) if (c != t) { commitRejected = false; break; }
            return abort(d, t);
        }
        p.finishCommit(d, t, updates, p.cur);
        for (int c : changed) p.markVersion(c);
        p.unparkAll();
        return true;
    }

    private String why = "";

    boolean abort(Planner.Decision d, int t) {
        if (Planner.TRACE) why = new Throwable().getStackTrace()[1].getMethodName() + ":" + new Throwable().getStackTrace()[1].getLineNumber();
        String refusal = "";
        if (Planner.TRACE) for (int j = d.logSize; j < p.log.size(); j++) {
            String line = p.log.get(j);
            if (line.startsWith("REJECT:") || line.startsWith("POUR_GATE") || line.startsWith("REFILL ") || line.startsWith("DRY ")) refusal = line;
        }
        stale = false;
        g.rollback(d.gridMark);
        while (p.steps.size() > d.stepsSize) p.removeLastStep();
        while (p.log.size() > d.logSize) p.log.remove(p.log.size() - 1);
        if (t >= 0) p.remaining[t] = true;
        p.cur = d.curBefore;
        p.reach.recompute(p.cur);
        if (Planner.TRACE) p.log.add("MACRO_ABORT target=" + (t < 0 ? "none" : g.pos(t)) + " at=" + why + " " + refusal);
        return false;
    }

    /**
     * Takes down the whole scaffold pillar that cell c belongs to, top first (breaking what the player can reach, pillaring down the one
     * he stands on, or from a short temporary pillar), as one checked step: nothing that still needs the pillar may die, and the player
     * keeps his way back to the ground. Used when a block of the build would otherwise wall the pillar in.
     */
    /** How often the pillar standing on each base cell was taken down (bounded, so building and taking down cannot cycle). */
    private final java.util.Map<Integer, Integer> takenDown = new java.util.HashMap<>();

    boolean takeDownPillar(int c) {
        if (g.stateOf(c) != Planner.TEMP_STATE) return false;
        int top = c, bottom = c;
        while (g.y(top) + 1 < g.minY + g.sy && g.stateOf(top + g.stepY) == Planner.TEMP_STATE) top += g.stepY;
        while (g.y(bottom) > g.minY && g.stateOf(bottom - g.stepY) == Planner.TEMP_STATE) bottom -= g.stepY;
        if (takenDown.merge(bottom, 1, Integer::sum) > 2) return false; // bounded attempts to remove the same column
        Planner.Decision d = p.beginDecision(c);
        stale = false;
        p.reach.saveBase();
        for (int cell = top; cell >= bottom; cell -= g.stepY) {
            if (g.stateOf(cell) != Planner.TEMP_STATE) continue; // broken on the way down already
            if (!breakAssisted(cell)) return abort(d, -1);
        }
        if (!ensureReach() || !p.escapeOk()) return abort(d, -1);
        int[] changed = g.changedSince(d.gridMark);
        List<Object[]> updates = p.applyAndVerify(changed, true, p.cur, -1, true);
        if (updates == null) return abort(d, -1);
        p.finishCommitNoTarget(d, changed, updates, p.cur);
        p.unparkAll();
        return true;
    }

    // ================================================================== giving up on one block: root first, precise reason

    /** Why a block cannot be placed. {@code local}: the reason is the block's own (true even if every other block existed). */
    record Why(ManualReason reason, String note, List<Pos> blockedBy, boolean local) {
    }

    private void mark(int t, Why w) {
        String pit = w.reason() == ManualReason.ORIENTATION_IMPOSSIBLE ? pits.noteFor(t) : null;
        if (pit != null) w = new Why(w.reason(), w.note() + " [temporary pit: " + pit + "]", w.blockedBy(), w.local());
        p.markManual(t, w.reason(), w.note(), w.blockedBy());
    }

    /**
     * Picks the block to give up on: first a block that only fails because of an existing MANUAL block (BLOCKED_BY), then a block
     * with a problem of its own (a ROOT), and only if every stuck block just waits for another stuck block, the first of them.
     * (Giving up on a waiting block first would hide the real problem behind a misleading reason.)
     */
    private void markRoot(List<Integer> candidates) {
        Why firstWaiting = null;
        int firstWaitingCell = -1;
        int looked = 0;
        for (int t : candidates) {
            if (looked++ >= 40) break; // bounded: diagnosis runs the thorough search
            Why w = diagnose(t);
            if (w.reason() == ManualReason.BLOCKED_BY || w.local()) {
                mark(t, w);
                return;
            }
            if (firstWaiting == null) {
                firstWaiting = w;
                firstWaitingCell = t;
            }
        }
        if (firstWaiting == null) {
            int t = candidates.get(0);
            mark(t, diagnose(t));
        } else {
            mark(firstWaitingCell, firstWaiting);
        }
    }

    /**
     * The precise reason block t cannot be placed. First its own needs (attachment, support) and whether it would work if every
     * other block of the build existed (then it is BLOCKED_BY a MANUAL block, or waiting for another stuck block); otherwise the
     * first thing that fails for EVERY way to click it: no face (NO_FACE), no spot within reach (UNREACHABLE), every line of sight
     * blocked (NO_LOS), or no spot gives the look direction / facing the state needs (ORIENTATION_IMPOSSIBLE, with the best achieved).
     */
    Why diagnose(int t) {
        Target tg = p.targetAt[t];
        BlockRules r = tg.rules();
        if (r.traits().fluid() == Fluid.LAVA) {
            List<Pos> water = p.unfilledWaterTargets();
            if (!water.isEmpty()) return new Why(ManualReason.BLOCKED_BY,
                "water must be completed before lava closes its dry-access routes; unfinished water at " + water,
                water, false);
        }
        List<Integer> manualCells = new ArrayList<>();
        for (Face f : Face.ALL) {
            int n = g.neighbor(t, f);
            if (n >= 0 && isManual(n)) manualCells.add(n);
        }
        if (r.attachTo() != null) {
            int n = g.neighbor(t, r.attachTo());
            if (n >= 0 && isManual(n)) return blocked(n, "it hangs on " + g.pos(n) + ", which could not be planned");
            boolean coming = n >= 0 && p.remaining[n];
            if (n < 0 || (!coming && (g.isAir(n) || !g.rulesOf(n).clickable()))) {
                return new Why(ManualReason.ATTACH_MISSING, "the block it must be attached to (" + r.attachTo() + ") does not exist and is not part of the build", List.of(), true);
            }
        }
        if (r.needsSupport()) {
            int n = g.neighbor(t, Face.DOWN);
            if (n >= 0 && isManual(n)) return blocked(n, "it falls without the block below it, " + g.pos(n) + ", which could not be planned");
            boolean coming = n >= 0 && p.remaining[n];
            if (n < 0 || (!coming && (g.isAir(n) || !g.rulesOf(n).fullSolid()))) {
                return new Why(ManualReason.SUPPORT_MISSING, "it falls without a solid block below, and there is none", List.of(), true);
            }
        }
        // would it work if the other remaining blocks existed? and if the MANUAL ones existed too?
        Option waiting = p.placer.find(t, r, p.cur, true, p.planned, -1, true);
        for (int m : manualCells) p.planned[m] = p.targetAt[m].rules();
        Option withManual;
        try {
            withManual = waiting != null ? waiting : p.placer.find(t, r, p.cur, true, p.planned, -1, true);
        } finally {
            for (int m : manualCells) p.planned[m] = null;
        }
        if (waiting == null && withManual != null && isManual(withManual.neighbor())) {
            return blocked(withManual.neighbor(), "it can only be placed against " + g.pos(withManual.neighbor()) + ", which could not be planned");
        }
        if (waiting != null && !g.isAir(waiting.neighbor())) {
            // it can be placed right now, but the commit rule refused every way: it would cut off other blocks
            return new Why(ManualReason.ENCLOSED, "placing it would cut off or enclose other blocks that still have to be built, and no scaffold or helper block could fix that", List.of(), false);
        }
        Why local = explain(t, r, manualCells);
        if (waiting != null) {
            // it could be clicked against another block of the build that is not there yet (and could not be built first)
            return new Why(local.reason(), local.note() + " (it would work once " + g.pos(waiting.neighbor()) + " is built, but that one could not be built first)", List.of(), false);
        }
        return local;
    }

    private boolean isManual(int c) {
        return p.targetAt[c] != null && !p.remaining[c] && g.isAir(c);
    }

    private Why blocked(int m, String what) {
        return new Why(ManualReason.BLOCKED_BY, what + ": place " + g.pos(m) + " by hand first, then this one", List.of(g.pos(m)), false);
    }

    /** Counts, over every way to click t (with all other targets and the MANUAL blocks assumed present), which test fails first. */
    private Why explain(int t, BlockRules r, List<Integer> manualCells) {
        int tx = g.x(t), ty = g.y(t), tz = g.z(t);
        // every side walled in?
        boolean enclosed = true;
        for (Face d : Face.ALL) {
            int n = g.neighbor(t, d);
            if (n < 0) continue;
            if (g.isAir(n) && p.planned[n] == null && !isManual(n)) enclosed = false;
            else if (!g.isAir(n) && g.isPassable(n)) enclosed = false;
        }
        if (enclosed) return new Why(ManualReason.ENCLOSED, "every side is walled in; there is no free cell to stand in front of it", List.of(), true);

        int faces = 0;
        boolean inReach = false, visible = false;
        double bestAngle = 180; // smallest angle between a usable view and the wanted look direction / facing
        String tried = "tried every spot the player can walk to, standing and sneaking, 9 positions in each, helper blocks and pillars up to " + p.cfg.maxPillar();
        int[] stands = p.placer.candidateStands(tx, ty, tz, p.cur);
        boolean oriented = Placer.orientationBound(r);
        scan:
        for (Face d : Face.ALL) {
            if (!r.acceptsClickNeighbor(d)) continue;
            int n = g.neighbor(t, d);
            if (n < 0) continue;
            BlockRules nr = !g.isAir(n) ? g.rulesOf(n) : (p.planned[n] != null ? p.planned[n] : (isManual(n) ? p.targetAt[n].rules() : null));
            if (nr == null || !nr.clickable()) continue;
            faces++;
            Face od = d.opposite();
            int exempt = nr.faces() != null ? n : -1;
            for (double[] pt : Geometry.clickPoints(tx, ty, tz, d, r.hitHalf(), nr, true)) {
                for (int f : stands) {
                    double feet = p.walk.feet(f);
                    for (double a : PlayerModel.POSES) {
                        for (double b : PlayerModel.POSES) {
                            for (double eye : new double[]{PlayerModel.EYE_STAND, PlayerModel.EYE_SNEAK}) {
                                double ex = g.x(f) + a, ey = feet + eye, ez = g.z(f) + b;
                                double vx = ex - pt[0], vy = ey - pt[1], vz = ez - pt[2];
                                if (vx * od.dx + vy * od.dy + vz * od.dz <= 1e-9) continue;
                                if (Math.sqrt(vx * vx + vy * vy + vz * vz) > p.cfg.effectiveReach()) continue;
                                inReach = true;
                                double ang = oriented ? lookAngle(r, -vx, -vy, -vz) : 0;
                                if (visible && ang >= bestAngle) continue; // cannot tell us anything new
                                if (!p.placer.clear(ex, ey, ez, pt[0], pt[1], pt[2], exempt)) continue;
                                visible = true;
                                bestAngle = Math.min(bestAngle, ang);
                                if (!oriented) break scan; // in reach and in sight: the reason is known
                            }
                        }
                    }
                }
            }
        }
        if (faces == 0) {
            return new Why(ManualReason.NO_FACE, "there is nothing next to it to click against (no block around it exists or is part of the build), and no helper block could be placed next to it", List.of(), true);
        }
        if (!inReach) {
            return new Why(ManualReason.UNREACHABLE, "no place the player can walk to is within reach (" + fmt(p.cfg.effectiveReach()) + " blocks) of a face it could be clicked against, and no pillar or helper block fixed that (" + tried + ")", List.of(), true);
        }
        if (!visible) {
            return new Why(ManualReason.NO_LOS, "the player can get close, but every line of sight to a face it could be clicked against is blocked (" + tried + ")", List.of(), true);
        }
        if (Placer.orientationBound(r)) {
            return new Why(ManualReason.ORIENTATION_IMPOSSIBLE, orientationNote(r, bestAngle) + " (" + tried + ")", List.of(), true);
        }
        return new Why(ManualReason.NO_LOS, "every click that is in reach and in sight is blocked by the player's own body or the place is unsafe (" + tried + ")", List.of(), true);
    }

    /** Degrees between the view and the wanted direction (0 = exactly right; the state needs less than about 45). */
    private static double lookAngle(BlockRules r, double dx, double dy, double dz) {
        double worst = 0;
        if (r.requiredLook() != null) {
            Face w = r.requiredLook();
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            worst = Math.max(worst, Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, (dx * w.dx + dy * w.dy + dz * w.dz) / len)))));
        }
        if (r.requiredYaw() != null) {
            Face w = r.requiredYaw();
            double h = Math.sqrt(dx * dx + dz * dz);
            double a = h < 1e-9 ? 90 : Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, (dx * w.dx + dz * w.dz) / h))));
            worst = Math.max(worst, a);
        }
        return worst;
    }

    private static String orientationNote(BlockRules r, double best) {
        StringBuilder b = new StringBuilder("its state needs the player to ");
        if (r.requiredLook() != null) {
            b.append("look ").append(r.requiredLook()).append(r.requiredLook().horizontal() ? "" : " (steeper than 45 degrees)");
            if (r.requiredYaw() != null) b.append(" and ");
        }
        if (r.requiredYaw() != null) b.append("face ").append(r.requiredYaw());
        b.append(" while clicking; ");
        if (best >= 180) b.append("no click in reach and in sight exists at all");
        else b.append("from every spot the player can reach, the best view is ").append(fmt(best)).append(" degrees away from that (it has to be under about 45)");
        if (r.requiredLook() == Face.UP) b.append(". Fix by hand: dig a 1-block hole right next to it, stand in it sneaking and click the underside of the block above it (or build the whole thing 1 block higher)");
        if (r.requiredLook() == Face.DOWN) b.append(". Fix by hand: stand higher next to it and look steeply down at the top of the block below it");
        return b.toString();
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v).replaceAll("\\.?0+$", "");
    }

    // ================================================================== taking the scaffolding down at the end

    /**
     * After the last block: take down every temporary block still standing, the way a player does it - break what he can reach from
     * where he is (highest first, and only if he can still get down afterwards), pillar down the one he stands on, walk over to the next
     * scaffold top he can reach and pillar down that one. Every step keeps a way back to the ground; nothing is ever left behind
     * silently (the validator also checks that no temporary block remains and that the player is not stranded).
     */
    private boolean cleaning;

    void cleanupTemps() {
        boolean previous = cleaning;
        cleaning = true;
        try {
            if (Planner.TRACE) p.log.add("CLEANUP START step=" + p.steps.size() + " cur=" + g.pos(p.cur));
            int before = g.tempCells;
            int guard = 0;
            while (g.tempCells > 0 && guard++ < 20_000) {
                List<Integer> temps = tempsHighestFirst();
                removableBeforeCleanup.clear();
                for (int c : temps) {
                    if (p.tempRemovable(c)) removableBeforeCleanup.add(c);
                    else if (Planner.TRACE) p.log.add("CLEANUP INACCESSIBLE " + g.pos(c)
                        + " before step=" + p.steps.size() + " cur=" + g.pos(p.cur));
                }
                // Standing on a pillar that goes on downwards: take it down from the top. MEASURED in game (2026-10-02, cleanup timing table): with the vanilla break
                // cooldown running during the fall, a block under the feet costs 9 ticks (the floor: 5 cooldown + 1 start + 3 progress), a block broken from the
                // ground 11 - 13, and stepping off the pillar to get to a ground stand 30 - 60 more. (Before the overlap a fall cost 5 extra ticks, which is why
                // breaking from the ground looked cheaper.) Stepping off is still chosen when the pillar does not go on below him.
                if (standsOnPillar() && pillarDownOne()) continue;
                if (breakOneInReach(temps)) continue;
                if (pillarDownOne()) continue;
                if (walkToTempTop(temps)) continue;
                if (breakFromAnywhere(temps)) continue;
                if (breakOneInReach(temps, true)) continue;
                if (breakWithPillar(temps)) continue;
                List<Pos> left = new ArrayList<>();
                for (int c : temps) left.add(g.pos(c));
                p.log.add("CLEANUP: could not take down the temporary block(s) at " + left);
                break;
            }
            p.reach.recompute(p.cur);
            // A rejected helper may become safe after the scaffolds it would have
            // enclosed are gone. That is a changed world, not the same failed action.
            if (g.tempCells < before) rescueHelperTries.clear();
        } finally { cleaning = previous; }
    }

    /** Is the player on a scaffold block with another scaffold block right below it (a pillar that goes on downwards)? */
    private boolean standsOnPillar() {
        int c = p.cur;
        if (g.stateOf(c) != Planner.TEMP_STATE) return false;
        int below = g.neighbor(c, Face.DOWN);
        return below >= 0 && g.stateOf(below) == Planner.TEMP_STATE;
    }

    private List<Integer> tempsHighestFirst() {
        List<Integer> out = new ArrayList<>();
        for (int y = g.minY + g.sy - 1; y >= g.minY; y--) {
            for (int z = g.minZ; z < g.minZ + g.sz; z++) {
                int c = g.idx(g.minX, y, z);
                for (int x = 0; x < g.sx; x++, c++) if (g.stateOf(c) == Planner.TEMP_STATE) out.add(c);
            }
        }
        return out;
    }

    /**
     * Would every scaffold block that is still standing (cell {@code broken} was just taken down) stay removable? The end-of-plan cleanup asks it
     * before every step: taking a block down must not remove the only way to reach another one (Stage 5, exact outline line of sight: a scaffold
     * block inside the finished farm could be reached only from the top of another pillar; cleanup took that pillar down first, "highest first",
     * and the block stayed in the build for ever).
     */
    private final java.util.Set<Integer> removableBeforeCleanup = new java.util.HashSet<>();

    private boolean othersStillRemovable(int broken) {
        // A mid-build replan can inherit an already-inaccessible scaffold. That
        // must not veto removing every accessible obstruction around it. Preserve
        // every access certificate that existed before this cleanup step.
        for (int c : removableBeforeCleanup) {
            if (c != broken && g.stateOf(c) == Planner.TEMP_STATE && !p.tempRemovable(c)) {
                if (Planner.TRACE) p.log.add("CLEANUP REJECT " + g.pos(broken) + " loses " + g.pos(c) + " from " + g.pos(p.cur));
                return false;
            }
        }
        return true;
    }

    /** Breaks the highest temp the player can hit from a spot he can walk to without breaking anything, if he can still get down after. */
    private boolean breakOneInReach(List<Integer> temps) {
        return breakOneInReach(temps, false);
    }

    private boolean breakOneInReach(List<Integer> temps, boolean alternatives) {
        // Every cleanup route must preserve the other scaffolds' access. A lenient second pass used
        // to remove the upper block of a column from the roof, stranding the lower block inside.
        p.refreshReach0();
        // Every block that can be broken from somewhere the player can walk to, and the cheapest way first: from where he stands (no walk at all), then from the
        // nearest other stand; among equally far ones the highest block first (the order of `temps`: the sort is stable). A cleanup that always took the highest
        // block in the whole build went back and forth between pillars (2026-10-02: "plan the cleanup order to minimise walking between pillars"). The guards
        // below (the way back to the ground, every other scaffold block still removable) judge each choice as before, and the independent validator judges the plan.
        record Cand(int c, Option bo, int walk) {
        }
        List<Cand> cands = new ArrayList<>();
        for (int c : temps) {
            if (c == p.cur) continue;
            if (alternatives) {
                // Only after ordinary cleanup stalls: its nearest visible
                // stand may need this block as its own escape. Slime's lower
                // support can instead be mined safely from the ground. Try
                // other existing stands before constructing another pillar.
                for (int stand : p.reach.nodes()) {
                    if (stand == c || p.needsDescent(stand)
                        || Math.abs(g.x(stand) - g.x(c)) > 7 || Math.abs(g.z(stand) - g.z(c)) > 7
                        || Math.abs(g.y(stand) - g.y(c)) > 9) continue;
                    Option bo = p.placer0.findBreak(c, p.cur, stand);
                    if (bo != null) cands.add(new Cand(c, bo, Math.abs(g.x(stand) - g.x(p.cur))
                        + Math.abs(g.z(stand) - g.z(p.cur)) + 2 * Math.abs(g.y(stand) - g.y(p.cur))));
                }
                continue;
            }
            Option bo = p.placer0.findBreakHereFirst(c, p.cur);
            if (bo == null) continue;
            int walk = bo.stand() == p.cur ? 0 : Math.abs(g.x(bo.stand()) - g.x(p.cur)) + Math.abs(g.z(bo.stand()) - g.z(p.cur)) + 2 * Math.abs(g.y(bo.stand()) - g.y(p.cur));
            cands.add(new Cand(c, bo, walk));
        }
        cands.sort(java.util.Comparator.comparingInt(Cand::walk));
        for (Cand cand : cands) {
            int c = cand.c();
            Option bo = cand.bo();
            int mark = g.mark(), steps = p.steps.size(), cur = p.cur;
            g.clear(c);
            p.steps.add(p.stepOf(StepType.BREAK_TEMP, c, Planner.TEMP_STATE, Phase.STRUCTURE, bo));
            p.temps++;
            p.cur = bo.stand();
            p.reach.recompute(p.cur);
            if (p.walk.valid(p.cur) && p.escapeOk() && othersStillRemovable(c)) return true;
            g.rollback(mark); // that would leave him without a way down (or another block without a way to take it down): keep it for now
            while (p.steps.size() > steps) p.removeLastStep();
            p.cur = cur;
            p.reach.recompute(p.cur); // (the reachable set was computed for the position just given up: the next candidates need the real one)
            p.refreshReach0();
        }
        return false;
    }

    /** Standing on a temporary block with a floor right below it: break it and drop onto that floor. */
    private boolean pillarDownOne() {
        int c = p.cur;
        if (g.stateOf(c) != Planner.TEMP_STATE || g.moveVetoed(c, c)) return false;
        int below = g.neighbor(c, Face.DOWN);
        if (below < 0 || g.stand[below] < 0.999f) return false;
        int mark = g.mark(), steps = p.steps.size();
        p.steps.add(p.stepOf(StepType.BREAK_TEMP, c, Planner.TEMP_STATE, Phase.STRUCTURE, p.underfoot(c)));
        p.temps++;
        g.clear(c);
        p.cur = below;
        p.reach.recompute(p.cur);
        if (p.walk.valid(p.cur) && p.escapeOk() && othersStillRemovable(c)) return true;
        // down there he could not get back to the ground (the block he could climb over is out of reach from below): not this way
        g.rollback(mark);
        while (p.steps.size() > steps) p.removeLastStep();
        p.cur = c;
        p.reach.recompute(p.cur);
        return false;
    }

    /** Walks (without breaking anything) onto the top of a temporary block, to pillar down from there next. */
    private boolean walkToTempTop(List<Integer> temps) {
        p.refreshReach0();
        // the nearest scaffold top first (then the highest): the walk to the next pillar is the cost of this step (2026-10-02: a 60-tick walk to a far pillar)
        List<Integer> order = new ArrayList<>(temps);
        order.sort(java.util.Comparator.comparingInt(c -> Math.abs(g.x(c) - g.x(p.cur)) + Math.abs(g.z(c) - g.z(p.cur)) + 2 * Math.abs(g.y(c) - g.y(p.cur))));
        for (int c : order) {
            if (c != p.cur && p.walk.valid(c) && !p.needsDescent(c) && canPillarDown(c)) {
                p.cur = c;
                p.reach.recompute(p.cur);
                return true;
            }
        }
        return false;
    }

    /** Would breaking scaffold block c under the feet (landing on the full block below) keep the player's way back to the ground? */
    private boolean canPillarDown(int c) {
        int below = g.neighbor(c, Face.DOWN);
        if (below < 0 || g.stand[below] < 0.999f) return false;
        int mark = g.mark(), cur = p.cur;
        g.clear(c);
        p.cur = below;
        p.reach.recompute(below);
        boolean ok = p.walk.valid(below) && p.escapeOk() && othersStillRemovable(c);
        g.rollback(mark);
        p.cur = cur;
        p.reach.recompute(cur);
        return ok;
    }


    /** Very last resort: stand on a temporary pillar next to a scaffold block that nothing else can reach, break it, pillar down. */
    private boolean breakWithPillar(List<Integer> temps) {
        p.reach.recompute(p.cur);
        for (int c : temps) {
            Snap s = snap();
            if (breakAssisted(c)) {
                p.reach.recompute(p.cur);
                if (p.walk.valid(p.cur) && p.escapeOk() && othersStillRemovable(c)) return true;
            }
            restore(s, -1);
            p.reach.recompute(p.cur);
        }
        return false;
    }
    /** Last resort: a temp that can be broken from somewhere the player can get to at all (going down pillars on the way). */
    private boolean breakFromAnywhere(List<Integer> temps) {
        p.reach.recompute(p.cur);
        for (int c : temps) {
            Option bo = p.placer.findBreakHereFirst(c, p.cur);
            if (bo == null || bo.stand() == c) continue;
            int mark = g.mark(), steps = p.steps.size(), cur = p.cur;
            if (p.descendTo(bo.stand()) != null && g.stateOf(c) == Planner.TEMP_STATE) {
                g.clear(c);
                p.steps.add(p.stepOf(StepType.BREAK_TEMP, c, Planner.TEMP_STATE, Phase.STRUCTURE, bo));
                p.temps++;
                p.cur = bo.stand();
                p.reach.recompute(p.cur);
                if (p.walk.valid(p.cur) && p.escapeOk() && othersStillRemovable(c)) return true;
            }
            g.rollback(mark);
            while (p.steps.size() > steps) p.removeLastStep();
            p.cur = cur;
            p.reach.recompute(p.cur);
        }
        return false;
    }
}
