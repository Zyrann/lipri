package com.smartbuilder.execute;

import com.smartbuilder.export.BlockRulesMapper;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Grid;
import com.smartbuilder.planner.Walk;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * The REAL world around the player as the planner's own movement graph ({@code planner.Grid} + {@code planner.Walk}): every block is
 * translated by the same {@link BlockRulesMapper} the planner's input uses (collision shapes decide standable / passable, and lava,
 * water, fire, cactus, berry bushes, magma, powder snow, cobweb, campfires, pressure plates and tripwire are not walkable and not
 * standable), so a stand the planner planned is a stand the walker can route to. Cells next to something that hurts are marked
 * "avoid": legal, but the route only uses them when there is no other way.
 */
final class LiveGrid {
    /** What one block state means for walking: the planner's rules, and whether standing next to it hurts. */
    private record Info(BlockRules rules, boolean hurts) {
    }

    private static final Map<BlockState, Info> CACHE = new IdentityHashMap<>();
    /** Never build a window bigger than this (cells): the planner's arrays are per cell. */
    static final int MAX_CELLS = 4_000_000;

    final Grid grid;
    final Walk walk;
    final BitSet avoid = new BitSet();
    /** Cells of the window in chunks that are not loaded (treated as empty: nothing to stand on). */
    int unloadedColumns;

    private LiveGrid(Grid grid, Walk walk) {
        this.grid = grid;
        this.walk = walk;
    }

    boolean avoids(int cell) {
        return cell >= 0 && avoid.get(cell);
    }

    /** Context-free rules of the interned state, shared with per-tick route checks. */
    static BlockRules rules(BlockState state) {
        // BlockRulesMapper.rulesFor(state) uses EmptyBlockView, not live neighbors.
        // Recomputing its face coverage on every walking tick wastes CPU and allocations.
        return info(state).rules();
    }

    /** The window [min, max] (block coordinates, inclusive) of the world, or null if it would be too big. */
    static LiveGrid build(World world, BlockPos min, BlockPos max, int maxDrop) {
        long cells = (long) (max.getX() - min.getX() + 1) * (max.getY() - min.getY() + 1) * (max.getZ() - min.getZ() + 1);
        if (cells > MAX_CELLS) return null;
        Grid g = new Grid(min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ());
        Walk walk = new Walk(g, maxDrop);
        walk.setDescend(false);
        LiveGrid lg = new LiveGrid(g, walk);
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int cz = min.getZ() >> 4; cz <= max.getZ() >> 4; cz++) {
            for (int cx = min.getX() >> 4; cx <= max.getX() >> 4; cx++) {
                if (!world.getChunkManager().isChunkLoaded(cx, cz)) {
                    lg.unloadedColumns++;
                    continue;
                }
                int x0 = Math.max(min.getX(), cx << 4), x1 = Math.min(max.getX(), (cx << 4) + 15);
                int z0 = Math.max(min.getZ(), cz << 4), z1 = Math.min(max.getZ(), (cz << 4) + 15);
                for (int y = min.getY(); y <= max.getY(); y++) {
                    for (int z = z0; z <= z1; z++) {
                        for (int x = x0; x <= x1; x++) {
                            pos.set(x, y, z);
                            BlockState s = world.getBlockState(pos);
                            if (s.isAir()) continue;
                            Info info = info(s);
                            if (!info.rules().equals(BlockRules.AIR)) g.fill(g.idx(x, y, z), Block.getRawIdFromState(s), info.rules());
                            if (info.hurts()) lg.markAvoid(x, y, z);
                        }
                    }
                }
            }
        }
        return lg;
    }

    private static Info info(BlockState s) {
        Info i = CACHE.get(s);
        if (i == null) {
            boolean hazard = BlockRulesMapper.hazard(s);
            // water is only something not to walk in; everything else that is a hazard also hurts or traps next to it
            boolean hurts = hazard && !s.getFluidState().isIn(FluidTags.WATER);
            i = new Info(BlockRulesMapper.rulesFor(s), hurts);
            CACHE.put(s, i);
        }
        return i;
    }

    /** Floor cells whose body space (the two cells above the floor) touches or is next to the hazard cell (x, y, z). */
    private void markAvoid(int x, int y, int z) {
        int[][] around = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] d : around) {
            for (int k = 1; k <= 2; k++) {
                int fx = x + d[0], fy = y - k, fz = z + d[1];
                if (grid.in(fx, fy, fz)) avoid.set(grid.idx(fx, fy, fz));
            }
        }
    }
}
