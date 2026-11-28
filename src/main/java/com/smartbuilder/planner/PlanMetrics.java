package com.smartbuilder.planner;

import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;

import java.util.HashSet;
import java.util.Set;

/**
 * How much WORK a plan is for the player, computed from its steps alone (so the planner, planFile, /sb plan and the tests all
 * report the same numbers). These measure efficiency, not correctness - the validator does correctness.
 *
 * @param placed            target blocks placed
 * @param tempSteps         temporary-block steps (placed + broken)
 * @param totalSteps        all steps (MANUAL included)
 * @param peakScaffold      most temporary blocks in the world at the same time; carried stock is covered by ScaffoldBudget
 * @param standChanges      how often the player moves to another standing spot between two steps
 * @param walkDistance      rough walking distance in blocks (straight line between successive standing spots, climbing counted)
 * @param maxClimb          highest standing spot above the start, in blocks
 * @param jumpPlacements    pillar-up steps (jump and place under the feet)
 * @param breakBelow        pillar-down steps (break the block under the feet)
 * @param rebuiltScaffold   temporary blocks placed in a cell that already had one earlier (a scaffold built twice)
 * @param estimatedSeconds  rough build time at the default speed (see {@link #estimateSeconds})
 */
public record PlanMetrics(int placed, int tempSteps, int totalSteps, int peakScaffold, int standChanges, double walkDistance,
                          int maxClimb, int jumpPlacements, int breakBelow, int rebuiltScaffold, double estimatedSeconds) {

    // ---- the default speed the time estimate assumes (SmartBuilder module defaults: 1-3 ticks between clicks, walking speed)
    /** Aim + click + average pause between clicks (20 ticks = 1 s). */
    static final double CLICK_SECONDS = 0.35;
    /** Jump, place under the feet at the top of the jump, land. */
    static final double JUMP_PLACE_SECONDS = 0.6;
    /** Break a scaffold block (dirt by hand: 0.75 s) and aim at it. */
    static final double BREAK_SECONDS = 0.95;
    /** Walking speed, blocks per second (vanilla walking 4.317; sprinting is not assumed). */
    static final double WALK_SPEED = 4.3;
    /** A riser placement includes a short crouched approach and return. */
    static final double SNEAK_SPEED = 1.3;
    /** Stopping, turning and settling at a new standing spot. */
    static final double STAND_CHANGE_SECONDS = 0.4;

    /** Additional carried scaffold needed; early breaks recover existing owned blocks. */
    public static int remainingScaffold(java.util.List<PlanStep> steps, int from) {
        int balance = 0, peak = 0;
        for (int i = Math.max(0, from); i < steps.size(); i++) {
            StepType type = steps.get(i).type();
            if (type == StepType.PLACE_TEMP) peak = Math.max(peak, ++balance);
            else if (type == StepType.BREAK_TEMP) balance--;
        }
        return peak;
    }

    /** Stock needed before the next planned recovery opportunity. Broken items
     * are never credited here: the caller checks real inventory again afterward. */
    public static int scaffoldBeforeRecovery(java.util.List<PlanStep> steps, int from,
                                            java.util.function.ToIntFunction<PlanStep> otherNeed) {
        int needed = 0;
        for (int i = Math.max(0, from); i < steps.size(); i++) {
            PlanStep step = steps.get(i);
            if (step.type() == StepType.BREAK_TEMP) break;
            if (step.type() == StepType.PLACE_TEMP) needed++;
            else needed += Math.max(0, otherNeed.applyAsInt(step));
        }
        return needed;
    }

    public static int scaffoldWithReserve(int peak, int reserve) {
        return peak > 0 ? peak + reserve : 0;
    }

    public static PlanMetrics of(Plan plan) {
        Pos start = plan.startStand();
        int placed = 0, temp = 0, peak = 0, inWorld = 0, changes = 0, climb = 0, jumps = 0, below = 0, rebuilt = 0;
        double walk = 0, edgeWalk = 0;
        Pos prev = start;
        Set<Pos> tempCells = new HashSet<>();
        for (PlanStep s : plan.steps()) {
            if (s.type() == StepType.MANUAL) continue;
            if (s.type() == StepType.PLACE || s.type() == StepType.WATERLOG) placed++;
            if (s.type() == StepType.PLACE_TEMP) {
                temp++;
                inWorld++;
                peak = Math.max(peak, inWorld);
                if (!tempCells.add(s.pos())) rebuilt++;
            }
            if (s.type() == StepType.BREAK_TEMP) {
                temp++;
                inWorld--;
            }
            switch (s.action()) {
                case JUMP_PLACE_BELOW -> jumps++;
                case BREAK_BELOW -> below++;
                default -> { }
            }
            Pos st = s.stand();
            if (st != null) {
                if (s.edge()) edgeWalk += 2 * Math.hypot(s.px() - st.x() - .5, s.pz() - st.z() - .5);
                // a pillar step moves the player by itself (up with the new block / down after breaking): not a walk to a new spot
                boolean pillarMove = s.action() == Plan.Action.JUMP_PLACE_BELOW || s.action() == Plan.Action.BREAK_BELOW;
                if (prev != null && !st.equals(prev) && !pillarMove) {
                    changes++;
                    double dx = st.x() - prev.x(), dz = st.z() - prev.z();
                    walk += Math.sqrt(dx * dx + dz * dz) + Math.abs(st.y() - prev.y());
                }
                if (start != null) climb = Math.max(climb, st.y() - start.y());
                // where the player is after the step
                if (s.action() == Plan.Action.JUMP_PLACE_BELOW) prev = s.pos();
                else if (s.action() == Plan.Action.BREAK_BELOW) prev = new Pos(s.pos().x(), s.pos().y() - 1, s.pos().z());
                else prev = st;
            }
        }
        int total = plan.steps().size();
        double seconds = estimateSeconds(placed, temp, jumps, below, changes, walk, plan) + edgeWalk / SNEAK_SPEED;
        return new PlanMetrics(placed, temp, total, peak, changes, walk + edgeWalk, climb, jumps, below, rebuilt, seconds);
    }

    /** Clicks, jump-placements and breaks at their typical duration, plus walking and settling at each new spot. */
    private static double estimateSeconds(int placed, int temp, int jumps, int below, int changes, double walk, Plan plan) {
        int clicks = 0, breaks = 0;
        for (PlanStep s : plan.steps()) {
            switch (s.action()) {
                case CLICK -> clicks++;
                case BREAK, BREAK_BELOW, MINE -> breaks++;
                default -> { }
            }
        }
        return clicks * CLICK_SECONDS + jumps * JUMP_PLACE_SECONDS + breaks * BREAK_SECONDS + walk / WALK_SPEED + changes * STAND_CHANGE_SECONDS;
    }

    /**
     * Total degrees the view turns between one click of the plan and the next (the eye estimated at the stand's centre, feet on the floor
     * cell's top): a measure of how much the aim swings, which the planner's turn price ({@link PlannerConfig.Efficiency#turn}) keeps down.
     */
    public static double turnDegrees(Plan plan) {
        double[] prev = null;
        double total = 0;
        for (PlanStep s : plan.steps()) {
            if (s.stand() == null || Double.isNaN(s.px()) || s.type() == StepType.MANUAL) continue;
            double ey = s.stand().y() + 1.0 + (s.jump() ? PlayerModel.PILLAR_FEET_ABOVE_FLOOR : 0) + (s.sneak() ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
            double x = s.hx() - s.px(), y = s.hy() - ey, z = s.hz() - s.pz(), len = Math.sqrt(x * x + y * y + z * z);
            if (len < 1e-9) continue;
            double[] v = {x / len, y / len, z / len};
            if (prev != null) total += Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, prev[0] * v[0] + prev[1] * v[1] + prev[2] * v[2]))));
            prev = v;
        }
        return total;
    }

    /** "12 min 30 s" */
    public String timeText() {
        long s = Math.round(estimatedSeconds);
        return s >= 60 ? (s / 60) + " min " + (s % 60) + " s" : s + " s";
    }
}
