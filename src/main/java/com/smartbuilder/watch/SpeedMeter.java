package com.smartbuilder.watch;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * The speed of the build, MEASURED (Stage 6 HUD): how many running ticks the last steps took, and from that how long the steps still to do will take. It
 * counts running ticks only (a pause is no time spent), and looks at the last {@link #WINDOW} steps so a build that slows down (a pillar, a long walk)
 * or speeds up shows it. Before enough steps are done there is no measurement, and the HUD says so instead of guessing. Pure Java.
 */
public final class SpeedMeter {
    /** Steps the average is taken over. */
    public static final int WINDOW = 40;
    /** Steps needed before an estimate is shown. */
    public static final int MIN_STEPS = 6;

    private final ArrayDeque<Long> stepEnds = new ArrayDeque<>();

    /** A plan step ended at running tick {@code runningTick}. */
    public void stepDone(long runningTick) {
        stepEnds.addLast(runningTick);
        while (stepEnds.size() > WINDOW + 1) stepEnds.removeFirst();
    }

    /** Running ticks per step over the window, or -1 without enough steps. */
    public double ticksPerStep() {
        if (stepEnds.size() < MIN_STEPS) return -1;
        long first = stepEnds.peekFirst(), last = stepEnds.peekLast();
        return (last - first) / (double) (stepEnds.size() - 1);
    }

    /** Seconds until {@code stepsLeft} more steps are done at the measured speed, or -1 when there is nothing to base it on. */
    public double secondsLeft(int stepsLeft) {
        double t = ticksPerStep();
        return t < 0 ? -1 : stepsLeft * t / 20.0;
    }

    /** "3 min 12 s", "45 s", "1 h 05 min"; "?" for a negative value. */
    public static String text(double seconds) {
        if (seconds < 0) return "?";
        long s = Math.round(seconds);
        if (s >= 3600) return String.format(Locale.ROOT, "%d h %02d min", s / 3600, (s % 3600) / 60);
        if (s >= 60) return String.format(Locale.ROOT, "%d min %02d s", s / 60, s % 60);
        return s + " s";
    }
}
