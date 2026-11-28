package com.smartbuilder.planner;

/** Integer cell position. */
public record Pos(int x, int y, int z) {
    public Pos offset(Face f) {
        return new Pos(x + f.dx, y + f.dy, z + f.dz);
    }

    public Pos offset(int dx, int dy, int dz) {
        return new Pos(x + dx, y + dy, z + dz);
    }

    @Override
    public String toString() {
        return x + "," + y + "," + z;
    }
}
