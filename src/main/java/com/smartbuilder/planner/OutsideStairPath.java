package com.smartbuilder.planner;

import java.util.ArrayList;
import java.util.List;

/** A staircase can turn around the outside of a tall build instead of needing
 * an equally long strip of terrain in one direction. Geometry only; callers
 * still certify every block, jump, return route and placement. */
final class OutsideStairPath {
    private OutsideStairPath() { }

    static List<Pos> departing(Pos top, int minX, int minZ, int maxX, int maxZ,
                               Face outward, boolean clockwise, int height) {
        List<Pos> out = new ArrayList<>();
        Pos at = top;
        out.add(at);
        while (at.x() > minX && at.x() < maxX && at.z() > minZ && at.z() < maxZ && out.size() <= height) {
            at = new Pos(at.x() + outward.dx, at.y() - 1, at.z() + outward.dz);
            out.add(at);
        }
        if (out.size() > height) return out;
        List<Pos> ring = descending(at, minX, minZ, maxX, maxZ, clockwise, height - out.size() + 1);
        if (ring.isEmpty()) return List.of();
        out.addAll(ring.subList(1, ring.size()));
        return out;
    }

    static List<Pos> descending(Pos top, int minX, int minZ, int maxX, int maxZ,
                                boolean clockwise, int height) {
        if (top.x() < minX || top.x() > maxX || top.z() < minZ || top.z() > maxZ
            || top.x() != minX && top.x() != maxX && top.z() != minZ && top.z() != maxZ)
            return List.of();
        List<Pos> out = new ArrayList<>();
        out.add(top);
        int x = top.x(), z = top.z();
        for (int i = 1; i <= height; i++) {
            if (clockwise) {
                if (z == minZ && x < maxX) x++;
                else if (x == maxX && z < maxZ) z++;
                else if (z == maxZ && x > minX) x--;
                else z--;
            } else {
                if (z == minZ && x > minX) x--;
                else if (x == minX && z < maxZ) z++;
                else if (z == maxZ && x < maxX) x++;
                else z--;
            }
            out.add(new Pos(x, top.y() - i, z));
        }
        return out;
    }
}
