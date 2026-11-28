package com.smartbuilder.execute;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.Item;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Stage 6 (task 2): the executor's book-keeping for the TEMPORARY PITS of a plan. The planner digs a hole ({@code BREAK_WORLD} of kind OPEN) and later fills
 * it again ({@code RESTORE}); in between the real game decides what the dug block DROPS - a grass block drops dirt, stone drops cobblestone - so what goes back
 * is chosen here, at the moment of the restore, from what the inventory really holds:
 * <ol>
 * <li>the same block, if the inventory has it (dirt dug, dirt back);</li>
 * <li>its usual drop ({@link #standIn}: dirt for a grass block, cobblestone for stone...);</li>
 * <li>one of the scaffold blocks.</li>
 * </ol>
 * Every restore that puts back a different block than the one dug is logged and listed in the final report ("grass_block -> dirt"), and a hole that is still
 * open at the end is reported with its coordinates - never silently.
 */
final class PitLedger {
    /** Pit cell -> the block the executor saw there when it mined it. Removed when the cell has been filled again. */
    private final Map<BlockPos, BlockState> dug = new LinkedHashMap<>();
    /** Pit cell -> the block chosen to go back (only while its RESTORE step runs). */
    private final Map<BlockPos, BlockState> chosen = new LinkedHashMap<>();
    /** "grass_block -> dirt" -> how many cells came back as another block. */
    private final Map<String, Integer> differences = new LinkedHashMap<>();
    /** Pit cell -> how many times a walk to a lying drop was tried for it (a drop nobody can reach must not keep the build busy). */
    private final Map<BlockPos, Integer> pickups = new LinkedHashMap<>();
    private int restored, opened;

    /** The executor is about to mine pit cell {@code pos}: what is in it now is what has to go back. */
    void dug(BlockPos pos, BlockState state) {
        if (state.isAir()) return;
        if (dug.putIfAbsent(pos.toImmutable(), state) == null) opened++;
    }

    /** What the pit cell held before it was dug: the recorded block, else {@code fromPlan} (a re-plan or a restart forgot the ledger). */
    BlockState dugState(BlockPos pos, BlockState fromPlan) {
        BlockState s = dug.get(pos);
        return s != null ? s : fromPlan;
    }

    /** The drop the game gives for a block a pit digs, as a block that can be placed again (null = none known). */
    static Block standIn(Block dugBlock) {
        if (dugBlock == Blocks.GRASS_BLOCK || dugBlock == Blocks.PODZOL || dugBlock == Blocks.MYCELIUM || dugBlock == Blocks.ROOTED_DIRT || dugBlock == Blocks.COARSE_DIRT) {
            return dugBlock == Blocks.COARSE_DIRT ? Blocks.COARSE_DIRT : Blocks.DIRT;
        }
        if (dugBlock == Blocks.STONE) return Blocks.COBBLESTONE;
        if (dugBlock == Blocks.DEEPSLATE) return Blocks.COBBLED_DEEPSLATE;
        return null;
    }

    /** The block to put back into a pit cell that held {@code dugState}, from what {@code have} says the inventory holds; null if nothing fits. */
    static BlockState choose(BlockState dugState, Map<Item, Integer> have, List<Block> scaffold) {
        Block own = dugState.getBlock();
        if (has(have, own)) return own.getDefaultState();
        Block stand = standIn(own);
        if (stand != null && has(have, stand)) return stand.getDefaultState();
        for (Block b : scaffold) if (has(have, b)) return b.getDefaultState();
        return null;
    }

    private static boolean has(Map<Item, Integer> have, Block b) {
        return have.getOrDefault(b.asItem(), 0) > 0;
    }

    /** The blocks whose items may lie around after a pit cell was mined (what a walk to the drop looks for). */
    static List<Block> dropKinds(BlockState dugState, List<Block> scaffold) {
        List<Block> out = new ArrayList<>();
        out.add(dugState.getBlock());
        Block stand = standIn(dugState.getBlock());
        if (stand != null) out.add(stand);
        out.addAll(scaffold);
        return out;
    }

    /**
     * Nothing in the inventory fits: is a drop of a fitting kind lying near the pit? Then the first (and second) try is a walk to it, and the restore
     * is looked at again afterwards. Null: nothing lies around (or it was tried twice already).
     */
    Action pickupFor(ExecContext c, BlockPos pos, BlockState dugState, List<Block> scaffold, double detour) {
        List<Block> kinds = dropKinds(dugState, scaffold);
        java.util.Set<Item> items = new java.util.HashSet<>();
        for (Block b : kinds) items.add(b.asItem());
        boolean lying = !c.mc.world.getEntitiesByClass(ItemEntity.class, new net.minecraft.util.math.Box(pos).expand(8, 4, 8), e -> e.isAlive() && items.contains(e.getStack().getItem())).isEmpty();
        if (!lying || pickups.merge(pos.toImmutable(), 1, Integer::sum) > 2) return null;
        return new PickupAction(pos, Math.max(8, detour), false, kinds);
    }

    /** A restore step for {@code pos} is about to run with block {@code put}: remembered for the log line and the report. */
    void chose(BlockPos pos, BlockState put) {
        chosen.put(pos.toImmutable(), put);
    }

    /** The cell has been filled again. Returns the log text of what went back (with the difference, if there is one). */
    String restored(BlockPos pos) {
        BlockState was = dug.remove(pos), put = chosen.remove(pos);
        pickups.remove(pos);
        restored++;
        if (was == null || put == null) return "pit cell " + pos.toShortString() + " filled again";
        String a = name(was), b = name(put);
        if (was.getBlock() == put.getBlock()) return "pit cell " + pos.toShortString() + " filled again with " + b;
        differences.merge(a + " -> " + b, 1, Integer::sum);
        return "pit cell " + pos.toShortString() + " filled again with " + b + " instead of " + a + " (the dug " + a + " drops " + (standIn(was.getBlock()) == put.getBlock() ? b : "something else") + ")";
    }

    /** The pit cells that were dug and are still open (air) now: for the final report. */
    List<String> stillOpen(net.minecraft.world.World world) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<BlockPos, BlockState> e : dug.entrySet()) {
            BlockState now = world.getBlockState(e.getKey());
            if (now.isAir() || now.isReplaceable()) out.add(e.getKey().toShortString() + " (was " + name(e.getValue()) + ")");
        }
        return out;
    }

    /** The pit cells that were dug and are still open (air) now, with what each held: for the report file (coordinates). */
    Map<BlockPos, String> openCells(net.minecraft.world.World world) {
        Map<BlockPos, String> out = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, BlockState> e : dug.entrySet()) {
            BlockState now = world.getBlockState(e.getKey());
            if (now.isAir() || now.isReplaceable()) out.put(e.getKey(), "was " + name(e.getValue()));
        }
        return out;
    }

    /** The open pit cells as text for the progress file: "x,y,z,minecraft:grass_block" (see {@link #loadSaved}). */
    List<String> savedEntries(net.minecraft.world.World world) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<BlockPos, BlockState> e : dug.entrySet()) {
            BlockState now = world.getBlockState(e.getKey());
            if (now.isAir() || now.isReplaceable()) {
                out.add(e.getKey().getX() + "," + e.getKey().getY() + "," + e.getKey().getZ() + "," + net.minecraft.command.argument.BlockArgumentParser.stringifyBlockState(e.getValue()));
            }
        }
        return out;
    }

    /** A pit the earlier game session left open (read from the progress file): it is part of the ledger again, so it is filled at the end. */
    void loadSaved(String entry, net.minecraft.world.World world) {
        try {
            String[] p = entry.split(",", 4);
            BlockPos pos = new BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            BlockState state = net.minecraft.command.argument.BlockArgumentParser.block(net.minecraft.registry.Registries.BLOCK.getReadOnlyWrapper(), p[3], false).blockState();
            BlockState now = world.getBlockState(pos);
            if (now.isAir() || now.isReplaceable()) dug.putIfAbsent(pos, state);
        } catch (Exception e) {
            // (an entry nobody can read is dropped: a pit that is not known is reported as a hole at the end only if it was dug in this session)
        }
    }

    /** One line for the final report, or null when the plan dug no pit. */
    String summary() {
        if (opened == 0) return null;
        StringBuilder b = new StringBuilder("temporary pits: ").append(opened).append(" cell(s) dug, ").append(restored).append(" filled again");
        if (differences.isEmpty()) return b.append(", every one with the block that was dug").toString();
        b.append("; put back as a different block (what the game drops): ");
        boolean first = true;
        for (Map.Entry<String, Integer> e : differences.entrySet()) {
            if (!first) b.append(", ");
            b.append(e.getValue()).append(" x ").append(e.getKey());
            first = false;
        }
        return b.toString();
    }

    private static String name(BlockState s) {
        return net.minecraft.registry.Registries.BLOCK.getId(s.getBlock()).getPath().toLowerCase(Locale.ROOT);
    }
}
