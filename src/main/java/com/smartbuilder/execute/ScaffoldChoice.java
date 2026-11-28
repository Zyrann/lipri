package com.smartbuilder.execute;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Which block is used as scaffold: the one that comes down fastest with the tools the player carries, among the kinds he has enough of (Part 1 of the
 * 2026-10-02 task: "pick the fastest scaffold block"). The time is the vanilla floor per block of a run of them ({@link BreakMath#steadyFloor}: cooldown + the
 * start call + the progress calls), from {@link BreakEstimate#best}: dirt with an iron shovel is 9 ticks, netherrack with an iron pickaxe 7, cobblestone
 * with an iron pickaxe 16, and dirt with an Efficiency V shovel 1 (an instant break leaves no cooldown). Ties keep the order of the setting.
 */
public final class ScaffoldChoice {
    private ScaffoldChoice() {
    }

    /**
     * One kind of scaffold block.
     *
     * @param spare         how many of it can be used (what is carried or in a source, minus what the build itself places)
     * @param toolNeeded    breaking it without the right tool gives no drop (stone-like blocks)
     * @param ticksPerBlock the vanilla floor per block with the best item carried; {@link BreakMath#NEVER} when it cannot be broken with what is carried
     * @param tool          what breaks it fastest ("hand" for the bare hand)
     */
    public record Option(Block block, int spare, boolean toolNeeded, int ticksPerBlock, String tool) {
        public boolean usable(int peak) {
            return spare >= peak && ticksPerBlock < BreakMath.NEVER && (!toolNeeded || !"hand".equals(tool));
        }

        public String timeText() {
            if (ticksPerBlock >= BreakMath.NEVER) return "cannot be broken with what you carry";
            return ticksPerBlock + " tick" + (ticksPerBlock == 1 ? "" : "s") + " per block (" + String.format(java.util.Locale.ROOT, "%.2f", ticksPerBlock / 20.0) + " s) with " + tool;
        }
    }

    /** What each candidate kind would be, in the order of {@code candidates}. {@code spare}: item -> count available for scaffold (already net of the build). */
    public static List<Option> options(ClientPlayerEntity p, BlockView world, List<Block> candidates, Map<Item, Integer> spare) {
        List<Option> out = new ArrayList<>();
        for (Block b : candidates) {
            BlockState state = b.getDefaultState();
            EstimateOfBlock e = estimate(p, world, state);
            out.add(new Option(b, Math.max(0, spare.getOrDefault(b.asItem(), 0)), state.isToolRequired(), e.ticks(), e.tool()));
        }
        return out;
    }

    /** The best usable kind for a scaffold of {@code peak} blocks at once: the fewest ticks per block, the earlier one on a tie; null if none is usable. */
    public static Option choose(List<Option> options, int peak) {
        Option best = null;
        for (Option o : options) {
            if (!o.usable(peak)) continue;
            if (best == null || o.ticksPerBlock() < best.ticksPerBlock()) best = o;
        }
        return best;
    }

    private record EstimateOfBlock(int ticks, String tool) {
    }

    private static EstimateOfBlock estimate(ClientPlayerEntity p, BlockView world, BlockState state) {
        BreakEstimate.Best best = BreakEstimate.best(p, state, world, BlockPos.ORIGIN, 0);
        if (!(best.delta() > 0f)) return new EstimateOfBlock(BreakMath.NEVER, "hand");
        if (state.isToolRequired() && best.hand()) return new EstimateOfBlock(BreakMath.NEVER, "hand");
        return new EstimateOfBlock(BreakMath.steadyFloor(best.delta()), best.hand() ? "hand" : best.stack().getName().getString());
    }
}
