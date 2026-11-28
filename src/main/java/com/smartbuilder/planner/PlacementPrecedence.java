package com.smartbuilder.planner;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reserve a certified opening around a face-restricted target before the build closes it. */
final class PlacementPrecedence {
    private final Planner planner;
    private final Grid grid;
    private final Map<Integer, List<Integer>> needs = new HashMap<>();
    private final Map<Integer, List<Integer>> releases = new HashMap<>();
    private Reach reach;
    private Placer placer;

    PlacementPrecedence(Planner planner) {
        this.planner = planner;
        this.grid = planner.g;
    }

    void findOpenings() {
        // On a fresh build, the normal reachability witnesses can choose an
        // approach before any permanent part of the build fixes its geometry.
        // Reserving a recovery corridor there can displace that better route.
        if (planner.in.keep().isEmpty() && planner.in.temps().isEmpty()) return;
        var candidates = planner.in.targets().stream().map(t -> grid.idx(t.pos()))
            .filter(this::surroundedRestrictedTarget).toList();
        if (candidates.isEmpty()) return;
        reach = new Reach(planner.walk, grid.size);
        placer = new Placer(grid, planner.walk, reach, planner.cfg.effectiveReach());
        int home = planner.anchor();
        int mark = grid.mark();
        var owned = List.copyOf(grid.tempSet);
        try {
            for (int temp : owned) grid.clear(temp);
            for (Target target : planner.in.targets()) {
                int cell = grid.idx(target.pos());
                if (planner.remaining[cell]) grid.set(cell, target.stateId(), target.rules());
            }
            for (int cell : candidates) {
                Target target = planner.targetAt[cell];
                grid.clear(cell);
                if (!canPlace(cell, home, -1)) {
                    var blockers = opening(cell, home);
                    reserve(cell, blockers);
                }
                grid.set(cell, target.stateId(), target.rules());
            }
        } finally {
            grid.rollback(mark);
            grid.tempSet.clear();
            grid.tempSet.addAll(owned);
            reach = null;
            placer = null;
        }
    }

    private void reserve(int target, List<Integer> blockers) {
        if (blockers.isEmpty()) return;
        for (int blocker : blockers) {
            if (precedes(blocker, target, new HashSet<>())) {
                planner.log.add("ACCESS ORDER: cycle at " + grid.pos(target)
                    + "; trying the checked helper fallbacks");
                return;
            }
        }
        for (int blocker : blockers) {
            needs.computeIfAbsent(blocker, key -> new ArrayList<>()).add(target);
            releases.computeIfAbsent(target, key -> new ArrayList<>()).add(blocker);
        }
        planner.log.add("ACCESS ORDER: " + grid.pos(target)
            + " must precede " + blockers.stream().map(grid::pos).toList());
    }

    private boolean precedes(int from, int target, Set<Integer> visited) {
        if (from == target) return true;
        if (!visited.add(from)) return false;
        var next = releases.get(from);
        if (next == null) return false;
        for (int cell : next) if (precedes(cell, target, visited)) return true;
        return false;
    }

    private boolean surroundedRestrictedTarget(int cell) {
        if (!planner.remaining[cell]) return false;
        BlockRules rules = planner.targetAt[cell].rules();
        if (!rules.allowedClickFaces().contains(Face.DOWN) || !rules.allowedClickFaces().contains(Face.UP)
            || rules.allowedClickFaces().size() != 2 || rules.attachTo() != null || rules.needsSupport()
            || rules.traits().waterlogged() || rules.isFluid()) return false;
        int above = grid.neighbor(cell, Face.UP);
        if (above < 0) return false;
        BlockRules cap = planner.remaining[above] ? planner.planned[above] : grid.rulesOf(above);
        if (cap.redstone().kind() != Redstone.Kind.HOPPER) return false;
        for (Face side : Face.HORIZONTAL) {
            int neighbor = grid.neighbor(cell, side);
            if (neighbor < 0) return false;
            BlockRules other = planner.remaining[neighbor] ? planner.planned[neighbor] : grid.rulesOf(neighbor);
            if (other.passable()) return false;
        }
        return true;
    }

    /** Keep the click neighbour, reopen nearby obstruction cells, then restore
     * every cell whose presence still leaves a legal approach for this face. */
    private List<Integer> opening(int cell, int home) {
        List<Integer> best = List.of();
        for (Face face : Face.ALL) {
            BlockRules rules = planner.targetAt[cell].rules();
            if (!rules.acceptsClickNeighbor(face)) continue;
            int neighbor = grid.neighbor(cell, face);
            if (neighbor < 0 || !grid.clickable(neighbor)) continue;
            for (int radius = 1; radius <= 2; radius++) {
                List<Integer> opened = openingForFace(cell, home, neighbor, radius);
                if (!opened.isEmpty() && (best.isEmpty() || opened.size() < best.size())) best = opened;
                if (!opened.isEmpty()) break;
            }
        }
        return best;
    }

    private List<Integer> openingForFace(int target, int home, int neighbor, int radius) {
        var removed = new ArrayList<Integer>();
        Pos origin = grid.pos(target);
        int mark = grid.mark();
        try {
            for (int y = -2; y <= 2; y++) {
                for (int x = -radius; x <= radius; x++) for (int z = -radius; z <= radius; z++) {
                    Pos pos = new Pos(origin.x() + x, origin.y() + y, origin.z() + z);
                    if (!grid.in(pos.x(), pos.y(), pos.z())) continue;
                    int cell = grid.idx(pos);
                    if (cell == target || cell == neighbor || !planner.remaining[cell]
                        || grid.rulesOf(cell).lineOfSightShape().isEmpty()) continue;
                    removed.add(cell);
                    grid.clear(cell);
                }
            }
            if (removed.isEmpty() || !canPlace(target, home, neighbor)) return List.of();
            var required = new ArrayList<Integer>();
            // Keep component and power dependencies in place where possible.
            // A structural opening can then preserve access without moving a
            // machine that another target needs for its placement.
            removed.sort(java.util.Comparator.<Integer, Phase>comparing(c -> planner.targetAt[c].rules().phase()).reversed());
            for (int cell : removed) {
                Target block = planner.targetAt[cell];
                grid.set(cell, block.stateId(), block.rules());
                if (!canPlace(target, home, neighbor)) {
                    grid.clear(cell);
                    required.add(cell);
                }
            }
            return required;
        } finally {
            grid.rollback(mark);
        }
    }

    private boolean canPlace(int target, int home, int neighbor) {
        int start = planner.walk.valid(planner.cur) ? planner.cur : home;
        if (start < 0 || home < 0 || !planner.walk.valid(home)) return false;
        reach.computeBounded(start, home, grid.minX, grid.minX + grid.sx - 1, grid.minY,
            grid.minY + grid.sy - 1, grid.minZ, grid.minZ + grid.sz - 1);
        return placer.findOnNeighbor(target, planner.targetAt[target].rules(), start, neighbor) != null;
    }

    boolean ready(int cell) {
        var required = needs.get(cell);
        if (required == null) return true;
        for (int target : required) {
            if (grid.stateOf(target) != planner.targetAt[target].stateId()) return false;
        }
        return true;
    }

    void refreshReleased(int cell) {
        var blocked = releases.get(cell);
        if (blocked == null) return;
        for (int target : blocked) if (planner.remaining[target]) planner.refresh(target);
    }
}
