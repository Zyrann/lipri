package com.smartbuilder.planner;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

/** Proves an observed flow is connected upstream to a real source; never invents a source or places a flowing cell. */
public final class FluidFeed {
    private FluidFeed() { }

    public record Cell(Fluid kind, int level, boolean source, Outline collision) {
        public static final Cell DRY = new Cell(Fluid.NONE, 0, false, Outline.EMPTY);
    }

    @FunctionalInterface
    public interface Cells { Cell at(Pos pos); }

    private static final Face[] UPSTREAM = {Face.UP, Face.NORTH, Face.SOUTH, Face.WEST, Face.EAST};
    private static final int MAX_CELLS = 4096;

    public static boolean fed(Cells cells, Pos origin, Fluid kind) {
        if (kind == Fluid.NONE) return false;
        ArrayDeque<Pos> todo = new ArrayDeque<>();
        Set<Pos> seen = new HashSet<>();
        todo.add(origin);
        seen.add(origin);
        while (!todo.isEmpty()) {
            Pos at = todo.removeFirst();
            Cell current = cells.at(at);
            if (current.kind() != kind) continue;
            if (current.source()) return true;
            // Yarn 1.21.1 FlowableFluid.getUpdatedState: flow is fed from above,
            // or from stronger horizontal neighbors. receivesFlow tests the two
            // COLLISION shapes, separately from the crosshair outline shapes.
            for (Face side : UPSTREAM) {
                Pos next = at.offset(side);
                if (seen.contains(next)) continue;
                Cell from = cells.at(next);
                if (from.kind() != kind || side != Face.UP && from.level() <= current.level()) continue;
                if (FluidFlow.sidesCover(current.collision(), side, from.collision(), side.opposite())) continue;
                if (seen.size() >= MAX_CELLS) return false;
                seen.add(next);
                todo.addLast(next);
            }
        }
        return false;
    }
}
