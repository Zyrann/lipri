package com.smartbuilder.planner;

/** Actual support facts exported from the native aquatic blocks and support shape. */
public record AquaticRules(AquaticPlacement.Soil soil, boolean kelp, boolean fullTop, boolean magma, boolean soulSand, BubbleFeed bubbleFeed) {
    public static final AquaticRules NONE = new AquaticRules(AquaticPlacement.Soil.NONE, false, false, false);
    public AquaticRules {
        if (soil == null) soil = AquaticPlacement.Soil.NONE;
        if (bubbleFeed == null) bubbleFeed = BubbleFeed.NONE;
    }
    public AquaticRules(AquaticPlacement.Soil soil, boolean kelp, boolean fullTop, boolean magma) {
        this(soil, kelp, fullTop, magma, false, BubbleFeed.NONE);
    }
}
