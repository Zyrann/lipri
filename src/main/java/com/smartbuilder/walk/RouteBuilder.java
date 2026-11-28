package com.smartbuilder.walk;

import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.Grid;
import com.smartbuilder.planner.PlayerModel;
import com.smartbuilder.planner.Walk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.IntPredicate;

/**
 * Turns the planner's movement graph into a {@link Route}: the cheapest walk from one stand to another over the SAME graph
 * ({@code planner.Walk}: walking, steps of up to 0.6, jumps of one block, drops of at most the planner's limit, hazard blocks are not
 * standable and not passable), so every stand the planner plans is a stand the walker can reach.
 *
 * <p>Cost: a plain step 1, a step of a slab / stair +0.2, a jump 4, a drop 2 + 1.5 per block dropped (a way that avoids jumps and
 * drops wins unless it is much longer), a cell on an edge +0.3, a cell next to something that hurts (cactus, fire, ...) +8. Then the
 * cells on flat ground are pulled tight: where a straight line between two nodes stays on flat, safe, hitbox-wide ground, the nodes
 * in between are dropped, so an open field is crossed diagonally like a person would.
 */
public final class RouteBuilder {
    private RouteBuilder() {
    }

    private static final double STEP_COST = 1.0, SLAB_COST = 0.2, JUMP_COST = 4.0, DROP_BASE = 2.0, DROP_PER_BLOCK = 1.5;
    private static final double EDGE_COST = 0.3, AVOID_COST = 8.0;
    /** Half the width of the square that must be safe ground around the line of a shortcut (hitbox 0.3 plus margin). */
    private static final double CUT_HALF_WIDTH = 0.45;
    private static final double SAMPLE = 0.2;

    /**
     * @param avoid cells (grid indexes of floor cells) that are legal but should be avoided: next to a cactus, fire, lava, a berry
     *              bush; may be null
     * @return the route, or null if there is no walk from {@code start} to {@code goal}
     */
    public static Route build(Grid g, Walk walk, int start, int goal, double goalX, double goalZ, IntPredicate avoid) {
        if (start < 0 || goal < 0 || !walk.valid(start) || !walk.valid(goal)) return null;
        walk.setDescend(false);
        int[] cells = shortest(g, walk, start, c -> c == goal, avoid);
        if (cells == null) return null;
        return finish(g, walk, cells, avoid, goalX, goalZ);
    }

    /**
     * The cheapest walk to ANY cell that satisfies {@code isGoal} (for example "a stand within 6 blocks of the build"): the route ends
     * on the middle of that cell. Null if no such cell can be walked to.
     */
    public static Route buildToAny(Grid g, Walk walk, int start, IntPredicate isGoal, IntPredicate avoid) {
        if (start < 0 || !walk.valid(start)) return null;
        walk.setDescend(false);
        int[] cells = shortest(g, walk, start, c -> walk.valid(c) && isGoal.test(c), avoid);
        if (cells == null) return null;
        int last = cells[cells.length - 1];
        return finish(g, walk, cells, avoid, g.x(last) + 0.5, g.z(last) + 0.5);
    }

    private static Route finish(Grid g, Walk walk, int[] cells, IntPredicate avoid, double goalX, double goalZ) {
        List<Node> nodes = nodesOf(g, walk, cells);
        nodes = pull(g, walk, nodes, avoid);
        // the goal node carries the exact point the plan wants
        Node lastNode = nodes.get(nodes.size() - 1);
        Node point = lastNode.withPoint(goalX, goalZ);
        if (point.overhang()) {
            // Enter the supporting cell first, then crouch over its lip.
            // A diagonal shortcut straight to the eye position can cross air.
            nodes.add(new Node(point.cx(), point.cy(), point.cz(), goalX, goalZ, point.feetY(), Move.WALK, true, true));
        } else nodes.set(nodes.size() - 1, point);
        return new Route(nodes, length(nodes));
    }

    // ------------------------------------------------------------------ shortest path (Dijkstra over the walk graph)

    private static int[] shortest(Grid g, Walk walk, int start, IntPredicate isGoal, IntPredicate avoid) {
        if (isGoal.test(start)) return new int[]{start};
        int n = g.size;
        double[] dist = new double[n];
        Arrays.fill(dist, Double.MAX_VALUE);
        int[] parent = new int[n];
        Arrays.fill(parent, -1);
        // (cost in 1/64 blocks) << 32 | cell
        PriorityQueue<Long> open = new PriorityQueue<>();
        dist[start] = 0;
        int goalCell = -1;
        open.add((long) start);
        int[] nb = new int[walk.maxEdges];
        while (!open.isEmpty()) {
            long top = open.poll();
            int u = (int) (top & 0xFFFFFFFFL);
            // The queue key holds the cost ROUNDED to 1/64, so it can be a hair above the exact cost kept in dist[]: a step onto a slab or a mud block
            // costs 1.2, the key says 1.203, and comparing the two exactly threw the node away as "stale" before it was ever expanded - the walker
            // found no way to a stand one 0.125-high step away (runSelftest's "restarted while standing", found in Stage 6). Stale means an entry with
            // a HIGHER key than the best one known, compared in the queue's own units; the cost itself is the exact one.
            if ((top >>> 32) > Math.round(dist[u] * 64.0)) continue;
            double du = dist[u];
            if (isGoal.test(u)) {
                goalCell = u;
                break;
            }
            int k = walk.neighbors(u, nb);
            for (int i = 0; i < k; i++) {
                int v = nb[i];
                double c = du + moveCost(g, walk, u, v, avoid);
                if (c < dist[v] - 1e-9) {
                    dist[v] = c;
                    parent[v] = u;
                    open.add(((long) Math.round(c * 64.0) << 32) | v);
                }
            }
        }
        if (goalCell < 0) return null;
        int len = 0;
        for (int c = goalCell; c >= 0; c = parent[c]) len++;
        int[] out = new int[len];
        for (int c = goalCell, i = len - 1; c >= 0; c = parent[c], i--) out[i] = c;
        return out;
    }

    private static double moveCost(Grid g, Walk walk, int u, int v, IntPredicate avoid) {
        double dy = walk.feet(v) - walk.feet(u);
        double c;
        if (dy > PlayerModel.STEP + 1e-6) c = JUMP_COST;
        else if (dy < -PlayerModel.STEP - 1e-6) c = DROP_BASE + DROP_PER_BLOCK * -dy;
        else c = STEP_COST + (Math.abs(dy) > 1e-6 ? SLAB_COST : 0);
        if (isEdge(g, walk, v)) c += EDGE_COST;
        if (avoid != null && avoid.test(v)) c += AVOID_COST;
        return c;
    }

    // ------------------------------------------------------------------ nodes

    private static List<Node> nodesOf(Grid g, Walk walk, int[] cells) {
        List<Node> out = new ArrayList<>();
        double prevFeet = 0;
        for (int i = 0; i < cells.length; i++) {
            int c = cells[i];
            double feet = walk.feet(c);
            Move m;
            if (i == 0) m = Move.START;
            else if (feet - prevFeet > PlayerModel.STEP + 1e-6) m = Move.JUMP;
            else if (feet - prevFeet < -PlayerModel.STEP - 1e-6) m = Move.DROP;
            else m = Move.WALK;
            out.add(new Node(g.x(c), g.y(c), g.z(c), g.x(c) + 0.5, g.z(c) + 0.5, feet, m, isEdge(g, walk, c),
                walk.requiresSneak(c) || i > 0 && walk.sneakBetween(cells[i - 1], c)));
            prevFeet = feet;
        }
        return out;
    }

    /**
     * Has the cell a side that is open to a fall (the neighbouring column has nothing to stand on at about this height and its feet
     * cell is free)? A wall next to the cell is no edge.
     */
    static boolean isEdge(Grid g, Walk walk, int c) {
        int cx = g.x(c), cy = g.y(c), cz = g.z(c);
        for (int d = 0; d < 4; d++) {
            Face f = Face.HORIZONTAL[d];
            int nx = cx + f.dx, nz = cz + f.dz;
            if (!g.in(nx, cy, nz)) return true;
            boolean supported = false;
            for (int dy = 1; dy >= -1; dy--) {
                if (!g.in(nx, cy + dy, nz)) continue;
                int nc = g.idx(nx, cy + dy, nz);
                if (walk.valid(nc) && Math.abs(walk.feet(nc) - walk.feet(c)) <= PlayerModel.STEP + 1e-6) supported = true;
            }
            if (supported) continue;
            // no stand there: a wall (feet cell blocked) is safe, an open air cell over a void is an edge
            if (g.in(nx, cy + 1, nz) && g.isPassable(g.idx(nx, cy + 1, nz)) && g.standTop(g.idx(nx, cy, nz)) < 0.5) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ pulling the path tight

    private static List<Node> pull(Grid g, Walk walk, List<Node> in, IntPredicate avoid) {
        List<Node> out = new ArrayList<>();
        int i = 0;
        out.add(in.get(0));
        while (i < in.size() - 1) {
            int best = i + 1;
            // the furthest node reachable in a straight line over flat, safe ground (only nodes that are plain walking moves)
            for (int j = i + 2; j < in.size(); j++) {
                if (in.get(i).crouch() || in.get(j - 1).crouch() || in.get(j).crouch()) break;
                if (in.get(j).move() != Move.WALK) break;
                if (Math.abs(in.get(j).feetY() - in.get(i).feetY()) > 1e-6) break;
                if (safeLine(g, walk, in.get(i), in.get(j), avoid)) best = j;
                else if (j > best + 3) break; // a few cells of look-ahead past a blocked line: a wall in the way can be walked around
            }
            out.add(in.get(best));
            i = best;
        }
        return out;
    }

    /** Is the straight walk between two nodes entirely on flat valid ground of the same height, a hitbox wide with a margin? */
    private static boolean safeLine(Grid g, Walk walk, Node a, Node b, IntPredicate avoid) {
        double dx = b.x() - a.x(), dz = b.z() - a.z();
        double len = Math.hypot(dx, dz);
        int steps = Math.max(1, (int) Math.ceil(len / SAMPLE));
        for (int s = 0; s <= steps; s++) {
            double t = (double) s / steps;
            double x = a.x() + dx * t, z = a.z() + dz * t;
            int x0 = (int) Math.floor(x - CUT_HALF_WIDTH), x1 = (int) Math.floor(x + CUT_HALF_WIDTH);
            int z0 = (int) Math.floor(z - CUT_HALF_WIDTH), z1 = (int) Math.floor(z + CUT_HALF_WIDTH);
            for (int cx = x0; cx <= x1; cx++) {
                for (int cz = z0; cz <= z1; cz++) {
                    if (!g.in(cx, a.cy(), cz)) return false;
                    int c = g.idx(cx, a.cy(), cz);
                    if (!walk.valid(c) || walk.requiresSneak(c) || Math.abs(walk.feet(c) - a.feetY()) > 1e-6) return false;
                    if (avoid != null && avoid.test(c)) return false;
                    // a shortcut never brushes an edge: the cells around it need ground too (checked by the edge flag)
                    if (isEdge(g, walk, c) && !(cx == a.cx() && cz == a.cz()) && !(cx == b.cx() && cz == b.cz())) return false;
                }
            }
        }
        return true;
    }

    private static double length(List<Node> nodes) {
        double d = 0;
        for (int i = 1; i < nodes.size(); i++) {
            Node p = nodes.get(i - 1), n = nodes.get(i);
            d += Math.hypot(n.x() - p.x(), n.z() - p.z()) + Math.abs(n.feetY() - p.feetY());
        }
        return d;
    }
}
