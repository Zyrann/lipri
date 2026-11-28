package com.smartbuilder.planner;

import java.util.HashMap;
import java.util.Map;

/** A {@link WorldView} backed by a map of explicit cells, plus an optional infinite flat ground (used by tests and JSON). */
public final class MapWorldView implements WorldView {
    private record Cell(int state, BlockRules rules) {
    }

    private final Map<Pos, Cell> cells = new HashMap<>();
    private final Integer groundY;
    private final int groundState;
    private final BlockRules groundRules;

    public MapWorldView() {
        this(null, 0, null);
    }

    /** @param groundY every cell with y <= groundY is this ground block (null = no ground) */
    public MapWorldView(Integer groundY, int groundState, BlockRules groundRules) {
        this.groundY = groundY;
        this.groundState = groundState;
        this.groundRules = groundRules;
    }

    public MapWorldView put(Pos pos, int state, BlockRules rules) {
        cells.put(pos, new Cell(state, rules));
        return this;
    }

    public int cellCount() {
        return cells.size();
    }

    @Override
    public BlockRules rulesAt(int x, int y, int z) {
        Cell c = cells.get(new Pos(x, y, z));
        if (c != null) return c.rules();
        return groundY != null && y <= groundY ? groundRules : BlockRules.AIR;
    }

    @Override
    public int stateAt(int x, int y, int z) {
        Cell c = cells.get(new Pos(x, y, z));
        if (c != null) return c.state();
        return groundY != null && y <= groundY ? groundState : 0;
    }
}
