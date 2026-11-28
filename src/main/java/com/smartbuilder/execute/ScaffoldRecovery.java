package com.smartbuilder.execute;

import com.smartbuilder.planner.Plan;
import com.smartbuilder.planner.PlanInput;
import com.smartbuilder.planner.Pos;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** Bounds stock recovery independently of scaffold operations and replanning. */
final class ScaffoldRecovery {
    enum StockNext { READY, FETCH, COLLECT, RECOVER }
    enum PartialNext { BREAK, CONTINUE, FULL_CLEANUP }

    record Partial(int stockGoal, int breakLimit) {
        static Partial start(int needed, int carried, int standing) {
            // Try up to two extra breaks for drops that miss the platform.
            return new Partial(needed + 1, Math.min(standing - 1, needed - carried + 3));
        }

        PartialNext next(int carried, int stepsDone, boolean ownedBreakAvailable) {
            if (carried >= stockGoal) return PartialNext.CONTINUE;
            return stepsDone < breakLimit && ownedBreakAvailable ? PartialNext.BREAK : PartialNext.FULL_CLEANUP;
        }
    }

    static boolean canContinue(boolean validated, boolean allTargetsPlanned, int needed, int carried) {
        return validated && allTargetsPlanned && carried >= needed;
    }

    /** The old plan supplies a preference. The independent check certifies
     * the reordered cleanup, including its way off the retained structure. */
    static Plan preferUnused(PlanInput input, Plan cleanup, Set<Pos> access, int limit) {
        if (limit <= 0 || access.isEmpty() || cleanup.startStand() == null) return cleanup;
        Set<Pos> owned = new HashSet<>(input.temps());
        var order = new ArrayList<>(cleanup.steps());
        boolean changed = false;
        int prefix = 0;
        for (int i = 0; i < order.size() && prefix < limit; i++) {
            var step = order.get(i);
            if (!owned.contains(step.pos()) || access.contains(step.pos())
                || step.type() != Plan.StepType.BREAK_TEMP || step.action() != Plan.Action.BREAK
                || !cleanup.startStand().equals(step.stand())) continue;
            if (i != prefix) {
                order.add(prefix, order.remove(i));
                changed = true;
            }
            prefix++;
        }
        return changed ? new Plan(order, cleanup.stats(), cleanup.log(), cleanup.startStand(), cleanup.groundStand()) : cleanup;
    }

    static boolean preferGroundPlan(boolean high, boolean cleanupOnly, int placements, int temporarySteps) {
        // Cleanup deliberately places no targets. Comparing its removal work
        // with zero placements discarded Slime's validated stock recovery.
        // The caller still rejects every independently invalid plan.
        return high && !cleanupOnly && temporarySteps > 8L * placements + 100;
    }

    /** Dropped items are not a shortage while real storage can supply them.
     * Unknown marked sources must be inspected before making that claim. */
    static StockNext stockNext(int needed, int carried, int stored, int unknownSources, boolean canCollect) {
        if (needed <= carried) return StockNext.READY;
        if (stored > 0 || unknownSources > 0) return StockNext.FETCH;
        return canCollect ? StockNext.COLLECT : StockNext.RECOVER;
    }

    private int attempts;
    private boolean groundPickupTried;

    /** Allow one reserve top-up per visit, even if the next few placements are already funded. */
    boolean collectGroundReserve(int goal, int carried, boolean canCollect) {
        if (groundPickupTried || carried >= goal || !canCollect) return false;
        groundPickupTried = true;
        return true;
    }

    void leftGround() { groundPickupTried = false; }

    boolean descend(int needed, int carried, boolean elevated, boolean recoverable) {
        if (needed <= carried || !elevated || !recoverable || attempts >= 3) return false;
        attempts++;
        return true;
    }

    // Building/removing another temporary pillar must never renew this budget.
    void targetProgress() { attempts = 0; }
}
