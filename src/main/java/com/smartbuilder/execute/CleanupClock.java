package com.smartbuilder.execute;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Where the ticks of taking the scaffold down went (Part 1 of the 2026-10-02 task: "measure first"). Every tick that a scaffold break (BREAK or BREAK_BELOW),
 * the walk to it and the picking up of its drop used, is put into exactly ONE category, so the table adds up to the whole cleanup:
 *
 * <ul>
 *   <li>{@link Cat#WALK}: the walker taking the player to the spot the break is made from (including stepping off the block that is to be broken);</li>
 *   <li>{@link Cat#PREP}: choosing the tool, standing still, finding a clear click;</li>
 *   <li>{@link Cat#TURN}: the view turning to the block (the cooldown was NOT running);</li>
 *   <li>{@link Cat#OVERLAP}: the view turning while the vanilla cooldown ran down - one tick doing two jobs;</li>
 *   <li>{@link Cat#COOLDOWN}: the vanilla break cooldown ({@link BreakMath#COOLDOWN_CALLS} calls after every block finished by progress), nothing else going on;</li>
 *   <li>{@link Cat#START}: the call that starts a block (progress 0);</li>
 *   <li>{@link Cat#MINE}: the calls that add progress;</li>
 *   <li>{@link Cat#CONFIRM}: waiting for the server to answer the break (the client already shows the block gone);</li>
 *   <li>{@link Cat#LAND}: falling and landing after the block under the feet was broken;</li>
 *   <li>{@link Cat#DROP}: waiting for / walking to the dropped block.</li>
 * </ul>
 */
final class CleanupClock {
    enum Cat {
        WALK("walking to the spot"), PREP("tool, standing still, finding the click"), TURN("turning to the block"), OVERLAP("turning while the cooldown ran"),
        COOLDOWN("vanilla break cooldown"), START("start call (progress 0)"), MINE("mining progress"), CONFIRM("waiting for the server"),
        LAND("falling / landing"), DROP("drop pick-up");

        final String label;

        Cat(String label) {
            this.label = label;
        }
    }

    static final int N = Cat.values().length;

    private final long[] total = new long[N];
    private int blocks, below;
    private long blockTicks;
    private int pickups;
    private final List<String> rows = new ArrayList<>();

    /** A finished scaffold break: its ticks per category (walking included). */
    void block(boolean underFeet, int[] spent, String where) {
        blocks++;
        if (underFeet) below++;
        int sum = 0;
        for (int i = 0; i < N; i++) {
            total[i] += spent[i];
            sum += spent[i];
        }
        blockTicks += sum;
        rows.add(where + (underFeet ? " (under the feet)" : "") + ": " + sum + " ticks = " + line(spent));
    }

    /** A finished pick-up of dropped scaffold (its own ticks and walking), counted as drop time. */
    void pickup(int ticks) {
        pickups++;
        total[Cat.DROP.ordinal()] += ticks;
    }

    int blocks() {
        return blocks;
    }

    /** All ticks of the cleanup: breaks (with their walking) and pick-ups. */
    long totalTicks() {
        long t = 0;
        for (long v : total) t += v;
        return t;
    }

    /** Ticks of mining calls: cooldown, start and progress. */
    long miningTicks() {
        return total[Cat.COOLDOWN.ordinal()] + total[Cat.START.ordinal()] + total[Cat.MINE.ordinal()];
    }

    long ticks(Cat c) {
        return total[c.ordinal()];
    }

    static String line(int[] spent) {
        StringBuilder b = new StringBuilder();
        for (Cat c : Cat.values()) {
            if (spent[c.ordinal()] == 0) continue;
            if (b.length() > 0) b.append(", ");
            b.append(c.name().toLowerCase(Locale.ROOT)).append(' ').append(spent[c.ordinal()]);
        }
        return b.toString();
    }

    /** The table for the build report: totals and per-block averages per category, then the blocks' own lines. */
    List<String> summary() {
        List<String> out = new ArrayList<>();
        if (blocks == 0) return out;
        long all = totalTicks();
        out.add(String.format(Locale.ROOT, "scaffold cleanup: %d block(s) broken (%d from under the feet), %d ticks (%.1f s) = %.1f ticks per block, %d pick-up(s)",
            blocks, below, all, all / 20.0, (double) all / blocks, pickups));
        for (Cat c : Cat.values()) {
            long v = total[c.ordinal()];
            if (v == 0) continue;
            out.add(String.format(Locale.ROOT, "   %-40s %6d ticks  %5.1f per block  %5.1f %%", c.label, v, (double) v / blocks, all == 0 ? 0.0 : 100.0 * v / all));
        }
        return out;
    }

    /** One line per broken block (for the build log): where, how long, and what the ticks were. */
    List<String> rows() {
        return rows;
    }
}
