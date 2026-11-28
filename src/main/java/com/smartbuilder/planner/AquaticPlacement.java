package com.smartbuilder.planner;

import java.util.function.Function;

/** Pure prerequisites copied from the aquatic blocks' placement checks, not from clickability. */
public final class AquaticPlacement {
    private AquaticPlacement() {
    }

    /** Block-state level: 0 source, 8..15 full falling water, 1..7 thin horizontal water. */
    public record Cell(Fluid fluid, int fluidLevel, boolean fullUpSupport, boolean kelp, boolean magma) {
        public Cell {
            if (fluid == null) fluid = Fluid.NONE;
        }

        public static final Cell AIR = new Cell(Fluid.NONE, 0, false, false, false);
    }

    public enum Soil {
        NONE, FULL_TOP, KELP
    }

    public static boolean clickableFor(BlockRules target, BlockRules neighbor) {
        return neighbor.clickable() || target.traits().aquatic().kelp() && neighbor.traits().aquatic().kelp();
    }

    private static final ClickFaces KELP_TIP_FACES;
    static {
        double[][] sides = new double[6][];
        for (Face face : Face.ALL) sides[face.ordinal()] = switch (face) {
            case UP -> new double[]{7.0 / 16, 0, 1, 0, 1};
            case DOWN -> new double[]{0, 0, 1, 0, 1};
            case EAST, WEST -> new double[]{0, 0, 9.0 / 16, 0, 1};
            case NORTH, SOUTH -> new double[]{0, 0, 1, 0, 9.0 / 16};
        };
        KELP_TIP_FACES = ClickFaces.of(sides);
    }

    /**
     * Yarn KelpBlock.SHAPE is only nine sixteenths high. KelpPlantBlock is a
     * full cube, but the current top stays a KelpBlock until the next item is
     * placed above it; the schematic's eventual body shape is not clickable yet.
     */
    public static BlockRules placementNeighbor(BlockRules target, BlockRules neighbor) {
        return target.traits().aquatic().kelp() && neighbor.traits().aquatic().kelp()
            ? neighbor.withFaces(KELP_TIP_FACES) : neighbor;
    }

    private static Cell cell(BlockRules rules) {
        Traits t = rules.traits();
        AquaticRules support = t.aquatic();
        return new Cell(t.waterlogged() ? Fluid.WATER : t.fluid(), t.fluidLevel(),
            rules.fullSolid() || support.fullTop(), support.kelp(), support.magma());
    }

    /** Actual sources certify a vertical full-water column; a conservative flow envelope alone never does. */
    public static boolean ready(BlockRules target, Pos pos, Function<Pos, BlockRules> world) {
        Traits traits = target.traits();
        if (traits.aquatic().bubbleFeed() != BubbleFeed.NONE && !bubbleReady(traits.aquatic().bubbleFeed(), pos, world)) return false;
        if (traits.waterNeed() == WaterNeed.NONE && traits.aquatic().soil() == Soil.NONE) return true;
        Cell here = cell(world.apply(pos));
        if (traits.waterNeed() == WaterNeed.FULL_CELL && !fullWater(here)) {
            Pos cursor = pos;
            BlockRules current = world.apply(cursor);
            // Bounded proof of direct falling feed. Horizontal envelopes are not depth proofs.
            for (int y = 0; y < 256; y++) {
                Pos above = cursor.offset(Face.UP);
                BlockRules upper = world.apply(above);
                Cell wet = cell(upper);
                if (wet.fluid() != Fluid.WATER || FluidFlow.sidesCover(current.fluidShape(), Face.UP, upper.fluidShape(), Face.DOWN)) break;
                if (wet.fluidLevel() == 0 || wet.fluidLevel() >= 8) {
                    here = new Cell(Fluid.WATER, 8, here.fullUpSupport(), here.kelp(), here.magma());
                    break;
                }
                cursor = above;
                current = upper;
            }
        }
        return ready(traits.waterNeed(), traits.aquatic().soil(), here, cell(world.apply(pos.offset(Face.DOWN))),
            side -> cell(world.apply(pos.offset(side))));
    }

    private static boolean fullWater(Cell cell) {
        return cell.fluid() == Fluid.WATER && (cell.fluidLevel() == 0 || cell.fluidLevel() >= 8 && cell.fluidLevel() <= 15);
    }

    private static boolean bubbleReady(BubbleFeed wanted, Pos pos, Function<Pos, BlockRules> world) {
        // Yarn BubbleColumnBlock.getBubbleState/update: only still water or a
        // matching bubble column carries the feed; a kelp/waterlogged block does not.
        Pos below = pos.offset(Face.DOWN);
        for (int depth = 0; depth < 256; depth++, below = below.offset(Face.DOWN)) {
            BlockRules rule = world.apply(below);
            Traits traits = rule.traits();
            var support = traits.aquatic();
            if (support.soulSand()) return wanted == BubbleFeed.UP;
            if (support.magma()) return wanted == BubbleFeed.DOWN;
            if (traits.fluid() != Fluid.WATER || traits.fluidLevel() != 0 || traits.waterlogged()
                || support.soil() != Soil.NONE || rule.clickable() || !rule.fluidShape().equals(Outline.EMPTY)) return false;
            if (support.bubbleFeed() != BubbleFeed.NONE && support.bubbleFeed() != wanted) return false;
        }
        return false;
    }

    /**
     * KelpBlock/SeagrassBlock require full water; SeaPickleBlock requires the still water fluid;
     * CoralBlockBlock only needs adjacent water. AbstractPlantPartBlock accepts kelp or a full
     * upward support square, and KelpBlock/SeagrassBlock exclude magma even though its top is solid.
     */
    public static boolean ready(WaterNeed water, Soil soil, Cell here, Cell below, Function<Face, Cell> neighbors) {
        boolean wet = switch (water) {
            case NONE -> true;
            case SOURCE -> here.fluid() == Fluid.WATER && here.fluidLevel() == 0;
            // Yarn FluidBlock.getFluidState clamps every block level >= 8 to
            // getFlowing(8, true), the full falling state that aquatic placement accepts.
            case FULL_CELL -> here.fluid() == Fluid.WATER && (here.fluidLevel() == 0 || here.fluidLevel() >= 8 && here.fluidLevel() <= 15);
            case TOUCHING -> {
                boolean found = false;
                for (Face face : Face.ALL) if (neighbors.apply(face).fluid() == Fluid.WATER) {
                    found = true;
                    break;
                }
                yield found;
            }
        };
        if (!wet) return false;
        return switch (soil) {
            case NONE -> true;
            case FULL_TOP -> below.fullUpSupport() && !below.magma();
            case KELP -> !below.magma() && (below.kelp() || below.fullUpSupport());
        };
    }
}
