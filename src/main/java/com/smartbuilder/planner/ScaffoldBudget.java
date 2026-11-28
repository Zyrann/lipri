package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.function.ToIntFunction;

/** Carried stock between visits to stable ground, in the independently replayed plan. */
public final class ScaffoldBudget {
    private final int[] remaining;
    private final Pos[] groundReturns;
    private final int peak;

    private ScaffoldBudget(int[] remaining, Pos[] groundReturns, int peak) {
        this.remaining = remaining;
        this.groundReturns = groundReturns;
        this.peak = peak;
    }

    public int before(int step) {
        return remaining[step];
    }

    public int peak() {
        return peak;
    }

    public Pos groundReturnBefore(int step) {
        return groundReturns[step];
    }

    /** The approach and a stable foundation one ordinary step above it are ground. */
    public static int highestGroundY(Plan plan) {
        return plan.groundStand() == null ? Integer.MIN_VALUE : plan.groundStand().y() + 1;
    }

    public static ScaffoldBudget of(Plan plan, Collection<Pos> inherited, int reserve,
                                    ToIntFunction<PlanStep> otherConsumption) {
        Set<Pos> owned = new HashSet<>(inherited);
        var steps = plan.steps();
        int groundY = highestGroundY(plan);
        boolean[] checkpoint = new boolean[steps.size() + 1];
        Pos[] groundReturns = new Pos[steps.size() + 1];
        boolean wasGround = onGround(plan.startStand(), groundY, owned);
        for (int i = 0; i < steps.size(); i++) {
            PlanStep step = steps.get(i);
            if (step.stand() == null) continue;
            boolean groundBefore = onGround(step.stand(), groundY, owned);
            if (groundBefore && !wasGround) {
                checkpoint[i] = true;
                groundReturns[i] = step.stand();
            }
            Pos after = step.stand();
            if (step.type() == StepType.PLACE_TEMP) owned.add(step.pos());
            if (step.type() == StepType.BREAK_TEMP) owned.remove(step.pos());
            if (step.action() == Plan.Action.JUMP_PLACE_BELOW) after = step.pos();
            if (step.action() == Plan.Action.BREAK_BELOW) after = step.pos().offset(Face.DOWN);
            wasGround = onGround(after, groundY, owned);
            if (wasGround && !groundBefore) checkpoint[i + 1] = true;
            // This is a pickup opportunity, never inventory credit. The
            // executor still needs a live walking route to the item and back.
            if (wasGround && step.type() == StepType.BREAK_TEMP && step.pos().y() <= groundY + 1) {
                checkpoint[i + 1] = true;
            }
        }
        boolean[] spendsScaffold = new boolean[steps.size() + 1];
        for (int first = 0, end; first < steps.size(); first = end) {
            boolean any = false;
            end = first;
            do {
                any |= steps.get(end++).type() == StepType.PLACE_TEMP;
            } while (end < steps.size() && !checkpoint[end]);
            if (any) java.util.Arrays.fill(spendsScaffold, first, end, true);
        }
        int[] remaining = new int[steps.size() + 1];
        int uses = 0;
        int peak = 0;
        for (int i = steps.size() - 1; i >= 0; i--) {
            if (checkpoint[i + 1]) uses = 0;
            PlanStep step = steps.get(i);
            if (spendsScaffold[i]) {
                uses += step.type() == StepType.PLACE_TEMP ? 1 : Math.max(0, otherConsumption.applyAsInt(step));
            }
            // A broken block earns no credit in the air. At the next ground
            // checkpoint the executor can walk to actual drops and back.
            remaining[i] = uses == 0 ? 0 : uses + Math.max(1, reserve);
            peak = Math.max(peak, remaining[i]);
        }
        return new ScaffoldBudget(remaining, groundReturns, peak);
    }

    private static boolean onGround(Pos stand, int groundY, Set<Pos> owned) {
        return stand != null && stand.y() <= groundY && !owned.contains(stand);
    }
}
