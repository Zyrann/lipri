package com.smartbuilder.planner;

/** Vanilla chest facing and the intended other half; null partner means a single chest. */
public record ChestPlacement(Face facing, Face partner, boolean trapped) {
    public boolean matches(ChestPlacement other) {
        return other != null && facing == other.facing && trapped == other.trapped;
    }
}
