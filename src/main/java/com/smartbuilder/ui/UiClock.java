package com.smartbuilder.ui;

/**
 * The time step every animation of the interface uses. A frame that took very long (a hitch, a world load) must not make animations jump, so the step is
 * capped (0.1 s). The dev screenshot runs raise the cap: their window sits behind other windows and can render only a frame or two per second, and
 * the pictures must still show an animation that has finished.
 */
public final class UiClock {
    private UiClock() {
    }

    /** Longest step, in seconds. */
    public static volatile double maxStep = 0.1;

    /** Seconds between two {@code System.nanoTime()} readings, capped. */
    public static double step(long fromNanos, long toNanos) {
        double dt = (toNanos - fromNanos) / 1e9;
        return Math.max(0, Math.min(maxStep, dt));
    }
}
