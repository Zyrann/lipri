package com.smartbuilder.ui.core;

/**
 * A number that glides to its target instead of jumping (progress values, hover highlights, panel fades, panel slides).
 *
 * <p>WHY exponential smoothing and not a fixed step per frame: the glide must look the same at 30, 60 and 240 frames per second. Each update closes
 * a fraction of the remaining gap that depends on the real time since the last update ({@code 1 - 2^(-dt / halfLife)}), so a value that should
 * be halfway there after 80 ms is halfway there after 80 ms whatever the frame rate. It never overshoots, and a long frame (a hitch of 200 ms) just
 * closes more of the gap in one go instead of exploding. No Minecraft imports: unit-tested.
 */
public final class Smooth {
    /** Closer than this to the target counts as arrived (so the value stops "animating" and callers can skip redraws). */
    private static final double EPSILON = 1e-4;

    private double value;
    private double target;
    private final double halfLifeSeconds;

    public Smooth(double start, double halfLifeSeconds) {
        this.value = start;
        this.target = start;
        this.halfLifeSeconds = Math.max(1e-3, halfLifeSeconds);
    }

    /** Where it is heading. */
    public void set(double target) {
        this.target = target;
    }

    /** Jump there now (the first frame of a screen, or a value that must not glide, such as a reset). */
    public void snap(double v) {
        this.value = v;
        this.target = v;
    }

    /** Advance by {@code dtSeconds} of real time and return the new value. */
    public double update(double dtSeconds) {
        if (dtSeconds <= 0) return value;
        double gap = target - value;
        if (Math.abs(gap) < EPSILON) {
            value = target;
            return value;
        }
        double keep = Math.pow(0.5, dtSeconds / halfLifeSeconds);
        value = target - gap * keep;
        if (Math.abs(target - value) < EPSILON) value = target;
        return value;
    }

    public double get() {
        return value;
    }

    public double target() {
        return target;
    }

    public boolean settled() {
        return value == target;
    }
}
