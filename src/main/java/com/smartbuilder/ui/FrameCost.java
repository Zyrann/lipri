package com.smartbuilder.ui;

/**
 * How long the interface's own drawing takes per frame (CPU time spent issuing the draw calls), kept as running averages for the dev frame-cost
 * check ("the HUD and the toasts must cost under 1 ms per frame"). Three meters, one per thing drawn (HUD, toasts, the screen). Reading costs nothing
 * when nobody asks: each frame adds one {@code long}.
 */
public final class FrameCost {
    private FrameCost() {
    }

    public static final Meter HUD = new Meter(), TOASTS = new Meter(), SCREEN = new Meter();

    public static final class Meter {
        private long total, frames, max;

        public synchronized void add(long nanos) {
            total += nanos;
            frames++;
            if (nanos > max) max = nanos;
        }

        public synchronized void reset() {
            total = 0;
            frames = 0;
            max = 0;
        }

        public synchronized double averageMs() {
            return frames == 0 ? 0 : total / (double) frames / 1e6;
        }

        public synchronized double maxMs() {
            return max / 1e6;
        }

        public synchronized long frames() {
            return frames;
        }
    }
}
