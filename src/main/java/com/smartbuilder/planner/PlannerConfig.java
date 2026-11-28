package com.smartbuilder.planner;

/**
 * Planner settings. Every search is bounded: when a budget runs out the planner emits MANUAL steps instead of looping.
 *
 * @param reachMargin     safety margin subtracted from the 4.5 block reach (default 0.25)
 * @param maxDrop         largest walkable drop, in blocks
 * @param backtrackDepth  how many decisions a dead end may undo (K)
 * @param maxBacktracks   total dead-end recoveries allowed in one plan
 * @param maxSteps        hard cap on plan length
 * @param maxMillis       wall-clock budget for the whole plan
 * @param maxPillar       tallest temporary pillar the planner may build
 * @param margin          cells of open space added around the build (the player can walk there)
 * @param seed            tie-break seed: same input + seed = same plan
 * @param phaseOverride   allow a later-phase block to be placed early when feasibility needs it
 * @param efficiency      how the planner weighs the player's work when it has a choice
 * @param clearMode       what happens to terrain and other blocks in the way inside the build boxes (Stage 5): {@link ClearMode}
 * @param breakWrong      a target cell that holds a DIFFERENT block may have that block broken and the right one placed (setting
 *                        "allow-break-wrong-blocks"); off = such a target is MANUAL
 * @param maxClear        the most cells the plan will clear: more than this and the planner refuses (a mountain, an ocean): safety, not a limit of
 *                        the algorithm
 * @param confirmTnt      the owner typed {@code /sb start confirm-tnt}: TNT may be placed (last, and only where nothing could power it); without it
 *                        every TNT block of the schematic is left to the owner (MANUAL, UNSAFE_REDSTONE)
 * @param allowPits       the temporary pit technique (Stage 6): dig a pit next to a block whose look is impossible from ground level, stand in it,
 *                        place the block and fill the pit again (setting "allow-pits")
 * @param redstoneGuard   the hard redstone rules (Stage 6, {@link RedstoneGuard}); switching them off exists only for the tests that prove the rules
 *                        are what keeps a build from firing
 */
public record PlannerConfig(double reachMargin, int maxDrop, int backtrackDepth, int maxBacktracks, int maxSteps,
                            long maxMillis, int maxPillar, int margin, long seed, boolean phaseOverride, Efficiency efficiency,
                            ClearMode clearMode, boolean breakWrong, int maxClear, boolean confirmTnt, boolean allowPits, boolean redstoneGuard) {

    /**
     * What the plan does about blocks that stand in the schematic's AIR cells (inside the enabled placement boxes), Stage 5.
     * OFF: nothing is cleared (only WRONG blocks in target cells are replaced, if allowed). IN_THE_WAY: only what the plan really needs is cleared -
     * the cells it stands in, walks through, looks through, and the target cells (Stage 6, {@link InTheWay}). FULL: every air cell of the boxes is
     * emptied (the default). Nothing below the schematic's lowest layer or outside its boxes is ever cleared for good: only temporary changes, restored.
     */
    public enum ClearMode { OFF, IN_THE_WAY, FULL }

    /** Old callers: the same settings with the default clearing (FULL, wrong blocks may be broken, at most 4000 cells). */
    public PlannerConfig(double reachMargin, int maxDrop, int backtrackDepth, int maxBacktracks, int maxSteps, long maxMillis, int maxPillar,
                         int margin, long seed, boolean phaseOverride, Efficiency efficiency) {
        this(reachMargin, maxDrop, backtrackDepth, maxBacktracks, maxSteps, maxMillis, maxPillar, margin, seed, phaseOverride, efficiency,
            ClearMode.FULL, true, DEFAULT_MAX_CLEAR, false, true, true);
    }

    public static final int DEFAULT_MAX_CLEAR = 4000;

    /**
     * Costs the planner compares when it has several legal next blocks (and several places for a scaffold pillar). Only the ORDER of
     * legal steps changes with these; every step is still checked by the commit rule, so they can never make a plan wrong.
     *
     * @param newTemp  per temporary block that has to be placed (and later broken again) - high
     * @param descend  per temporary block the player must break under his feet to get down to where the step is done - high,
     *                 because a pillar he leaves may have to be built again
     * @param stand    moving to another standing spot at all - medium
     * @param height   per block of height change - medium
     * @param walk     per block walked - low
     * @param order    per place further back in the normal order (bottom-up, inside-out, phases) - keeps that order as a tie-breaker
     * @param window   how many of the next candidates are compared (the bounded look-ahead)
     * @param turn     per degree the view has to turn from the previous click to this one (from the same spot; a quarter of it when
     *                 the player walks to another spot, where he turns on the way) - a person does not swing the view back and forth,
     *                 so of several clicks he can make from here he takes the one nearest to where he is looking
     */
    public record Efficiency(double newTemp, double descend, double stand, double height, double walk, double order, int window, double turn) {
        /** Without the turn price (the old form). */
        public Efficiency(double newTemp, double descend, double stand, double height, double walk, double order, int window) {
            this(newTemp, descend, stand, height, walk, order, window, 0);
        }

        /**
         * The turn price is OFF by default: measured on the two real schematics (LESSONS.md section 9) a price of 0.1 per degree lowers the
         * farm's total turning by 18 % but adds 40 % more standing-spot changes, changes nothing on the brewer, and a price of 0.04 made the
         * "hollow sealed box" scenario leave 3 blocks for the player (a different order finds a dead end the search cannot leave). The
         * click solver already takes, among the clicks that work from where the player stands, the one nearest to where he looks.
         */
        public static Efficiency defaults() {
            return new Efficiency(25, 20, 3, 2, 0.5, 1, 12, 0);
        }

        public Efficiency withTurn(double v) {
            return new Efficiency(newTemp, descend, stand, height, walk, order, window, v);
        }
    }

    /**
     * The ONE reach margin (the SmartBuilder module's "reach-margin" setting defaults to it; planner, validator, click re-solver and
     * executor all use {@link #effectiveReach()} of the same config). Vanilla 1.21.1: the attribute {@code player.block_interaction_range}
     * is 4.5 ({@code EntityAttributes.PLAYER_BLOCK_INTERACTION_RANGE}); the client picks blocks up to that distance from the eye along the
     * view ray ({@code GameRenderer.findCrosshairTarget}); the server accepts a click if the block's box is within 4.5 + 1.0 of the eye
     * ({@code ServerPlayNetworkHandler.onPlayerInteractBlock} -> {@code canInteractWithBlockAt(pos, 1.0)}). Clicking at most 4.25 from
     * the eye (to the exact hit point) is therefore always something a hand-played client does, with 0.25 to spare for rounding and
     * for anti-cheat plugins that measure from the previous tick's position or to a block corner.
     */
    public static final double DEFAULT_REACH_MARGIN = 0.25;

    public static PlannerConfig defaults() {
        return new PlannerConfig(DEFAULT_REACH_MARGIN, 3, 8, 60, 2_000_000, 120_000, 20, 4, 1L, true, Efficiency.defaults(), ClearMode.FULL, true,
            DEFAULT_MAX_CLEAR, false, true, true);
    }

    public PlannerConfig withReachMargin(double v) {
        return new PlannerConfig(v, maxDrop, backtrackDepth, maxBacktracks, maxSteps, maxMillis, maxPillar, margin, seed, phaseOverride, efficiency, clearMode, breakWrong, maxClear, confirmTnt, allowPits, redstoneGuard);
    }

    public PlannerConfig withMaxMillis(long v) {
        return new PlannerConfig(reachMargin, maxDrop, backtrackDepth, maxBacktracks, maxSteps, v, maxPillar, margin, seed, phaseOverride, efficiency, clearMode, breakWrong, maxClear, confirmTnt, allowPits, redstoneGuard);
    }

    public PlannerConfig withSeed(long v) {
        return new PlannerConfig(reachMargin, maxDrop, backtrackDepth, maxBacktracks, maxSteps, maxMillis, maxPillar, margin, v, phaseOverride, efficiency, clearMode, breakWrong, maxClear, confirmTnt, allowPits, redstoneGuard);
    }

    public PlannerConfig withMaxBacktracks(int v) {
        return new PlannerConfig(reachMargin, maxDrop, backtrackDepth, v, maxSteps, maxMillis, maxPillar, margin, seed, phaseOverride, efficiency, clearMode, breakWrong, maxClear, confirmTnt, allowPits, redstoneGuard);
    }

    public PlannerConfig withPhaseOverride(boolean v) {
        return new PlannerConfig(reachMargin, maxDrop, backtrackDepth, maxBacktracks, maxSteps, maxMillis, maxPillar, margin, seed, v, efficiency, clearMode, breakWrong, maxClear, confirmTnt, allowPits, redstoneGuard);
    }

    public PlannerConfig withEfficiency(Efficiency v) {
        return new PlannerConfig(reachMargin, maxDrop, backtrackDepth, maxBacktracks, maxSteps, maxMillis, maxPillar, margin, seed, phaseOverride, v, clearMode, breakWrong, maxClear, confirmTnt, allowPits, redstoneGuard);
    }

    public PlannerConfig withClearMode(ClearMode v) {
        return new PlannerConfig(reachMargin, maxDrop, backtrackDepth, maxBacktracks, maxSteps, maxMillis, maxPillar, margin, seed, phaseOverride, efficiency, v, breakWrong, maxClear, confirmTnt, allowPits, redstoneGuard);
    }

    public PlannerConfig withBreakWrong(boolean v) {
        return new PlannerConfig(reachMargin, maxDrop, backtrackDepth, maxBacktracks, maxSteps, maxMillis, maxPillar, margin, seed, phaseOverride, efficiency, clearMode, v, maxClear, confirmTnt, allowPits, redstoneGuard);
    }

    public PlannerConfig withMaxClear(int v) {
        return new PlannerConfig(reachMargin, maxDrop, backtrackDepth, maxBacktracks, maxSteps, maxMillis, maxPillar, margin, seed, phaseOverride, efficiency, clearMode, breakWrong, v, confirmTnt, allowPits, redstoneGuard);
    }

    public PlannerConfig withConfirmTnt(boolean v) {
        return new PlannerConfig(reachMargin, maxDrop, backtrackDepth, maxBacktracks, maxSteps, maxMillis, maxPillar, margin, seed, phaseOverride, efficiency, clearMode, breakWrong, maxClear, v, allowPits, redstoneGuard);
    }

    public PlannerConfig withAllowPits(boolean v) {
        return new PlannerConfig(reachMargin, maxDrop, backtrackDepth, maxBacktracks, maxSteps, maxMillis, maxPillar, margin, seed, phaseOverride, efficiency, clearMode, breakWrong, maxClear, confirmTnt, v, redstoneGuard);
    }

    public PlannerConfig withRedstoneGuard(boolean v) {
        return new PlannerConfig(reachMargin, maxDrop, backtrackDepth, maxBacktracks, maxSteps, maxMillis, maxPillar, margin, seed, phaseOverride, efficiency, clearMode, breakWrong, maxClear, confirmTnt, allowPits, v);
    }

    public double effectiveReach() {
        return PlayerModel.REACH - reachMargin;
    }
}
