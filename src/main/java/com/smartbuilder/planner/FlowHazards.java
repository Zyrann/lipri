package com.smartbuilder.planner;

/** A conservative flow envelope blocks walking; it does not certify a plant's required water level. */
public final class FlowHazards {
    private FlowHazards() { }

    public static BlockRules rules(Fluid kind) {
        if (kind == Fluid.NONE) throw new IllegalArgumentException("A flow hazard needs a fluid kind");
        // No collision or crosshair surface, but the builder never plans a wet walk.
        // Level 7 is deliberately not a full-water proof; the envelope has no level prediction.
        return new BlockRules(false, 0, false, false, false, null, null, null, Phase.FLUIDS,
            HitHalf.ANY, null, null, false).withTraits(Traits.NONE.withOutline(Outline.EMPTY)
            .withFluidCollision(Outline.EMPTY).withFluid(kind, 7).withReplaceable(true));
    }
}
