package com.smartbuilder.execute;

import com.smartbuilder.export.PlanExporter;
import com.smartbuilder.planner.Phase;
import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.Planner;
import com.smartbuilder.planner.PlannerConfig;
import com.smartbuilder.planner.Pos;
import com.smartbuilder.planner.validate.PlanValidator;
import com.smartbuilder.schematic.TargetBlock;
import com.smartbuilder.schematic.TargetSet;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/** A separately validated auxiliary job that keeps the schematic's saved step index intact. */
final class AuxiliaryPlanAction extends Action {
    private final String purpose;
    private final Map<BlockPos, BlockState> wanted;
    private final List<BlockPos> clear;
    private final Map<BlockPos, BlockState> expectedFluids;
    private final BiConsumer<BlockPos, BlockState> placed;
    private final java.util.function.Consumer<BlockPos> removed;
    private boolean requested;
    private volatile Plan plan;
    private volatile String problem;
    private Action child;
    private int cursor, start = -1;
    private Runnable completion = () -> { };
    private java.util.function.Supplier<String> guard = () -> null;

    AuxiliaryPlanAction whenDone(Runnable callback) { completion = callback; return this; }
    void completed() { completion.run(); }
    AuxiliaryPlanAction guard(java.util.function.Supplier<String> check) { guard = check; return this; }

    AuxiliaryPlanAction(String purpose, Map<BlockPos, BlockState> wanted, List<BlockPos> clear,
                        Map<BlockPos, BlockState> expectedFluids, BiConsumer<BlockPos, BlockState> placed,
                        java.util.function.Consumer<BlockPos> removed) {
        super(-5, new Plan.PlanStep(Plan.StepType.PLACE, new Pos(0, 0, 0), -1, Phase.FLUIDS,
            null, false, false, null, null, 0, 0, 0, null, purpose), BlockPos.ORIGIN, null);
        this.purpose = purpose; this.wanted = Map.copyOf(wanted); this.clear = List.copyOf(clear);
        this.expectedFluids = Map.copyOf(expectedFluids); this.placed = placed; this.removed = removed;
    }

    @Override String describe() { return purpose + (plan == null ? " (planning)" : " " + cursor + "/" + plan.steps().size()); }
    @Override String phaseName() { return child == null ? "PLAN" : child.phaseName(); }

    @Override Status tick(ExecContext c) {
        rec.ticks++;
        String refusal = guard.get();
        if (refusal != null) return Status.fail("AUXILIARY_OWNERSHIP", refusal);
        if (start < 0) start = c.tick;
        if (c.tick - start > 6000) return Status.fail("AUXILIARY_TIMEOUT", purpose + " exceeded five minutes");
        if (!requested) requestPlan(c);
        if (problem != null) return Status.fail("AUXILIARY_PLAN", purpose + ": " + problem);
        if (plan == null) return Status.RUNNING;
        c.auxiliaryFluidTargets.putAll(expectedFluids);
        if (child == null) {
            if (cursor == plan.steps().size()) return Status.done(purpose + " finished");
            var step = plan.steps().get(cursor);
            BlockPos at = RefillPoolSite.block(step.pos());
            boolean temporary = step.type() == Plan.StepType.PLACE_TEMP;
            BlockState state = temporary ? c.scaffold.getDefaultState() : wanted.get(at);
            child = switch (step.action()) {
                case CLICK -> new PlaceAction(-5, step, at, state, temporary).withPlacementCheck(c)
                    .recordPlacement((position, value) -> { if (!temporary) placed.accept(position, value); });
                case JUMP_PLACE_BELOW -> new JumpPlaceAction(-5, step, at, state, temporary);
                case BREAK -> new BreakAction(-5, step, at, c.state(at), false);
                case BREAK_BELOW -> new BreakAction(-5, step, at, c.state(at), true);
                case MINE -> new BreakWorldAction(-5, step, at, c.state(at));
                default -> null;
            };
            if (child == null) return Status.fail("AUXILIARY_PLAN", "Unsupported auxiliary step: " + step);
        }
        Status status = child.tick(c);
        hint = child.hint;
        neededItem = child.neededItem;
        if (status.kind() == Status.Kind.DONE) {
            var step = plan.steps().get(cursor);
            com.smartbuilder.SmartBuilder.buildLog().info(purpose + ": " + child.rec.line(-5, step, child.pos, child.target, status.message()));
            if (step.type() == Plan.StepType.PLACE && child.target != null) placed.accept(child.pos, child.target);
            if (step.type() == Plan.StepType.BREAK_WORLD) removed.accept(child.pos);
            child = null;
            cursor++;
            return Status.RUNNING;
        }
        if (status.kind() == Status.Kind.REPLAN) return Status.fail("AUXILIARY_CHANGED", purpose + ": " + status.message());
        return status;
    }

    private void requestPlan(ExecContext c) {
        requested = true;
        List<TargetBlock> targets = new ArrayList<>();
        wanted.forEach((pos, state) -> targets.add(new TargetBlock(pos, state)));
        targets.sort(java.util.Comparator.comparingInt((TargetBlock t) -> t.pos().getY())
            .thenComparingInt(t -> t.pos().getZ()).thenComparingInt(t -> t.pos().getX()));
        var set = new TargetSet(targets, null, null, List.of(), 0, 0, true, false);
        var exported = PlanExporter.build(purpose, set, c.mc.world, c.player().getBlockPos(), clear, Set.of(), List.of(),
            PlannerConfig.ClearMode.OFF, List.of(), List.of(), expectedFluids);
        // alsoInclude enlarges the snapshot AND records old scaffold. These are
        // owned ordinary walls to clear, not the schematic's scaffold ledger.
        var data = clear.isEmpty() ? exported.data() : exported.data().withTemps(List.of()).withClearing(
            clear.stream().map(p -> new Pos(p.getX(), p.getY(), p.getZ())).toList(),
            clear.stream().map(p -> new Pos(p.getX(), p.getY(), p.getZ())).toList(), List.of());
        PlannerConfig config = com.smartbuilder.config.SbConfig.get().plannerConfig().withClearMode(
            clear.isEmpty() ? PlannerConfig.ClearMode.OFF : PlannerConfig.ClearMode.FULL);
        Thread worker = new Thread(() -> {
            try {
                PlanInput input = data.toPlanInput(config);
                Plan computed = new Planner(input).plan();
                var validation = PlanValidator.validate(input, computed);
                if (!validation.ok() || !computed.manualSteps().isEmpty()) {
                    problem = "independent validation " + validation.errors() + "; manual steps " + computed.manualSteps();
                } else plan = computed;
            } catch (Throwable error) { problem = error.getClass().getSimpleName() + ": " + error.getMessage(); }
        }, "SmartBuilder auxiliary planner");
        worker.setDaemon(true); worker.setPriority(Thread.MIN_PRIORITY); worker.start();
    }

    // BuildSession also calls cancel when a menu pauses the build. Keep the
    // validated job and its cursor; stopping discards the session's action.
    @Override void cancel(ExecContext c) {
        if (child != null) child.cancel(c);
        start = -1; // time spent paused is not an auxiliary execution timeout
    }
}
