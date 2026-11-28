package com.smartbuilder.planner;

/** Schematic fluid identity; an expected water cell never licenses a lava flow. */
public record ExpectedFluid(Fluid kind, int blockLevel) {
    public ExpectedFluid {
        if (kind == null || kind == Fluid.NONE) throw new IllegalArgumentException("A fluid kind is required");
        if (blockLevel < 0 || blockLevel > 15) throw new IllegalArgumentException("Fluid block level must be 0..15");
    }

    public boolean source() { return blockLevel == 0; }

    public boolean falling() { return blockLevel >= 8; }

    /** Yarn 1.21.1 FluidBlock statesByLevel/getFluidState: falling levels clamp to full amount 8. */
    public int amount() { return source() || falling() ? 8 : 8 - blockLevel; }

    public boolean permits(Fluid actualKind) { return kind == actualKind; }
}
