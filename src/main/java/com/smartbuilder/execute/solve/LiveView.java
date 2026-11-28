package com.smartbuilder.execute.solve;

import com.smartbuilder.planner.Face;

/**
 * What the click re-solver needs to know about the LIVE world. The game-side implementation ({@code LiveWorldView}) asks Minecraft
 * itself: its block states and outline shapes, its own raycast, and its own placement code. Tests use a small fake world.
 * (Zero Minecraft imports here, so the solver can be tested without the game.)
 */
public interface LiveView {

    /** Can the block at this cell be clicked to place something against it (not air, not replaceable like grass or water)? */
    boolean clickable(int x, int y, int z);

    /**
     * The outline box of the block at this cell in absolute coordinates {minX, minY, minZ, maxX, maxY, maxZ} (a full block is the
     * cell, a bottom slab the lower half), or null for an empty cell. Aim points are chosen on it.
     */
    double[] box(int x, int y, int z);

    /**
     * The separate boxes the outline is made of, each as {minX, minY, minZ, maxX, maxY, maxZ} in absolute coordinates (a brewing stand:
     * a flat base and a thin rod; a hopper: rim, funnel and spout). Aim points are chosen on the faces of EACH box, because the
     * bounding box of such a block has faces the ray goes straight through. Empty for an empty cell. Default: the one box of {@link #box}.
     */
    default double[][] boxes(int x, int y, int z) {
        double[] b = box(x, y, z);
        return b == null ? new double[0][] : new double[][]{b};
    }

    /**
     * The first block the straight line from the eye towards the point hits, looking no further than {@code maxDistance} from the
     * eye (Minecraft's own raycast with the real block shapes), or null if it hits nothing.
     */
    RayHit raycast(double ex, double ey, double ez, double px, double py, double pz, double maxDistance);

    /**
     * Would clicking face {@code side} of block (cx,cy,cz) at the hit point, with this look and sneaking or not, put exactly the wanted
     * block state into target cell (tx,ty,tz)? Answered by the game's own placement code (the wanted state is the caller's business).
     */
    boolean placesWanted(int tx, int ty, int tz, int cx, int cy, int cz, Face side, double hx, double hy, double hz,
                         float yaw, float pitch, boolean sneak);
}
