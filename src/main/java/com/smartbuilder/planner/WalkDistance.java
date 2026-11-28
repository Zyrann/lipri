package com.smartbuilder.planner;

import java.util.PriorityQueue;

/** Nearby travel costs on the actual movement graph, shared across one stand search. */
final class WalkDistance {
    // Locality is a preference, not another unbounded world-wide planner search.
    private static final double LIMIT = 24;
    private final Grid g;
    private final Walk walk;
    private final double[] distance;
    private final int[] seen, settled;
    private final int[] neighbors;
    private final PriorityQueue<Entry> open = new PriorityQueue<>();
    private record Entry(int cell, double cost) implements Comparable<Entry> {
        public int compareTo(Entry other) {
            int order = Double.compare(cost, other.cost);
            return order != 0 ? order : Integer.compare(cell, other.cell);
        }
    }
    private long revision = -1;
    private int origin = -1, stamp;
    private boolean descend, lowPassages;

    WalkDistance(Grid g, Walk walk) {
        this.g = g;
        this.walk = walk;
        distance = new double[g.size];
        seen = new int[g.size];
        settled = new int[g.size];
        neighbors = new int[walk.maxEdges];
    }

    double from(int start, int goal) {
        if (start == goal) return 0;
        double direct = Math.hypot(g.x(start) - g.x(goal), g.z(start) - g.z(goal));
        if (direct > LIMIT || !walk.valid(start)) return direct;
        if (origin != start || revision != g.revision() || descend != walk.descend || lowPassages != walk.lowPassages()) {
            origin = start;
            revision = g.revision();
            descend = walk.descend;
            lowPassages = walk.lowPassages();
            stamp++;
            open.clear();
            seen[start] = stamp;
            distance[start] = 0;
            open.add(new Entry(start, 0));
        }
        while (settled[goal] != stamp && !open.isEmpty()) {
            Entry entry = open.remove();
            int u = entry.cell();
            if (settled[u] == stamp || entry.cost() != distance[u]) continue;
            settled[u] = stamp;
            int count = walk.neighbors(u, neighbors);
            for (int i = 0; i < count; i++) {
                int v = neighbors[i];
                double dy = walk.feet(v) - walk.feet(u);
                double step = dy > PlayerModel.STEP + 1e-6 ? 4
                    : dy < -PlayerModel.STEP - 1e-6 ? 2 + 1.5 * -dy
                    : 1 + (Math.abs(dy) > 1e-6 ? .2 : 0);
                double cost = entry.cost() + step;
                if (cost > LIMIT || seen[v] == stamp && distance[v] <= cost) continue;
                seen[v] = stamp;
                distance[v] = cost;
                open.add(new Entry(v, cost));
            }
        }
        return settled[goal] == stamp ? distance[goal] : LIMIT + direct;
    }
}
