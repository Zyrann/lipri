package com.smartbuilder.filter;

import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.FallingBlock;
import net.minecraft.block.ObserverBlock;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.EmptyBlockView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What a replacement can break BEFORE the player agrees to it: a block swapped for another is fine for looks and terrible for a farm
 * that depends on how the block conducts, blocks light, falls or is watched. Nothing here refuses a replacement; it lists what changes
 * so {@code /sb replace <from> <to> confirm} is an informed decision.
 *
 * <p>Checked, on the default state of each block (Minecraft: {@code AbstractBlockState.isSolidBlock / isOpaque / isFullCube /
 * emitsRedstonePower / getCollisionShape}, {@code FallingBlock}, {@code ObserverBlock.getStateForNeighborUpdate}: an observer watches
 * the block in FRONT of it, {@code pos.offset(FACING)}):
 * <ul>
 * <li>solid to non-solid or back: a solid block carries redstone power through it, a non-solid one does not;</li>
 * <li>opaque to transparent or back: light, and what can be seen through it;</li>
 * <li>a gravity block (sand, gravel, concrete powder) on either side: it needs support and falls;</li>
 * <li>a different collision shape: what the player and items can stand on / walk through;</li>
 * <li>a redstone power source on either side;</li>
 * <li>a block that an observer in the schematic watches: the observer fires on any change of that block, so replacing it changes
 *     what the farm sees.</li>
 * </ul>
 */
public final class ReplaceSafety {
    private ReplaceSafety() {
    }

    /** @param affected how many blocks of the schematic the rule would change; @param warnings one plain sentence each (empty = nothing found) */
    public record Report(int affected, List<String> warnings) {
    }

    public static Report check(Block from, Block to, TargetSet targets) {
        String f = Registries.BLOCK.getId(from).toString(), t = Registries.BLOCK.getId(to).toString();
        BlockState a = from.getDefaultState(), b = to.getDefaultState();
        List<String> w = new ArrayList<>();
        int affected = 0;
        Set<Long> watched = new HashSet<>();
        for (TargetBlock tb : targets.blocks()) {
            if (tb.state().getBlock() == from) affected++;
            if (tb.state().getBlock() instanceof ObserverBlock) {
                BlockPos front = tb.pos().offset(tb.state().get(Properties.FACING));
                watched.add(front.asLong());
            }
        }
        if (affected == 0) return new Report(0, List.of("no block of the schematic is " + f + ": the rule would change nothing"));

        boolean solidA = a.isSolidBlock(EmptyBlockView.INSTANCE, BlockPos.ORIGIN), solidB = b.isSolidBlock(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
        if (solidA != solidB) {
            w.add(f + " is " + (solidA ? "solid" : "not solid") + " but " + t + " is " + (solidB ? "solid" : "not solid")
                + ": redstone power passes through solid blocks and not through the others, so a redstone build may stop working");
        }
        if (a.isOpaque() != b.isOpaque()) {
            w.add(f + " is " + (a.isOpaque() ? "opaque" : "see-through") + " but " + t + " is " + (b.isOpaque() ? "opaque" : "see-through")
                + " (light and line of sight change)");
        }
        boolean gravA = from instanceof FallingBlock, gravB = to instanceof FallingBlock;
        if (gravA != gravB || (gravA && from != to)) {
            w.add((gravB ? t : f) + " is a gravity block (it falls without a solid block under it): the build order and support change");
        }
        if (a.emitsRedstonePower() != b.emitsRedstonePower()) {
            w.add((a.emitsRedstonePower() ? f : t) + " is a redstone power source and " + (a.emitsRedstonePower() ? t : f) + " is not");
        }
        VoxelShape sa = a.getCollisionShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN), sb = b.getCollisionShape(EmptyBlockView.INSTANCE, BlockPos.ORIGIN);
        if (!sameShape(sa, sb)) {
            w.add(f + " and " + t + " have a different collision shape (what can be stood on or walked through changes)");
        }
        int observed = 0;
        BlockPos example = null;
        for (TargetBlock tb : targets.blocks()) {
            if (tb.state().getBlock() == from && watched.contains(tb.pos().asLong())) {
                observed++;
                if (example == null) example = tb.pos();
            }
        }
        if (observed > 0) {
            w.add(observed + " of these blocks are watched by an observer in the schematic (e.g. at " + example.toShortString()
                + "): the observer fires when that block changes, so the farm sees something different");
        }
        List<String> dropped = PropertyMapper.dropped(from, to);
        if (!dropped.isEmpty()) {
            w.add("these properties of " + f + " are dropped because " + t + " has no matching one: " + String.join(", ", dropped));
        }
        return new Report(affected, w);
    }

    private static boolean sameShape(VoxelShape a, VoxelShape b) {
        if (a.isEmpty() || b.isEmpty()) return a.isEmpty() && b.isEmpty();
        return a.getBoundingBox().equals(b.getBoundingBox()) && a.getBoundingBoxes().size() == b.getBoundingBoxes().size();
    }
}
