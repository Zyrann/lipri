package com.smartbuilder.execute;

/** Client-only crack timing: spread the ten vanilla textures across the actual mining duration. */
final class MiningCracks {
    private MiningCracks() {
    }

    static long duration(float delta, int marginMillis) {
        int calls = BreakMath.progressCalls(delta);
        if (calls <= 0 || calls >= BreakMath.NEVER) return 0;
        // Match the earliest permitted finish, including single-player's existing 20 ms tolerance.
        // Using whole client ticks here could leave the visual at stage 7 when the block vanishes.
        return BreakMath.minProgressNanos(delta, marginMillis);
    }

    static int stage(long elapsed, long duration) {
        if (duration <= 0 || elapsed < 0) return -1;
        return (int) Math.min(9, 10.0 * elapsed / duration);
    }

    static int displayStage(long elapsed, long duration, boolean rendered) {
        return !rendered && duration > 0 && elapsed >= 0 ? 0 : stage(elapsed, duration);
    }

    static boolean finalFrameVisible(long duration, int lastRenderedStage) {
        return duration <= 0 || lastRenderedStage == 9;
    }
}
