package com.smartbuilder.walk;

/**
 * How the builder moves, turns and clicks. There is ONE style, the careful one ({@link #CAREFUL}); the owner decided to drop the faster
 * profiles (FAST, NORMAL) and the AUTO choice between them, so a build looks and behaves the same in single-player and on a server with an
 * anti-cheat. ALL tunable numbers of movement, turning and clicking live here, in one place: to change how the builder behaves, change this
 * file only.
 *
 * <p>Nothing here leaves what a vanilla player can physically do (walk 4.3 blocks/s, jump one block, turn the mouse, click once per tick):
 * moderate turning (a hand's speed, see {@link #turnSeconds}), one click every 1-2 ticks, no sprinting, a short settle time at every spot,
 * only our own walker. (The record and the follower still support other numbers - the unit tests run the walker with faster ones to make
 * sure it does not only work for this one set - but no other set is shipped.)
 *
 * @param name               shown on the HUD and in the log
 * @param turnDegPerTick     the typical average turn speed in degrees per tick (informational: shown in the log; the timing of a turn comes
 *                           from the Fitts fields below and the two limits, see {@link #turnSeconds})
 * @param turnVariation      how much the duration of each whole turn varies from turn to turn (a fraction: 0.1 = plus or minus 10%);
 *                           never noise inside a turn
 * @param minTurnSeconds     the shortest an aim takes, however small the angle (a one-degree correction is not an instant snap)
 * @param headSpring         how tightly the view follows the direction of the path while walking (per second: 12 = a lag of about
 *                           a twelfth of a second, no overshoot)
 * @param minClickDelayTicks shortest pause between two clicks (20 ticks = 1 s)
 * @param maxClickDelayTicks longest pause between two clicks (a random pause in between is used)
 * @param sprint             may sprint (only on flat, straight, edge-free runs of at least {@code sprintMinRun} blocks, never when
 *                           the hunger bar is too low, never near a jump, drop, corner or the final approach)
 * @param sprintMinRun       shortest straight run (blocks) on which sprinting starts
 * @param arrivalTolerance   how close (blocks, horizontally) to the exact planned point the player stops. One more step of walking
 *                           moves a stopped player 0.216 blocks, so a stop by letting go at the right moment is good to 0.108 at
 *                           the worst; 0.11 means walking stops need no correction at all (the click is solved from wherever he
 *                           stands, and an exact spot is walked to separately with a much tighter tolerance)
 * @param settleTicks        ticks the player stands still at a new spot before the next click
 * @param lookahead          NOT USED since Task B (kept so the record keeps its shape): the body now steers to a point
 *                           {@code PathFollower.MOVE_AHEAD} ahead and the view looks {@code PathFollower.VIEW_AHEAD_MIN..MAX} blocks ahead
 * @param stuckTicks         no progress along the route for this long counts as stuck (60 ticks = 3 s)
 * @param fittsA             Fitts's law, the constant part of a turn's duration (seconds): {@code T = a + b * log2(1 + D / W)}. A person's
 *                           small correction is quick, a big turn takes longer, and the growth is logarithmic, not linear.
 * @param fittsB             seconds per "bit" of difficulty ({@code log2(1 + D / W)})
 * @param fittsWidthDeg      the effective width W of the thing aimed at, in degrees (a block seen from a few blocks away is about 4 degrees)
 * @param maxTurnSpeed       peak angular speed of the view (degrees per SECOND, so the frame rate does not matter). At 60 fps a frame moves
 *                           the view at most maxTurnSpeed / 60 degrees: 4.5 for CAREFUL
 * @param maxTurnAccel       peak angular acceleration of the view (degrees per second squared)
 */
public record MovementProfile(String name, double turnDegPerTick, double turnVariation, double minTurnSeconds, double headSpring,
                              int minClickDelayTicks, int maxClickDelayTicks, boolean sprint, double sprintMinRun, double arrivalTolerance,
                              int settleTicks, double lookahead, int stuckTicks,
                              double fittsA, double fittsB, double fittsWidthDeg, double maxTurnSpeed, double maxTurnAccel) {

    /**
     * The old 13-value form (tests): no Fitts growth, a turn takes {@code minTurnSeconds} or {@code D / (turnDegPerTick * 20)}, whichever is
     * longer, exactly as before the human-timing change.
     */
    public MovementProfile(String name, double turnDegPerTick, double turnVariation, double minTurnSeconds, double headSpring,
                           int minClickDelayTicks, int maxClickDelayTicks, boolean sprint, double sprintMinRun, double arrivalTolerance,
                           int settleTicks, double lookahead, int stuckTicks) {
        this(name, turnDegPerTick, turnVariation, minTurnSeconds, headSpring, minClickDelayTicks, maxClickDelayTicks, sprint, sprintMinRun,
            arrivalTolerance, settleTicks, lookahead, stuckTicks, minTurnSeconds, 0, 1, turnDegPerTick * 20 * 1.875, 1e9);
    }

    // Turn timing (Task B, "human-like aim"; speed pass 1: the owner found 270 deg/s "insanely slow"; speed pass 2: "i just want it to be fast,
    // do anything you like" - pushed close to the unit tests' own FAST reference profile below, whose numbers already ran for real in Stage 4
    // (single-player AND the Grim test server, 0 flags) before the owner chose one style for every build. A 90 degree turn now takes about
    // 0.40 s (a hand takes 0.25-0.4 s). The speed limit, not the Fitts curve, decides the big turns, so no frame of a 60 fps screen moves the
    // view by exactly 7 degrees at 60 fps (420 / 60). History: before speed pass 1, 270 deg/s, 3200 deg/s2, Fitts 0.12 + 0.075 x bits, clicks every 3-4 ticks, 3
    // ticks of settling; after pass 1, 360 deg/s, 4500 deg/s2, Fitts 0.10 + 0.060 x bits, clicks every 2-3 ticks, 2 ticks of settling.
    /** The one way the builder moves. */
    public static final MovementProfile CAREFUL = new MovementProfile("CAREFUL", 14, 0.15, 0.085, 12, 1, 2, false, 99, 0.11, 1, 0.6, 60,
        0.085, 0.057, 4.0, 420, 5800);
    /** A minimum-jerk move's peak speed over its average speed, and its peak acceleration over D / T squared. */
    public static final double PEAK_SPEED_FACTOR = 1.875, PEAK_ACCEL_FACTOR = 5.7735;

    /**
     * How long a turn of {@code distance} degrees takes, before the per-turn variation: Fitts's law {@code a + b * log2(1 + D / W)}, but
     * never so short that the peak speed of the ease-in / ease-out curve ({@value #PEAK_SPEED_FACTOR} times its average) passes
     * {@link #maxTurnSpeed} or its peak acceleration ({@value #PEAK_ACCEL_FACTOR} * D / T squared) passes {@link #maxTurnAccel}.
     */
    public double turnSeconds(double distance) {
        double d = Math.max(0, distance);
        double fitts = fittsA + fittsB * (Math.log(1 + d / Math.max(1e-6, fittsWidthDeg)) / Math.log(2));
        double bySpeed = PEAK_SPEED_FACTOR * d / Math.max(1e-6, maxTurnSpeed);
        double byAccel = Math.sqrt(PEAK_ACCEL_FACTOR * d / Math.max(1e-6, maxTurnAccel));
        return Math.max(minTurnSeconds, Math.max(fitts, Math.max(bySpeed, byAccel)));
    }

    /** The same profile with another arrival tolerance (the walker's exact stops). */
    public MovementProfile withArrivalTolerance(double tol) {
        return new MovementProfile(name, turnDegPerTick, turnVariation, minTurnSeconds, headSpring, minClickDelayTicks, maxClickDelayTicks, sprint,
            sprintMinRun, tol, settleTicks, lookahead, stuckTicks, fittsA, fittsB, fittsWidthDeg, maxTurnSpeed, maxTurnAccel);
    }
}
