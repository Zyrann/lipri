package com.smartbuilder.execute;

import com.smartbuilder.planner.Phase;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.RefillPoolPlan;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.math.BlockPos;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reuses the real ground and owns only the walls/plugs it places. Water is plugged before a wall is mined. */
final class OwnedWaterPool {
    private enum Stage { PLANNED, BUILDING, SETTLING, READY, PLUGGING, REMOVING, DONE }
    private final RefillPoolPlan layout;
    private final BlockState solid;
    private final Map<BlockPos, BlockState> owned = new LinkedHashMap<>();
    private final Map<BlockPos, BlockState> water = new LinkedHashMap<>();
    private Stage stage = Stage.PLANNED;
    private Action task;
    private final java.nio.file.Path ownershipFile;
    private final String ownershipKey;
    private String persistenceProblem;

    OwnedWaterPool(RefillPoolPlan layout, BlockState solid, java.nio.file.Path ownershipFile, String ownershipKey) {
        this.layout = layout; this.solid = solid;
        this.ownershipFile = ownershipFile; this.ownershipKey = ownershipKey;
        for (Pos pos : layout.water()) water.put(RefillPoolSite.block(pos), Blocks.WATER.getDefaultState());
    }

    boolean ready() { return stage == Stage.READY; }
    boolean done() { return stage == Stage.DONE; }
    boolean ownsSource(BlockPos pos) { return water.containsKey(pos); }
    List<BlockPos> sources() { return List.copyOf(water.keySet()); }
    int wallItems() { return layout.walls().size(); }
    int solidItems() { return layout.walls().size() + layout.water().size(); }
    int cleanupReserve() { return stage == Stage.READY ? layout.water().size() : 0; }
    int ownedCount() { return owned.size(); }
    boolean building() { return stage == Stage.BUILDING; }

    private void placed(BlockPos pos, BlockState state) {
        if (!state.isOf(Blocks.WATER)) { owned.put(pos.toImmutable(), state); save(); }
    }

    private void removed(BlockPos pos) { owned.remove(pos); save(); }

    private void save() {
        Map<Pos, String> states = new LinkedHashMap<>();
        owned.forEach((pos, state) -> states.put(new Pos(pos.getX(), pos.getY(), pos.getZ()),
            net.minecraft.command.argument.BlockArgumentParser.stringifyBlockState(state)));
        try {
            com.smartbuilder.planner.PoolOwnership.save(ownershipFile,
                new com.smartbuilder.planner.PoolOwnership.Saved(ownershipKey, layout.water().getFirst(), stage.name(), states));
        } catch (java.io.IOException error) { persistenceProblem = "Could not save pool ownership: " + error.getMessage(); }
    }

    String persistenceProblem() { return persistenceProblem; }

    static OwnedWaterPool load(ExecContext c, java.nio.file.Path file, String key) {
        try {
            var saved = com.smartbuilder.planner.PoolOwnership.load(file, key);
            if (saved == null) return null;
            if (saved.confirmedGone(pos -> {
                // Yarn ClientChunkManager: an absent chunk can yield air.
                return c.mc.world.getChunkManager().isChunkLoaded(pos.x() >> 4, pos.z() >> 4)
                    && c.state(RefillPoolSite.block(pos)).isAir();
            })) {
                com.smartbuilder.SmartBuilder.buildLog().info("WATER SUPPLY: saved pool at " + saved.origin()
                    + " is gone; rediscovering refill water");
                return null;
            }
            String firstState = saved.owned().values().stream().findFirst().orElse(null);
            BlockState wall = firstState == null ? c.scaffold.getDefaultState() : net.minecraft.registry.Registries.BLOCK
                .get(net.minecraft.util.Identifier.of(firstState.split("\\[", 2)[0])).getDefaultState();
            OwnedWaterPool pool = new OwnedWaterPool(RefillPoolPlan.at(saved.origin()), wall, file, key);
            for (var entry : saved.owned().entrySet()) {
                // Pool solids are a scaffold block's DEFAULT state. Refuse a record
                // that claims any other state, instead of breaking arbitrary blocks.
                String id = entry.getValue().split("\\[", 2)[0];
                BlockState state = net.minecraft.registry.Registries.BLOCK.get(net.minecraft.util.Identifier.of(id)).getDefaultState();
                if (!net.minecraft.command.argument.BlockArgumentParser.stringifyBlockState(state).equals(entry.getValue())
                    || !com.smartbuilder.export.BlockRulesMapper.rulesFor(state).fullSolid()) return null;
                BlockPos at = RefillPoolSite.block(entry.getKey());
                if (!c.state(at).isAir()) pool.owned.put(at, state);
            }
            Stage savedStage = Stage.valueOf(saved.status());
            pool.stage = savedStage == Stage.PLUGGING ? Stage.READY : savedStage == Stage.REMOVING ? Stage.REMOVING : Stage.PLANNED;
            return pool;
        } catch (java.io.IOException | RuntimeException error) {
            com.smartbuilder.SmartBuilder.buildLog().warn("Cannot recover the saved water pool: " + error.getMessage());
            return null;
        }
    }

    String changedOwnedBlock(ExecContext c) {
        for (var entry : owned.entrySet()) {
            var now = c.state(entry.getKey());
            if (!now.isAir() && StateMatch.finalDifference(entry.getValue(), now) != null) return "Recorded pool block changed at " + entry.getKey().toShortString() + "; it will not be mined";
        }
        return persistenceProblem;
    }

    Action prepare(ExecContext c) {
        if (stage == Stage.PLANNED) {
            Map<BlockPos, BlockState> targets = new LinkedHashMap<>();
            for (Pos pos : layout.walls()) targets.put(RefillPoolSite.block(pos), solid);
            for (Pos pos : layout.seeds()) targets.put(RefillPoolSite.block(pos), Blocks.WATER.getDefaultState());
            task = new AuxiliaryPlanAction("Build refill pool", targets, List.of(), water, this::placed, this::removed)
                .guard(this::persistenceProblem)
                .whenDone(() -> { stage = Stage.SETTLING; task = null; save(); });
            stage = Stage.BUILDING;
        }
        if (stage == Stage.SETTLING && task == null) task = new ReadyAction();
        return stage == Stage.BUILDING || stage == Stage.SETTLING ? task : null;
    }

    Action cleanup(ExecContext c) {
        if (stage == Stage.READY) {
            Map<BlockPos, BlockState> plugs = new LinkedHashMap<>();
            for (BlockPos pos : water.keySet()) plugs.put(pos, solid);
            task = new AuxiliaryPlanAction("Plug refill pool water", plugs, List.of(), Map.of(), this::placed, this::removed)
                .guard(this::persistenceProblem)
                .whenDone(() -> { stage = Stage.REMOVING; task = null; save(); });
            stage = Stage.PLUGGING;
        }
        if (stage == Stage.REMOVING && task == null) {
            // All four water cells are solid now. Removing an owned wall cannot spill water.
            List<BlockPos> cells = List.copyOf(owned.keySet());
            task = new AuxiliaryPlanAction("Remove owned refill pool blocks", Map.of(), cells, Map.of(), this::placed, this::removed)
                .guard(() -> changedOwnedBlock(c))
                .whenDone(() -> {
                    stage = Stage.DONE;
                    for (BlockPos pos : water.keySet()) c.auxiliaryFluidTargets.remove(pos);
                    try { java.nio.file.Files.deleteIfExists(ownershipFile); }
                    catch (java.io.IOException error) { persistenceProblem = "Pool is removed but its ownership file could not be deleted: " + error.getMessage(); }
                });
        }
        return stage == Stage.PLUGGING || stage == Stage.REMOVING ? task : null;
    }

    final class ReadyAction extends Action {
        private int started = -1;
        ReadyAction() {
            super(-5, new Plan.PlanStep(Plan.StepType.PLACE, new Pos(0, 0, 0), -1, Phase.FLUIDS, null,
                false, false, null, null, 0, 0, 0, null, "refill pool settling"), BlockPos.ORIGIN, null);
        }
        @Override String describe() { return "Waiting for four real refill-pool sources"; }
        @Override void cancel(ExecContext c) { started = -1; }
        @Override Status tick(ExecContext c) {
            if (started < 0) started = c.tick;
            for (var entry : owned.entrySet()) if (StateMatch.finalDifference(entry.getValue(), c.state(entry.getKey())) != null)
                return Status.fail("WATER_POOL_CHANGED", "An owned pool wall changed at " + entry.getKey().toShortString());
            boolean full = true;
            for (BlockPos pos : water.keySet()) if (!WaterRefillSites.regenerates(c.mc.world, pos)) { full = false; break; }
            if (full) { stage = Stage.READY; task = null; save(); return Status.done("four source cells actually regenerated from two diagonal seed buckets"); }
            if (c.tick - started > 400) return Status.fail("WATER_POOL", "The pool did not create four actual sources; check the server's water-source conversion rule");
            return Status.RUNNING;
        }
    }
}
