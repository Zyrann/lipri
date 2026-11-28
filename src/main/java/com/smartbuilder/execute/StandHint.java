package com.smartbuilder.execute;

import net.minecraft.util.math.BlockPos;

import java.util.Locale;

/**
 * Where the plan wants the player for a step: the exact point (x, feet y, z), the block to stand on, and whether to sneak. It is a
 * TARGET, not a requirement: the executor acts as soon as a legal click exists from wherever the player really is; the walker
 * takes him to the point (within {@code tolerance} blocks; NaN = the movement profile's own tolerance).
 */
public record StandHint(double x, double y, double z, BlockPos floor, boolean sneak, double tolerance, boolean edge) {
    public StandHint(double x, double y, double z, BlockPos floor, boolean sneak, double tolerance) {
        this(x, y, z, floor, sneak, tolerance, false);
    }

    public StandHint(double x, double y, double z, BlockPos floor, boolean sneak) {
        this(x, y, z, floor, sneak, Double.NaN);
    }

    /**
     * The feet height on floor cell {@code floor} in the live world: the top of what is there (a repeater 0.125, a bottom slab 0.5, a
     * hopper 0.6875, a full block 1.0 - the planner's own {@code standableTop}), so a plan that stands on a repeater does not send the
     * walker to a point 0.875 above it (Stage 4 brewer test: an endless "go to the exact spot" loop). Cell top (+1) when the cell holds
     * nothing standable (the walker then reports the floor as changed).
     */
    static double feetOn(BlockPos floor) {
        net.minecraft.client.MinecraftClient mc = net.minecraft.client.MinecraftClient.getInstance();
        if (mc != null && mc.world != null) {
            double top = com.smartbuilder.export.BlockRulesMapper.rulesFor(mc.world.getBlockState(floor)).standableTop();
            if (top > 0) return floor.getY() + top;
        }
        return floor.getY() + 1.0;
    }

    public StandHint withTolerance(double tol) {
        return new StandHint(x, y, z, floor, sneak, tol, edge);
    }

    public String text() {
        return String.format(Locale.ROOT, "Go to %.1f %.1f %.1f (sneak: %s)", x, y, z, sneak ? "yes" : "no");
    }
}
