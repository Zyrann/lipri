package com.smartbuilder.watch;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * "Never retry the same failing action more than 3 times" (CLAUDE.md, THE #1 RULE, point 6). One strike for every failure of one action - a block that
 * could not be placed, a mining that did not work - counted per KEY (the block and what is to be done to it), not per plan and not per time: a re-plan,
 * a pause or a relog does not give the block fresh tries (LESSONS.md R4/R5: no timers, no bans that expire). The third strike means: give up on this block
 * (it is left for the owner with the reason) and go on with the rest; the verification sweep tries the given-up blocks ONCE more at the very end.
 */
public final class StrikeLedger {
    /** The most failures of one action: the third one ends the tries. */
    public static final int MAX = 3;

    /** What is known about one key. */
    public record Entry(int strikes, StuckKind kind, String why) {
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private int total;

    /** One more failure of {@code key}. Returns how many it has now (3 = no more tries). */
    public int strike(String key, StuckKind kind, String why) {
        Entry old = entries.get(key);
        int n = (old == null ? 0 : old.strikes) + 1;
        entries.put(key, new Entry(n, kind, why));
        total++;
        return n;
    }

    public int strikes(String key) {
        Entry e = entries.get(key);
        return e == null ? 0 : e.strikes;
    }

    public boolean exhausted(String key) {
        return strikes(key) >= MAX;
    }

    public Entry entry(String key) {
        return entries.get(key);
    }

    /** The action worked: it starts again from nothing next time. */
    public void forgive(String key) {
        entries.remove(key);
    }

    /** Leaves exactly one try for {@code key} (the final sweep's second chance for a block that was given up). */
    public void leaveOneTry(String key) {
        Entry e = entries.get(key);
        entries.put(key, new Entry(MAX - 1, e == null ? StuckKind.UNREACHABLE : e.kind, e == null ? "" : e.why));
    }

    /** The owner decided to go on after a stop: every block has its tries again. */
    public void clear() {
        entries.clear();
    }

    /** All failures counted so far (for the log and the report). */
    public int total() {
        return total;
    }
}
