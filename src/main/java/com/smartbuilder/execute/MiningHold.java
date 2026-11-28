package com.smartbuilder.execute;

/**
 * "SmartBuilder is mining right now": true only in a tick in which {@link BreakAction} advanced the mining itself (it expires by
 * itself on the next tick, so a paused or crashed build can never block vanilla's own cancel). Read by
 * {@code com.smartbuilder.mixin.ClientPlayerInteractionManagerMixin}.
 */
public final class MiningHold {
    private MiningHold() {
    }

    private static int now;
    private static int heldAt = Integer.MIN_VALUE;

    /** The executor's tick counter (set at the start of every tick). */
    static void tick(int tick) {
        now = tick;
    }

    static void hold() {
        heldAt = now;
    }

    static void release() {
        heldAt = Integer.MIN_VALUE;
        MiningAnimation.clear();
    }

    public static boolean active() {
        return heldAt == now;
    }
}
