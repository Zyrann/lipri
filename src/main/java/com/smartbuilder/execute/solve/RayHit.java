package com.smartbuilder.execute.solve;

import com.smartbuilder.planner.Face;

/** Where a ray hit: the block's cell, the face of that block it entered through, and the exact point. */
public record RayHit(int x, int y, int z, Face face, double hx, double hy, double hz) {
    public boolean is(int cx, int cy, int cz) {
        return x == cx && y == cy && z == cz;
    }
}
