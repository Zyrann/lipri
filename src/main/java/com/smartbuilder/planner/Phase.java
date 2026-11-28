package com.smartbuilder.planner;

/**
 * Build phases, in priority order (CLAUDE.md "Dangerous-update ordering"). Priority, not law: feasibility is law.
 * (The redstone hard rules of {@link RedstoneGuard} are law: they hold at every commit whatever the phase says.)
 */
public enum Phase {
    STRUCTURE, COMPONENTS, OBSERVERS, POWER, FLUIDS,
    /** TNT: after everything else, and only with {@code /sb start confirm-tnt} (Stage 6, redstone rule 4) */
    TNT
}
