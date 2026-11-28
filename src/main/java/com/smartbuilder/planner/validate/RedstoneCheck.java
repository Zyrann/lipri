package com.smartbuilder.planner.validate;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.Redstone;
import com.smartbuilder.planner.Redstone.Kind;
import com.smartbuilder.planner.Target;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * The independent referee for the HARD redstone rules (Stage 6). The planner ({@code RedstoneGuard}) decides while it plans; this class replays the
 * finished plan in the validator's own world and checks the same four rules again, with its OWN propagation: where the planner pushes power outwards
 * from the sources with a work queue, this class PULLS: it asks every relevant cell "does anything give you power?" until nothing changes. Clocks are
 * found by following the watch pointers, not with the planner's strongly-connected-components pass. The two share only the per-block emission table of
 * {@link Redstone} (what a torch, a lever, a repeater... gives to which side), which the tests prove against the vanilla rules on their own.
 *
 * <ol>
 * <li><b>Observers</b>: for every observer that is not part of a clock, no change of the watched cell (or of the cells that block's state follows)
 *     happens after the observer was placed, and none of them is left to the owner ({@link #finish}).</li>
 * <li><b>Sources last</b>: every source - and every observer that fires by itself: a clock, one that watches a growing plant, one that watches such an
 *     observer - is placed after every relay and machine it powers in the finished world, and none of those is left to the owner ({@link #finish}).</li>
 * <li><b>No machine fires early</b>: after EVERY step, no placed piston, dispenser, dropper or crafter is powered while a block that is not wiring is
 *     still to be built within two blocks of it (or, for a piston, in its push line) ({@link #changed}).</li>
 * <li><b>TNT</b>: only with confirmation, after every other block, and never where anything could power it ({@link #finish}).</li>
 * </ol>
 */
final class RedstoneCheck {
    private static final int SURROUND = 2, PUSH_LINE = 13;

    private final VWorld w;
    private final Map<Pos, Target> targets;
    private final Set<Pos> manual;
    private final boolean confirmTnt;
    private final BiConsumer<Integer, String> err;
    final boolean active;

    /** Targets that hold their own block now. */
    private final Set<Pos> placed = new HashSet<>();
    private final Map<Pos, Integer> firstPlacement = new HashMap<>();
    private final Map<Pos, List<Integer>> changeLog = new HashMap<>();
    /** Cells that hold a redstone-relevant block right now (a source, a relay, a machine, an observer, TNT). */
    private final Set<Pos> relevant = new HashSet<>();
    private final Set<Pos> baseline = new HashSet<>();
    private final Set<Pos> previouslyPowered = new HashSet<>();
    private final Pos deferredConstruction;
    /** Observers of the finished structure: which cell each watches, the rings they form (clocks) and which fire by themselves. */
    private final Map<Pos, Pos> watches = new HashMap<>();
    private final List<Set<Pos>> clocks = new ArrayList<>();
    private final Map<Pos, Set<Pos>> clockOf = new HashMap<>();
    private final Set<Pos> pulsing = new HashSet<>();
    /** Blocks whose placement was clicked against TNT (they rest on it, so they may come after it). */
    private final Set<Pos> onTnt = new HashSet<>();
    /** Observers that stand in the world at the start and are no target (built by an earlier plan of this build): what they watch is frozen from the start. */
    private final Set<Pos> worldObservers = new HashSet<>();

    RedstoneCheck(VWorld w, Map<Pos, Target> targets, Set<Pos> manual, Pos deferredConstruction,
                  boolean confirmTnt, boolean rulesOn, BiConsumer<Integer, String> err) {
        this.w = w;
        this.targets = targets;
        this.manual = manual;
        this.deferredConstruction = deferredConstruction;
        this.confirmTnt = confirmTnt;
        this.err = err;
        boolean any = false;
        for (Target t : targets.values()) if (t.rules().redstone().relevant()) any = true;
        // Blocks that already stand and are no target (a re-plan of a running build: what is built is in the world) are part of the structure too: a machine
        // that stands must not be powered while blocks around it are still to be built, an observer that stands freezes what it watches
        if (rulesOn) {
            for (int y = w.minY; y < w.minY + w.sy; y++) {
                for (int z = w.minZ; z < w.minZ + w.sz; z++) {
                    for (int x = w.minX; x < w.minX + w.sx; x++) {
                        if (!w.isEmpty(x, y, z) && !w.isTemp(x, y, z) && w.rules(x, y, z).redstone().relevant()) {
                            Pos c = new Pos(x, y, z);
                            relevant.add(c);
                            if (!targets.containsKey(c)) {
                                any = true;
                                Redstone r = w.rules(x, y, z).redstone();
                                if (r.kind() == Kind.OBSERVER && r.face() != null) worldObservers.add(c);
                            }
                        }
                    }
                }
            }
        }
        this.active = any && rulesOn;
        if (!active) return;
        for (Target t : targets.values()) {
            Pos p = t.pos();
            if (w.state(p.x(), p.y(), p.z()) == t.stateId()) placed.add(p);
        }
        classifyObservers();
        Eval initial = new Eval(seedsNow(), true, null, null);
        for (Pos m : machinesPlaced()) {
            if (!initial.machinePowered(m)) continue;
            previouslyPowered.add(m);
            if (unfinishedAround(m, null, false) != null) baseline.add(m);
        }
    }

    // ================================================================================================ the observers of the finished structure

    private void classifyObservers() {
        for (Target t : targets.values()) {
            Redstone r = t.rules().redstone();
            if (r.kind() == Kind.OBSERVER && r.face() != null) watches.put(t.pos(), t.pos().offset(r.face()));
        }
        // an observer that stands already takes part in the rings (a clock whose first observer was built by an earlier plan)
        for (Pos o : worldObservers) watches.put(o, o.offset(w.rules(o.x(), o.y(), o.z()).redstone().face()));
        // a clock: following "watches the observer in that cell" from o comes back to o
        for (Pos o : watches.keySet()) {
            if (clockOf.containsKey(o)) continue;
            Set<Pos> ring = new HashSet<>();
            Pos cur = o;
            boolean closed = false;
            for (int step = 0; step <= watches.size(); step++) {
                ring.add(cur);
                Pos next = watches.get(cur);
                if (next == null || !watches.containsKey(next)) break;
                cur = next;
                if (cur.equals(o)) {
                    closed = true;
                    break;
                }
            }
            if (closed) {
                clocks.add(ring);
                for (Pos m : ring) clockOf.put(m, ring);
            }
        }
        for (Pos o : watches.keySet()) {
            if (clockOf.containsKey(o) || dynamicAt(watches.get(o))) pulsing.add(o);
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<Pos, Pos> e : watches.entrySet()) {
                if (!pulsing.contains(e.getKey()) && pulsing.contains(e.getValue())) {
                    pulsing.add(e.getKey());
                    grew = true;
                }
            }
        }
    }

    private boolean dynamicAt(Pos c) {
        Target t = targets.get(c);
        BlockRules r = t != null ? t.rules() : w.rules(c.x(), c.y(), c.z());
        return r.dynamic() || r.isFluid();
    }

    // ================================================================================================ during the replay

    /** Called after the block in cell c changed at plan step i (a placement, a break, a scaffold block): bookkeeping, then rule 3. */
    void changed(int i, Pos c) {
        changed(i, c, null);
    }

    /** @param clicked the block this step was clicked against (a block that rests on TNT may come after it), or null */
    void changed(int i, Pos c, Pos clicked) {
        if (!active) return;
        changeLog.computeIfAbsent(c, k -> new ArrayList<>()).add(i);
        Target t = targets.get(c);
        boolean has = !w.isEmpty(c.x(), c.y(), c.z());
        if (has && t != null && w.state(c.x(), c.y(), c.z()) == t.stateId()) {
            placed.add(c);
            if (firstPlacement.putIfAbsent(c, i) == null && clicked != null && targets.get(clicked) != null
                && targets.get(clicked).rules().redstone().kind() == Kind.TNT) onTnt.add(c);
            if (t.rules().redstone().kind() == Kind.OBSERVER && watches.containsKey(c) && targets.get(watches.get(c)) != null
                && targets.get(watches.get(c)).rules().redstone().kind() == Kind.TNT) onTnt.add(c); // an observer that faces TNT can only come after it
        } else placed.remove(c);
        if (has && w.rules(c.x(), c.y(), c.z()).redstone().relevant()) relevant.add(c);
        else relevant.remove(c);
        List<Pos> seeds = seedsNow();
        if (seeds.isEmpty()) {
            previouslyPowered.clear();
            return;
        }
        Eval e = new Eval(seeds, true, null, null);
        for (Pos n : placed) {
            if (targets.get(n).rules().redstone().kind() == Kind.TNT && !baseline.contains(n) && e.machinePowered(n)) {
                err.accept(i, "the TNT at " + n + " is powered (" + e.trace(n) + "): TNT is never where anything could power it (hard redstone rule)");
                baseline.add(n);
            }
        }
        for (Pos m : machinesPlaced()) {
            if (baseline.contains(m) || !e.machinePowered(m)) continue;
            Pos u = unfinishedAround(m, null, false);
            if (u != null) {
                err.accept(i, "the " + kindOf(m) + " at " + m + " is powered (" + e.trace(m) + ") while the block at " + u + " around it is still to be built (hard redstone rule)");
                baseline.add(m); // one report per machine
            }
        }
        noteEarlyFirings(i, e);
    }

    /** Machines that first receive power while construction remains. */
    private final Map<Pos, String> early = new java.util.LinkedHashMap<>();

    /** For the tests: one line per machine that was powered before the build (all but its power sources) was complete; empty = "sources last of all". */
    List<String> earlyFirings() {
        return new ArrayList<>(early.values());
    }

    private void noteEarlyFirings(int i, Eval e) {
        List<Pos> ms = null;
        Set<Pos> nowPowered = new HashSet<>();
        for (Pos m : machinesPlaced()) {
            if (!e.machinePowered(m)) continue;
            nowPowered.add(m);
            if (early.containsKey(m) || previouslyPowered.contains(m)) continue;
            if (ms == null) ms = new ArrayList<>();
            ms.add(m);
        }
        previouslyPowered.clear();
        previouslyPowered.addAll(nowPowered);

        if (ms == null) return;
        int left = deferredConstruction == null ? 0 : 1;
        Pos first = deferredConstruction;
        for (Target t : targets.values()) {
            Pos q = t.pos();
            Kind kind = t.rules().redstone().kind();
            // TNT has its own hard gate: it goes after the sources, in a cell that cannot receive power.
            if (placed.contains(q) || manual.contains(q) || sourceLike(q) || kind == Kind.OBSERVER || kind == Kind.TNT) continue;
            left++;
            if (first == null) first = q;
        }
        if (left == 0) return;
        for (Pos m : ms) {
            String message = "the " + kindOf(m) + " at " + m + " is powered (" + e.trace(m)
                + ") while " + left + " block(s) of the build are still to be built (first: " + first + ")";
            early.put(m, "step " + i + ": " + message);
            err.accept(i, message);
        }
    }

    /** Must the target at q come after a power source: it rests on / hangs on one, or is an observer that watches one (or something that must follow one)? */
    private boolean restsOnSource(Pos q) {
        Pos x = q;
        for (int depth = 0; depth < 8; depth++) {
            Target t = targets.get(x);
            if (t == null) return false;
            BlockRules r = t.rules();
            Pos next = r.attachTo() != null ? x.offset(r.attachTo()) : r.needsSupport() ? x.offset(Face.DOWN) : null;
            if (next != null && sourceLike(next)) return true;
            Redstone rs = r.redstone();
            Pos watched = rs.kind() == Kind.OBSERVER && rs.face() != null ? x.offset(rs.face()) : null;
            if (watched != null && sourceLike(watched)) return true;
            // follow the chain through whichever link exists (a repeater on an observer that watches a torch: repeater -> observer -> torch)
            x = next != null ? next : watched;
            if (x == null) return false;
        }
        return false;
    }

    /** Everything that gives power now: the sources, and the observers that fire by themselves (a clock that is complete, one watching a plant that stands, a chain). */
    private List<Pos> seedsNow() {
        List<Pos> out = new ArrayList<>();
        for (Pos c : relevant) if (w.rules(c.x(), c.y(), c.z()).redstone().isSource()) out.add(c);
        Set<Pos> on = new HashSet<>();
        for (Set<Pos> ring : clocks) if (ring.stream().allMatch(this::standingObserver)) on.addAll(ring);
        for (Pos o : watches.keySet()) {
            if (!standingObserver(o) || clockOf.containsKey(o)) continue;
            Pos wc = watches.get(o);
            boolean standing = (targets.get(wc) != null ? placed.contains(wc) : !w.isEmpty(wc.x(), wc.y(), wc.z()));
            if (standing && dynamicAt(wc)) on.add(o);
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<Pos, Pos> e : watches.entrySet()) {
                if (standingObserver(e.getKey()) && !on.contains(e.getKey()) && on.contains(e.getValue())) {
                    on.add(e.getKey());
                    grew = true;
                }
            }
        }
        out.addAll(on);
        return out;
    }

    /** The observer at o stands: a placed target, or a block of the world that an earlier plan built. */
    private boolean standingObserver(Pos o) {
        return placed.contains(o) || worldObservers.contains(o);
    }

    private List<Pos> machinesPlaced() {
        List<Pos> out = new ArrayList<>();
        for (Pos c : placed) if (targets.get(c).rules().redstone().isMachine()) out.add(c);
        for (Pos c : relevant) if (!targets.containsKey(c) && w.rules(c.x(), c.y(), c.z()).redstone().isMachine()) out.add(c); // (built by an earlier plan)
        return out;
    }

    private String kindOf(Pos c) {
        return w.rules(c.x(), c.y(), c.z()).redstone().kind().name().toLowerCase(java.util.Locale.ROOT);
    }

    /** The first block that is not wiring and is still to be built around machine m (a piston: also in its push line); null if none. */
    private Pos unfinishedAround(Pos m, Pos ignore, boolean countManual) {
        for (int dy = -SURROUND; dy <= SURROUND; dy++) {
            for (int dz = -SURROUND; dz <= SURROUND; dz++) {
                for (int dx = -SURROUND; dx <= SURROUND; dx++) {
                    Pos q = m.offset(dx, dy, dz);
                    if (unbuilt(q, ignore, countManual) && !q.equals(m)) return q;
                }
            }
        }
        Redstone r = targets.get(m) != null ? targets.get(m).rules().redstone() : w.rules(m.x(), m.y(), m.z()).redstone();
        if (r.kind() == Kind.PISTON && r.face() != null) {
            for (int k = 1; k <= PUSH_LINE; k++) {
                Pos q = m.offset(r.face().dx * k, r.face().dy * k, r.face().dz * k);
                if (unbuilt(q, ignore, countManual)) return q;
            }
        }
        return null;
    }

    private boolean unbuilt(Pos q, Pos ignore, boolean countManual) {
        Target t = targets.get(q);
        if (t == null || q.equals(ignore) || placed.contains(q) || t.rules().redstone().isWiring() || t.rules().redstone().kind() == Kind.TNT) return false;
        return countManual || !manual.contains(q);
    }

    /** A power source proper (redstone block, torch, lever, button, plate...): not an observer. */
    private boolean plainSourceAt(Pos c) {
        Target t = targets.get(c);
        return t != null && t.rules().redstone().isSource();
    }

    private boolean sourceLike(Pos c) {
        Target t = targets.get(c);
        return t != null && (t.rules().redstone().isSource() || pulsing.contains(c));
    }

    // ================================================================================================ end of the plan

    /** Rules 1, 2 and 4, on the finished plan (the change log of every cell says when it changed). */
    void finish() {
        if (!active) return;
        // rule 1: nothing that an observer watches changes after the observer stands, and none of it is left to the owner (a clock cannot keep it: it is a source)
        for (Pos o : watches.keySet()) {
            if (!placed.contains(o) || clockOf.containsKey(o)) continue;
            int at = firstPlacement.get(o);
            for (Pos x : watchedCells(o)) {
                if (plainSourceAt(x)) continue; // a watched power source may come after the observer (it is the last thing of the build)
                if (manual.contains(x) && targets.containsKey(x)) {
                    err.accept(-1, "the observer at " + o + " was placed although the block at " + x + " that it watches (or whose state follows) is left to you");
                }
                for (int j : changeLog.getOrDefault(x, List.of())) {
                    if (j > at) err.accept(-1, "the observer at " + o + " (placed at step " + at + ") watches " + x + ", which changed at step " + j + ": it would fire (hard redstone rule)");
                }
            }
        }
        for (Pos o : worldObservers) {
            if (clockOf.containsKey(o)) continue; // (a clock is a source: it cannot keep what it watches)
            for (Pos x : watchedCells(o)) {
                if (plainSourceAt(x)) continue;
                for (int j : changeLog.getOrDefault(x, List.of())) {
                    err.accept(-1, "the observer at " + o + " stands already and watches " + x + ", which changed at step " + j + ": it would fire (hard redstone rule)");
                }
            }
        }
        // rule 2: a source comes after everything it powers (and nothing it powers is left to the owner)
        for (Pos s : new ArrayList<>(placed)) {
            if (!sourceLike(s)) continue;
            Redstone rs = targets.get(s).rules().redstone();
            Set<Pos> ring = clockOf.get(s);
            Eval e = new Eval(ring != null ? ring : List.of(s), true, null, null, true);
            for (Pos f : fedCells(e, s)) {
                Target ft = targets.get(f);
                Redstone fr = ft.rules().redstone();
                String what = rs.kind().name().toLowerCase(java.util.Locale.ROOT) + " at " + s;
                String fedWhat = fr.kind().name().toLowerCase(java.util.Locale.ROOT) + " at " + f;
                if (!placed.contains(f)) {
                    if (manual.contains(f)) err.accept(-1, "the " + what + " was placed although the " + fedWhat + " that it powers is left to you (sources go last: hard redstone rule; it feeds "
                        + fedCells(e, s) + ")");
                    continue;
                }
                if (firstPlacement.get(f) > firstPlacement.get(s)) {
                    err.accept(-1, "the " + what + " was placed at step " + firstPlacement.get(s) + ", before the " + fedWhat + " that it powers (step "
                        + firstPlacement.get(f) + "): sources go last (hard redstone rule)");
                }
            }
        }
        // rule 4: TNT only with the owner's confirmation, and never where anything could power it. (The planner also puts it last of all; what matters for
        // safety is that it is never powered: checked after every step in changed() and once more here for the finished structure.)
        for (Pos c : placed) {
            if (targets.get(c).rules().redstone().kind() != Kind.TNT) continue;
            if (!confirmTnt) err.accept(-1, "TNT was placed at " + c + " without /sb start confirm-tnt");
            Eval te = new Eval(everythingThatCouldPower(), true, null, null, true);
            if (te.machinePowered(c)) err.accept(-1, "TNT at " + c + " is where something could power it (" + te.trace(c) + ")");
        }
    }

    /**
     * What the source that made {@code e} powers and must therefore come first: the machines (and TNT) it powers, and the relays that carry its power to
     * them. A relay whose power goes nowhere sensitive cannot start anything and may come after the source.
     */
    private Set<Pos> fedCells(Eval e, Pos self) {
        Set<Pos> machinesFed = new HashSet<>(), relays = new HashSet<>();
        for (Target ft : targets.values()) {
            Pos f = ft.pos();
            if (f.equals(self) || sourceLike(f)) continue;
            Redstone fr = ft.rules().redstone();
            if (fr.isRelay()) {
                if (e.active.contains(f)) relays.add(f);
            } else if (fr.isMachine() && e.machinePowered(f)) machinesFed.add(f); // (TNT has its own rule)
        }
        if (!machinesFed.isEmpty()) machinesFed.addAll(relays);
        return machinesFed;
    }

    private Set<Pos> watchedAll;

    /** Is p a cell that some observer (not in a clock) watches or whose block state that follows? No helper block or pillar may go there and come away again. */
    boolean watchedByAnyObserver(Pos c) {
        if (!active) return false;
        if (watchedAll == null) {
            watchedAll = new HashSet<>();
            for (Pos o : watches.keySet()) if (!clockOf.containsKey(o)) watchedAll.addAll(watchedCells(o));
            for (Pos o : worldObservers) watchedAll.addAll(watchedCells(o));
        }
        return watchedAll.contains(c);
    }

    /** All sources and every standing observer taken as firing: is the TNT cell powered in the world as it is now? */
    private boolean tntPowered(Pos c) {
        return new Eval(everythingThatCouldPower(), true, null, null, true).machinePowered(c);
    }

    Pos poweredStandingTnt() {
        List<Pos> tnt = relevant.stream().filter(c -> w.rules(c.x(), c.y(), c.z()).redstone().kind() == Kind.TNT)
            .sorted(java.util.Comparator.comparingInt(Pos::y).thenComparingInt(Pos::z).thenComparingInt(Pos::x)).toList();
        if (tnt.isEmpty()) return null;
        Eval power = new Eval(everythingThatCouldPower(), true, null, null, true);
        return tnt.stream().filter(power::machinePowered).findFirst().orElse(null);
    }

    /** Every source and every observer of the intended structure (one the owner still has to place too) plus the world's own sources. */
    private List<Pos> everythingThatCouldPower() {
        List<Pos> seeds = new ArrayList<>();
        for (Pos s : relevant) if (w.rules(s.x(), s.y(), s.z()).redstone().isSource()) seeds.add(s);
        for (Target t : targets.values()) {
            Redstone r = t.rules().redstone();
            if (r.isSource() || r.kind() == Kind.OBSERVER) seeds.add(t.pos());
        }
        return seeds;
    }

    /** The watched cell of the observer at o and the cells whose change alters that block's state (its own neighbours when its state follows them). */
    private List<Pos> watchedCells(Pos o) {
        Redstone rs = targets.get(o) != null ? targets.get(o).rules().redstone() : w.rules(o.x(), o.y(), o.z()).redstone();
        List<Pos> out = new ArrayList<>();
        if (rs.face() == null) return out;
        Pos wc = o.offset(rs.face());
        out.add(wc);
        // A clock's closing update is checked by replay when it powers the branch.
        if (clockOf.containsKey(wc)) return out;
        BlockRules wr = targets.get(wc) != null ? targets.get(wc).rules() : w.rules(wc.x(), wc.y(), wc.z());
        for (Face f : wr.dependsOnNeighbors()) {
            Pos n = wc.offset(f);
            if (!n.equals(o)) out.add(n);
        }
        return out;
    }

    /**
     * Is the refusal of the target at p (MANUAL, UNSAFE_REDSTONE) true in the finished world? Null = justified; else why not.
     * TNT: unconfirmed, or powered where it would stand. An observer (not in a clock): what it watches, or what that follows, is left to the owner or
     * never built. A source (or an observer that fires by itself): it powers a block that is left to the owner or was never built, or, placed last,
     * it would still power a machine that has a block left to the owner (or unplaced) next to it.
     */
    String justifyUnsafe(Pos p) {
        Target t = targets.get(p);
        if (t == null) return "it is not a target";
        Redstone r = t.rules().redstone();
        // ObserverBlock.getStateForNeighborUpdate schedules a pulse when its facing neighbour changes. A water source is
        // such a change even when it cannot power a machine directly. Apply the same frozen-cell rule used by finish().
        if (!plainSourceAt(p)) {
            for (Pos o : watches.keySet()) {
                if (o.equals(p) || clockOf.containsKey(o) || (!placed.contains(o) && !worldObservers.contains(o))) continue;
                if (watchedCells(o).contains(p)) return null;
            }
        }
        if (r.kind() == Kind.TNT) {
            if (!confirmTnt) return null;
            return new Eval(everythingThatCouldPower(), true, p, t.rules(), true).machinePowered(p) ? null : "nothing could power that TNT in the finished world";
        }
        if (r.kind() == Kind.OBSERVER && !clockOf.containsKey(p)) {
            Pos wc = p.offset(r.face());
            BlockRules wr = targets.get(wc) != null ? targets.get(wc).rules() : w.rules(wc.x(), wc.y(), wc.z());
            List<Pos> cells = new ArrayList<>();
            cells.add(wc);
            for (Face f : wr.dependsOnNeighbors()) if (!wc.offset(f).equals(p)) cells.add(wc.offset(f));
            for (Pos x : cells) if (targets.containsKey(x) && (manual.contains(x) || !placed.contains(x))) return null;
        }
        boolean source = r.isSource() || pulsing.contains(p);
        List<Pos> seeds = seedsNow();
        if (source) {
            Set<Pos> ring = clockOf.get(p);
            if (ring != null) seeds.addAll(ring);
            else seeds.add(p);
            Eval fedEval = new Eval(ring != null ? ring : List.of(p), true, p, t.rules(), true);
            for (Pos f : fedCells(fedEval, p)) {
                if (!placed.contains(f)) return null; // it powers something that is left to the owner or never built
            }
        }
        Eval e = new Eval(seeds, true, p, t.rules());
        List<Pos> ms = machinesPlaced();
        if (r.isMachine()) ms.add(p);
        Pos unfinished = deferredConstruction;
        if (unfinished == null) for (Pos q : targets.keySet()) {
            Kind kind = targets.get(q).rules().redstone().kind();
            if (q.equals(p) || placed.contains(q) || sourceLike(q) || kind == Kind.OBSERVER || kind == Kind.TNT) continue;
            unfinished = q;
            break;
        }
        for (Pos m : ms) {
            if (!e.machinePowered(m)) continue;
            if (unfinishedAround(m, p, true) != null || unfinished != null && !previouslyPowered.contains(m)) return null;
        }
        return source ? "placed last, it would not power anything that is unfinished" : "placed last, it would not fire any machine with an unfinished block next to it";
    }

    // ================================================================================================ the power model (pull style)

    /**
     * Who is powered: a fixed point over the relevant cells and the conductors next to them. A cell becomes active when something gives it power; a
     * conductor becomes strongly powered when a neighbour gives STRONG power. (The planner's own model pushes power outwards instead.)
     */
    private final class Eval {
        final Set<Pos> active = new HashSet<>();
        final Set<Pos> strong = new HashSet<>(), strongNW = new HashSet<>();
        private final Pos hyp;
        private final BlockRules hypRules;
        private final boolean observersFire;
        private final boolean intended;
        private final Collection<Pos> region;
        private final Set<Pos> seeds;
        private final Map<Pos, Pos> cause = new HashMap<>();

        Eval(Collection<Pos> seedCells, boolean observersFire, Pos hyp, BlockRules hypRules) {
            this(seedCells, observersFire, hyp, hypRules, false);
        }

        /** @param intended read the structure the schematic asks for (every target counts as built, a block left to the owner too) instead of the world as it is */
        Eval(Collection<Pos> seedCells, boolean observersFire, Pos hyp, BlockRules hypRules, boolean intended) {
            this.hyp = hyp;
            this.hypRules = hypRules;
            this.observersFire = observersFire;
            this.intended = intended;
            this.seeds = new HashSet<>(seedCells);
            Set<Pos> cells = new HashSet<>(relevant);
            if (intended) for (Target t : targets.values()) if (t.rules().redstone().relevant()) cells.add(t.pos());
            if (hyp != null) cells.add(hyp);
            for (Pos c : new ArrayList<>(cells)) {
                for (Face f : Face.ALL) {
                    Pos n = c.offset(f);
                    if (present(n) && rs(n).conductor()) cells.add(n);
                }
                // dust one step up / down beside a cell is a neighbour of the wire too
                for (Face h : Face.HORIZONTAL) {
                    for (int dy = -1; dy <= 1; dy++) {
                        Pos n = c.offset(h.dx, dy, h.dz);
                        if (present(n) && rs(n).kind() == Kind.DUST) cells.add(n);
                    }
                }
            }
            this.region = cells;
            solve();
        }

        private BlockRules rules(Pos c) {
            if (hyp != null && c.equals(hyp)) return hypRules;
            if (intended && targets.containsKey(c)) return targets.get(c).rules();
            return w.rules(c.x(), c.y(), c.z());
        }

        private boolean present(Pos c) {
            return (hyp != null && c.equals(hyp)) || (intended && targets.containsKey(c)) || !w.isEmpty(c.x(), c.y(), c.z());
        }

        private Redstone rs(Pos c) {
            return present(c) ? rules(c).redstone() : Redstone.NONE;
        }

        private void solve() {
            boolean grew = true;
            int rounds = 0;
            while (grew && rounds++ < 4000) {
                grew = false;
                for (Pos c : region) {
                    if (!present(c)) continue;
                    Redstone r = rs(c);
                    if (!active.contains(c) && wants(c, r)) {
                        active.add(c);
                        grew = true;
                    }
                    if (r.conductor()) {
                        boolean any = false, nonWire = false;
                        for (Face d : Face.ALL) {
                            Pos e = c.offset(d);
                            if (!active.contains(e) || !present(e)) continue;
                            Redstone re = rs(e);
                            Face s = d.opposite(); // from e towards c
                            boolean out = re.kind() == Kind.DUST ? re.strongToward(s) && (!s.horizontal() || dustPoints(e, s)) : re.strongToward(s);
                            if (!out) continue;
                            any = true;
                            if (re.kind() != Kind.DUST) nonWire = true;
                            cause.putIfAbsent(c, e);
                        }
                        if (any && strong.add(c)) grew = true;
                        if (nonWire && strongNW.add(c)) grew = true;
                    }
                }
            }
        }

        /** Should the cell be active now, given what is active around it? */
        private boolean wants(Pos c, Redstone r) {
            switch (r.kind()) {
                case BLOCK, TORCH, SWITCH, PLATE, SOURCE:
                    return seeds.contains(c);
                case OBSERVER:
                    return observersFire && (seeds.contains(c) || seesPowerChange(c, r));
                case DUST:
                    for (Face d : Face.ALL) {
                        Pos e = c.offset(d);
                        if (rs(e).kind() != Kind.DUST && givesNonWire(e, d.opposite())) {
                            cause.putIfAbsent(c, e);
                            return true;
                        }
                    }
                    return wireNeighbourActive(c);
                case REPEATER, COMPARATOR: {
                    if (r.face() == null) return false;
                    Pos in = c.offset(r.face());
                    if (gives(in, r.face().opposite()) || (rs(in).kind() == Kind.DUST && active.contains(in))) {
                        cause.putIfAbsent(c, in);
                        return true;
                    }
                    return false;
                }
                default:
                    return false;
            }
        }

        /** RedstoneWireBlock.getReceivedRedstonePower: wire on the same level, one up over a free cell, or one down. */
        private boolean wireNeighbourActive(Pos c) {
            boolean roof = present(c.offset(Face.UP)) && rs(c.offset(Face.UP)).conductor();
            for (Face h : Face.HORIZONTAL) {
                Pos n = c.offset(h);
                if (rs(n).kind() == Kind.DUST && active.contains(n)) return cause(c, n);
                boolean solid = present(n) && rs(n).conductor();
                Pos above = n.offset(Face.UP), below = n.offset(Face.DOWN);
                if (solid && !roof && rs(above).kind() == Kind.DUST && active.contains(above)) return cause(c, above);
                if (!solid && rs(below).kind() == Kind.DUST && active.contains(below)) return cause(c, below);
            }
            return false;
        }

        private boolean cause(Pos c, Pos e) {
            cause.putIfAbsent(c, e);
            return true;
        }

        /** Does the block at e give power to its neighbour on side s (the conductor rule and the dust connection rule included)? */
        boolean gives(Pos e, Face s) {
            if (!present(e)) return false;
            Redstone r = rs(e);
            if (active.contains(e)) {
                if (r.kind() == Kind.DUST) {
                    if (s != Face.UP && (s == Face.DOWN || dustPoints(e, s))) return true;
                } else if (r.weakToward(s)) return true;
            }
            return r.conductor() && strong.contains(e);
        }

        /** Like {@link #gives} but only what a wire may take as a source (vanilla asks with wires switched off: dust never powers dust through a block). */
        boolean givesNonWire(Pos e, Face s) {
            if (!present(e)) return false;
            Redstone r = rs(e);
            if (active.contains(e) && r.kind() != Kind.DUST && r.weakToward(s)) return true;
            return r.conductor() && strongNW.contains(e);
        }

        /** Does the dust at d connect towards the horizontal side s? (getRenderConnectionType per side, then the "stretch to the other end" rule.) */
        boolean dustPoints(Pos d, Face s) {
            boolean n = connects(d, Face.NORTH), so = connects(d, Face.SOUTH), e = connects(d, Face.EAST), we = connects(d, Face.WEST);
            boolean line = n || so, row = e || we;
            return switch (s) {
                case NORTH -> n || !row;
                case SOUTH -> so || !row;
                case EAST -> e || !line;
                case WEST -> we || !line;
                default -> false;
            };
        }

        private boolean connects(Pos d, Face dir) {
            Pos n = d.offset(dir);
            Pos above = d.offset(Face.UP);
            boolean roofFree = !(present(above) && rs(above).conductor());
            if (roofFree && present(n) && (rules(n).fullSolid() || rules(n).standableTop() >= 0.999) && rs(n.offset(Face.UP)).kind() == Kind.DUST) return true;
            if (present(n)) {
                Redstone rn = rs(n);
                switch (rn.kind()) {
                    case DUST, COMPARATOR, BLOCK, TORCH, SWITCH, PLATE, SOURCE:
                        return true;
                    case REPEATER:
                        if (rn.face() != null && (rn.face() == dir || rn.face().opposite() == dir)) return true;
                        break;
                    case OBSERVER:
                        if (rn.face() == dir) return true;
                        break;
                    default:
                        break;
                }
                if (rn.conductor()) return false;
            }
            return rs(n.offset(Face.DOWN)).kind() == Kind.DUST;
        }

        /**
         * Power-model audit: an observer fires when the block it faces CHANGES, and a hopper, door, lamp, rail, machine or relay changes the moment power
         * reaches it. Written here as a question the observer asks ("did the block I face change with power?"), where the planner pushes the pulse
         * outwards. Like the planner, it keeps a pulse on once it has happened (a superset).
         */
        private boolean seesPowerChange(Pos o, Redstone ro) {
            if (ro.face() == null) return false;
            Pos watched = o.offset(ro.face());
            if (!present(watched)) return false;
            Redstone rw = rs(watched);
            // ObserverBlock.scheduledTick changes the state that a facing observer reads.
            if (rw.kind() == Kind.OBSERVER) return active.contains(watched) && cause(o, watched);
            if (!rw.reactsToPower()) return false;
            if (rw.isMachine() || rw.kind() == Kind.TNT) return machinePowered(watched) && cause(o, watched);
            if (rw.isRelay()) return active.contains(watched) && cause(o, watched);
            if (rw.isRail()) return railHasPower(watched, rw.kind()) && cause(o, watched);
            if (powerOnASide(watched)) return cause(o, watched);
            if (rw.kind() == Kind.DOOR) { // DoorBlock.neighborUpdate: isReceivingRedstonePower(pos) || isReceivingRedstonePower(the other half's cell)
                for (Face half : new Face[]{Face.UP, Face.DOWN}) {
                    Pos other = watched.offset(half);
                    if (present(other) && rs(other).kind() == Kind.DOOR && powerOnASide(other)) return cause(o, watched);
                }
            }
            return false;
        }

        /** World.isReceivingRedstonePower(pos): does any of the six neighbours give power to this cell? */
        private boolean powerOnASide(Pos c) {
            for (Face d : Face.ALL) {
                if (gives(c.offset(d), d.opposite())) {
                    cause.putIfAbsent(c, c.offset(d));
                    return true;
                }
            }
            return false;
        }

        /**
         * PoweredRailBlock: a rail is powered when it receives power itself or when a chain of rails of the SAME block, side by side (one up or down
         * allowed), leads within 8 rails to one that does. Looked for outwards, ring by ring; the track shape is ignored (a superset).
         */
        private boolean railHasPower(Pos start, Kind kind) {
            Set<Pos> seen = new HashSet<>();
            List<Pos> ring = new ArrayList<>();
            ring.add(start);
            seen.add(start);
            for (int steps = 0; steps <= 8 && !ring.isEmpty(); steps++) {
                List<Pos> next = new ArrayList<>();
                for (Pos r : ring) {
                    if (powerOnASide(r)) return true;
                    for (Face h : Face.HORIZONTAL) {
                        for (int dy = -1; dy <= 1; dy++) {
                            Pos n = r.offset(h.dx, dy, h.dz);
                            if (present(n) && rs(n).kind() == kind && seen.add(n)) next.add(n);
                        }
                    }
                }
                ring = next;
            }
            return false;
        }

        /** PistonBlock.shouldExtend and DispenserBlock.neighborUpdate also check above their own cell. */
        boolean machinePowered(Pos m) {
            Redstone r = rs(m);
            Face front = r.kind() == Kind.PISTON ? r.face() : null;
            boolean direct = false, qc = false;
            for (Face d : Face.ALL) {
                if (d == front) continue;
                if (gives(m.offset(d), d.opposite())) {
                    direct = true;
                    cause.putIfAbsent(m, m.offset(d));
                }
            }
            if (r.kind() == Kind.PISTON || r.kind() == Kind.DISPENSER) {
                Pos up = m.offset(Face.UP);
                for (Face d : Face.ALL) {
                    if (r.kind() == Kind.PISTON && d == Face.DOWN) continue;
                    if (gives(up.offset(d), d.opposite())) {
                        qc = true;
                        cause.putIfAbsent(m, up.offset(d));
                    }
                }
            }
            return direct || qc;
        }

        /** Every cell that is active or next to something active: what the source could have powered. */
        Set<Pos> reached() {
            Set<Pos> out = new HashSet<>(active);
            for (Pos c : new ArrayList<>(active)) for (Face f : Face.ALL) out.add(c.offset(f));
            for (Pos c : new ArrayList<>(strong)) for (Face f : Face.ALL) out.add(c.offset(f));
            return out;
        }

        /** The cells that carried the power to c (as this model found it), nearest first. */
        List<Pos> chain(Pos c) {
            List<Pos> out = new ArrayList<>();
            Pos cur = cause.get(c);
            int guard = 0;
            while (cur != null && !cur.equals(c) && guard++ < 64) {
                out.add(cur);
                cur = cause.get(cur);
            }
            return out;
        }

        String trace(Pos c) {
            List<String> chain = new ArrayList<>();
            Pos cur = cause.get(c);
            int guard = 0;
            while (cur != null && !cur.equals(c) && guard++ < 12) {
                chain.add(rs(cur).kind().name().toLowerCase(java.util.Locale.ROOT) + " at " + cur);
                cur = cause.get(cur);
            }
            java.util.Collections.reverse(chain);
            return chain.isEmpty() ? "powered next to it" : "power comes from " + String.join(" -> ", chain);
        }
    }
}
