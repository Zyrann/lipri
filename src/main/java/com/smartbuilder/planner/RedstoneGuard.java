package com.smartbuilder.planner;

import com.smartbuilder.planner.Redstone.Kind;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

/**
 * The HARD redstone rules of the planner (Stage 6). Placing redstone can start the build half way through: a piston fires, a dispenser clicks, an
 * observer pulses. Before this class the order was only a preference (phases: sources late, observers after the blocks they watch), and a piston
 * fired in the middle of the filtered farm. Now a placement that breaks one of these rules is not a candidate any more; if it can never be made to
 * comply, the block is refused (MANUAL, {@link Plan.ManualReason#UNSAFE_REDSTONE}) with the exact blocks involved - never built silently.
 *
 * <ol>
 * <li><b>An observer is placed only after the block it faces is in its final state, and no later placement changes that block</b>
 *     ({@link #observerNote}, {@link #frozenNote}). The watched block's own neighbours count too when its state follows them (a stair, a fence, dust,
 *     or another observer: {@link BlockRules#dependsOnNeighbors()}). Scaffold placed in or removed from such a cell after the observer stands is refused as
 *     well ({@link Planner#tempCellFree}, {@link #changesFrozen}). The one exception is a CLOCK: observers that watch each other in a ring (the owner's farm
 *     has two pairs, one facing up at one facing down) cannot be placed without the second one starting the first. A clock is a power source: see rule 2.</li>
 * <li><b>A power source comes after everything it feeds</b> ({@link #fedNote}): a redstone block, torch, lever, button, plate, daylight detector or target
 *     block - and an observer that pulses by itself (a clock, or one that watches a growing plant, or one that watches such an observer) - waits until the
 *     dust, repeaters, comparators and machines it powers in the finished structure are placed. A block that could not be planned and is left to the owner
 *     counts as not placed: the source waits (and is refused with it if it never comes).</li>
 * <li><b>No machine fires while its surroundings are unfinished</b> ({@link #fireNote}): a piston, sticky piston, dispenser, dropper or crafter that
 *     is (or, through quasi-connectivity, would be) powered - directly, through dust lines, repeaters and comparators, through conductor blocks, or
 *     by the pulse of an observer that pulses by itself - must have every non-wiring block around it (two blocks all around, and a piston's whole push
 *     line) built already.</li>
 * <li><b>TNT is placed last of all, and only where nothing could power it</b> ({@link #tntNote}); without {@code /sb start confirm-tnt} it is not
 *     placed at all.</li>
 * </ol>
 *
 * <p>The power model is a SUPERSET of the game's ({@link Redstone}): every source counts as on, a torch as lit, relays pass power at once. It is
 * asked for a hypothetical placement without touching the grid ({@link Power}). The independent checker ({@code validate.RedstoneCheck}) has its
 * own world, its own propagation and its own reading of the rules, and shares only the per-block emission table of {@link Redstone}.
 */
final class RedstoneGuard {
    /** How far around a machine the blocks must be finished before it may fire (a piston also needs its push line). */
    static final int SURROUND = 2;
    /** A piston pushes at most 12 blocks (vanilla {@code PistonHandler.MAX_PUSH_LIMIT}); the cell after the last one matters too. */
    static final int PUSH_LINE = 13;

    private final Planner p;
    private final Grid g;
    /** False: nothing of the build has to do with redstone (or the rules are switched off): every question is answered at once. */
    final boolean active;
    private final int[] machines, observers, targetSources, tnts;
    private final int[] worldSources;
    /** Per observer: the cells whose change would make it fire (the watched cell and what that block's state follows), from the finished structure. */
    private final int[][] watch;
    /** Per observer: the number of the clock (ring of observers watching each other) it belongs to, or -1. */
    private final int[] clockOf;
    private final int[][] clocks;
    /** Per observer: it fires by itself sooner or later (member of a clock, watches a growing plant, or watches such an observer): a power source. */
    private final boolean[] pulsing;
    private final Map<Integer, Integer> observerIndex = new HashMap<>();
    /** Machines that already break rule 3 in the world as it is when the plan starts (a re-plan of a running build): never blamed on a placement. */
    private final Set<Integer> baseline = new HashSet<>();
    private record Gate(int worldVersion, long gridRevision, boolean retrying, boolean tntPass, boolean lastRelaxed, String note) { }
    private final Map<Integer, Gate> cache = new HashMap<>();
    private final Map<Integer, int[]> fedCache = new HashMap<>();
    private int fedManual = -1;
    /**
     * Power-model audit (PLANNER.md "Power-sensitive blocks"): watched cell -> the observers that face it. When power reaches a block whose own state follows power
     * (a hopper, a door, a lamp, a rail, a machine, dust...) every observer that watches it pulses ({@link Power#firePulses}).
     */
    private final Map<Integer, int[]> watchersOf = new HashMap<>();
    /** Rails of the build and of the world (the cells a rail chain can run through); empty for a build without rails. */
    private final int[] railCells;

    RedstoneGuard(Planner p) {
        this.p = p;
        this.g = p.g;
        List<Integer> ms = new ArrayList<>(), obs = new ArrayList<>(), ss = new ArrayList<>(), ts = new ArrayList<>(), rails = new ArrayList<>();
        boolean any = false;
        for (Target t : p.in.targets()) {
            int i = g.idx(t.pos());
            if (p.targetAt[i] != t) continue;
            Redstone r = t.rules().redstone();
            if (!r.relevant()) continue;
            any = true;
            if (r.isRail()) rails.add(i);
            if (r.isMachine()) ms.add(i);
            else if (r.kind() == Kind.OBSERVER) obs.add(i);
            else if (r.isSource()) ss.add(i);
            else if (r.kind() == Kind.TNT) ts.add(i);
        }
        // Blocks that already STAND and are no target of this plan (a re-plan of a running build: what is built is in the world, only what is left is a
        // target) are part of the structure just as much: a machine that stands must not be powered while blocks around it are still to be built, an
        // observer that stands freezes what it watches, TNT that stands must not get power. (Found by the hopper clock in runSelftest: after a re-plan
        // the lock torch was placed first, and the dropper that stood already fired.)
        List<Integer> ws = new ArrayList<>();
        for (int i = 0; i < g.size; i++) {
            if (p.targetAt[i] != null || g.isAir(i) || g.stateOf(i) == Grid.TEMP) continue;
            Redstone r = g.rulesOf(i).redstone();
            if (!r.relevant()) continue;
            any = true;
            if (r.isRail()) rails.add(i);
            if (r.isMachine()) ms.add(i);
            else if (r.kind() == Kind.OBSERVER) obs.add(i);
            else if (r.isSource()) ws.add(i);
            else if (r.kind() == Kind.TNT) ts.add(i);
        }
        this.active = any && p.cfg.redstoneGuard() && !Planner.NAIVE;
        railCells = toArray(rails);
        machines = toArray(ms);
        observers = toArray(obs);
        targetSources = toArray(ss);
        tnts = toArray(ts);
        worldSources = toArray(ws);
        for (int k = 0; k < observers.length; k++) observerIndex.put(observers[k], k);
        clockOf = new int[observers.length];
        java.util.Arrays.fill(clockOf, -1);
        clocks = findClocks();
        pulsing = new boolean[observers.length];
        classifyPulsing();
        watch = new int[observers.length][];
        for (int k = 0; k < observers.length; k++) watch[k] = clockOf[k] >= 0 ? new int[0] : watchedCells(observers[k]);
        Map<Integer, List<Integer>> by = new HashMap<>();
        for (int k = 0; k < observers.length; k++) {
            Redstone ro = ruleAt(observers[k]).redstone();
            int w = ro.face() == null ? -1 : g.neighbor(observers[k], ro.face());
            if (w >= 0) by.computeIfAbsent(w, x -> new ArrayList<>()).add(k);
        }
        for (Map.Entry<Integer, List<Integer>> e : by.entrySet()) watchersOf.put(e.getKey(), toArray(e.getValue()));
    }

    /** The rules of cell c: the target's own (what it will be), else what stands there. */
    private BlockRules ruleAt(int c) {
        Target t = p.targetAt[c];
        return t != null ? t.rules() : g.rulesOf(c);
    }

    /** Does the block of cell c stand now (a target that is placed, or a block of the world that is no target)? */
    private boolean standing(int c) {
        return p.targetAt[c] != null ? presentTarget(c) : !g.isAir(c) && g.stateOf(c) != Grid.TEMP;
    }

    private static int[] toArray(List<Integer> l) {
        int[] a = new int[l.size()];
        for (int i = 0; i < a.length; i++) a[i] = l.get(i);
        return a;
    }

    /** The observer index of the observer standing in the cell the observer k watches, or -1. */
    private int watchedObserver(int k) {
        Redstone rs = ruleAt(observers[k]).redstone();
        int w = rs.face() == null ? -1 : g.neighbor(observers[k], rs.face());
        Integer j = w < 0 ? null : observerIndex.get(w);
        return j == null ? -1 : j;
    }

    /** Rings of observers that watch each other (a strongly connected group of at least two): clocks. Tarjan on the small watch graph. */
    private int[][] findClocks() {
        int n = observers.length;
        int[] index = new int[n], low = new int[n];
        boolean[] on = new boolean[n];
        java.util.Arrays.fill(index, -1);
        ArrayDeque<Integer> stack = new ArrayDeque<>();
        List<int[]> found = new ArrayList<>();
        int[] counter = {0};
        for (int k = 0; k < n; k++) if (index[k] < 0) strong(k, index, low, on, stack, counter, found);
        int[][] out = found.toArray(new int[0][]);
        for (int c = 0; c < out.length; c++) for (int k : out[c]) clockOf[k] = c;
        return out;
    }

    private void strong(int k, int[] index, int[] low, boolean[] on, ArrayDeque<Integer> stack, int[] counter, List<int[]> found) {
        index[k] = low[k] = counter[0]++;
        stack.push(k);
        on[k] = true;
        int j = watchedObserver(k);
        if (j >= 0) {
            if (index[j] < 0) {
                strong(j, index, low, on, stack, counter, found);
                low[k] = Math.min(low[k], low[j]);
            } else if (on[j]) low[k] = Math.min(low[k], index[j]);
        }
        if (low[k] == index[k]) {
            List<Integer> comp = new ArrayList<>();
            int m;
            do {
                m = stack.pop();
                on[m] = false;
                comp.add(m);
            } while (m != k);
            if (comp.size() >= 2) found.add(toArray(comp));
        }
    }

    /** Which observers fire by themselves (see {@link #pulsing}); a fixed point over the watch graph, from the finished structure. */
    private void classifyPulsing() {
        for (int k = 0; k < observers.length; k++) {
            if (clockOf[k] >= 0) pulsing[k] = true;
            else {
                Redstone rs = ruleAt(observers[k]).redstone();
                int w = rs.face() == null ? -1 : g.neighbor(observers[k], rs.face());
                if (w >= 0 && watchesDynamic(w)) pulsing[k] = true;
            }
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (int k = 0; k < observers.length; k++) {
                int j = watchedObserver(k);
                if (!pulsing[k] && j >= 0 && pulsing[j]) {
                    pulsing[k] = true;
                    grew = true;
                }
            }
        }
    }

    private boolean watchesDynamic(int w) {
        BlockRules r = p.targetAt[w] != null ? p.targetAt[w].rules() : g.rulesOf(w);
        return r.dynamic() || r.isFluid();
    }

    /** Called once the planner's own start-up is done (the remaining set exists): what already breaks rule 3 is not a placement's fault. */
    void recordBaseline() {
        if (!active) return;
        Power pw = new Power(-1, null, false);
        pw.run(seedsNow(-1));
        for (int m : machines) {
            if (standing(m) && machinePowered(pw, m) && unfinishedAround(m, -1) != null) baseline.add(m);
        }
    }

    // ================================================================================================ the questions

    /** Null when target t may be placed now; otherwise why it must wait (the note is also what the refusal at the end says). */
    String gate(int t) {
        if (!active) return null;
        int key = p.worldVersionNow();
        long revision = g.revision();
        Gate hit = cache.get(t);
        if (hit != null && hit.worldVersion() == key && hit.gridRevision() == revision
            && hit.retrying() == p.isRetrying() && hit.tntPass() == p.tntPass && hit.lastRelaxed() == lastRelaxed) return hit.note();
        String note = compute(t);
        cache.put(t, new Gate(key, revision, p.isRetrying(), p.tntPass, lastRelaxed, note));
        return note;
    }

    private String compute(int t) {
        Redstone rs = p.targetAt[t].rules().redstone();
        String note = frozenNote(t);
        if (note != null) return note;
        Integer k = rs.kind() == Kind.OBSERVER ? observerIndex.get(t) : null;
        if (rs.kind() == Kind.TNT) return tntNote(t);
        if (k != null && clockOf[k] < 0) { // (a clock cannot be placed without starting: it is a source, below)
            note = observerNote(t, rs);
            if (note != null) return note;
        }
        if (rs.isSource() || (k != null && pulsing[k])) {
            note = fedNote(t);
            if (note != null) return note;
            note = lastNote(t);
            if (note != null) return note;
        }
        return fireNote(t, rs);
    }

    /**
     * Rule 2, whole-build form: a power source (a clock included) is placed after EVERY other block of the build that is not itself a power source - not only
     * after the blocks it feeds. Found by the in-game farm run: the observer clock of the owner's farm was completed at step 118 of 281 (its machines' own
     * neighbourhood was finished), and the farm's crafter clicked for the next three minutes of the build. A block that rests on / hangs on the source (dust on
     * an observer, a torch on a lever's block) cannot wait for it and is not counted. Given up ONCE per plan at the first dead end ({@link #relaxLast}): a
     * source that a block of the build needs as its only click neighbour would otherwise deadlock the plan - the four hard rules above still hold then.
     */
    private String lastNote(int s) {
        if (lastRelaxed) return null;
        // (counts, not a scan of the grid: this runs for every source at every step of a plan that may have 50,000 blocks)
        int others = p.remainingCount - remainingSourceLike() - remainingTnt(); // (TNT has its own rule: it waits for everything, sources included)
        int resting = others > 0 ? restingOn(s) : 0;
        int pending = pendingSecondChance(s);
        if (others - resting + pending <= 0) return null;
        return "a power source comes after every other block of the build: " + (others - resting + pending) + " other block(s) are still to be built"
            + (pending > 0 ? " (" + pending + " of them given up for now and retried at the end of the plan)" : "");
    }

    private int remainingTnt() {
        int n = 0;
        for (int c : tnts) if (p.remaining[c]) n++;
        return n;
    }

    private int pendingAt = -1, pendingCount;
    private final List<Integer> pendingCells = new ArrayList<>();

    /**
     * Blocks that could not be planned for now (MANUAL) but that the second-chance pass at the end of the plan retries: a power source waits for them
     * too, so that it is not placed before a block that only became placeable when the scaffold came down (the brewer's repeater, found by runSelftest).
     * Not counted during that pass itself (a block that stays impossible must never hold the sources back for ever), nor a block that rests on / watches
     * the source itself, nor the fluid guard's deliberate refusals.
     */
    private int pendingSecondChance(int s) {
        if (p.isRetrying() || p.tntPass) return 0;
        if (pendingAt != p.manual) {
            pendingCells.clear();
            for (Plan.PlanStep st : p.steps) {
                // (the reasons the second-chance pass itself skips, see Planner.retryManuals, never come back: nothing to wait for)
                if (st.type() != Plan.StepType.MANUAL || st.reason() == Plan.ManualReason.FLUID_ESCAPE || st.reason() == Plan.ManualReason.BUDGET_EXCEEDED
                    || st.reason() == Plan.ManualReason.OCCUPIED || st.reason() == Plan.ManualReason.UNSAFE_REDSTONE) continue; // (a redstone refusal is this guard's own verdict, not a wait for the scaffold)
                int c = g.idx(st.pos());
                if (p.targetAt[c] != null && g.isAir(c) && !p.remaining[c]) pendingCells.add(c);
            }
            pendingAt = p.manual;
        }
        int n = 0;
        for (int c : pendingCells) {
            if (isSourceLike(c) || ruleAt(c).redstone().kind() == Kind.TNT || followsSource(c, s) || hopeless(c, 0)) continue;
            n++;
        }
        return n;
    }

    /**
     * Can the second-chance pass never place the block at c, whatever is built before it? Its support or the block it hangs on is not there and never
     * will be (not in the world, not a target still to come, not itself a block the pass may rescue) - the same verdict as Planner.stillHopeless, which
     * makes the pass skip it. Such a block must not hold a power source back (the fuzz test's dust with nothing to rest on).
     */
    private boolean hopeless(int c, int depth) {
        BlockRules r = ruleAt(c);
        if (r.attachTo() != null && cannotProvide(g.neighbor(c, r.attachTo()), false, depth)) return true;
        return r.needsSupport() && cannotProvide(g.neighbor(c, Face.DOWN), true, depth);
    }

    private boolean cannotProvide(int n, boolean fullSolid, int depth) {
        if (n < 0) return true;
        if (!g.isAir(n)) return fullSolid ? !g.rulesOf(n).fullSolid() : !g.rulesOf(n).clickable();
        if (p.targetAt[n] != null && p.remaining[n]) return false; // still to be built
        if (depth < 8 && pendingCells.contains(n)) return hopeless(n, depth + 1); // given up for now: as good as its own support
        return true;
    }

    /** Does the block at c rest on / hang on / watch cell s, directly or through a chain of such blocks? */
    private boolean followsSource(int c, int s) {
        int x = c;
        for (int depth = 0; depth < 8 && x >= 0; depth++) {
            BlockRules r = ruleAt(x);
            int below = r.attachTo() != null ? g.neighbor(x, r.attachTo()) : r.needsSupport() ? g.neighbor(x, Face.DOWN) : -1;
            int watched = r.redstone().kind() == Kind.OBSERVER && r.redstone().face() != null ? g.neighbor(x, r.redstone().face()) : -1;
            if (watched >= 0 && plainSource(watched)) watched = -1; // (an observer may be placed before the source it watches, see observerNote)
            if (below == s || watched == s) return true;
            x = below >= 0 ? below : watched;
        }
        return false;
    }

    /** A block that gives power once it stands (redstone block, torch, lever, button, plate...): not an observer, whatever it watches. */
    private boolean plainSource(int c) {
        Target t = p.targetAt[c];
        return t != null && t.rules().redstone().isSource();
    }

    /** How many targets that are still to be built are power sources (a source, or an observer that pulses by itself). */
    private int remainingSourceLike() {
        int n = 0;
        for (int c : targetSources) if (p.remaining[c]) n++;
        for (int k = 0; k < observers.length; k++) if (pulsing[k] && p.targetAt[observers[k]] != null && p.remaining[observers[k]]) n++;
        return n;
    }

    /**
     * How many targets still to be built must come after cell s: they rest on or hang on it, or are observers that watch it, directly or through a chain of
     * such blocks (dust on an observer, a repeater on an observer that watches a torch): they cannot be placed before it, so the source cannot wait for them. A breadth-first walk around s, not counting power sources (they are counted apart).
     */
    private int restingOn(int s) {
        int n = 0;
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        Set<Integer> seen = new HashSet<>();
        queue.add(s);
        seen.add(s);
        while (!queue.isEmpty() && seen.size() < 64) {
            int x = queue.poll();
            for (Face f : Face.ALL) {
                int c = g.neighbor(x, f);
                if (c < 0 || !seen.add(c) || !p.remaining[c] || p.targetAt[c] == null) continue;
                BlockRules r = ruleAt(c);
                boolean rests = (r.attachTo() != null && g.neighbor(c, r.attachTo()) == x) || (r.needsSupport() && g.neighbor(c, Face.DOWN) == x);
                // an observer that watches x comes after it too (rule 1: an observer waits for the block it faces), and so does what rests on that observer
                boolean watches = r.redstone().kind() == Kind.OBSERVER && r.redstone().face() != null && g.neighbor(c, r.redstone().face()) == x && !plainSource(x);
                if (!rests && !watches) continue;
                if (!isSourceLike(c)) n++;
                queue.add(c);
            }
        }
        return n;
    }

    private boolean lastRelaxed;

    private String kindNameOf(int c) {
        return ruleAt(c).redstone().kind().name().toLowerCase(java.util.Locale.ROOT);
    }

    /** Does the target at i rest on / hang on / watch (through a chain) some power source of the build? */
    private boolean followsAnySource(int i) {
        int x = i;
        for (int depth = 0; depth < 8 && x >= 0; depth++) {
            BlockRules r = ruleAt(x);
            int below = r.attachTo() != null ? g.neighbor(x, r.attachTo()) : r.needsSupport() ? g.neighbor(x, Face.DOWN) : -1;
            if (below >= 0 && isSourceLike(below)) return true;
            int watched = r.redstone().kind() == Kind.OBSERVER && r.redstone().face() != null ? g.neighbor(x, r.redstone().face()) : -1;
            if (watched >= 0 && isSourceLike(watched)) return true;
            x = below >= 0 ? below : watched;
        }
        return false;
    }

    /**
     * At a dead end: is the whole-build form of rule 2 what holds a source back (its own rules are all met)? Then it is given up for this plan (once) and
     * true is returned - the plan goes on exactly as it did before that form existed.
     */
    boolean relaxLast(List<Integer> stuck) {
        if (!active || lastRelaxed) return false;
        // only if a stuck block itself waits for a power source that is still to be built (it rests on one, or watches one); a block that is stuck for its own
        // reasons (the brewer's repeater needs the scaffold gone) is not helped by placing the sources early - it is given up for now and retried after the
        // scaffold is down, and the sources come after it (pendingSecondChance)
        boolean needs = false;
        for (int st : stuck) {
            int x = st;
            for (int depth = 0; depth < 8 && x >= 0 && !needs; depth++) {
                BlockRules r = ruleAt(x);
                int below = r.attachTo() != null ? g.neighbor(x, r.attachTo()) : r.needsSupport() ? g.neighbor(x, Face.DOWN) : -1;
                int watched = r.redstone().kind() == Kind.OBSERVER && r.redstone().face() != null ? g.neighbor(x, r.redstone().face()) : -1;
                if (watched >= 0 && plainSource(watched)) watched = -1;
                for (int y : new int[]{below, watched}) if (y >= 0 && p.remaining[y] && p.targetAt[y] != null && isSourceLike(y)) needs = true;
                x = below >= 0 ? below : watched;
            }
            if (needs) break;
        }
        if (!needs) return false;
        boolean holds = false;
        List<Integer> candidates = new ArrayList<>();
        for (int c : targetSources) if (p.remaining[c]) candidates.add(c);
        for (int k = 0; k < observers.length; k++) if (pulsing[k] && p.targetAt[observers[k]] != null && p.remaining[observers[k]]) candidates.add(observers[k]);
        for (int t : candidates) {
            if (frozenNote(t) == null && fedNote(t) == null && lastNote(t) != null) {
                holds = true;
                break;
            }
        }
        if (!holds) return false;
        lastRelaxed = true;
        // say which sources were held back and what they were waiting for (the first few), so a plan that gives the rule up can be understood
        StringBuilder who = new StringBuilder();
        int shown = 0;
        for (int t : candidates) {
            if (frozenNote(t) != null || fedNote(t) != null) continue;
            int waitFor = -1;
            for (int i = 0; i < g.size && waitFor < 0; i++) {
                if (p.remaining[i] && p.targetAt[i] != null && i != t && !isSourceLike(i) && p.targetAt[i].rules().redstone().kind() != Kind.TNT && !followsAnySource(i)) waitFor = i;
            }
            if (waitFor < 0 && (p.remainingCount - remainingSourceLike() - remainingTnt() - restingOn(t)) <= 0) continue;
            if (shown++ < 4) who.append(who.length() > 0 ? "; " : "").append(kindNameOf(t)).append(" at ").append(g.pos(t)).append(" waits for ")
                .append(waitFor >= 0 ? "the block at " + g.pos(waitFor) : "blocks that follow another source");
        }
        StringBuilder blocked = new StringBuilder();
        for (int i = 0; i < stuck.size() && i < 6; i++) blocked.append(i > 0 ? ", " : "").append(g.pos(stuck.get(i))).append(' ').append(kindNameOf(stuck.get(i)));
        cache.clear();
        p.log.add("REDSTONE (stuck: " + stuck.size() + " block(s), e.g. " + blocked + "): a power source that is held back until the rest of the build is done deadlocks the plan (something still to be built needs it): from here on sources only wait for what they feed"
            + (who.length() > 0 ? " [" + who + "]" : "")
            + ". The machine activation gate still requires the rest of construction.");
        return true;
    }

    /** Would this change of cells alter a block that a standing observer watches (rule 1: nothing may change it after the observer is placed)? */
    boolean changesFrozen(int[] changed) {
        if (!active) return false;
        for (int c : changed) {
            // (the grid already holds the change: it is the source itself that stands there now, not a scaffold block)
            if (plainSource(c) && g.stateOf(c) == p.targetAt[c].stateId()) continue; // the source goes in last, and the pulse it gives the observer is the machine starting (observerNote)
            for (int k = 0; k < observers.length; k++) {
                if (!observerPlaced(observers[k])) continue;
                for (int w : watch[k]) if (w == c && c != observers[k]) return true;
            }
        }
        return false;
    }

    /** Rule 1, second half: a cell that a placed observer watches (or whose block state follows) must not change. */
    private String frozenNote(int t) {
        if (plainSource(t)) return null; // (it is placed last, and what the observer sees then is the machine starting: see observerNote)
        for (int k = 0; k < observers.length; k++) {
            if (observers[k] == t || !observerPlaced(observers[k])) continue;
            for (int w : watch[k]) {
                if (w == t) {
                    return "the observer at " + g.pos(observers[k]) + " already watches " + g.pos(watch[k][0]) + ": placing a block at " + g.pos(t)
                        + " would change what it sees and make it fire";
                }
            }
        }
        return null;
    }

    /** Rule 1, first half: the observer waits until the block it faces (and what that block's state follows) is final. */
    private String observerNote(int t, Redstone rs) {
        int w = rs.face() == null ? -1 : g.neighbor(t, rs.face());
        if (w < 0) return null;
        for (int x : watchedCells(t)) {
            if (x == t) continue;
            // Rule 1 gives way to "sources last" for a watched POWER SOURCE: the observer stands first and pulses once, when the source goes in - which is
            // the last thing of the build, so the machines it starts have all they need. Waiting for the source instead put the torch early and its power
            // reached the repeater resting on the observer, whose hoppers flipped the next observer and fired the dispenser (runSelftest, the brewer).
            if (plainSource(x)) continue;
            String why = notFinal(x);
            if (why != null) return "the observer at " + g.pos(t) + " faces " + g.pos(w) + ": " + why;
        }
        return null;
    }

    /** Why cell x is not in its final state yet (null: it is). */
    private String notFinal(int x) {
        String fluid = p.pendingFluidAt(x);
        if (fluid != null) return fluid;
        if (p.remaining[x]) return "the block at " + g.pos(x) + " is still to be built";
        if (g.stateOf(x) == Grid.TEMP) return "a scaffold block stands at " + g.pos(x);
        if (p.targetAt[x] != null && g.isAir(x)) return "the block at " + g.pos(x) + " could not be planned and is left to you (MANUAL)";
        return null;
    }

    /** The cells whose change fires the observer at o: the watched cell, and the cells that block's state follows (stairs, fences, dust, chests...). */
    private int[] watchedCells(int o) {
        Redstone rs = ruleAt(o).redstone();
        int w = rs.face() == null ? -1 : g.neighbor(o, rs.face());
        if (w < 0) return new int[0];
        List<Integer> out = new ArrayList<>();
        out.add(w);
        // A branch can watch an installed clock member before the ring closes.
        // The member's eventual pulse is checked by fireNote against every machine it powers.
        Integer observed = observerIndex.get(w);
        if (observed != null && clockOf[observed] >= 0) return toArray(out);
        BlockRules wr = p.targetAt[w] != null ? p.targetAt[w].rules() : g.rulesOf(w);
        for (Face f : wr.dependsOnNeighbors()) {
            int n = g.neighbor(w, f);
            if (n >= 0 && n != o) out.add(n);
        }
        return toArray(out);
    }

    /** Rule 2: a source waits for everything it feeds in the finished structure (a block left to the owner counts as not placed). */
    private String fedNote(int s) {
        for (int f : fedBy(s)) {
            if (f != s && !standing(f) && !isSourceLike(f)) {
                Redstone fr = ruleAt(f).redstone();
                return "it powers the " + fr.kind().name().toLowerCase(java.util.Locale.ROOT) + " at " + g.pos(f)
                    + (p.remaining[f] ? ", which is still to be built" : ", which could not be planned and is left to you")
                    + " (a power source comes after the dust, repeaters, comparators and machines it feeds)";
            }
        }
        return null;
    }

    /** A block that gives power by itself: a source, or an observer that pulses by itself. */
    private boolean isSourceLike(int c) {
        Target t = p.targetAt[c];
        if (t == null) return false;
        Redstone r = t.rules().redstone();
        if (r.isSource()) return true;
        Integer k = r.kind() == Kind.OBSERVER ? observerIndex.get(c) : null;
        return k != null && pulsing[k];
    }

    /** The relays and machines the source at s powers in the finished structure (only s, or its whole clock, switched on); cached until a block is given up. */
    int[] fedBy(int s) {
        if (fedManual != p.manual) {
            fedCache.clear();
            fedManual = p.manual;
        }
        int[] known = fedCache.get(s);
        if (known != null) return known;
        Power pw = new Power(-1, null, true);
        List<Integer> seeds = new ArrayList<>();
        Integer k = observerIndex.get(s);
        if (k != null && clockOf[k] >= 0) for (int m : clocks[clockOf[k]]) seeds.add(observers[m]);
        else seeds.add(s);
        pw.run(seeds);
        // What the rule protects is the MACHINES: the machines (and TNT) the source powers, and - when it powers any - the relays it activates on the
        // way. A source that powers no machine at all cannot start anything, so the relays it powers may come after it (the brewer's torch powers a
        // repeater that feeds nothing, and that repeater rests on an observer that itself must come after the torch).
        Set<Integer> fed = new HashSet<>();
        for (int m : machines) if (machinePowered(pw, m)) fed.add(m); // (TNT has its own rule: it is last of all, and refused where a source could power it)
        if (!fed.isEmpty()) {
            for (int c : pw.active) if (p.targetAt[c] != null && p.targetAt[c].rules().redstone().isRelay()) fed.add(c);
        }
        int[] out = toArray(new ArrayList<>(fed));
        fedCache.put(s, out);
        return out;
    }

    /** Rule 3: with t placed, is any machine of the build powered while blocks around it are still to be built? */
    private String fireNote(int t, Redstone rs) {
        if (!rs.relevant() && !rs.conductor()) return null; // it can neither carry power nor stand next to a machine that fires
        List<Integer> seeds = seedsNow(t);
        if (seeds.isEmpty()) return null;
        Power pw = new Power(t, p.targetAt[t].rules(), false);
        pw.run(seeds);
        for (int m : machines) {
            if (m != t && !standing(m)) continue;
            if (!machinePowered(pw, m)) continue;
            // Source-order recovery may install an inert clock member or support.
            // It must never complete a live circuit while construction remains.
            Pos pending = !machinePowered(base(), m) || m == t ? unfinishedConstruction(t) : null;
            if (pending != null) {
                return "placing it would power the " + kindNameOf(m) + " at " + g.pos(m)
                    + " (" + pw.trace(m) + ") before construction is complete (missing " + pending + ")";
            }
            if (baseline.contains(m)) continue;
            String unfinished = unfinishedAround(m, t);
            if (unfinished == null) continue;
            return "placing it would power the " + ruleAt(m).redstone().kind().name().toLowerCase(java.util.Locale.ROOT) + " at " + g.pos(m)
                + " (" + pw.trace(m) + ") while " + unfinished + " around it is still to be built";
        }
        // TNT that already stands must not get power either (rule 4: never where anything nearby could power it)
        for (int n : tnts) {
            if (n != t && standing(n) && machinePowered(pw, n)) {
                return "placing it would power the TNT at " + g.pos(n) + " (" + pw.trace(n) + "): TNT is never where anything could power it";
            }
        }
        return null;
    }

    private Pos unfinishedConstruction(int placing) {
        if (p.in.deferredConstruction() != null) return p.in.deferredConstruction();
        for (Target target : p.in.targets()) {
            int c = g.idx(target.pos());
            if (c == placing || p.targetAt[c] != target || presentTarget(c) || isSourceLike(c)) continue;
            Kind kind = target.rules().redstone().kind();
            if (kind == Kind.OBSERVER || kind == Kind.TNT) continue;
            if (p.fluidRefused(c) && p.permanentFluidEscape(c)) continue;
            return target.pos();
        }
        return null;
    }

    /** Rule 4: TNT is last of all and only where nothing could power it, an observer's pulse included. */
    private String tntNote(int t) {
        int others = 0;
        int first = -1;
        for (Target tg : p.in.targets()) {
            int i = g.idx(tg.pos());
            if (p.targetAt[i] != tg || i == t || tg.rules().redstone().kind() == Kind.TNT || watchesTnt(i)) continue;
            // still to be built - or given up on for now and possibly rescued by the second-chance pass, which comes before the TNT's own pass
            if (p.remaining[i] || (!p.tntPass && !presentTarget(i))) {
                others++;
                if (first < 0) first = i;
            }
        }
        if (others > 0) return "TNT is placed after everything else: " + others + " other block(s) are still to be built (first: " + g.pos(first) + ")";
        // "anything nearby could power it": every source of the intended structure counts (one the owner still has to place too), every observer pulses
        List<Integer> seeds = new ArrayList<>();
        for (int c : worldSources) seeds.add(c);
        for (int c : targetSources) seeds.add(c);
        for (int o : observers) seeds.add(o);
        Power pw = new Power(t, p.targetAt[t].rules(), true);
        pw.run(seeds);
        if (machinePowered(pw, t)) return "the TNT at " + g.pos(t) + " could be powered (" + pw.trace(t) + "): it is never placed where anything nearby could power it";
        // and in the world as it is right now, scaffold that still stands included (a scaffold block is a conductor)
        Power now = new Power(t, p.targetAt[t].rules(), false);
        now.run(seedsNow(t));
        if (machinePowered(now, t)) return "the TNT at " + g.pos(t) + " would be powered right now (" + now.trace(t) + "): it is never placed where anything nearby could power it";
        return null;
    }

    /** An observer that faces a TNT block can only be placed after it (rule 1), so it does not hold the TNT back. */
    private boolean watchesTnt(int i) {
        Redstone r = p.targetAt[i].rules().redstone();
        if (r.kind() != Kind.OBSERVER || r.face() == null) return false;
        int w = g.neighbor(i, r.face());
        return w >= 0 && p.targetAt[w] != null && p.targetAt[w].rules().redstone().kind() == Kind.TNT;
    }

    // ================================================================================================ machines and their surroundings

    private boolean machinePowered(Power pw, int c) {
        Redstone r = p.targetAt[c] != null ? p.targetAt[c].rules().redstone() : g.rulesOf(c).redstone();
        int m = pw.mask(c);
        int up = g.neighbor(c, Face.UP);
        int mu = up < 0 ? 0 : pw.mask(up);
        return switch (r.kind()) {
            // PistonBlock.shouldExtend: every side but the front, and (quasi-connectivity) every side of the cell above but the one below
            case PISTON -> (m & ~bit(r.face())) != 0 || (mu & ~bit(Face.DOWN)) != 0;
            // DispenserBlock.neighborUpdate also asks for power at pos.up().
            case DISPENSER -> m != 0 || mu != 0;
            // CrafterBlock.neighborUpdate, TntBlock.onBlockAdded and BulbBlock.update only ask at pos.
            case CRAFTER, TNT, COPPER_BULB -> m != 0;
            default -> false;
        };
    }

    static int bit(Face f) {
        return f == null ? 0 : 1 << f.ordinal();
    }

    /** Null when everything that is not wiring around machine m is built; else the first cell still to be built, as text. */
    private String unfinishedAround(int m, int ignore) {
        int x = g.x(m), y = g.y(m), z = g.z(m);
        for (int yy = y - SURROUND; yy <= y + SURROUND; yy++) {
            for (int zz = z - SURROUND; zz <= z + SURROUND; zz++) {
                for (int xx = x - SURROUND; xx <= x + SURROUND; xx++) {
                    if (!g.in(xx, yy, zz)) continue;
                    int c = g.idx(xx, yy, zz);
                    if (c != ignore && c != m && unbuilt(c)) return "the block at " + g.pos(c);
                }
            }
        }
        Redstone r = ruleAt(m).redstone();
        if (r.kind() == Kind.PISTON && r.face() != null) {
            for (int k = 1; k <= PUSH_LINE; k++) {
                int xx = x + r.face().dx * k, yy = y + r.face().dy * k, zz = z + r.face().dz * k;
                if (!g.in(xx, yy, zz)) break;
                int c = g.idx(xx, yy, zz);
                if (c != ignore && unbuilt(c)) return "the block at " + g.pos(c) + " in its push line";
            }
        }
        return null;
    }

    /**
     * A block of the build that is not wiring or TNT and is not placed yet. A pulsing observer still counts around a machine. One that could
     * not be planned counts too - the machine's surroundings are not finished, and the second-chance pass may still rescue it after the source is in -
     * including a fluid refusal: the second-chance pass can rescue it after its enclosure is finished. Exempting that temporary refusal
     * let Bone Bottem's torch fire the piston before the rescued lava source in its push line was placed.
     */
    private boolean unbuilt(int c) {
        Target t = p.targetAt[c];
        if (t == null) return false;
        Redstone r = t.rules().redstone();
        if (r.isWiring() || r.kind() == Kind.TNT || presentTarget(c)) return false;
        // Only a leak that persists with every intended wall built is a permanent fluid limit. An early refusal is still recoverable.
        return !(p.fluidRefused(c) && p.permanentFluidEscape(c));
    }

    // ================================================================================================ what is placed

    private boolean observerPlaced(int o) {
        return standing(o);
    }

    /** Target cell c holds its own block (not remaining, not given up, not scaffold). */
    private boolean presentTarget(int c) {
        Target t = p.targetAt[c];
        return t != null && !p.remaining[c] && !g.isAir(c) && g.stateOf(c) == t.stateId();
    }

    /** The sources that stand now: the world's own and the placed target sources. */
    private List<Integer> placedSources() {
        List<Integer> out = new ArrayList<>();
        for (int c : worldSources) if (!g.isAir(c)) out.add(c);
        for (int c : targetSources) if (presentTarget(c)) out.add(c);
        return out;
    }

    /**
     * Everything that gives power now, with {@code hyp} (a cell taken as placed, or -1) added: the sources, and the observers that fire by themselves -
     * a clock whose every member stands, an observer that watches a growing plant that stands, an observer that watches one of those (a fixed point).
     */
    private List<Integer> seedsNow(int hyp) {
        List<Integer> out = placedSources();
        if (hyp >= 0 && p.targetAt[hyp] != null && p.targetAt[hyp].rules().redstone().isSource() && !out.contains(hyp)) out.add(hyp);
        if (observers.length == 0) return out;
        boolean[] on = new boolean[observers.length];
        boolean[] here = new boolean[observers.length];
        for (int k = 0; k < observers.length; k++) here[k] = observers[k] == hyp || standing(observers[k]);
        for (int[] clock : clocks) {
            boolean all = true;
            for (int k : clock) all &= here[k];
            if (all) for (int k : clock) on[k] = true;
        }
        for (int k = 0; k < observers.length; k++) {
            if (!here[k] || on[k] || clockOf[k] >= 0) continue;
            Redstone rs = ruleAt(observers[k]).redstone();
            int w = rs.face() == null ? -1 : g.neighbor(observers[k], rs.face());
            if (w >= 0 && (w == hyp || presentTarget(w) || (p.targetAt[w] == null && !g.isAir(w))) && watchesDynamic(w)) on[k] = true;
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (int k = 0; k < observers.length; k++) {
                int j = watchedObserver(k);
                if (here[k] && !on[k] && j >= 0 && on[j]) {
                    on[k] = true;
                    grew = true;
                }
            }
        }
        for (int k = 0; k < observers.length; k++) if (on[k]) out.add(observers[k]);
        return out;
    }

    /** Which sources stand right now (for the tests and the plan log). */
    List<Pos> placedSourcePositions() {
        List<Pos> out = new ArrayList<>();
        for (int c : seedsNow(-1)) out.add(g.pos(c));
        return out;
    }

    private int baseWorldVersion = -1;
    private long baseGridRevision = -1;
    private List<Integer> baseSeeds;
    private Power basePower;

    /** The power state of the world as it is now (every source that stands, every observer that fires), cached until the world changes. */
    private Power base() {
        int worldVersion = p.worldVersionNow();
        long revision = g.revision();
        if (basePower == null || baseWorldVersion != worldVersion || baseGridRevision != revision) {
            baseSeeds = seedsNow(-1);
            basePower = new Power(-1, null, false);
            basePower.run(baseSeeds);
            baseWorldVersion = worldVersion;
            baseGridRevision = revision;
        }
        return basePower;
    }

    /**
     * Would a scaffold block - a conductor - in cell c carry power into a machine whose surroundings are unfinished, or into TNT? A block put next to a
     * powered dust line or torch bridges its power to what stands beside it, even when it is taken away again in the same step (the fuzz test found a
     * piston that fired because a pillar block stood beside a dust line for a moment). Only asked once something that gives power stands.
     */
    boolean scaffoldFires(int c) {
        if (!active) return false;
        Power b = base();
        if (baseSeeds.isEmpty()) return false;
        boolean near = false;
        for (Face f : Face.ALL) {
            int n = g.neighbor(c, f);
            if (n >= 0 && (b.active.contains(n) || b.strong.contains(n))) {
                near = true;
                break;
            }
        }
        if (!near) return false;
        Power pw = new Power(c, Fallbacks.SCAFFOLD, false);
        pw.run(baseSeeds);
        for (int m : machines) {
            if (standing(m) && !machinePowered(b, m) && machinePowered(pw, m) && unfinishedConstruction(-1) != null) return true;
            if (standing(m) && !baseline.contains(m) && machinePowered(pw, m) && unfinishedAround(m, -1) != null) return true;
        }
        for (int n : tnts) if (standing(n) && machinePowered(pw, n)) return true;
        return false;
    }

    /** For the tests: who is powered in the FINISHED structure when the sources at {@code seeds} are on (every observer pulses if asked). */
    Power finishedPower(List<Pos> seeds, boolean observersFire) {
        Power pw = new Power(-1, null, true);
        List<Integer> cells = new ArrayList<>();
        for (Pos s : seeds) cells.add(g.idx(s));
        if (observersFire) for (int o : observers) cells.add(o);
        pw.run(cells);
        return pw;
    }

    /** For the tests: is the machine (or TNT) at m powered in {@code pw}? */
    boolean poweredAt(Power pw, Pos m) {
        return machinePowered(pw, g.idx(m));
    }

    /** For the tests: does the observer at o fire by itself, and is it part of a clock? */
    boolean pulsingAt(Pos o) {
        Integer k = observerIndex.get(g.idx(o));
        return k != null && pulsing[k];
    }

    boolean clockAt(Pos o) {
        Integer k = observerIndex.get(g.idx(o));
        return k != null && clockOf[k] >= 0;
    }

    /** Is cell c one that a standing observer watches (or whose change would alter what it watches)? Scaffold and pits keep away from such cells. */
    boolean isWatched(int c) {
        if (!active) return false;
        // every observer of the build counts, not only the placed ones: a helper block put in the cell an observer is about to watch and taken away
        // again after the observer stands would make it fire (the observer's own placement macro does exactly that)
        for (int k = 0; k < observers.length; k++) {
            for (int w : watch[k]) if (w == c) return true;
        }
        return false;
    }

    // ================================================================================================ the power model

    /**
     * Who is powered, worked out from the placed sources outwards (vanilla's rules, as a superset; see {@link Redstone}). {@code hyp} is a cell to
     * take as placed with rules {@code hypRules} without touching the grid; {@code finished} reads the INTENDED structure instead of the grid as it is
     * ({@link Planner#intendedRulesAt}: every target counts as built, scaffold as air).
     */
    final class Power {
        // Minecraft's pinned Fastutil 8.5.12 supplies primitive membership.
        // A cached scaffold screen reads these sets for every nearby cell;
        // boxed lookups dominated the native Slime allocation profile.
        final IntOpenHashSet active = new IntOpenHashSet();
        final IntOpenHashSet strong = new IntOpenHashSet();
        /** Conductors strongly powered by something that is not dust: only these can power dust (vanilla asks with wires switched off). */
        final IntOpenHashSet strongNW = new IntOpenHashSet();
        private final HashMap<Integer, Integer> mask = new HashMap<>();
        private final HashMap<Integer, Integer> parent = new HashMap<>();
        private final ArrayDeque<Integer> queue = new ArrayDeque<>();
        private final IntFunction<BlockRules> rules;
        private final IntPredicate present;

        /** The hypothetical cell (-1: none). */
        private final int hypCell;

        Power(int hyp, BlockRules hypRules, boolean finishedView) {
            this.hypCell = hyp;
            if (finishedView) {
                this.rules = i -> i == hyp && hypRules != null ? hypRules : p.intendedRulesAt(i);
                this.present = i -> i == hyp || p.intendedRulesAt(i) != BlockRules.AIR;
            } else {
                this.rules = i -> i == hyp && hypRules != null ? hypRules : g.rulesOf(i);
                this.present = i -> i == hyp || !g.isAir(i);
            }
        }

        void run(List<Integer> seeds) {
            for (int s : seeds) {
                if (present.test(s)) activate(s, -1);
            }
            do {
                while (!queue.isEmpty()) process(queue.poll());
            } while (firePulses());
        }

        /**
         * Power-model audit: an observer fires when the block it faces CHANGES, and a block whose own state follows power changes the moment power reaches
         * it. So every observer that faces such a block pulses once the block is powered (a hopper becomes disabled, a door opens, a lamp lights, a piston
         * extends, dust gets a signal...) and from then on gives power like any other emitter. A superset, like the rest of the model: the pulse is kept
         * on - also for an observer put next to a block that has changed already (it would see nothing in the game, but a model that remembered WHEN each block changed
         * would have to be told about every placement; the superset costs only some freedom of order). True when a new observer fired.
         */
        private boolean firePulses() {
            if (watchersOf.isEmpty()) return false;
            boolean any = false;
            Set<Integer> railPowered = null;
            for (Map.Entry<Integer, int[]> e : watchersOf.entrySet()) {
                int w = e.getKey();
                if (!present.test(w)) continue;
                Redstone rw = rs(w);
                boolean changes;
                if (rw.kind() == Kind.OBSERVER) {
                    // ObserverBlock.scheduledTick changes POWERED; an observer
                    // facing that state (getStateForNeighborUpdate) pulses too.
                    changes = active.contains(w);
                } else if (!rw.reactsToPower()) {
                    continue;
                } else if (rw.isRail()) {
                    if (railPowered == null) railPowered = poweredRails();
                    changes = railPowered.contains(w);
                } else {
                    changes = reactsNow(w, rw);
                }
                if (!changes) continue;
                for (int k : e.getValue()) {
                    int o = observers[k];
                    if (active.contains(o) || !present.test(o)) continue;
                    Redstone ro = rs(o);
                    if (ro.kind() != Kind.OBSERVER || ro.face() == null || g.neighbor(o, ro.face()) != w) continue; // (a hypothetical block may have changed the cell)
                    activate(o, w);
                    any = true;
                }
            }
            return any;
        }

        /** Does the block at w (not a rail) get power now so that its state changes? Receivers: power on a side; a door: either half; machines: their own rule; relays: carrying a signal. */
        private boolean reactsNow(int w, Redstone rw) {
            if (rw.isMachine() || rw.kind() == Kind.TNT) return machinePowered(this, w);
            if (rw.isRelay()) return active.contains(w);
            if (mask(w) != 0) return true;
            if (rw.kind() == Kind.DOOR) { // DoorBlock.neighborUpdate: isReceivingRedstonePower(pos) || isReceivingRedstonePower(the other half)
                int up = g.neighbor(w, Face.UP), down = g.neighbor(w, Face.DOWN);
                return (up >= 0 && present.test(up) && rs(up).kind() == Kind.DOOR && mask(up) != 0) || (down >= 0 && present.test(down) && rs(down).kind() == Kind.DOOR && mask(down) != 0);
            }
            return false;
        }

        /**
         * The rails that are powered now: a rail with power on a side, and every rail of the SAME kind that a chain of such rails reaches within 8 rails
         * (PoweredRailBlock.isPoweredByOtherRails: along the track, one rail up or down allowed, same block only). A superset: the track shape is ignored.
         */
        private Set<Integer> poweredRails() {
            Set<Integer> out = new HashSet<>();
            Map<Integer, Integer> depth = new HashMap<>();
            ArrayDeque<Integer> q = new ArrayDeque<>();
            for (int r : railCells) {
                if (r == hypCell || !present.test(r)) continue;
                if (mask(r) != 0) {
                    out.add(r);
                    depth.put(r, 0);
                    q.add(r);
                }
            }
            if (hypCell >= 0 && present.test(hypCell) && rs(hypCell).isRail() && mask(hypCell) != 0 && out.add(hypCell)) {
                depth.put(hypCell, 0);
                q.add(hypCell);
            }
            while (!q.isEmpty()) {
                int r = q.poll();
                int d = depth.get(r);
                if (d >= 8) continue; // (PoweredRailBlock.isPoweredByOtherRails: the rail it looks at is at most 8 rails away, and that one must receive power itself)
                Redstone kind = rs(r);
                for (Face h : Face.HORIZONTAL) {
                    int side = g.neighbor(r, h);
                    if (side < 0) continue;
                    for (int dy = -1; dy <= 1; dy++) {
                        int n = dy == 0 ? side : g.neighbor(side, dy > 0 ? Face.UP : Face.DOWN);
                        if (n < 0 || !present.test(n) || rs(n).kind() != kind.kind() || out.contains(n)) continue;
                        out.add(n);
                        depth.put(n, d + 1);
                        q.add(n);
                    }
                }
            }
            return out;
        }

        int mask(int c) {
            return mask.getOrDefault(c, 0);
        }

        /** Every cell that was given power (or gives it): for the "what does this source feed" question. */
        Set<Integer> reached() {
            Set<Integer> out = new HashSet<>(mask.keySet());
            out.addAll(active);
            return out;
        }

        private Redstone rs(int i) {
            return i < 0 ? Redstone.NONE : rules.apply(i).redstone();
        }

        private void activate(int c, int from) {
            if (active.add(c)) {
                parent.putIfAbsent(c, from);
                queue.add(c);
            }
        }

        private void strongen(int c, int from, boolean viaWire) {
            boolean fresh = strong.add(c);
            boolean freshNW = !viaWire && strongNW.add(c);
            if (fresh || freshNW) {
                parent.putIfAbsent(c, from);
                queue.add(c);
            }
        }

        private void process(int e) {
            Redstone re = rs(e);
            boolean emitter = active.contains(e);
            boolean strongConductor = strong.contains(e), strongNoWire = strongNW.contains(e);
            for (Face s : Face.ALL) {
                int n = g.neighbor(e, s);
                if (n < 0) continue;
                boolean weak = strongConductor, weakNW = strongNoWire, str = false;
                if (emitter) {
                    boolean out = re.weakToward(s);
                    if (re.kind() == Kind.DUST) out = out && (!s.horizontal() || dustPoints(e, s));
                    weak |= out;
                    if (re.kind() != Kind.DUST) weakNW |= out;
                    str = re.strongToward(s) && (re.kind() != Kind.DUST || !s.horizontal() || dustPoints(e, s));
                }
                Redstone rn = rs(n);
                if (weak || weakNW) receive(n, s.opposite(), e, rn.kind() == Kind.DUST ? weakNW : weak);
                if (str && rn.conductor() && present.test(n)) strongen(n, e, re.kind() == Kind.DUST);
            }
            if (emitter && re.kind() == Kind.DUST) dustTransfer(e);
        }

        /** n was given power by e; dirToEmitter is the direction from n to e. */
        private void receive(int n, Face dirToEmitter, int e, boolean gives) {
            if (!gives) return;
            mask.merge(n, bit(dirToEmitter), (a, b) -> a | b);
            parent.putIfAbsent(n, e);
            if (!present.test(n)) return;
            Redstone rn = rs(n);
            switch (rn.kind()) {
                case DUST -> activate(n, e); // (wire next to wire is dustTransfer's; a conductor that dust powers never gets here: strongNW)
                // AbstractRedstoneGateBlock.getPower: the input is the block on the FACING side
                case REPEATER, COMPARATOR -> {
                    if (rn.face() == dirToEmitter) activate(n, e);
                }
                default -> {
                }
            }
        }

        /** RedstoneWireBlock.getReceivedRedstonePower: wire to wire on the same level, one up over a free cell, one down; and into a repeater's input. */
        private void dustTransfer(int d) {
            int above = g.neighbor(d, Face.UP);
            boolean roofSolid = above >= 0 && rs(above).conductor() && present.test(above);
            for (Face h : Face.HORIZONTAL) {
                int n = g.neighbor(d, h);
                if (n < 0) continue;
                boolean there = present.test(n);
                Redstone rn = there ? rs(n) : Redstone.NONE;
                if (rn.kind() == Kind.DUST) activate(n, d);
                if ((rn.kind() == Kind.REPEATER || rn.kind() == Kind.COMPARATOR) && rn.face() == h.opposite()) activate(n, d); // wire behind a gate powers it
                // the dust one up over the next cell hears this one when nothing solid sits over this one; the dust one down when the next cell is not solid
                // (vanilla asks from the receiving wire: it looks at the cell beside it, whatever stands in the cell between)
                int up = g.neighbor(n, Face.UP);
                if (!roofSolid && up >= 0 && present.test(up) && rs(up).kind() == Kind.DUST) activate(up, d);
                int down = g.neighbor(n, Face.DOWN);
                int floor = g.neighbor(d, Face.DOWN); // the wire below-diagonal looks at the cell under THIS one: it must be solid (dust rests on it)
                boolean floorSolid = floor >= 0 && present.test(floor) && rs(floor).conductor();
                if (floorSolid && !rn.conductor() && down >= 0 && present.test(down) && rs(down).kind() == Kind.DUST) activate(down, d);
            }
        }

        /**
         * Does the dust at d give power to its horizontal neighbour on side s? Only if it connects that way: to a real neighbour that connects, or
         * because a dust with no connection on the other axis stretches both ways (RedstoneWireBlock.getPlacementState / getRenderConnectionType).
         */
        private boolean dustPoints(int d, Face s) {
            boolean[] conn = new boolean[6];
            boolean hasNS = false, hasEW = false;
            for (Face h : Face.HORIZONTAL) {
                conn[h.ordinal()] = dustConnects(d, h);
                if (conn[h.ordinal()]) {
                    if (h == Face.NORTH || h == Face.SOUTH) hasNS = true;
                    else hasEW = true;
                }
            }
            boolean sideAxisEW = s == Face.EAST || s == Face.WEST;
            return conn[s.ordinal()] || (sideAxisEW ? !hasNS : !hasEW);
        }

        private boolean dustConnects(int d, Face dir) {
            int n = g.neighbor(d, dir);
            if (n < 0) return false;
            int above = g.neighbor(d, Face.UP);
            boolean free = above < 0 || !(present.test(above) && rs(above).conductor());
            if (free) { // dust one block up, on top of a block that carries it
                int nUp = g.neighbor(n, Face.UP);
                boolean floorOk = present.test(n) && (rules.apply(n).fullSolid() || rules.apply(n).standableTop() >= 0.999);
                if (floorOk && nUp >= 0 && present.test(nUp) && rs(nUp).kind() == Kind.DUST) return true;
            }
            if (present.test(n)) {
                Redstone rn = rs(n);
                boolean links = switch (rn.kind()) {
                    case DUST, COMPARATOR, BLOCK, TORCH, SWITCH, PLATE, SOURCE -> true;
                    case REPEATER -> rn.face() != null && (rn.face() == dir || rn.face().opposite() == dir);
                    case OBSERVER -> rn.face() == dir;
                    default -> false;
                };
                if (links) return true;
                if (rn.conductor()) return false;
            }
            int nDown = g.neighbor(n, Face.DOWN);
            return nDown >= 0 && present.test(nDown) && rs(nDown).kind() == Kind.DUST;
        }

        /** The cells that carried the power to cell c, nearest first (through the first way it was found; a machine powered by quasi-connectivity starts at the cell above it). */
        List<Integer> chainTo(int c) {
            List<Integer> out = new ArrayList<>();
            Integer cur = parent.get(c);
            if (cur == null) {
                int up = g.neighbor(c, Face.UP);
                if (up >= 0) cur = parent.get(up);
            }
            int guard = 0;
            while (cur != null && cur >= 0 && cur != c && guard++ < 64) {
                out.add(cur);
                cur = parent.get(cur);
            }
            return out;
        }

        /** "lever at 1,2,3 -> dust at ..." for the note of a refusal: the chain that carried the power to cell c. */
        String trace(int c) {
            List<String> chain = new ArrayList<>();
            Integer cur = parent.get(c);
            int guard = 0;
            while (cur != null && cur >= 0 && cur != c && guard++ < 12) {
                chain.add(kindName(cur) + " at " + g.pos(cur));
                cur = parent.get(cur);
            }
            if (chain.isEmpty()) return "powered next to it";
            java.util.Collections.reverse(chain);
            return "power comes from " + String.join(" -> ", chain);
        }

        private String kindName(int i) {
            Redstone r = rs(i);
            return r.kind() == Kind.NONE ? (r.conductor() ? "conductor block" : "block") : r.kind().name().toLowerCase(java.util.Locale.ROOT);
        }
    }
}
