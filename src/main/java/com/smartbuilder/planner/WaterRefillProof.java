package com.smartbuilder.planner;

import java.util.function.Function;

/** Certifies regeneration after draining ordinary source water, not merely the presence of water. */
public final class WaterRefillProof {
    private WaterRefillProof() { }

    public record Cell(boolean stillWater, boolean solid, Outline collision) {
        public Cell {
            if (collision == null) collision = Outline.EMPTY;
        }
    }

    /**
     * Exact Yarn 1.21.1 FlowableFluid.getUpdatedState: source conversion needs
     * the gamerule, two still horizontal neighbors whose shared faces admit
     * flow, and BlockState.isSolid() or still matching fluid below. A full
     * collision box is not the game's definition of isSolid().
     *
     * The caller must certify an ordinary drainable WATER block, not a
     * waterlogged block that flowing water cannot fill after it is drained.
     */
    public static boolean regenerates(boolean sourceConversion, boolean ordinaryWaterSource,
                                      Cell below, Function<Face, Cell> neighbors) {
        if (!sourceConversion || !ordinaryWaterSource || !(below.solid() || below.stillWater())) return false;
        int sources = 0;
        for (Face face : Face.HORIZONTAL) {
            Cell neighbor = neighbors.apply(face);
            // Draining an ordinary water block leaves air with an empty collision shape.
            if (neighbor.stillWater() && !FluidFlow.sidesCover(Outline.EMPTY, face, neighbor.collision(), face.opposite())) {
                if (++sources == 2) return true;
            }
        }
        return false;
    }
}
