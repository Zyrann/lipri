package com.smartbuilder.planner;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.function.IntPredicate;

/** Prefer a short extension of an existing dry return route over another full
 * flight from the ground. This searches geometry only; construction still
 * solves every real placement and removal, then certifies both directions. */
final class RefillStairSearch {
    private RefillStairSearch() { }
    private record Node(int cell, double cost, double estimate) { }

    static int[] find(Grid grid, int landing, BitSet goals, IntPredicate usable, int maxNodes) {
        if (goals.isEmpty()) return new int[0];
        int highest = grid.minY;
        for (int c = goals.nextSetBit(0); c >= 0; c = goals.nextSetBit(c + 1)) highest = Math.max(highest, grid.y(c));
        double[] best = new double[grid.size];
        Arrays.fill(best, Double.POSITIVE_INFINITY);
        int[] parent = new int[grid.size];
        Arrays.fill(parent, -1);
        var open = new PriorityQueue<Node>(Comparator.comparingDouble(Node::estimate).thenComparingInt(Node::cell));
        best[landing] = 0;
        open.add(new Node(landing, 0, Math.max(0, grid.y(landing) - highest) * 0.1));
        int expanded = 0;
        while (!open.isEmpty() && expanded++ < maxNodes) {
            Node node = open.poll();
            int cell = node.cell();
            if (node.cost() > best[cell]) continue;
            if (goals.get(cell)) {
                int count = 1;
                for (int c = cell; c != landing; c = parent[c]) count++;
                int[] route = new int[count];
                int c = cell;
                for (int i = 0; i < count; i++) { route[i] = c; c = parent[c]; }
                return route;
            }
            for (Face side : Face.HORIZONTAL) for (int dy = -1; dy <= 1; dy++) {
                int x = grid.x(cell) + side.dx, y = grid.y(cell) + dy, z = grid.z(cell) + side.dz;
                if (!grid.in(x, y, z)) continue;
                int next = grid.idx(x, y, z);
                if (!usable.test(next)) continue;
                double cost = node.cost() + (grid.rulesOf(next).fullSolid() ? 0.1 : 1) + Math.abs(dy) * 0.1;
                if (cost >= best[next] || cost > 96) continue;
                best[next] = cost;
                parent[next] = cell;
                open.add(new Node(next, cost, cost + Math.max(0, y - highest) * 0.1));
            }
        }
        return new int[0];
    }
}
