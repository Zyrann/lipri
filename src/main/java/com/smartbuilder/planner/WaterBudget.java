package com.smartbuilder.planner;

/** Filled buckets that must be carried, separately from the number of water-use actions. */
public final class WaterBudget {
    private WaterBudget() { }

    public static int filledBuckets(int uses, boolean certifiedExistingRefill, boolean makeInfinitePool) {
        if (uses < 0) throw new IllegalArgumentException("Water uses cannot be negative");
        if (uses <= 1) return uses;
        if (certifiedExistingRefill) return 1;
        // A new 2x2 pool needs two actual filled buckets in diagonal cells.
        // One bucket cannot seed an infinite source without another real refill.
        return makeInfinitePool ? 2 : uses;
    }
}
