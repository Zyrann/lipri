package com.smartbuilder.execute;

import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.RefillPoolPlan;
import net.minecraft.util.math.BlockPos;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** A flat, empty, dry pool site outside both the schematic and its reserved standing cells. */
final class RefillPoolSite {
    private RefillPoolSite() { }

    static RefillPoolPlan find(ExecContext c, Predicate<BlockPos> inBuild, Plan mainPlan) {
        if (c.mc.world.getDimension().ultrawarm()
            || !c.mc.world.getGameRules().getBoolean(net.minecraft.world.GameRules.WATER_SOURCE_CONVERSION)) return null;
        BlockPos floor = c.floor();
        if (floor == null) return null;
        Set<BlockPos> reserved = new HashSet<>();
        for (var step : mainPlan.steps()) {
            if (step.stand() != null) {
                BlockPos stand = block(step.stand());
                reserved.add(stand); reserved.add(stand.up()); reserved.add(stand.up(2));
            }
            if (step.type() == Plan.StepType.PLACE_TEMP) reserved.add(block(step.pos()));
        }
        List<BlockPos> origins = new ArrayList<>();
        for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) origins.add(floor.add(x, 1, z));
        origins.sort(Comparator.comparingDouble((BlockPos p) -> p.getSquaredDistance(floor.up()))
            .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ));
        for (BlockPos origin : origins) {
            var pool = RefillPoolPlan.at(new Pos(origin.getX(), origin.getY(), origin.getZ()));
            boolean okay = true;
            for (Pos p : pool.cleanupOrder()) {
                BlockPos at = block(p);
                if (inBuild.test(at) || reserved.contains(at)
                    || !c.mc.world.getChunkManager().isChunkLoaded(at.getX() >> 4, at.getZ() >> 4)) { okay = false; break; }
            }
            if (!okay) continue;
            for (Pos p : pool.floor()) {
                BlockPos at = block(p);
                var state = c.state(at);
                // FlowableFluid.getUpdatedState needs isSolid under each new source.
                // Reuse existing ground; owned cleanup must never remove that ground.
                if (!state.isSolid() || !state.isSideSolidFullSquare(c.mc.world, at, net.minecraft.util.math.Direction.UP)) { okay = false; break; }
            }
            if (!okay) continue;
            List<Pos> empty = new ArrayList<>(pool.water()); empty.addAll(pool.walls());
            for (Pos p : empty) if (!c.state(block(p)).isAir()) { okay = false; break; }
            if (okay) return pool;
        }
        return null;
    }

    static BlockPos block(Pos pos) { return new BlockPos(pos.x(), pos.y(), pos.z()); }
}
