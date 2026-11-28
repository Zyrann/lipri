package com.smartbuilder.export;

import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.BreakVeto;
import com.smartbuilder.planner.ExpectedFluid;
import com.smartbuilder.planner.Fluid;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.io.PlanInputFile;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.block.BlockState;
import net.minecraft.command.argument.BlockArgumentParser;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The only Minecraft-side part of the planner bridge: reads the schematic targets and the real world around them, translates every
 * block state with {@link BlockRulesMapper} and produces the planner-input data ({@link PlanInputFile.Data}). Everything after this
 * point (file, planning, validation) is pure Java and can run without the game.
 */
public final class PlanExporter {
    private PlanExporter() {
    }

    /** Horizontal margin and vertical range around the build that is copied from the real world (the planner grid is a little smaller). */
    private static final int MARGIN_XZ = 6, BELOW = 8, ABOVE = 18;

    public record Result(PlanInputFile.Data data, int skipped, Map<String, Integer> skippedByReason,
                         Map<String, Integer> unmodeledFacing, int unloadedChunks) {
    }

    public static Result build(String name, TargetSet targets, World world, BlockPos playerFeet) {
        return build(name, targets, world, playerFeet, List.of());
    }

    /**
     * Like {@link #build(String, TargetSet, World, BlockPos)}; the copied area also covers {@code alsoInclude} (a build in progress: its
     * scaffold blocks must be inside the planner's world even when every target near them is done).
     */
    public static Result build(String name, TargetSet targets, World world, BlockPos playerFeet, List<BlockPos> alsoInclude) {
        return build(name, targets, world, playerFeet, alsoInclude, java.util.Set.of());
    }

    /**
     * Like the method above; the cells of {@code unclickable} are exported as blocks that cannot be clicked against (the executor found no
     * click on them although the plan had one: the plan's model of that block was wrong, so the next plan must not rely on it).
     */
    public static Result build(String name, TargetSet targets, World world, BlockPos playerFeet, List<BlockPos> alsoInclude, java.util.Set<BlockPos> unclickable) {
        return build(name, targets, world, playerFeet, alsoInclude, unclickable, List.of());
    }

    /**
     * Like the method above; {@code breakVetoes}: (scaffold block, stand) pairs the executor could not click although the plan had the
     * click ({@link BreakVeto}); the next plan breaks those blocks from somewhere else.
     */
    public static Result build(String name, TargetSet targets, World world, BlockPos playerFeet, List<BlockPos> alsoInclude, java.util.Set<BlockPos> unclickable,
                               List<BreakVeto> breakVetoes) {
        return build(name, targets, world, playerFeet, alsoInclude, unclickable, breakVetoes, PlannerConfig.ClearMode.FULL, List.of());
    }

    /**
     * Like the method above; Stage 5 (CLAUDE.md tasks 1-2): {@code clearMode} decides what happens to real blocks inside the schematic's own
     * ENABLED placement boxes ({@link TargetSet#boxes()}) that sit in a cell the schematic marks as AIR - FULL: every one is a REQUIRED cell to
     * empty; IN_THE_WAY: every one is only a CANDIDATE (the planner clears only what actually blocks it, in rounds); OFF: neither. {@code keep} are
     * positions this build already finished correctly in an earlier plan (a re-plan mid-build): never touched by clearing, whatever rests on them.
     */
    public static Result build(String name, TargetSet targets, World world, BlockPos playerFeet, List<BlockPos> alsoInclude, java.util.Set<BlockPos> unclickable,
                               List<BreakVeto> breakVetoes, PlannerConfig.ClearMode clearMode, List<BlockPos> keep) {
        return build(name, targets, world, playerFeet, alsoInclude, unclickable, breakVetoes, clearMode, keep, List.of());
    }

    /**
     * Like the method above; {@code flowingFluid}: cells where the schematic wants FLOWING water or lava that the caller took out of {@code targets} (they cannot be
     * placed, only their source can): the planner must know they are cells the schematic put fluid in, or every source next to them is refused as an escape. Flowing
     * fluid blocks that are still in {@code targets} are found here ({@link BlockRulesMapper#skipReason}).
     */
    public static Result build(String name, TargetSet targets, World world, BlockPos playerFeet, List<BlockPos> alsoInclude, java.util.Set<BlockPos> unclickable,
                               List<BreakVeto> breakVetoes, PlannerConfig.ClearMode clearMode, List<BlockPos> keep, List<BlockPos> flowingFluid) {
        return build(name, targets, world, playerFeet, alsoInclude, unclickable, breakVetoes, clearMode, keep, flowingFluid, Map.of());
    }

    /** Full schematic fluid states include cells omitted from ordinary placement targets. */
    public static Result build(String name, TargetSet targets, World world, BlockPos playerFeet, List<BlockPos> alsoInclude, java.util.Set<BlockPos> unclickable,
                               List<BreakVeto> breakVetoes, PlannerConfig.ClearMode clearMode, List<BlockPos> keep, List<BlockPos> flowingFluid,
                               Map<BlockPos, BlockState> schematicStates) {
        Interner interner = new Interner();
        Map<Pos, ExpectedFluid> expectedFluids = new HashMap<>();
        schematicStates.forEach((p, s) -> rememberFluid(expectedFluids, p, s));
        Set<BlockPos> fluidCellSet = new HashSet<>(flowingFluid);
        int[] t = new int[targets.size() * 5];
        int n = 0;
        int skipped = 0;
        Map<String, Integer> skippedBy = new TreeMap<>();
        Map<String, Integer> unmodeled = new TreeMap<>();
        int minX = playerFeet.getX(), maxX = minX, minY = playerFeet.getY(), maxY = minY, minZ = playerFeet.getZ(), maxZ = minZ;
        Set<BlockPos> targetPositions = new HashSet<>();

        for (TargetBlock tb : targets.blocks()) {
            targetPositions.add(tb.pos());
            BlockState s = tb.state();
            rememberFluid(expectedFluids, tb.pos(), s);
            String skip = BlockRulesMapper.skipReason(s);
            if (skip != null) {
                if (s.getBlock() instanceof net.minecraft.block.FluidBlock) fluidCellSet.add(tb.pos());
                skipped++;
                skippedBy.merge(skip, 1, Integer::sum);
                continue;
            }
            // (the place matters for blocks the game shifts by a random offset per position: bamboo, grass, flowers; their outline is asked there)
            BlockRulesMapper.Mapped m = BlockRulesMapper.mapTarget(s, net.minecraft.world.EmptyBlockView.INSTANCE, tb.pos());
            if (m.facingUnmodeled()) unmodeled.merge(Registries.BLOCK.getId(s.getBlock()).toString(), 1, Integer::sum);
            BlockPos p = tb.pos();
            t[n++] = p.getX();
            t[n++] = p.getY();
            t[n++] = p.getZ();
            t[n++] = interner.state(s);
            t[n++] = interner.rules(m.rules());
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY()); maxY = Math.max(maxY, p.getY());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
        }
        int[] targetArr = java.util.Arrays.copyOf(t, n);
        for (BlockPos p : alsoInclude) {
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY()); maxY = Math.max(maxY, p.getY());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
        }
        // the schematic's own boxes (Stage 5): their full extent must be copied too, even where they hold only air targets (e.g. a box bigger
        // than its non-air content) - clearing has to see the real terrain in every cell the schematic could possibly mark as AIR
        for (TargetSet.BuildBox box : targets.boxes()) {
            minX = Math.min(minX, box.min().getX()); maxX = Math.max(maxX, box.max().getX());
            minY = Math.min(minY, box.min().getY()); maxY = Math.max(maxY, box.max().getY());
            minZ = Math.min(minZ, box.min().getZ()); maxZ = Math.max(maxZ, box.max().getZ());
        }

        // the real world around the build: what exists already (terrain, floors, walls, half-built parts)
        List<int[]> cells = new ArrayList<>();
        int unloaded = 0;
        java.util.Set<Long> unloadedChunks = new java.util.HashSet<>();
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int y = minY - BELOW; y <= maxY + ABOVE; y++) {
            for (int z = minZ - MARGIN_XZ; z <= maxZ + MARGIN_XZ; z++) {
                for (int x = minX - MARGIN_XZ; x <= maxX + MARGIN_XZ; x++) {
                    pos.set(x, y, z);
                    if (!world.getChunkManager().isChunkLoaded(x >> 4, z >> 4)) {
                        if (unloadedChunks.add(((long) (x >> 4) << 32) ^ (z >> 4 & 0xFFFFFFFFL))) unloaded++;
                        continue;
                    }
                    BlockState s = world.getBlockState(pos);
                    if (s.isAir()) continue;
                    BlockRules r = BlockRulesMapper.rulesFor(s, world, pos);
                    if (!unclickable.isEmpty() && unclickable.contains(pos)) r = r.withClickable(false);
                    cells.add(new int[]{x, y, z, interner.state(s), interner.rules(r)});
                }
            }
        }
        int[] worldArr = new int[cells.size() * 5];
        for (int i = 0; i < cells.size(); i++) System.arraycopy(cells.get(i), 0, worldArr, i * 5, 5);

        List<Pos> tempPositions = new ArrayList<>();
        for (BlockPos p : alsoInclude) tempPositions.add(new Pos(p.getX(), p.getY(), p.getZ()));
        // Stage 5: real, non-air cells inside an enabled box that the schematic marks AIR (never a target position). Below the schematic's own
        // lowest layer or outside every box is never touched by clearing (CLAUDE.md task 2): only cells the boxes themselves cover count.
        //
        // BUG FOUND BY runSelftest, 2026-09-27 (not by any offline test: this scan needs a real World, which the pure-Java planner tests never
        // have): `targetPositions` only holds cells still in `targets` (the ones this plan still has to PLACE). A target this build already
        // finished correctly - a plain "done" block with nothing left to place, or one only waiting for a follow-up click (a repeater's delay,
        // a trapdoor's open state) - is deliberately NOT re-exported as a target (see BuildSession.launchPlanning), so it is not in
        // `targetPositions` either, even though its cell is very much part of the schematic. Without also excluding `keep` here, EVERY mid-build
        // re-plan (a restart, a forced descent, anything that calls launchPlanning a second time) saw every already-finished target cell as
        // "not a target, not air, inside the box" and queued it to be broken - it broke the owner's farm from under itself. `keep` is exactly
        // the finished-parts-of-this-build set BuildSession already builds for this reason; this scan simply never consulted it.
        List<Pos> clearCells = new ArrayList<>();
        if (clearMode != PlannerConfig.ClearMode.OFF && !targets.boxes().isEmpty()) {
            java.util.Set<BlockPos> keepSet = new HashSet<>(keep);
            BlockPos.Mutable cp = new BlockPos.Mutable();
            for (TargetSet.BuildBox box : targets.boxes()) {
                for (int y = box.min().getY(); y <= box.max().getY(); y++) {
                    for (int z = box.min().getZ(); z <= box.max().getZ(); z++) {
                        for (int x = box.min().getX(); x <= box.max().getX(); x++) {
                            cp.set(x, y, z);
                            if (targetPositions.contains(cp) || keepSet.contains(cp) || !world.getChunkManager().isChunkLoaded(x >> 4, z >> 4)) continue;
                            if (!world.getBlockState(cp).isAir()) clearCells.add(new Pos(x, y, z));
                        }
                    }
                }
            }
        }
        List<Pos> required = clearMode == PlannerConfig.ClearMode.FULL ? clearCells : List.of();
        List<Pos> keepCells = new ArrayList<>();
        for (BlockPos p : keep) keepCells.add(new Pos(p.getX(), p.getY(), p.getZ()));
        List<Pos> fluidCells = new ArrayList<>();
        for (BlockPos p : fluidCellSet) fluidCells.add(new Pos(p.getX(), p.getY(), p.getZ()));
        fluidCells.sort(java.util.Comparator.comparingInt(Pos::x).thenComparingInt(Pos::y).thenComparingInt(Pos::z));
        PlanInputFile.Data data = new PlanInputFile.Data(name, new Pos(playerFeet.getX(), playerFeet.getY(), playerFeet.getZ()),
            interner.stateNames, interner.ruleList, targetArr, worldArr, tempPositions, breakVetoes, required, clearCells, keepCells, fluidCells, expectedFluids);
        return new Result(data, skipped, skippedBy, unmodeled, unloaded);
    }

    private static void rememberFluid(Map<Pos, ExpectedFluid> cells, BlockPos pos, BlockState state) {
        // Yarn BlockState.getFluidState/FluidBlock.LEVEL: preserve the schematic's
        // kind and level, including still water carried inside aquatic blocks.
        var fluid = state.getFluidState();
        if (fluid.isEmpty()) return;
        Fluid kind = net.minecraft.fluid.Fluids.WATER.matchesType(fluid.getFluid()) ? Fluid.WATER
            : net.minecraft.fluid.Fluids.LAVA.matchesType(fluid.getFluid()) ? Fluid.LAVA : Fluid.NONE;
        if (kind == Fluid.NONE) return;
        int level = state.getBlock() instanceof net.minecraft.block.FluidBlock
            ? state.get(net.minecraft.block.FluidBlock.LEVEL) : 0;
        cells.put(new Pos(pos.getX(), pos.getY(), pos.getZ()), new ExpectedFluid(kind, level));
    }

    /** Assigns small numbers to block states and rules (id 0 of the states is air, as the planner expects). */
    private static final class Interner {
        final List<String> stateNames = new ArrayList<>();
        final Map<String, Integer> stateIds = new LinkedHashMap<>();
        final List<BlockRules> ruleList = new ArrayList<>();
        final Map<BlockRules, Integer> ruleIds = new HashMap<>();

        Interner() {
            stateNames.add("minecraft:air");
            stateIds.put("minecraft:air", 0);
            ruleList.add(BlockRules.AIR);
            ruleIds.put(BlockRules.AIR, 0);
        }

        int state(BlockState s) {
            String key = BlockArgumentParser.stringifyBlockState(s);
            Integer id = stateIds.get(key);
            if (id == null) {
                id = stateNames.size();
                stateNames.add(key);
                stateIds.put(key, id);
            }
            return id;
        }

        int rules(BlockRules r) {
            Integer id = ruleIds.get(r);
            if (id == null) {
                id = ruleList.size();
                ruleList.add(r);
                ruleIds.put(r, id);
            }
            return id;
        }
    }
}
