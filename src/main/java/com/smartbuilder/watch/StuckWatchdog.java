package com.smartbuilder.watch;

/**
 * The stuck watchdog's clock (Stage 6): "if no block is placed or broken for N seconds, stop the current action, classify the reason, log it, recover".
 * It only counts. What counts as progress is the caller's decision (a block of the schematic placed, a block of the world mined, a pit cell put back -
 * never a scaffold block, which is how the old attempt kept itself busy for ever, LESSONS.md R7), and so is what to do when it trips.
 *
 * <p>Time is the executor's tick counter that only runs while the build runs, so a pause (a screen open, a relog, {@code /sb pause}) is never "stuck". A
 * wait that is the OWNER's turn (eating, a chest that still holds items, a missing item) is declared with {@link #hold}: while it lasts, the clock stands
 * still. Pure Java, no Minecraft imports.
 */
public final class StuckWatchdog {
    private final long limitTicks;
    private long lastProgress;
    private long lastCheck;
    private boolean held;
    private boolean armed = true;
    private int replansWithoutProgress;

    /** @param limitTicks the number of ticks without progress that trips the watchdog (20 per second) */
    public StuckWatchdog(long limitTicks, long nowTick) {
        this.limitTicks = Math.max(1, limitTicks);
        this.lastProgress = nowTick;
        this.lastCheck = nowTick;
    }

    /** A block was placed or broken (real progress): the clock starts again. */
    public void progress(long nowTick) {
        lastProgress = nowTick;
        lastCheck = nowTick;
        replansWithoutProgress = 0;
    }

    /** Recovery itself is not progress. Only progress() or the owner's explicit
     * fresh attempt may forgive repeated plans; scaffold steps cannot do so. */
    public int replanned() { return ++replansWithoutProgress; }

    public int replansWithoutProgress() { return replansWithoutProgress; }

    public void clearReplans() { replansWithoutProgress = 0; }

    /** True while the build waits for the owner or for the world: the clock stands still. */
    public void hold(boolean held) {
        this.held = held;
    }

    /**
     * False: nothing that counts as progress is left to do (the clean-up at the end of the plan: scaffold down, drops picked up) - there is nothing to be
     * stuck on. The clock starts again when it is armed once more.
     */
    public void arm(boolean armed, long nowTick) {
        if (armed && !this.armed) {
            lastProgress = nowTick;
            lastCheck = nowTick;
        }
        this.armed = armed;
    }

    /** Once per tick. True when no progress was made for the whole limit (the caller then handles it and calls {@link #progress} or {@link #rearm}). */
    public boolean tripped(long nowTick) {
        long dt = nowTick - lastCheck;
        lastCheck = nowTick;
        if (held || !armed) {
            lastProgress += dt; // (the wait does not count)
            return false;
        }
        return nowTick - lastProgress >= limitTicks;
    }

    /** The trip was handled but nothing was placed: the next trip is a full limit away (the recovery gets its chance). */
    public void rearm(long nowTick) {
        lastProgress = nowTick;
        lastCheck = nowTick;
    }

    public long idleTicks(long nowTick) {
        return nowTick - lastProgress;
    }

    public long limitTicks() {
        return limitTicks;
    }
}
