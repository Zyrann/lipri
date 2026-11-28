package com.smartbuilder.compare;

import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.block.BlockState;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** The result of comparing every target block with the real world: counts per status and the blocks that are not right. */
public final class WorldComparison {

    /** A target that is not correct (status is EMPTY, WRONG_BLOCK or WRONG_STATE). */
    public record Mismatch(BlockPos pos, TargetStatus status) {
    }

    private final Map<TargetStatus, Integer> counts = new EnumMap<>(TargetStatus.class);
    private final List<Mismatch> mismatches = new ArrayList<>();

    public static WorldComparison compare(TargetSet targets, ClientWorld world) {
        WorldComparison result = new WorldComparison();
        for (TargetStatus status : TargetStatus.values()) result.counts.put(status, 0);

        // Ask "is this chunk loaded" once per chunk, not once per block.
        LongOpenHashSet unloaded = new LongOpenHashSet();
        LongOpenHashSet loaded = new LongOpenHashSet();

        for (TargetBlock target : targets.blocks()) {
            BlockPos pos = target.pos();
            long chunk = ChunkPos.toLong(pos.getX() >> 4, pos.getZ() >> 4);
            if (unloaded.contains(chunk)) {
                result.count(TargetStatus.UNKNOWN);
                continue;
            }
            if (!loaded.contains(chunk)) {
                if (world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) {
                    loaded.add(chunk);
                } else {
                    unloaded.add(chunk);
                    result.count(TargetStatus.UNKNOWN);
                    continue;
                }
            }
            BlockState actual = world.getBlockState(pos);
            TargetStatus status = TargetComparator.compare(target.state(), actual);
            result.count(status);
            if (status == TargetStatus.EMPTY || status == TargetStatus.WRONG_BLOCK || status == TargetStatus.WRONG_STATE) {
                result.mismatches.add(new Mismatch(pos, status));
            }
        }
        return result;
    }

    private void count(TargetStatus status) {
        counts.merge(status, 1, Integer::sum);
    }

    public int get(TargetStatus status) {
        return counts.get(status);
    }

    /** Blocks that still need work (empty, wrong block or wrong state), in target order. */
    public List<Mismatch> mismatches() {
        return mismatches;
    }
}
