package com.smartbuilder.planner;

import java.util.List;

/** The planner's output: ordered steps, statistics and a human-readable log of warnings (PHASE_OVERRIDE, backtracks...). */
public record Plan(List<PlanStep> steps, Stats stats, List<String> log, Pos startStand, Pos groundStand) {

    public Plan(List<PlanStep> steps, Stats stats, List<String> log, Pos startStand) {
        this(steps, stats, log, startStand, startStand);
    }

    public enum StepType {
        PLACE, PLACE_TEMP, BREAK_TEMP, MANUAL,
        /** Install a waterloggable block dry while its placement corridor is open. */
        PLACE_DRY,
        /** Fill that installed block by clicking its own visible surface. */
        WATERLOG,
        /** A real water-bucket click before an aquatic item occupies this target cell. */
        PREPARE_WATER,
        /** Stage 5: mine a block of the REAL world - a wrong block in a target cell, terrain the plan clears, or a temporary opening ({@link BreakKind}). */
        BREAK_WORLD,
        /** Stage 5: put back the block a temporary opening (a pit dug to reach a spot) removed, so nothing outside the build stays changed. */
        RESTORE;

        public boolean consumesMaterials() {
            return this == PLACE || this == PREPARE_WATER || this == PLACE_DRY || this == WATERLOG;
        }

        public boolean finishesTarget() { return this == PLACE || this == WATERLOG; }
    }

    /** Why a block of the real world is broken (Stage 5). */
    public enum BreakKind {
        /** the target cell holds a different block: it goes, the right one is placed */
        WRONG,
        /** the schematic has AIR there ("Clear area"): terrain, plants, fluids sealed by a scaffold block... */
        CLEAR,
        /** it would fall or drop into the build when what holds it goes (sand above a cleared cell): cleared too, top first */
        COLLATERAL,
        /** a temporary opening (a pit, a path the walker cannot go around): restored at the end */
        OPEN
    }

    /**
     * Why a block could not be planned. A ROOT reason describes the block's own problem; {@link #BLOCKED_BY} means the block
     * itself would be fine, but it needs another MANUAL block first (see {@link PlanStep#blockedBy()}).
     */
    public enum ManualReason {
        UNREACHABLE, NO_FACE, NO_LOS, ENCLOSED, SUPPORT_MISSING, BUDGET_EXCEEDED, OCCUPIED, ATTACH_MISSING,
        /** reachable and visible, but no stand / sneak / position / order gives the look direction or facing the state needs */
        ORIENTATION_IMPOSSIBLE,
        /** it depends on other MANUAL blocks (listed in blockedBy): place those by hand first */
        BLOCKED_BY,
        /** Stage 5: another block is in its cell and cannot be broken (unbreakable, no tool that can mine it, a protected container, breaking is off) */
        UNBREAKABLE,
        /** Stage 5: a block that has to be cleared cannot be reached or seen from anywhere the player can stand */
        CLEAR_UNREACHABLE,
        /** Stage 5: breaking it would let water or lava flow in, and nothing seals it */
        WOULD_FLOOD,
        /** Stage 5: a block that stays (sand, a torch, a correct target) rests on or hangs on it: breaking it would drop that block */
        HOLDS_UP,
        /** Stage 5: a redstone rule cannot be kept (an observer or a piston would fire while the build is unfinished): the blocks are listed */
        UNSAFE_REDSTONE,
        /** Stage 5 task 4: placing this fluid source, or waterlogging this block, would leak (simulated with vanilla's own flow rules,
         * {@link FluidFlow}) into a cell the schematic did not put fluid in; the note names the escape cell(s). Judged against the
         * FINISHED structure and never retried (the second-chance pass skips it, LESSONS.md S5-7): nothing built later can change it. */
        FLUID_ESCAPE
    }

    /**
     * One step.
     *
     * @param pos       the cell placed / broken (MANUAL: the block that cannot be planned)
     * @param stand     the FLOOR cell the player stands on (the block under the feet); null for MANUAL
     * @param px        exact x of the player's centre (inside the stand column: from stand.x + 0.3 to stand.x + 0.7), NaN for MANUAL
     * @param pz        exact z of the player's centre, NaN for MANUAL
     * @param sneak     the player sneaks (eye {@link PlayerModel#EYE_SNEAK} instead of {@link PlayerModel#EYE_STAND})
     * @param jump      the player is jumping (pillaring): feet {@link PlayerModel#PILLAR_FEET_ABOVE_FLOOR} above the floor top
     * @param neighbor  the block clicked (PLACE / PLACE_TEMP); null otherwise
     * @param face      the side of the clicked block that was hit (BREAK_TEMP: the side of {@code pos} that was hit)
     * @param hx        hit point in world coordinates (the player looks from his eye straight at it)
     * @param blockedBy MANUAL only: the MANUAL blocks this one needs first (empty for a root problem)
     */
    public record PlanStep(StepType type, Pos pos, int stateId, Phase phase, Pos stand, double px, double pz, boolean sneak, boolean jump,
                           Pos neighbor, Face face, double hx, double hy, double hz, ManualReason reason, String note, List<Pos> blockedBy,
                           BreakKind breakKind, boolean edge) {

        public PlanStep {
            blockedBy = blockedBy == null ? List.of() : List.copyOf(blockedBy);
        }

        public PlanStep(StepType type, Pos pos, int stateId, Phase phase, Pos stand, double px, double pz, boolean sneak, boolean jump,
                        Pos neighbor, Face face, double hx, double hy, double hz, ManualReason reason, String note, List<Pos> blockedBy,
                        BreakKind breakKind) {
            this(type, pos, stateId, phase, stand, px, pz, sneak, jump, neighbor, face, hx, hy, hz, reason, note, blockedBy, breakKind, false);
        }

        /** A step without a break kind (everything before Stage 5). */
        public PlanStep(StepType type, Pos pos, int stateId, Phase phase, Pos stand, double px, double pz, boolean sneak, boolean jump,
                        Pos neighbor, Face face, double hx, double hy, double hz, ManualReason reason, String note, List<Pos> blockedBy) {
            this(type, pos, stateId, phase, stand, px, pz, sneak, jump, neighbor, face, hx, hy, hz, reason, note, blockedBy, null);
        }

        /** A step with the player in the middle of the stand cell (tests and old callers). */
        public PlanStep(StepType type, Pos pos, int stateId, Phase phase, Pos stand, boolean sneak, boolean jump,
                        Pos neighbor, Face face, double hx, double hy, double hz, ManualReason reason, String note) {
            this(type, pos, stateId, phase, stand, stand == null ? Double.NaN : stand.x() + 0.5, stand == null ? Double.NaN : stand.z() + 0.5,
                sneak, jump, neighbor, face, hx, hy, hz, reason, note, List.of(), null);
        }

        public static PlanStep manual(Pos pos, int stateId, Phase phase, ManualReason reason, String note) {
            return manual(pos, stateId, phase, reason, note, List.of());
        }

        public static PlanStep manual(Pos pos, int stateId, Phase phase, ManualReason reason, String note, List<Pos> blockedBy) {
            return new PlanStep(StepType.MANUAL, pos, stateId, phase, null, Double.NaN, Double.NaN, false, false, null, null, 0, 0, 0, reason, note, blockedBy, null);
        }

        /**
         * What the player physically does in this step (what the Stage 3/4 executor has to perform):
         * CLICK = place against a block's face from where he stands; JUMP_PLACE_BELOW = jump and, near the top of the jump, place the
         * block under his own feet (pillar up, he lands on it); BREAK = break a temporary block he looks at; BREAK_BELOW = break the
         * temporary block he stands on and drop onto the block below it (pillar down); NONE = MANUAL.
         */
        public Action action() {
            if (type == StepType.MANUAL) return Action.NONE;
            if (type == StepType.BREAK_WORLD) return Action.MINE;
            if (jump) return Action.JUMP_PLACE_BELOW;
            if (type == StepType.BREAK_TEMP) return stand != null && stand.equals(pos) ? Action.BREAK_BELOW : Action.BREAK;
            return Action.CLICK;
        }
    }

    /** See {@link PlanStep#action()}. {@code MINE} = break a block of the real world (Stage 5), from a stand, never the block under the feet. */
    public enum Action { CLICK, JUMP_PLACE_BELOW, BREAK, BREAK_BELOW, MINE, NONE }

    /** Numbers about the plan. */
    public record Stats(int steps, int placed, int temps, int overrides, int backtracks, int manual, long planningMillis,
                        int candidateChecks) {
    }

    public int count(StepType type) {
        int n = 0;
        for (PlanStep s : steps) if (s.type() == type) n++;
        return n;
    }

    public List<PlanStep> manualSteps() {
        return steps.stream().filter(s -> s.type() == StepType.MANUAL).toList();
    }
}
