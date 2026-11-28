package com.smartbuilder.walk;

import java.util.Locale;

/**
 * One stand on a route: the floor cell (block under the feet), the exact point the player aims at (the cell centre, or the planned
 * point for the last node) and how he gets onto it.
 *
 * @param cx, cy, cz  the FLOOR cell (the block under the feet)
 * @param x, z        the point to aim at (cell centre; the planned exact point for the goal)
 * @param feetY       feet height standing there
 * @param move        how he arrives here from the previous node
 * @param edge        the cell has an open side next to it (a drop of more than a step): careful there
 */
public record Node(int cx, int cy, int cz, double x, double z, double feetY, Move move, boolean edge, boolean crouch) {
    public Node(int cx, int cy, int cz, double x, double z, double feetY, Move move, boolean edge) {
        this(cx, cy, cz, x, z, feetY, move, edge, false);
    }
    public Node withPoint(double nx, double nz) {
        return new Node(cx, cy, cz, nx, nz, feetY, move, edge, crouch);
    }

    public Node withMove(Move m) {
        return new Node(cx, cy, cz, x, z, feetY, m, edge, crouch);
    }

    public boolean overhang() {
        return x < cx || x > cx + 1 || z < cz || z > cz + 1;
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "%s@%d,%d,%d(%.2f,%.2f)%s", move, cx, cy, cz, x, z, edge ? "!" : "");
    }
}
