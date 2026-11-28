package com.smartbuilder.planner;

/**
 * The world that already exists around (and inside) the build: terrain, walls, floors. Anything not reported is air.
 * The planner only asks about cells inside its own bounding box (targets + player + margin).
 */
public interface WorldView {
    /** Rules of the block at the cell; {@link BlockRules#AIR} for nothing. */
    BlockRules rulesAt(int x, int y, int z);

    /** State id of the block at the cell; 0 for air. Compared against target state ids for "already correct". */
    int stateAt(int x, int y, int z);

    /** A world that is completely empty. */
    WorldView EMPTY = new WorldView() {
        @Override
        public BlockRules rulesAt(int x, int y, int z) {
            return BlockRules.AIR;
        }

        @Override
        public int stateAt(int x, int y, int z) {
            return 0;
        }
    };
}
