package com.smartbuilder.watch;

import java.util.Set;
import java.util.TreeSet;

/**
 * Decides, after the plan has run to its end, whether the VERIFICATION SWEEP (CLAUDE.md "THE #1 RULE" point 7) goes on: every schematic position was
 * compared with the world (block and full state), and the ones that are wrong or missing - the mismatches - are planned again, and only those. This repeats
 * until the world matches or only documented limits remain (the blocks survival cannot make, the refusals of a safety rule, a block given up three times).
 *
 * <p>The loop can never be endless: a round is only started when the set of mismatches (and the scaffold left standing) is different from the one that
 * the previous round started with - a round that changed nothing means the next would change nothing either - and there is a hard limit of
 * {@link #MAX_ROUNDS}. Pure Java.
 */
public final class SweepControl {
    /** Most re-plans the sweep makes (each one is a whole planning run). */
    public static final int MAX_ROUNDS = 6;

    public enum Verdict {
        /** nothing to fix: the world matches the schematic except for documented limits */
        DONE,
        /** the mismatches are planned and built again */
        ANOTHER_ROUND,
        /** mismatches remain and another round would change nothing (or the limit is reached): report them */
        GIVE_UP
    }

    private int rounds;
    private Set<String> last;

    /**
     * @param mismatches the keys (coordinates + block) of every position that is not right and is not a documented limit
     * @param scaffoldLeft the keys of scaffold blocks still standing (they are taken down by the next plan)
     */
    public Verdict next(Set<String> mismatches, Set<String> scaffoldLeft) {
        Set<String> now = new TreeSet<>(mismatches);
        for (String s : scaffoldLeft) now.add("scaffold " + s);
        if (now.isEmpty()) return Verdict.DONE;
        if (rounds >= MAX_ROUNDS) return Verdict.GIVE_UP;
        if (last != null && last.equals(now)) return Verdict.GIVE_UP; // the round before started from exactly this and ended here: no progress
        last = now;
        rounds++;
        return Verdict.ANOTHER_ROUND;
    }

    /** How many rounds were started. */
    public int rounds() {
        return rounds;
    }

    /** A new plan was started by something else (the owner typed /sb start): the sweep starts again from nothing. */
    public void reset() {
        rounds = 0;
        last = null;
    }
}
