package com.smartbuilder.execute;

/**
 * The arithmetic of vanilla survival mining, with no Minecraft class in it (so it is unit-tested without a game). Everything here is read from
 * Minecraft 1.21.1 {@code ClientPlayerInteractionManager}:
 *
 * <ul>
 *   <li>The first call of {@code updateBlockBreakingProgress} on a block (nothing being broken) is {@code attackBlock}: START_DESTROY_BLOCK goes out, the
 *       progress is set to 0 - and when the block's break delta is 1 or more it is broken right there (no STOP packet, no cooldown).</li>
 *   <li>Every following call adds one {@code delta} (a float sum, like the game's). The call that makes the sum reach 1.0 breaks the block on the client
 *       and sends STOP_DESTROY_BLOCK.</li>
 *   <li>That break sets {@code blockBreakingCooldown = 5}. The cooldown is counted down by calls of {@code updateBlockBreakingProgress} only (one per call,
 *       the call does nothing else): so the next block's start call is the 6th call after the break.</li>
 * </ul>
 *
 * So one block costs {@code 1 + N} calls (N = calls of progress), and every block that follows a progress break costs 5 more: with an iron shovel on dirt
 * (delta 0.4, N = 3) the floor is 5 + 1 + 3 = 9 ticks per block - the "about 3 ticks" Stage 3 printed was the progress alone (measured: 9).
 */
final class BreakMath {
    private BreakMath() {
    }

    /** {@code ClientPlayerInteractionManager.blockBreakingCooldown} after a block finished by progress (calls of updateBlockBreakingProgress). */
    static final int COOLDOWN_CALLS = 5;
    /** The most progress calls counted before a delta is treated as "never" (a block that cannot be mined with this tool). */
    static final int NEVER = 1_000_000;

    /**
     * What the server side anti-cheat sees (GrimAC 2.3.73 {@code FastBreak}, read from the plugin's bytecode, 2026-10-02): the real time from the packet that
     * FINISHED a block (STOP_DESTROY_BLOCK) to the packet that STARTS the next one is 6 ticks = 300 ms in vanilla (5 ticks of cooldown, then the start call).
     * For every start under 275 ms it adds {@code 300 - delay} to a balance that is never reset (a start of 275 ms or more only shrinks it by 10 %) and flags,
     * and cancels the start, once the balance is over 1000. Counting ticks is not enough: a client that stalls runs several ticks in a row at once.
     */
    static final long MIN_START_GAP_NANOS = 290_000_000L;
    /** One client tick, in nanoseconds. */
    static final long TICK_NANOS = 50_000_000L;

    /** May a block be started this long (real time) after the last one was finished by progress? */
    static boolean startAllowed(long nanosSinceFinish) {
        return nanosSinceFinish >= MIN_START_GAP_NANOS;
    }

    static boolean startAllowed(long nanosSinceFinish, int serverMarginMillis) {
        long minimum = serverMarginMillis == 0 ? MIN_START_GAP_NANOS : 6 * TICK_NANOS + Math.max(50, serverMarginMillis) * 1_000_000L;
        return nanosSinceFinish >= minimum;
    }

    /**
     * The least real time from the START packet to the STOP packet of a block of {@code delta}. The same {@code FastBreak} compares it with
     * {@code ceil(1 / delta) * 50 ms} and adds the difference to its balance when it is 25 ms or more: 0.4 of a tick short is at most 20 ms, so the balance only shrinks.
     */
    static long minProgressNanos(float delta) {
        int calls = progressCalls(delta);
        return calls <= 0 || calls >= NEVER ? 0L : (long) ((calls - 0.4) * TICK_NANOS); // (an instant block has no STOP; a block that never breaks has no time)
    }

    static long minProgressNanos(float delta, int serverMarginMillis) {
        if (serverMarginMillis == 0) return minProgressNanos(delta);
        int calls = progressCalls(delta);
        if (calls <= 0 || calls >= NEVER) return 0L;
        // FastBreak uses ceil(1 / delta), which can differ from vanilla's repeated float sum at exact fractions.
        return (long) Math.ceil(1.0 / delta) * TICK_NANOS + Math.max(50, serverMarginMillis) * 1_000_000L;
    }

    /** Does the very first call break the block (delta 1 or more: no progress, no STOP packet, no cooldown)? */
    static boolean instant(float delta) {
        return delta >= 1.0f;
    }

    /** Calls of progress after the start call, counted with the game's own float sum (NEVER for a delta of 0). */
    static int progressCalls(float delta) {
        if (!(delta > 0f)) return NEVER;
        if (instant(delta)) return 0;
        float sum = 0f;
        int n = 0;
        while (sum < 1.0f && n < NEVER) {
            sum += delta;
            n++;
        }
        return n;
    }

    /** Calls from the start call to the call that breaks the block, both included: 1 for an instant block, else 1 + progress calls. */
    static int callsToBreak(float delta) {
        if (!(delta > 0f)) return NEVER;
        return instant(delta) ? 1 : 1 + progressCalls(delta);
    }

    /** The cooldown a finished break leaves behind: none after an instant break, 5 after a break by progress. */
    static int cooldownAfter(float delta) {
        return instant(delta) ? 0 : COOLDOWN_CALLS;
    }

    /**
     * The fewest ticks (one call per tick, view already on the block) from the previous block's break to this one's, for a block of {@code delta}
     * that follows a block of {@code previousDelta}.
     */
    static int floorTicks(float delta, float previousDelta) {
        return cooldownAfter(previousDelta) + callsToBreak(delta);
    }

    /** {@link #floorTicks(float, float)} for a run of blocks that all break at the same delta. */
    static int steadyFloor(float delta) {
        return floorTicks(delta, delta);
    }

    /**
     * Server side of the same break ({@code ServerPlayerInteractionManager}, STOP_DESTROY_BLOCK): the break is only accepted when
     * {@code delta * (ticks since START + 1) >= 0.7}. A client that breaks by the vanilla rule above always satisfies it (N * delta >= 1); this is
     * what a test asserts so that no later "speed-up" can ever send the STOP early.
     */
    static boolean serverAccepts(float delta, int ticksSinceStart) {
        return delta * (ticksSinceStart + 1) >= 0.7f;
    }
}
