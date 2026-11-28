package com.smartbuilder.execute;

/**
 * Counts, per build, how the view moved from frame to frame while the builder was turning it (for the self-test and the build report):
 * a frame in which a turn was under way but the camera did not move at all is the 20 Hz stepping the Stage 4 aim had. Written by
 * {@link Aim#frame} on the game thread.
 */
public final class AimStats {
    private AimStats() {
    }

    private static int turnFrames, frozenFrames;
    private static double maxStepDeg;

    static synchronized void reset() {
        turnFrames = 0;
        frozenFrames = 0;
        maxStepDeg = 0;
    }

    static synchronized void frame(double stepDeg) {
        turnFrames++;
        if (stepDeg < 1e-4) frozenFrames++;
        maxStepDeg = Math.max(maxStepDeg, stepDeg);
    }

    /** Rendered frames during which the view was being turned. */
    public static synchronized int turnFrames() {
        return turnFrames;
    }

    /** Of those, the frames in which the camera did not move. */
    public static synchronized int frozenFrames() {
        return frozenFrames;
    }

    /** The biggest turn (degrees) made in one frame. */
    public static synchronized double maxStepDeg() {
        return maxStepDeg;
    }
}
