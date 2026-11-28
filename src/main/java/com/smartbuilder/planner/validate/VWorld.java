package com.smartbuilder.planner.validate;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.WorldView;

/**
 * The validator's OWN world storage (a separate implementation from the planner's Grid, on purpose: the planner must not
 * grade itself). Cells outside the box read as air, so the validator is more permissive than the planner about space
 * the planner never used.
 */
final class VWorld {
    final int minX, minY, minZ, sx, sy, sz;
    private final BlockRules[] rules;
    private final int[] states;
    private final boolean[] temp;
    final java.util.Set<com.smartbuilder.planner.Pos> lava = new java.util.HashSet<>();

    VWorld(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, WorldView terrain) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.sx = maxX - minX + 1;
        this.sy = maxY - minY + 1;
        this.sz = maxZ - minZ + 1;
        rules = new BlockRules[sx * sy * sz];
        states = new int[sx * sy * sz];
        temp = new boolean[sx * sy * sz];
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    int i = index(x, y, z);
                    BlockRules r = terrain.rulesAt(x, y, z);
                    rules[i] = r;
                    if (r.traits().fluid() == com.smartbuilder.planner.Fluid.LAVA) lava.add(new com.smartbuilder.planner.Pos(x, y, z));
                    states[i] = terrain.stateAt(x, y, z);
                }
            }
        }
    }

    boolean inside(int x, int y, int z) {
        return x >= minX && x < minX + sx && y >= minY && y < minY + sy && z >= minZ && z < minZ + sz;
    }

    private int index(int x, int y, int z) {
        return (x - minX) + sx * ((z - minZ) + sz * (y - minY));
    }

    BlockRules rules(int x, int y, int z) {
        return inside(x, y, z) ? rules[index(x, y, z)] : BlockRules.AIR;
    }

    int state(int x, int y, int z) {
        return inside(x, y, z) ? states[index(x, y, z)] : 0;
    }

    boolean isTemp(int x, int y, int z) {
        return inside(x, y, z) && temp[index(x, y, z)];
    }

    boolean isEmpty(int x, int y, int z) {
        return state(x, y, z) == -3 || state(x, y, z) == 0 && rules(x, y, z).equals(BlockRules.AIR);
    }

    void set(int x, int y, int z, int state, BlockRules r, boolean isTemp) {
        int i = index(x, y, z);
        states[i] = state;
        rules[i] = r;
        temp[i] = isTemp;
        var at = new com.smartbuilder.planner.Pos(x, y, z);
        if (r.traits().fluid() == com.smartbuilder.planner.Fluid.LAVA) lava.add(at); else lava.remove(at);
    }

    void clear(int x, int y, int z) {
        set(x, y, z, 0, BlockRules.AIR, false);
    }

    java.util.List<com.smartbuilder.planner.Pos> tempPositions(int limit) {
        var out = new java.util.ArrayList<com.smartbuilder.planner.Pos>();
        for (int i = 0; i < temp.length && out.size() < limit; i++) {
            if (temp[i]) out.add(new com.smartbuilder.planner.Pos(minX + i % sx,
                minY + i / (sx * sz), minZ + i / sx % sz));
        }
        return out;
    }
}
