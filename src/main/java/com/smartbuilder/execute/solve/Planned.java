package com.smartbuilder.execute.solve;

import com.smartbuilder.planner.Face;

/**
 * The click the PLAN chose for a step: the neighbour block, its face and the hit point. The re-solver tries this exact point as one
 * more candidate. WHY: the plan's hit points (0.25 / 0.75 of a face, 0.1 / 0.9 near the edges) lie on a grid the solver's own grid
 * must contain, but a plan click may also be one that only works at a precise point (Stage 4 brewer test: a torch whose only clean
 * ray passed 0.04 blocks beside the observer next to it); trying the plan's own point makes "the plan found it, the solver cannot
 * repeat it" impossible for a plain full-block face.
 */
public record Planned(int cx, int cy, int cz, Face side, double hx, double hy, double hz) {
    public boolean matches(int x, int y, int z, Face face) {
        return cx == x && cy == y && cz == z && side == face;
    }
}
