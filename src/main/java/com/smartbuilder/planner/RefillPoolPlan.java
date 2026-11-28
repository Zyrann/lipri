package com.smartbuilder.planner;

import java.util.ArrayList;
import java.util.List;

/** Owned 2x2 infinite-water pool: diagonal seeds, cardinal walls, and plug-first cleanup. */
public record RefillPoolPlan(List<Pos> floor, List<Pos> walls, List<Pos> water, List<Pos> seeds) {
    public RefillPoolPlan {
        floor = List.copyOf(floor);
        walls = List.copyOf(walls);
        water = List.copyOf(water);
        seeds = List.copyOf(seeds);
    }

    /** Origin is the lower corner of the four WATER cells; its floor is one block below. */
    public static RefillPoolPlan at(Pos origin) {
        List<Pos> floor = new ArrayList<>(), walls = new ArrayList<>(), water = new ArrayList<>();
        for (int z = 0; z < 2; z++) for (int x = 0; x < 2; x++) {
            water.add(origin.offset(x, 0, z));
            floor.add(origin.offset(x, -1, z));
        }
        for (int i = 0; i < 2; i++) {
            walls.add(origin.offset(-1, 0, i));
            walls.add(origin.offset(2, 0, i));
            walls.add(origin.offset(i, 0, -1));
            walls.add(origin.offset(i, 0, 2));
        }
        return new RefillPoolPlan(floor, walls, water, List.of(origin, origin.offset(1, 0, 1)));
    }

    /** Every owned solid cell to remove AFTER all four water cells have been plugged. */
    public List<Pos> cleanupOrder() {
        List<Pos> result = new ArrayList<>(water);
        result.addAll(walls);
        result.addAll(floor);
        return List.copyOf(result);
    }

    /** Refuse a pool whose water, walls or floor overlap the protected schematic box. */
    public boolean outside(Pos min, Pos max) {
        for (Pos pos : cleanupOrder()) if (pos.x() >= min.x() && pos.x() <= max.x()
            && pos.y() >= min.y() && pos.y() <= max.y() && pos.z() >= min.z() && pos.z() <= max.z()) return false;
        return true;
    }
}
