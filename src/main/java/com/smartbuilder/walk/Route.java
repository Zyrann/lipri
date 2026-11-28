package com.smartbuilder.walk;

import java.util.List;
import java.util.Locale;

/**
 * A walk: the nodes from where the player stands to the goal cell. The last node carries the exact goal point. All moves between
 * neighbouring nodes were produced by the planner's own movement graph ({@code planner.Walk}), so anything the planner planned is
 * something the walker can walk.
 *
 * @param nodes  at least 1 (the start); node 0 is where the player is now
 * @param length walking distance in blocks (straight lines between nodes, height changes counted like the planner's metrics)
 */
public record Route(List<Node> nodes, double length) {
    public Route {
        nodes = List.copyOf(nodes);
    }

    public Node get(int i) {
        return nodes.get(i);
    }

    public int size() {
        return nodes.size();
    }

    public Node last() {
        return nodes.get(nodes.size() - 1);
    }

    public int count(Move m) {
        int n = 0;
        for (Node node : nodes) if (node.move() == m) n++;
        return n;
    }

    public String summary() {
        return String.format(Locale.ROOT, "%d nodes, %.1f blocks, %d jump(s), %d drop(s)", nodes.size(), length, count(Move.JUMP), count(Move.DROP));
    }
}
