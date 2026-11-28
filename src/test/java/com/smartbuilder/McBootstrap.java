package com.smartbuilder;

import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;

/**
 * Starts Minecraft's real block/item registries inside a unit test (no window, no world).
 * WHY: the material and comparison rules are about the game's own blocks and states, so the tests use the real ones
 * instead of made-up stand-ins.
 */
public final class McBootstrap {
    private static boolean done;

    private McBootstrap() {
    }

    public static synchronized void init() {
        if (done) return;
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        done = true;
    }
}
