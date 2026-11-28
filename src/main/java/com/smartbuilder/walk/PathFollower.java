package com.smartbuilder.walk;

import java.util.Locale;
import java.util.Random;

/**
 * Follows a {@link Route} the way a person with a keyboard would: turn, hold forward, sprint on long flat runs, let go and glide to a
 * stop on a point, jump one block up from a standstill, walk off an edge to drop. It only ever produces {@link Controls} (which keys
 * to hold, and where the view should point: a TARGET the adapter's view motion follows smoothly, see {@link HeadMotion}); the adapter
 * presses the real keys. Pure Java, so all of it is unit-tested against a small model of the vanilla physics ({@code PlayerSim} in
 * the tests) without starting the game.
 *
 * <h3>Phases</h3>
 * <ul>
 * <li>CRUISE - steer to a point close ahead on the route ("pure pursuit") with whichever of the eight W / A / S / D combinations moves
 *     the body that way while the view points somewhere else: the BODY stays on the path however slowly the view turns (a hand takes 0.4
 *     - 0.6 s for 90 degrees), and the view looks at a point further ahead so it is already turning into a corner when the player arrives.
 *     Forward is normally held all the way (W, or W + A / W + D around a bend); sprint on long flat straight runs with the view on the path.</li>
 * <li>POSITION - come to rest on a point (the goal, or the cell centre before a jump / drop) in ONE smooth approach: forward is held
 *     until letting go would leave the player closer to the point than one more step would (physics is linear, see {@link Physics}:
 *     letting go now means gliding exactly {@code v / (1 - friction)} further), then he glides to a stop while the view turns to where
 *     it has to be (the jump direction, the next click). If he ended more than the tolerance away (one step is 0.22 blocks: the
 *     stop is good to about 0.11), ONE committed correction is chosen (a few key taps, best of all directions, never opposite ones)
 *     and made without turning the head, then he glides to a stop again. Never a chatter of taps.</li>
 * <li>JUMP - from rest on the cell centre, facing the block: jump vertically for one tick, then hold forward until landing. The
 *     small air acceleration cannot reach the wall before the feet clear it, while leaving enough travel under a low ceiling.</li>
 * <li>DROP - press forward only while the predicted rest position is not yet past the edge (by 0.34 blocks: the player falls only
 *     when his CENTRE is more than 0.3 beyond it), so he steps off with almost no speed and lands in the middle of the lower cell.</li>
 * </ul>
 *
 * <h3>Hysteresis (nothing flips back within a few ticks)</h3>
 * Turning on the spot starts above 65 degrees of view error and ends below 40. Sprint starts on a clean straight and ends only at a
 * real turn or when forward is let go; after it ended it does not restart for 20 ticks. Once letting go was chosen for a stop, forward
 * is not pressed again except by a committed correction. A waypoint that was passed stays passed. The edge guard's sneak is held for
 * a while after the danger passed.
 *
 * <h3>The double-tap sprint trap</h3>
 * Vanilla starts sprinting when forward is pressed a second time within 6 ticks of the first press
 * ({@code ClientPlayerEntity.tickMovement}: {@code ticksLeftToDoubleTapSprint}), whatever the sprint key says, and a sprinting player
 * accelerates 30% harder and jumps 0.2 blocks further. The presses of a stop, the jump and the drop would trigger it by accident, so
 * this class remembers when forward was last pressed: the predictions include the boost when it will happen, and a jump waits until
 * the window is over.
 */
public final class PathFollower {
    public enum Status { MOVING, ARRIVED, STUCK, OFF_ROUTE }

    private enum Phase { CRUISE, POSITION, JUMP, DROP }

    /** Part of POSITION: forward held towards the point / letting go and gliding / one committed correction being made. */
    private enum Stop { APPROACH, COAST, CORRECT }

    /** POSITION starts this close (blocks) to a point that needs an exact stop. */
    static final double POSITION_ZONE = 1.2;
    /** A waypoint counts as passed this far before the plane through it. */
    static final double PASS_MARGIN = 0.3;
    /** Tolerance on a cell centre before a jump or drop (the block edge must be hit squarely). */
    static final double ALIGN_TOLERANCE = 0.12;
    /** The same, in the stop itself: tighter than the tolerance the jump code accepts, so the landing is not another 0.05 off (Task B: a jump start accepted at 0.12 landed 0.13 away). */
    static final double ALIGN_TOLERANCE_JUMP = 0.09;
    /** Correction taps before POSITION gives up. */
    static final int MAX_TAPS = 18;
    /** Beyond this cross-track error the walker asks for a new route. */
    static final double OFF_ROUTE_DISTANCE = 1.6;
    /** The predicted rest point must be this far beyond the edge before a drop stops pushing (support is lost at 0.3). */
    static final double DROP_PAST_EDGE = 0.34;
    /**
     * A drop INTO a bowl (a composter: Bone Bottem's walkway goes through four of them) goes on until the body's centre is 0.47 past the edge - the middle of the bowl
     * (0.5) - instead of 0.34: a body 0.005 short of the 0.425 it needs to clear the rim stood on the rim for ever ("no progress for 60 ticks, 0.1 blocks still to go").
     */
    static final double DROP_PAST_EDGE_HOLLOW = 0.47;

    /** How far past the edge a drop into a cell goes on pressing forward ({@link #DROP_PAST_EDGE_HOLLOW} for a bowl). */
    static double dropPastEdge(boolean hollowLanding) {
        return hollowLanding ? DROP_PAST_EDGE_HOLLOW : DROP_PAST_EDGE;
    }
    /** Do not push further than this beyond the edge (the lower cell is 1 wide: its middle is 0.5 beyond the edge). */
    static final double DROP_MAX_PAST_EDGE = 0.75;
    /** Vanilla: a second forward press within this many ticks of the first starts a sprint. */
    static final int DOUBLE_TAP_TICKS = 6;
    /** Below this speed (blocks per tick) the player counts as standing still. */
    static final double STILL_SPEED = 0.012;
    /** How far one key tap moves the rest point of a walking / sneaking player (blocks). */
    static final double ONE_TAP_WALKING = 0.216, ONE_TAP_SNEAKING = 0.065;
    /** In the final approach the combination being held leads by this much (blocks of predicted rest error), one with a sideways part costs this much more. */
    static final double APPROACH_HOLD_BONUS = 0.02, APPROACH_SIDEWAYS_COST = 0.02, APPROACH_BACKWARD_COST = 0.04;
    /** An exact stop skips its approach only when it starts this close (one sneaking tap is 0.065 blocks). */
    static final double NEAR_POINT_PRECISE = 0.15;
    /** Closer than this the direction to the point is too noisy to steer by: the view keeps the heading it has. */
    static final double HOMING_FREEZE = 0.35;
    /** The view is "lined up" for a jump / drop within this many degrees of the direction. */
    static final double ALIGNED_DEG = 6;
    /** LivingEntity.jump / travel: skip the 0.098 ground push; the next tick's air push is only 0.0196. */
    static final int JUMP_VERTICAL_TICKS = 1;
    /**
     * The eight ways to press W A S D as {forward, sideways} (sideways +1 = left, the game's {@code KeyboardInput}), and the angle each
     * one moves the player at, measured from the view direction in yaw degrees (left = -90, right = +90): W 0, W+D 45, D 90, S+D 135,
     * S 180, S+A -135, A -90, W+A -45. (The movement vector of {forward f, sideways s} is f * (-sin yaw, cos yaw) + s * (cos yaw, sin yaw).)
     * Walking follows the path with W, W+A, W+D, A and D; S, S+A and S+D are only for the small corrections of a stop: nobody walks
     * backwards to a place, and a body that switched between W and S while the view turned would look like a key twitch.
     */
    private static final int[][] COMBO = {{1, 0}, {1, -1}, {0, -1}, {-1, -1}, {-1, 0}, {-1, 1}, {0, 1}, {1, 1}};
    private static final double[] COMBO_OFFSET = {0, 45, 90, 135, 180, -135, -90, -45};
    /** The combination being held is swapped for a better one only when that is better by at least this many degrees (no flicker). */
    static final double COMBO_HYSTERESIS = 12;
    /**
     * ... and a combination just chosen is kept for at least this many ticks unless it is more than {@link #COMBO_FORCE_DEG} degrees off
     * the way (real brewer trace: W + D, D, W + D within four ticks at the boundary between two combinations, 20 key-pressed-again twitches
     * in 73 legs).
     */
    static final int COMBO_MIN_HOLD_TICKS = 3;
    static final double COMBO_FORCE_DEG = 35;
    /** A sideways-only combination (A, D) counts as this many degrees worse than its direction says: W + A / W + D up to about 75 degrees off the view. */
    static final double SIDEWAYS_PENALTY = 12;
    /** Long journeys turn toward travel beyond this angle; short placement walks may use backward keys. */
    static final double MAX_STRAFE_DEG = 105;
    /** From a standstill on a straight run of at least this many blocks he turns to it first, then walks (a person does not back away from where he goes). */
    static final double TURN_FIRST_RUN = 6;
    /** ... when the view is more than this many degrees off; he starts walking when it is within {@link #TURN_FIRST_END_DEG}. */
    static final double TURN_FIRST_DEG = 60, TURN_FIRST_END_DEG = 15;
    /** The body steers to a point this far ahead on the path (plus one block per block per tick of speed): close, so it stays on the path. */
    static final double MOVE_AHEAD = 0.6;
    /**
     * The view looks between this many and this many blocks ahead along the path (and about this many seconds of walking ahead when he
     * is fast). Always a good way ahead, even from a standstill: a chord over a block or two swings through 90 degrees while he walks
     * the first block of a detour (real farm trace: the view turned 30 degrees the wrong way and back at the start of a U-shaped
     * leg); a chord over three blocks turns slowly, and starts turning a few blocks before a corner instead of at it.
     */
    static final double VIEW_AHEAD_MIN = 3.0, VIEW_AHEAD_MAX = 3.2, VIEW_AHEAD_SECONDS = 0.75;
    /** The view's pull back to the path: this many degrees per block of sideways error, at most this many degrees. */
    static final double LATERAL_DEG_PER_BLOCK = 12, LATERAL_MAX_DEG = 6;
    /** Hops of at most this many blocks to a spot whose click look is known: the view turns to that look and the body walks there sideways. */
    static final double SHORT_HOP = 3.6;
    /** An exact stop (tolerance at most this) is made sneaking for the last {@link #PRECISE_SNEAK_ZONE} blocks: one tap of a sneaking player is 0.065 blocks. */
    static final double PRECISE_TOLERANCE = 0.06, PRECISE_SNEAK_ZONE = 1.1;
    /** The view for walking looks a little down, like a person's. */
    static final double WALK_PITCH = 8;
    /** How near (blocks) to the goal the sneak for the final click starts (sneaking is 30% of the speed). */
    static final double SNEAK_ZONE = 0.8;
    /** A correction is made only after standing still this many ticks (so it never follows a key press within 5 ticks). */
    static final int REST_BEFORE_CORRECTION = 2;
    /** Sprint does not restart within this many ticks of having ended. */
    static final int SPRINT_PAUSE_TICKS = 20;
    /** The edge guard keeps sneaking this long after the danger passed. */
    static final int GUARD_HOLD_TICKS = 8;

    private final Route route;
    private final MovementProfile prof;
    private final Terrain terrain;
    private final Random rnd;
    private final boolean sneakAtGoal;

    private Status status = Status.MOVING;
    private Phase phase = Phase.CRUISE;
    private int idx = 1;
    private double ax, az;
    private boolean began;
    private long ticks;
    private String note = "";
    private String stuckReason = "";
    // what the last tick steered by (only read for the movement trace)
    private double dbgCarrotX = Double.NaN, dbgCarrotZ = Double.NaN, dbgTargetYaw = Double.NaN;

    // progress
    private double bestRemaining = Double.MAX_VALUE;
    private long bestTick;
    // forward key history (see the double-tap sprint trap)
    private boolean prevForward;
    private long lastPressTick = -100;
    // hysteresis
    private boolean turningFirst;
    private int comboNow = -1;
    /** The tick at which the combination being held was chosen. */
    private long comboSince;
    private boolean sprintOn;
    private long sprintOffTick = -100;
    private boolean sneakOn;
    private long guardUntil = -1;
    // positioning
    private Stop stop = Stop.APPROACH;
    private int taps, rounds, restTicks;
    private int[][] sequence;
    private int seqPos;
    private boolean looseArrival;
    private double finalYaw = Double.NaN, finalPitch = Double.NaN;
    private boolean preciseCorrectionTurned;
    private double preciseViaX = Double.NaN, preciseViaZ;
    private boolean preciseViaUsed;
    private double heading = Double.NaN;
    // jump / drop
    private int jumpAge = -1;
    private int jumpTries;
    private boolean airborne;
    private int airTicks;
    private int jumps, drops;

    /**
     * @param sneakAtGoal the click at the goal needs the sneak key (or the goal is on an edge): sneak for the final approach
     */
    public PathFollower(Route route, MovementProfile prof, Terrain terrain, Random rnd, boolean sneakAtGoal) {
        this.route = route;
        this.prof = prof;
        this.terrain = terrain;
        this.rnd = rnd;
        this.sneakAtGoal = sneakAtGoal;
    }

    /**
     * Where the view should point once the player stands on the goal (the look of the click that comes next): while he glides to a stop
     * the view already turns to it. NaN = no preference.
     */
    public void setFinalLook(double yaw, double pitch) {
        this.finalYaw = yaw;
        this.finalPitch = pitch;
    }

    public Status status() {
        return status;
    }

    public String stuckReason() {
        return stuckReason;
    }

    /** A failed fine adjustment has no route obstacle to jump over. */
    public boolean atPreciseStop() {
        return phase == Phase.POSITION && last(idx) && prof.arrivalTolerance() <= PRECISE_TOLERANCE;
    }

    public int jumpsMade() {
        return jumps;
    }

    public int dropsMade() {
        return drops;
    }

    /** True when the player was still 'loose' (not within the tolerance) at the end of the corrections. */
    public boolean looseArrival() {
        return looseArrival;
    }

    public Route route() {
        return route;
    }

    /** Index of the node being headed for (0 = the start node). */
    public int index() {
        return idx;
    }

    /** What the player is doing now, for the HUD ("Walking", "Positioning", "Jumping up", "Stepping down"). */
    public String activity() {
        return switch (phase) {
            case CRUISE -> "Walking";
            case POSITION -> "Positioning";
            case JUMP -> "Jumping up";
            case DROP -> "Stepping down";
        };
    }

    public String note() {
        return note;
    }

    /** One short line about the follower's state for the movement trace: phase, node index, jump / air counters, stop part. */
    public String debug() {
        return phase + " " + idx + "/" + (route.size() - 1) + (jumpAge >= 0 ? " jumpAge=" + jumpAge : "") + (airborne ? " air=" + airTicks : "")
            + (phase == Phase.POSITION ? " " + stop + " taps=" + taps + " rounds=" + rounds : "");
    }

    /** Phase, waypoint and steering point of the last tick, for the movement trace. */
    public record Trace(String phase, int index, double wx, double wz, double carrotX, double carrotZ, double targetYaw) {
        public static Trace none(String phase) {
            return new Trace(phase, -1, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        }
    }

    public Trace trace() {
        Node n = at(Math.min(idx, route.size() - 1));
        return new Trace(phase.name(), idx, n.x(), n.z(), dbgCarrotX, dbgCarrotZ, dbgTargetYaw);
    }

    /** Blocks of walking still ahead (straight lines from the player through the remaining nodes). */
    public double remaining(MoveState s) {
        if (route.size() == 0) return 0;
        int i = Math.min(idx, route.size() - 1);
        double d = Math.hypot(route.get(i).x() - s.x(), route.get(i).z() - s.z());
        for (int k = i; k + 1 < route.size(); k++) d += Math.hypot(route.get(k + 1).x() - route.get(k).x(), route.get(k + 1).z() - route.get(k).z());
        return d;
    }

    // ================================================================== the tick

    public Controls tick(MoveState s) {
        Controls c = new Controls();
        if (status != Status.MOVING) return c;
        ticks++;
        boolean crouchPassage = at(Math.min(idx, route.size() - 1)).crouch()
            || idx > 0 && at(idx - 1).crouch() || idx == 0 && route.size() > 1 && at(1).crouch();
        if (crouchPassage) {
            c.sneak = true;
            // Do not push a standing body into the ceiling during the tick
            // before Minecraft applies its crouching pose.
            if (!s.sneaking()) { c.note = "crouching for low passage"; return c; }
        }
        if (!began) begin(s);
        switch (phase) {
            case CRUISE -> cruise(s, c);
            case POSITION -> position(s, c);
            case JUMP -> jump(s, c);
            case DROP -> drop(s, c);
        }
        if (status == Status.MOVING) {
            c.note = activity() + (note.isEmpty() ? "" : ": " + note);
            checkProgress(s, c);
            if (status == Status.MOVING) guardEdge(s, c);
        }
        if (c.sneak) sneakOn = true;
        if (c.forward && !prevForward) lastPressTick = ticks;
        prevForward = c.forward;
        return c;
    }

    private void begin(MoveState s) {
        began = true;
        ax = s.x();
        az = s.z();
        bestTick = ticks;
        // no move at all, or the first move is a jump or a drop: settle on the middle of the start cell first
        if (route.size() <= 1 || route.get(1).move() != Move.WALK) {
            enterPosition(0);
        } else if (terrain != null) {
            // The graph starts at a cell centre, but the actual body can be beside it.
            // Bone Bottem's restock trace (17582): x=102.20, with a head-height
            // block in column 101, could not walk north until x cleared 102.30.
            double dx = at(1).x() - s.x(), dz = at(1).z() - s.z();
            double scale = Math.min(1, 0.6 / Math.max(1e-9, Math.hypot(dx, dz)));
            if (!terrain.clearMove(s, dx * scale, dz * scale)) enterPosition(0);
        }
    }

    private Node at(int i) {
        return route.get(i);
    }

    private boolean last(int i) {
        return i >= route.size() - 1;
    }

    /** Does the node at i need an exact stop: it is the goal, or a jump / drop starts from it? */
    private boolean precise(int i) {
        return last(i) || route.get(i + 1).move() != Move.WALK || route.get(i + 1).overhang();
    }

    private void enterPosition(int node) {
        phase = Phase.POSITION;
        idx = node;
        stop = Stop.APPROACH;
        rounds = 0;
        taps = 0;
        sequence = null;
        seqPos = 0;
        sneakOn = false;
    }

    // ================================================================== CRUISE

    private void cruise(MoveState s, Controls c) {
        for (int guard = 0; guard < 4; guard++) {
            Node n = at(idx);
            double dx = n.x() - ax, dz = n.z() - az;
            double len = Math.hypot(dx, dz);
            double ux = len < 1e-6 ? 0 : dx / len, uz = len < 1e-6 ? 0 : dz / len;
            double toGo = (n.x() - s.x()) * ux + (n.z() - s.z()) * uz;
            double dist = Math.hypot(n.x() - s.x(), n.z() - s.z());
            if (precise(idx) && dist <= POSITION_ZONE) {
                enterPosition(idx);
                position(s, c);
                return;
            }
            if (!precise(idx) && (toGo <= PASS_MARGIN || dist <= 0.3)) {
                ax = n.x();
                az = n.z();
                idx++;
                restartProgress();
                continue;
            }
            steer(s, c, ux, uz);
            return;
        }
    }

    /**
     * Pure pursuit with the body and the view apart. The BODY goes towards a point close ahead on the path ({@link #MOVE_AHEAD}), by the
     * W A S D combination whose direction is nearest, whatever way the view points: the path is followed exactly however slowly the view
     * turns (Task B: a hand takes 0.4 - 0.6 s for a 90 degree turn, so a body that had to wait for the view swung wide of every corner or
     * stopped at it). The VIEW looks at a point further ahead - as far as it needs time to turn - so it is already turning into a
     * corner when the player gets there, and, on a short hop to a spot whose click look is known, it turns to that look at once (one
     * turn, not one to the direction of the hop and another to the click).
     */
    private void steer(MoveState s, Controls c, double ux, double uz) {
        double along = (s.x() - ax) * ux + (s.z() - az) * uz;
        double cross = -(s.x() - ax) * uz + (s.z() - az) * ux;
        double[] near = pointAhead(along, MOVE_AHEAD + 2.0 * s.speed());
        double hx = near[0] - s.x(), hz = near[1] - s.z();
        if (Math.hypot(hx, hz) < 0.05) {
            hx = ux;
            hz = uz;
        }
        double moveYaw = yawToward(hx, hz);
        // where the view looks: along the PATH, a good way ahead (the faster he goes, the further). The direction is measured from the
        // player's projection on the path, not from the player: a chord from the player changes with every bit of sideways error, and a
        // view that follows it turns the body, which changes the error again - a sway of +-10 degrees after every corner (Task B trace).
        double viewAhead = Math.min(VIEW_AHEAD_MAX, Math.max(VIEW_AHEAD_MIN, VIEW_AHEAD_SECONDS * s.speed() * 20));
        double[] far = pointAhead(along, viewAhead);
        double px = ax + ux * Math.max(0, along), pz = az + uz * Math.max(0, along);
        double fx = far[0] - px, fz = far[1] - pz;
        double viewYaw = Math.hypot(fx, fz) < 0.05 ? moveYaw : yawToward(fx, fz);
        // and a gentle pull back to the path (degrees per block of sideways error, at most a few degrees): the body corrects large errors by strafing
        viewYaw -= Math.max(-LATERAL_MAX_DEG, Math.min(LATERAL_MAX_DEG, LATERAL_DEG_PER_BLOCK * cross));
        double viewPitch = WALK_PITCH;
        boolean placementHop = shortHop(s);
        if (placementHop) { // Short safe moves use all WASD directions while keeping the placement view.
            viewYaw = finalYaw;
            if (!Double.isNaN(finalPitch)) viewPitch = finalPitch;
        }
        dbgCarrotX = near[0];
        dbgCarrotZ = near[1];
        dbgTargetYaw = viewYaw;
        heading = moveYaw;
        c.yaw = viewYaw;
        c.pitch = viewPitch;
        double viewErr = Math.abs(wrap(moveYaw - s.yaw()));
        // a standstill in front of a long straight run: turn first, then walk
        if (!placementHop && s.speed() < 0.03 && (turningFirst ? viewErr > TURN_FIRST_END_DEG : viewErr > TURN_FIRST_DEG && runAhead(along) >= TURN_FIRST_RUN)) {
            turningFirst = true;
            endSprint();
            note = "turning";
            return;
        }
        turningFirst = false;
        int k = chooseCombo(moveYaw, s.yaw(), !prof.sprint(), placementHop);
        if (k < 0) { // on longer journeys, wait for the view to face the route
            if (Double.isNaN(c.yaw) || Math.abs(wrap(moveYaw - c.yaw)) > MAX_STRAFE_DEG) c.yaw = moveYaw;
            endSprint();
            note = "turning";
            return;
        }
        applyCombo(c, k);
        updateSprint(s, cross, k == 0 ? viewErr : 180, along);
        c.sprint = sprintOn && k == 0;
        if (k != 0) endSprint();
        note = sprintOn ? "sprinting" : "";
    }

    /** Is the rest of the route a short walk with no jump/drop, to a spot whose click look is known? */
    private boolean shortHop(MoveState s) {
        if (Double.isNaN(finalYaw) || remaining(s) > SHORT_HOP) return false;
        for (int k = idx; k < route.size(); k++) if (at(k).move() != Move.WALK) return false;
        return true;
    }

    /**
     * The W A S D combination that moves the player nearest to {@code desiredYaw} while the view points along {@code viewYaw}. The
     * combination already held keeps its place unless another is better by {@link #COMBO_HYSTERESIS}. With {@code noDoubleTap}, a combination
     * with forward is not chosen right after forward was pressed anew (vanilla starts a sprint on a second press within 6 ticks, whatever
     * the sprint key says: a walker that must not sprint slides sideways for those ticks instead).
     */
    private int chooseCombo(double desiredYaw, double viewYaw, boolean noDoubleTap, boolean allowBack) {
        double phi = wrap(desiredYaw - viewYaw);
        if (!allowBack && Math.abs(phi) > MAX_STRAFE_DEG) {
            comboNow = -1;
            return -1;
        }
        boolean noForward = noDoubleTap && !prevForward && doubleTapWindowOpen();
        int best = -1;
        double bestErr = Double.MAX_VALUE;
        for (int i = 0; i < 8; i++) {
            if (!allowBack && COMBO[i][0] < 0) continue;
            if (noForward && COMBO[i][0] > 0) continue;
            double e = comboError(phi, i);
            if (e < bestErr - 1e-9) {
                bestErr = e;
                best = i;
            }
        }
        if (best < 0) return -1;
        if (comboNow >= 0 && comboNow != best && (allowBack || COMBO[comboNow][0] >= 0) && !(noForward && COMBO[comboNow][0] > 0)) {
            double cur = comboError(phi, comboNow);
            if (cur - bestErr < COMBO_HYSTERESIS) best = comboNow;
            else if (ticks - comboSince < COMBO_MIN_HOLD_TICKS && cur <= COMBO_FORCE_DEG) best = comboNow; // a key is not flipped after a tick or two
        }
        if (best != comboNow) comboSince = ticks;
        comboNow = best;
        return best;
    }

    /** How far combination i is from moving the player in direction phi (relative to the view): the angle, worse by the penalty for a sideways-only key. */
    private static double comboError(double phi, int i) {
        return Math.abs(wrap(phi - COMBO_OFFSET[i])) + (COMBO[i][0] == 0 ? SIDEWAYS_PENALTY : 0);
    }

    private static void applyCombo(Controls c, int k) {
        c.forward = COMBO[k][0] > 0;
        c.back = COMBO[k][0] < 0;
        c.left = COMBO[k][1] > 0;
        c.right = COMBO[k][1] < 0;
    }

    /**
     * Sprint starts on a clean straight flat run and ends only at a real turn, a way off the line, or when forward is let go; then it
     * stays off for {@link #SPRINT_PAUSE_TICKS}. (Letting go of the sprint KEY does not end a sprint in vanilla, only letting go of forward
     * does, so the key is held until the run ends: one press and one release.)
     */
    private void updateSprint(MoveState s, double cross, double err, double along) {
        if (!prof.sprint() || !s.canSprint() || s.sneaking()) {
            endSprint();
            return;
        }
        if (!s.onGround()) return; // in the air nothing changes
        if (sprintOn) {
            if (err > 35 || Math.abs(cross) > 0.6) endSprint();
        } else if (err <= 12 && Math.abs(cross) <= 0.25 && ticks - sprintOffTick > SPRINT_PAUSE_TICKS && runAhead(along) >= prof.sprintMinRun()) {
            sprintOn = true;
        }
    }

    private void endSprint() {
        if (sprintOn) sprintOffTick = ticks;
        sprintOn = false;
    }

    /** The point {@code dist} ahead along the route from the player's projection on the current segment. */
    private double[] pointAhead(double along, double dist) {
        // Before the start of the segment (a waypoint was just passed a little early) the distance back to it counts against the
        // look-ahead: the point ahead then keeps the same place on the path instead of jumping forward at every waypoint.
        double remaining = Math.max(0, dist + Math.min(0, along));
        double px = ax, pz = az;
        int k = idx;
        double segAlong = Math.max(0, along);
        while (true) {
            Node n = at(k);
            double dx = n.x() - px, dz = n.z() - pz;
            double len = Math.hypot(dx, dz);
            double left = Math.max(0, len - segAlong);
            if (remaining <= left || precise(k) || k + 1 >= route.size()) {
                if (len < 1e-6) return new double[]{n.x(), n.z()};
                double t = Math.min(segAlong + remaining, len);
                return new double[]{px + dx / len * t, pz + dz / len * t};
            }
            remaining -= left;
            px = n.x();
            pz = n.z();
            segAlong = 0;
            k++;
        }
    }

    /**
     * Blocks of straight, flat, walk-only route ahead: stops at an exact stop, a jump / drop, a node on an edge, a step, or a turn of
     * more than 20 degrees.
     */
    double runAhead(double along) {
        double total = 0;
        double px = ax, pz = az;
        double dirx = Double.NaN, dirz = Double.NaN;
        double start = Math.max(0, along);
        for (int k = idx; k < route.size(); k++) {
            Node n = at(k);
            if (n.move() != Move.WALK || n.edge()) break;
            double dx = n.x() - px, dz = n.z() - pz;
            double len = Math.hypot(dx, dz);
            if (len > 1e-6) {
                double ux = dx / len, uz = dz / len;
                if (!Double.isNaN(dirx) && ux * dirx + uz * dirz < Math.cos(Math.toRadians(20))) break;
                dirx = ux;
                dirz = uz;
            }
            total += Math.max(0, len - start);
            start = 0;
            if (precise(k) || Math.abs(n.feetY() - at(Math.max(0, k - 1)).feetY()) > 1e-6) break;
            px = n.x();
            pz = n.z();
        }
        return total;
    }

    // ================================================================== POSITION (one smooth approach, then at most a committed correction)

    private void position(MoveState s, Controls c) {
        Node n = at(idx);
        boolean last = last(idx);
        double gx = Double.isNaN(preciseViaX) ? n.x() : preciseViaX;
        double gz = Double.isNaN(preciseViaX) ? n.z() : preciseViaZ;
        double tol = last ? prof.arrivalTolerance() : ALIGN_TOLERANCE_JUMP;
        double dx = gx - s.x(), dz = gz - s.z();
        double dist = Math.hypot(dx, dz);
        dbgCarrotX = gx;
        dbgCarrotZ = gz;

        // where the view has to be when he stands there: along the jump / drop, or (goal) the look of the next click if known
        double alignYaw = last ? finalYaw : yawToward(at(idx + 1).x() - n.x(), at(idx + 1).z() - n.z());
        double alignPitch = last && !Double.isNaN(finalPitch) ? finalPitch : WALK_PITCH;
        boolean precise = last && tol <= PRECISE_TOLERANCE;
        if (last && (sneakAtGoal || precise) && (sneakOn || dist <= (precise ? PRECISE_SNEAK_ZONE : SNEAK_ZONE))) c.sneak = true; // a sneaking tap is 0.065 blocks: one is enough for 0.04
        boolean sneakChanging = c.sneak && !s.sneaking(); // the slow-down applies from the next tick: no decision in this one
        if (!s.onGround()) { // in the air (a drop just ended): nothing to steer with
            c.yaw = Double.NaN;
            return;
        }
        boolean still = s.speed() <= STILL_SPEED;
        restTicks = still ? restTicks + 1 : 0;

        // there already (a correction at most): within what one tap can fix, plus the tolerance. A tap moves a sneaking player 0.065 blocks and a
        // walking one 0.216 (real trace, sneaking at 0.35 from the point: the old 0.6 called that "there", stopped, and needed two taps)
        double nearPoint = precise ? NEAR_POINT_PRECISE : tol + (s.sneaking() ? ONE_TAP_SNEAKING : ONE_TAP_WALKING);
        if (stop == Stop.APPROACH && dist <= nearPoint && s.speed() <= 0.05) stop = Stop.COAST;

        if (stop == Stop.APPROACH) {
            double homing = dist > HOMING_FREEZE || Double.isNaN(heading) ? yawToward(dx, dz) : heading;
            heading = homing;
            // the view turns to where it has to be (the click look, the jump direction) while he still walks; the BODY goes to the point by
            // the W A S D combination that gets there from wherever the view is (no turning to the point first, no turning back)
            double lookYaw = Double.isNaN(alignYaw) ? homing : alignYaw;
            dbgTargetYaw = lookYaw;
            c.yaw = lookYaw;
            c.pitch = alignPitch;
            if (sneakChanging) { // keep what the keys did until the sneak state is on
                c.forward = prevForward;
                c.sprint = sprintOn && prevForward;
                note = "sneaking for the click";
                return;
            }
            if (bannedCombos != 0 && Math.hypot(s.x() - banX, s.z() - banZ) > BAN_RELEASE) bannedCombos = 0;
            int k = bestApproachCombo(s, gx, gz, !prof.sprint());
            if (k >= 0) {
                watchBlocked(s, k);
                applyCombo(c, k);
                comboNow = k;
                c.sprint = sprintOn && k == 0;
                note = String.format(Locale.ROOT, "approach, %.2f to go", dist);
                return;
            }
            // letting go now leaves him closest to the point: glide (never pressed again except in a correction)
            approachEnd = String.format(Locale.ROOT, "approach ended %.2f from the point, v %.3f,%.3f, yaw %.1f | %s", dist, s.vx(), s.vz(), s.yaw(), approachWhy);
            stop = Stop.COAST;
            endSprint();
        }

        // ---- COAST / CORRECT: keys off, the view goes to its final look
        double viewErr = Double.isNaN(alignYaw) ? 0 : Math.abs(wrap(alignYaw - s.yaw()));
        c.yaw = alignYaw;
        c.pitch = alignPitch;
        dbgTargetYaw = alignYaw;
        boolean aligned = last || viewErr <= ALIGNED_DEG;
        if (sneakChanging) return;
        if (stop == Stop.CORRECT && sequence != null && seqPos < sequence.length) { // the committed correction goes on
            if (tapStep(s, c)) note = String.format(Locale.ROOT, "correction tap %d/%d, %.2f from the point", seqPos, sequence == null ? seqPos : sequence.length, dist);
            return;
        }
        if (!still) {
            stop = Stop.COAST;
            note = String.format(Locale.ROOT, "gliding, %.2f from the point", dist) + (approachEnd.isEmpty() ? "" : " (" + approachEnd + ")");
            approachEnd = "";
            return;
        }
        // where he will really be: the still-standing player still glides a little (0.012 blocks per tick is 0.026 more)
        double fr = 1.0 - s.friction();
        double restDist = Math.hypot(s.x() + s.vx() / fr - gx, s.z() + s.vz() / fr - gz);
        if (restDist <= tol) {
            if (aligned) arrivedAtStop(s, c);
            else note = "turning to line up";
            return;
        }
        // at rest and too far from the point: one committed correction, made with the view where it is (the keys are relative to it) and
        // after a short pause (a person looks first): never within a few ticks of the forward press that brought him here
        if (viewErr > 4 && !Double.isNaN(alignYaw)) {
            note = "turning, then a correction";
            return;
        }
        if (restTicks < REST_BEFORE_CORRECTION) {
            note = String.format(Locale.ROOT, "standing still, %.2f from the point", dist);
            return;
        }
        // On an exposed tread, try a supported detour before spending the
        // correction budget on a residual smaller than a sneak tap.
        if (precise && n.edge() && !preciseViaUsed && restDist < ONE_TAP_SNEAKING
            && taps < MAX_TAPS - 1 && preciseVia(s, gx, gz)) {
            note = n.overhang() ? "two-heading crouched edge correction" : "two-heading precise correction";
            return;
        }
        // One tap is what a stop should need. After it (two for an exact stop) a stop within LOOSE_FACTOR times the tolerance is accepted as
        // it is; a worse one gets more rounds, at most HARD_MAX_ROUNDS, before it is given up.
        if ((rounds >= maxRounds() && restDist <= LOOSE_FACTOR * tol) || rounds >= HARD_MAX_ROUNDS || taps >= MAX_TAPS) {
            // The loose click-stop tolerance may exceed jump()'s lateral launch
            // envelope. Accepting that point re-entered POSITION and JUMP forever
            // on Bone's outside stairs, overflowing the stack in a single tick.
            double looseTolerance = !last && at(idx + 1).move() == Move.JUMP ? Math.min(2.5 * tol, 0.14) : 2.5 * tol;
            // A precise placement stop supplies body clearance as well as an
            // eye position. Loosening 0.025 to 0.0625 can leave the body inside
            // the placement cell, repeatedly "arriving" without clearing it.
            if (precise) looseTolerance = LOOSE_FACTOR * tol;
            if (dist <= looseTolerance) {
                looseArrival = true;
                if (aligned) arrivedAtStop(s, c);
            } else {
                fail(Status.STUCK, String.format(Locale.ROOT, "could not stop within %.2f of %.2f,%.2f after %d taps (%.2f away)", tol, gx, gz, taps, dist));
            }
            return;
        }
        int[][] seq = chooseSequence(s, gx, gz);
        if (seq == null) { // nothing improves the position: accept a loose stop or give up
            if (precise && !preciseCorrectionTurned) {
                // WASD taps form a grid relative to the view. A tight point can
                // fall between that grid's reachable stops; face the remaining
                // displacement once before declaring it impossible. Placement
                // solves its own required look again after walking has ended.
                preciseCorrectionTurned = true;
                finalYaw = yawToward(dx, dz);
                note = "turning for a precise correction";
                return;
            }
            if (precise && !preciseViaUsed && Double.isNaN(preciseViaX) && preciseVia(s, gx, gz)) {
                note = "two-heading precise correction";
                return;
            }
            rounds = HARD_MAX_ROUNDS;
            note = "no better position possible";
            return;
        }
        stop = Stop.CORRECT;
        sequence = seq;
        seqPos = 0;
        rounds++;
        if (tapStep(s, c)) note = String.format(Locale.ROOT, "correction %d: %d tap(s), %.2f from the point", rounds, seq.length, dist);
    }

    /**
     * A residual below half a sneak tap cannot improve on any fixed input lattice.
     * Two equal taps at different headings can reach it. Reserve a supported,
     * collision-free intermediate point; re-solve the second tap from the real stop.
     */
    private boolean preciseVia(MoveState s, double gx, double gz) {
        if (!s.sneaking()) return false;
        double fr = 1 - s.friction();
        double rx = s.x() + s.vx() / fr, rz = s.z() + s.vz() / fr;
        double dx = gx - rx, dz = gz - rz, distance = Math.hypot(dx, dz);
        double tap = Physics.accel(s.slipperiness(), false, true) * s.speedFactor() / fr;
        if (distance <= 1e-6 || distance >= 2 * tap || tap > .12) return false;
        double side = Math.sqrt(tap * tap - distance * distance / 4);
        for (int sign : new int[]{1, -1}) {
            double x = rx + dx / 2 - sign * dz / distance * side;
            double z = rz + dz / 2 + sign * dx / distance * side;
            Node n = at(idx);
            if (n.overhang()) {
                // All three points must stay in one support band on the
                // certified tread, including when the body centre is over air.
                if (terrain == null || !overhangBand(n, s.x(), s.z()) || !overhangBand(n, rx, rz)
                    || !overhangBand(n, x, z) || !overhangBand(n, gx, gz)) continue;
            } else {
                // The crouched correction may use the open side of the
                // tread. Keep most of the footprint on the same cell and
                // let the collision sweeps below reject the obstructed side.
                double inset = Physics.HALF_WIDTH - .05;
                if (Math.abs(x - n.cx() - .5) > .5 - inset || Math.abs(z - n.cz() - .5) > .5 - inset) continue;
            }
            MoveState via = new MoveState(x, s.y(), z, 0, 0, true, true, false,
                false, s.yaw(), s.pitch(), s.slipperiness(), s.speedFactor(), s.canSprint());
            if (terrain != null && (!terrain.clearMove(s, x - s.x(), z - s.z())
                || !terrain.supported(x, z, s.y()) || !terrain.clearMove(via, gx - x, gz - z)
                || !terrain.supported(gx, gz, s.y()))) continue;
            preciseViaUsed = true;
            preciseViaX = x;
            preciseViaZ = z;
            finalYaw = yawToward(x - s.x(), z - s.z());
            preciseCorrectionTurned = true;
            rounds = restTicks = 0;
            bestTick = ticks;
            return true;
        }
        return false;
    }

    private static boolean overhangBand(Node n, double x, double z) {
        boolean alongX = n.x() < n.cx() || n.x() > n.cx() + 1;
        double dx = Math.abs(x - n.cx() - .5), dz = Math.abs(z - n.cz() - .5);
        return alongX ? dx <= .68 && dz <= .16 : dx <= .16 && dz <= .68;
    }

    /** The most correction rounds a stop that stays far from its point gets. */
    static final int HARD_MAX_ROUNDS = 4;
    /** After the one tap a stop counts as made when it is within this many times the tolerance (0.115 for 0.11); a worse one gets another. */
    static final double LOOSE_FACTOR = 1.05;

    /** Correction rounds per stop: one tap. An exact stop, whose tolerance is a few hundredths, may need a second tap after a bad first one. */
    private int maxRounds() {
        if (!last(idx)) return 5; // the cell centre before a jump or a drop: the block's edge must be hit squarely, as many taps as it takes
        return prof.arrivalTolerance() <= PRECISE_TOLERANCE ? 2 : 1;
    }

    private boolean tapStep(MoveState s, Controls c) {
        int[] step = sequence[seqPos];
        if (terrain != null) {
            double[] push = pushOf(s, step[0], step[1], step[0] > 0 && sprintWouldBeOn(s));
            if (!terrain.clearMove(s, s.vx() + push[0], s.vz() + push[1])) {
                // The actual view or pose can change after the sequence was chosen.
                sequence = null;
                stop = Stop.COAST;
                note = "correction interrupted by a blocked movement sweep";
                return false;
            }
        }
        seqPos++;
        c.forward = step[0] > 0;
        c.back = step[0] < 0;
        c.left = step[1] > 0;
        c.right = step[1] < 0;
        taps++;
        if (seqPos >= sequence.length) {
            sequence = null;
            stop = Stop.COAST;
        }
        return true;
    }

    /**
     * The combination to press this tick in the final approach: the one that leaves him (after he glides to a stop) closest to the point,
     * if that is closer than letting go now; -1 = let go. Every combination is a candidate whatever way the view points (the view is busy
     * turning to the click, and within a block of the point a step back or to the side is what a person does), so the approach ends where a
     * stop with the view along the way would.
     */
    private int bestApproachCombo(MoveState s, double gx, double gz, boolean noDoubleTap) {
        double f = s.friction();
        double rx0 = s.x() + s.vx() / (1.0 - f), rz0 = s.z() + s.vz() / (1.0 - f);
        double e0 = Math.hypot(rx0 - gx, rz0 - gz);
        boolean noForward = noDoubleTap && !prevForward && doubleTapWindowOpen();
        // the rest error of every combination (NaN = not possible), with the price of a sideways or backward part added
        double[] err = new double[8];
        boolean forwardHelps = false;
        StringBuilder why = new StringBuilder(String.format(Locale.ROOT, "rest now %.3f; noForward %s;", e0, noForward));
        for (int i = 0; i < 8; i++) {
            err[i] = Double.NaN;
            if ((bannedCombos & (1 << i)) != 0) {
                why.append(" c").append(i).append(" blocked;");
                continue;
            }
            if (noForward && COMBO[i][0] > 0) continue;
            double[] push = pushOf(s, i, i == 0 && sprintWouldBeOn(s));
            double rx = s.x() + (s.vx() + push[0]) / (1.0 - f), rz = s.z() + (s.vz() + push[1]) / (1.0 - f);
            if (terrain != null && !terrain.clearMove(s, rx - s.x(), rz - s.z())) {
                why.append(" c").append(i).append(" wall;");
                continue;
            }
            if (terrain != null && !terrain.supported(rx, rz, s.y())) {
                why.append(" c").append(i).append(" unsupported;");
                continue; // never end up over an edge
            }
            double e = Math.hypot(rx - gx, rz - gz);
            why.append(String.format(Locale.ROOT, " c%d %.3f;", i, e));
            if (i != 0) e += COMBO[i][0] < 0 ? APPROACH_BACKWARD_COST : APPROACH_SIDEWAYS_COST; // a sideways or backward part must earn its place
            err[i] = e;
            if (COMBO[i][0] > 0 && e < e0 - 1e-3) forwardHelps = true;
        }
        // A profile that must not sprint cannot press forward again for six ticks after letting it go (vanilla would start a sprint), so a
        // stop that ends more than one tap from the point cannot be repaired by the tap that follows it: whatever lets go of forward while forward
        // is held pays for the part of its error that one tap cannot fix (Task B: a hop whose view turned fast ended 0.36 short, two taps).
        // Only when forward HELPS, though: a forward that makes the rest point worse is no reason to keep it (Task B, Grim server: the view faced
        // away from the point, every option without forward paid the price, and he walked 13 blocks the wrong way).
        double oneTap = s.sneaking() ? ONE_TAP_SNEAKING : ONE_TAP_WALKING;
        boolean lockOnRelease = noDoubleTap && prevForward && forwardHelps;
        double bestE = e0 + (lockOnRelease && e0 > oneTap ? e0 - oneTap : 0) - 1e-3;
        int best = -1;
        double bestScore = Double.MAX_VALUE;
        for (int i = 0; i < 8; i++) {
            if (Double.isNaN(err[i])) continue;
            double e = err[i];
            if (lockOnRelease && COMBO[i][0] <= 0 && e > oneTap) e += e - oneTap;
            if (e >= bestE) continue; // not better than letting go
            // (the combination held keeps a lead over the OTHER combinations - no flicker between W and W + A - but not over letting go: the lead
            // must not make the last press later than it should be)
            double score = e - (i == comboNow ? APPROACH_HOLD_BONUS : 0);
            if (score < bestScore) {
                bestScore = score;
                best = i;
            }
        }
        approachWhy = best < 0 ? why.toString() : "";
        return best;
    }

    /** Why the last approach let go (diagnostics for the trace: the note of the tick in which it did). */
    private String approachWhy = "", approachEnd = "";

    /**
     * A key combination that moved the body nowhere for {@link #BLOCKED_TICKS} ticks (a wall beside the path, a scaffold column the free-space model of
     * {@link #bestApproachCombo} cannot know: Bone Bottem, found in the game 2026-10-03 - 0.29 off the point and pressing forward into a dirt column for ever) is
     * left out of the choice until the body has moved {@link #BAN_RELEASE} away from where it was banned: the next best one (forward + a side) slides along the wall.
     */
    private int blockedTicks, bannedCombos = 0, lastApproachCombo = -1;
    private double banX, banZ, lastApproachX = Double.NaN, lastApproachZ = Double.NaN;
    static final int BLOCKED_TICKS = 4;
    /** Less than this far between two ticks while a key is held = not moving (a walking tick is 0.04 or more even when sneaking). */
    static final double BLOCKED_MOVE = 0.004, BAN_RELEASE = 0.12;

    /**
     * Bookkeeping for the combination about to be pressed (called once per tick of the approach with the choice made). "Moved nowhere" is judged by the POSITION
     * between two ticks, not by the speed: the game zeroes the speed against a wall, but a model that keeps it must not hide the wall.
     */
    private void watchBlocked(MoveState s, int k) {
        boolean stayed = Math.hypot(s.x() - lastApproachX, s.z() - lastApproachZ) < BLOCKED_MOVE;
        if (k == lastApproachCombo && s.onGround() && stayed) {
            if (++blockedTicks >= BLOCKED_TICKS) {
                bannedCombos |= 1 << k;
                banX = s.x();
                banZ = s.z();
                blockedTicks = 0;
            }
        } else {
            blockedTicks = 0;
        }
        lastApproachCombo = k;
        lastApproachX = s.x();
        lastApproachZ = s.z();
    }

    /**
     * Would pressing key combination {@code k} this tick leave him closer to the point (after he glides to a stop) than letting go right
     * now? Exact: the rest position is the position plus (velocity + this tick's push) / (1 - friction), and it never counts a rest over an
     * edge. (The push of a combination is the game's: input 0.98, x 0.3 sneaking, a diagonal normalised, sprint only with forward alone.)
     */
    private boolean pressGetsCloser(MoveState s, double gx, double gz, int k) {
        double f = s.friction();
        double[] push = pushOf(s, k, k == 0 && sprintWouldBeOn(s));
        double rx0 = s.x() + s.vx() / (1.0 - f), rz0 = s.z() + s.vz() / (1.0 - f);
        double rx1 = s.x() + (s.vx() + push[0]) / (1.0 - f), rz1 = s.z() + (s.vz() + push[1]) / (1.0 - f);
        if (terrain != null && !terrain.supported(rx1, rz1, s.y())) return false; // never end up over an edge
        double e0 = Math.hypot(rx0 - gx, rz0 - gz), e1 = Math.hypot(rx1 - gx, rz1 - gz);
        return e1 < e0 - 1e-3;
    }

    /** The velocity one tick of key combination k adds (x, z), as {@code LivingEntity.travel} computes it. */
    private static double[] pushOf(MoveState s, int k, boolean sprint) {
        return pushOf(s, COMBO[k][0], COMBO[k][1], sprint);
    }

    private static double[] pushOf(MoveState s, int forward, int sideways, boolean sprint) {
        double sp = Physics.accel(s.slipperiness(), sprint, false) / Physics.INPUT * s.speedFactor();
        double slow = s.sneaking() ? Physics.SNEAK_FACTOR : 1.0;
        double inF = forward * slow * Physics.INPUT, inS = sideways * slow * Physics.INPUT;
        double len2 = inF * inF + inS * inS;
        if (len2 > 1.0) {
            double n = 1.0 / Math.sqrt(len2);
            inF *= n;
            inS *= n;
        }
        double sin = Math.sin(Math.toRadians(s.yaw())), cos = Math.cos(Math.toRadians(s.yaw()));
        return new double[]{(inS * cos - inF * sin) * sp, (inF * cos + inS * sin) * sp};
    }

    /** In the final approach, this much further from the point than the closest he has been is not an approach any more (blocks). */
    static final double WALKED_AWAY = 2.5;

    /** How many ticks of key taps one correction may hold (one more for an exact stop, whose tolerance is only a few hundredths). */
    static final int TAP_DEPTH = 3, TAP_DEPTH_EXACT = 4;
    /** At the goal (the spot of a click) ONE tap: a person taps once, not 2 - 3 times. Before a jump or a drop the old fine correction stays. */
    static final int GOAL_TAP_DEPTH = 1;
    /** ... and when the stop ended more than one tap away from the point: one press of this many ticks. */
    static final int GOAL_TAP_DEPTH_FAR = 2;
    private static final double TAP_COST = 0.004, PRESS_COST = 0.002;
    /**
     * A tap moves him 0.216 blocks (0.065 sneaking): a residual of 0.12 cannot be made better than 0.10 by one, so a correction is only
     * made when it gains at least this much. (Before: 0.004, which made 2 - 3 pointless taps at a stop that was already as good as walking gets.)
     */
    private static final double GOAL_MIN_GAIN = 0.03, GOAL_MIN_GAIN_EXACT = 0.001, ALIGN_MIN_GAIN = 0.004;

    /**
     * The best correction: up to {@link #TAP_DEPTH} consecutive ticks of key taps (each any of the eight directions relative to the view,
     * none opposite to an earlier one; an exact stop, whose tolerance is a few hundredths, may combine partly opposing taps too), the
     * sequence whose resulting REST point is closest to the goal. By linearity the rest point
     * only depends on the sum of the pushes, so short sequences reach any point within a few hundredths, where a single tap can only be
     * within a tenth. Null if nothing is better than doing nothing by a real margin.
     */
    private int[][] chooseSequence(MoveState s, double gx, double gz) {
        boolean atGoal = last(idx), precise = prof.arrivalTolerance() <= PRECISE_TOLERANCE;
        int depth = precise ? TAP_DEPTH_EXACT : atGoal ? GOAL_TAP_DEPTH : TAP_DEPTH;
        if (atGoal && !precise) {
            // a stop that ended further from the point than one tap can bring him gets ONE press of two ticks (two separate taps would be two)
            double fr = 1.0 - s.friction();
            double rest = Math.hypot(s.x() + s.vx() / fr - gx, s.z() + s.vz() / fr - gz);
            if (rest > prof.arrivalTolerance() + (s.sneaking() ? ONE_TAP_SNEAKING : ONE_TAP_WALKING)) depth = GOAL_TAP_DEPTH_FAR;
        }
        double minGain = atGoal ? (precise ? GOAL_MIN_GAIN_EXACT : GOAL_MIN_GAIN) : ALIGN_MIN_GAIN;
        Search sr = new Search(s, gx, gz, depth);
        double none = sr.score(0, 0, 0, 0);
        sr.dfs(s, 0, 0, 0, prevForward, (int) Math.min(100, ticks - lastPressTick), s.sprinting() && prevForward, 0, 0, new int[depth][2]);
        if (sr.bestPath == null || sr.best > none - minGain) return null;
        return sr.bestPath;
    }

    private final class Search {
        final MoveState s;
        final double sin, cos, f, gx, gz;
        final int maxDepth;
        final boolean exact;
        double best = Double.MAX_VALUE;
        int[][] bestPath;

        Search(MoveState s, double gx, double gz, int maxDepth) {
            this.maxDepth = maxDepth;
            this.exact = maxDepth == TAP_DEPTH_EXACT; // (only a jump / drop start with a tight tolerance combines partly opposing taps)
            this.s = s;
            this.sin = Math.sin(Math.toRadians(s.yaw()));
            this.cos = Math.cos(Math.toRadians(s.yaw()));
            this.f = s.friction();
            this.gx = gx;
            this.gz = gz;
        }

        /** Error of the rest point for the summed push (ax_, az_), plus a small price per tap and per new key press. */
        double score(double ax_, double az_, int taps_, int presses) {
            double rx = Physics.rest(s.x(), s.vx(), ax_, f), rz = Physics.rest(s.z(), s.vz(), az_, f);
            if (terrain != null && !terrain.clearMove(s, rx - s.x(), rz - s.z())) return Double.MAX_VALUE / 2;
            if (terrain != null && !terrain.supported(rx, rz, s.y())) return Double.MAX_VALUE / 2; // never end up over an edge
            // At a precise stop, saving a key press must not outweigh the few
            // hundredths needed to clear the next block's collision box.
            double costScale = exact ? 0.1 : 1.0;
            return Math.hypot(rx - gx, rz - gz) + costScale * (TAP_COST * taps_ + PRESS_COST * presses);
        }

        void dfs(MoveState pose, int depth, double ax_, double az_, boolean prevFwd, int age, boolean sprintActive, int taps_, int presses, int[][] path) {
            for (int cf = -1; cf <= 1; cf++) {
                for (int cs = -1; cs <= 1; cs++) {
                    if (cf == 0 && cs == 0) continue;
                    // an ordinary stop: no key opposite to an earlier tap of the sequence (never a bounce); an exact stop needs the fine
                    // combinations that only partly oppose each other, but never the exact reverse (which would only cancel a tap)
                    boolean opposite = false;
                    for (int k = 0; k < depth; k++) {
                        boolean reverse = cf == -path[k][0] && cs == -path[k][1];
                        boolean partly = (cf != 0 && cf == -path[k][0]) || (cs != 0 && cs == -path[k][1]);
                        if (reverse || (partly && !exact)) opposite = true;
                    }
                    if (opposite) continue;
                    boolean newPress = cf > 0 && !prevFwd;
                    boolean sprintNow = s.canSprint() && !s.sneaking() && cf > 0
                        && ((prevFwd && sprintActive) || (newPress && age >= 1 && age <= DOUBLE_TAP_TICKS && s.onGround()));
                    // (the sneak slow-down is in the INPUT below, once: the game scales the key input by 0.3 while sneaking, not the speed)
                    double sp = Physics.accel(s.slipperiness(), sprintNow, false) / Physics.INPUT * s.speedFactor();
                    double inF = cf * (s.sneaking() ? Physics.SNEAK_FACTOR : 1.0) * Physics.INPUT;
                    double inS = cs * (s.sneaking() ? Physics.SNEAK_FACTOR : 1.0) * Physics.INPUT;
                    double len2 = inF * inF + inS * inS;
                    if (len2 > 1.0) {
                        double k = 1.0 / Math.sqrt(len2);
                        inF *= k;
                        inS *= k;
                    }
                    double pushX = (inS * cos - inF * sin) * sp, pushZ = (inF * cos + inS * sin) * sp;
                    double moveX = pose.vx() + pushX, moveZ = pose.vz() + pushZ;
                    // A safe resting point does not imply the intervening taps stay clear of a wall.
                    if (terrain != null && !terrain.clearMove(pose, moveX, moveZ)) continue;
                    double nax = ax_ + pushX, naz = az_ + pushZ;
                    // a key held from the previous tap of the sequence is not a new press
                    int nPresses = presses + (depth == 0 || path[depth - 1][0] != cf || path[depth - 1][1] != cs ? 1 : 0);
                    path[depth][0] = cf;
                    path[depth][1] = cs;
                    double sc = score(nax, naz, taps_ + 1, nPresses);
                    if (sc < best - 1e-12) {
                        best = sc;
                        bestPath = new int[depth + 1][];
                        for (int k = 0; k <= depth; k++) bestPath[k] = new int[]{path[k][0], path[k][1]};
                    }
                    if (depth + 1 < maxDepth) {
                        int nAge = newPress ? 1 : age + 1;
                        MoveState after = new MoveState(pose.x() + moveX, pose.y(), pose.z() + moveZ, moveX * f, moveZ * f,
                            pose.onGround(), pose.sneaking(), sprintNow, false, pose.yaw(), pose.pitch(), pose.slipperiness(), pose.speedFactor(), pose.canSprint());
                        dfs(after, depth + 1, nax, naz, cf > 0, nAge, sprintNow, taps_ + 1, nPresses, path);
                    }
                }
            }
        }
    }

    /** Would pressing forward NOW put the player into a sprint (still sprinting with forward held, or the double-tap window)? */
    private boolean sprintWouldBeOn(MoveState s) {
        if (!s.canSprint() || s.sneaking()) return false;
        if (s.sprinting() && prevForward) return true;
        return !prevForward && ticks - lastPressTick >= 1 && ticks - lastPressTick <= DOUBLE_TAP_TICKS && s.onGround();
    }

    private boolean doubleTapWindowOpen() {
        return ticks - lastPressTick <= DOUBLE_TAP_TICKS;
    }

    private void arrivedAtStop(MoveState s, Controls c) {
        if (!Double.isNaN(preciseViaX)) {
            preciseViaX = Double.NaN;
            finalYaw = yawToward(at(idx).x() - s.x(), at(idx).z() - s.z());
            preciseCorrectionTurned = true;
            rounds = restTicks = 0;
            stop = Stop.COAST;
            sequence = null;
            bestTick = ticks;
            return;
        }
        if (last(idx)) {
            status = Status.ARRIVED;
            return;
        }
        // stopped on the cell centre before a jump or a drop: do it
        Node next = at(idx + 1);
        ax = at(idx).x();
        az = at(idx).z();
        idx++;
        jumpAge = -1;
        airborne = false;
        airTicks = 0;
        phase = switch (next.move()) {
            case WALK -> Phase.CRUISE;
            case JUMP -> Phase.JUMP;
            default -> Phase.DROP;
        };
        restartProgress();
        taps = 0;
        if (phase == Phase.JUMP) jump(s, c);
        else if (phase == Phase.DROP) drop(s, c);
        else cruise(s, c);
    }

    /** After landing on node j (a jump or a drop): where to go from there. */
    private void arrivedOn(int j, Node v) {
        ax = v.x();
        az = v.z();
        restartProgress();
        idx = j;
        if (precise(j)) {
            enterPosition(j);
        } else {
            idx = j + 1;
            phase = Phase.CRUISE;
        }
    }

    /** The landing tick already acts on the new phase: no gap in the keys between the jump and the walk on. */
    private void continueAfterLanding(MoveState s, Controls c) {
        if (phase == Phase.CRUISE) cruise(s, c);
        else if (phase == Phase.POSITION) position(s, c);
    }

    private void restartProgress() {
        bestTick = ticks;
        bestRemaining = Double.MAX_VALUE;
    }

    // ================================================================== JUMP

    private void jump(MoveState s, Controls c) {
        Node u = at(idx - 1), v = at(idx);
        double dx = v.x() - u.x(), dz = v.z() - u.z();
        double len = Math.hypot(dx, dz);
        double ux = dx / len, uz = dz / len;
        double targetYaw = yawToward(dx, dz);
        if (jumpAge < 0) {
            c.yaw = targetYaw;
            c.pitch = WALK_PITCH;
            dbgTargetYaw = targetYaw;
            double cross = Math.abs(-(s.x() - u.x()) * uz + (s.z() - u.z()) * ux);
            double along = (s.x() - u.x()) * ux + (s.z() - u.z()) * uz;
            if (!s.onGround()) return;
            if (cross > 0.15 || along < -0.2 || along > maxJumpLead()) {
                enterPosition(idx - 1);
                return; // settle/reposition on the next tick; never recurse through a rejected launch

            }
            boolean aligned = Math.abs(wrap(targetYaw - s.yaw())) <= ALIGNED_DEG;
            // still, and past the double-tap window: a forward press right now would sprint and the jump would carry too far
            if (aligned && s.speed() <= 0.02 && !(doubleTapWindowOpen() && s.canSprint())) {
                // A start behind centre leaves too much distance for a jump shortened by a three-block ceiling. Approach first,
                // then wait for that ordinary walking tap to settle; do not add ground acceleration to the jump itself.
                if (jumpTries > 0 && along < (jumpTries == 1 ? 0.115 : 0.195) && advanceJumpRetry(s, c, ux, uz, along)) return;
                if (jumpTries > 0 && s.sneaking() && !c.sneak) return; // release the retry crouch before take-off
                if (along < -0.04) {
                    c.forward = true;
                    return;
                }
                c.jump = true;
                jumpAge = 0;
                sprintOn = false;
                note = "jump";
                c.jumpReason = String.format(Locale.ROOT, "step-up onto %d,%d,%d (the floor is %.2f higher)", v.cx(), v.cy(), v.cz(), v.feetY() - u.feetY());
            }
            return;
        }
        jumpAge++;
        // Yarn Entity.move clears a velocity axis when the body clips a ledge.
        // Skip the first air push only when it would hit the ledge. Starting
        // every jump later leaves too little travel under low ceilings.
        c.forward = jumpAge > JUMP_VERTICAL_TICKS || canStartJumpTravel(s, v);
        if (jumpAge >= 2 && s.onGround()) {
            if (s.y() >= v.feetY() - 0.15) { // on the higher block
                jumps++;
                jumpTries = 0;
                jumpAge = -1;
                c.forward = false;
                arrivedOn(idx, v);
                continueAfterLanding(s, c);
                return;
            }
            jumpFailed();
        } else if (jumpAge > 30) {
            jumpFailed();
        }
    }

    private boolean canStartJumpTravel(MoveState s, Node landing) {
        if (terrain == null || s.y() >= landing.feetY()) return true;
        double yaw = Math.toRadians(s.yaw());
        double push = Physics.AIR_ACCEL * Physics.INPUT;
        return terrain.clearMove(s, s.vx() - Math.sin(yaw) * push, s.vz() + Math.cos(yaw) * push);
    }

    /**
     * A ceiling can cut the jump short while the body is still on the near
     * side of the landing. Move the retry closer with supported sneak taps,
     * then use the same stationary take-off and airborne acceleration.
     */
    private boolean advanceJumpRetry(MoveState s, Controls c, double ux, double uz, double along) {
        if (terrain == null) return false;
        double yaw = Math.toRadians(s.yaw());
        double accel = Physics.accel(s.slipperiness(), false, true);
        double dx = Physics.coast(s.vx() - Math.sin(yaw) * accel, s.friction());
        double dz = Physics.coast(s.vz() + Math.cos(yaw) * accel, s.friction());
        if (along + dx * ux + dz * uz > (jumpTries == 1 ? 0.18 : maxJumpLead() - 0.002)
            || !terrain.supported(s.x() + dx, s.z() + dz, s.y()) || !terrain.clearMove(s, dx, dz)) return false;
        c.sneak = true;
        c.forward = s.sneaking() && s.speed() <= STILL_SPEED;
        note = "setting up a closer jump retry";
        return true;
    }

    private double maxJumpLead() {
        // The brewing stand's inset post needs a later take-off than a full ledge.
        return jumpTries < 2 ? 0.2 : 0.22;
    }

    /** The jump did not get onto the block: return to the launch cell, three attempts at most. */
    private void jumpFailed() {
        jumpTries++;
        jumpAge = -1;
        Node v = at(idx);
        if (jumpTries >= 3) {
            fail(Status.STUCK, "jumping onto the block at " + v.cx() + "," + v.cy() + "," + v.cz() + " failed " + jumpTries + " times");
            return;
        }
        enterPosition(idx - 1);
    }

    // ================================================================== DROP

    private void drop(MoveState s, Controls c) {
        Node u = at(idx - 1), v = at(idx);
        double dx = v.x() - u.x(), dz = v.z() - u.z();
        double len = Math.hypot(dx, dz);
        double ux = dx / len, uz = dz / len;
        if (!s.onGround()) {
            airborne = true;
            airTicks++;
            if (airTicks > 60) fail(Status.OFF_ROUTE, "still in the air after 60 ticks");
            return;
        }
        if (airborne) { // landed
            airborne = false;
            airTicks = 0;
            boolean cell = (int) Math.floor(s.x()) == v.cx() && (int) Math.floor(s.z()) == v.cz();
            if (cell && Math.abs(s.y() - v.feetY()) <= 0.2) {
                drops++;
                arrivedOn(idx, v);
                continueAfterLanding(s, c);
            } else {
                fail(Status.OFF_ROUTE, String.format(Locale.ROOT, "landed at %.2f,%.2f,%.2f, not on the planned cell %d,%d,%d", s.x(), s.y(), s.z(), v.cx(), v.cy(), v.cz()));
            }
            return;
        }
        double targetYaw = yawToward(dx, dz);
        c.yaw = targetYaw;
        c.pitch = WALK_PITCH;
        dbgTargetYaw = targetYaw;
        double cross = -(s.x() - u.x()) * uz + (s.z() - u.z()) * ux;
        double along = (s.x() - u.x()) * ux + (s.z() - u.z()) * uz;
        if (Math.abs(cross) > 0.3 && along < 0.3) { // not lined up with the edge: position again
            enterPosition(idx - 1);
            return;
        }
        boolean aligned = Math.abs(wrap(targetYaw - s.yaw())) <= 12;
        double vAlong = s.vx() * ux + s.vz() * uz;
        double f = s.friction();
        double accel = Physics.accel(s.slipperiness(), sprintWouldBeOn(s), false) * s.speedFactor();
        double restNow = along + Physics.coast(vAlong, f);
        double restIfPressed = along + (vAlong + accel) / (1.0 - f);
        // press while the player would still stop short of the edge; do not press if that would fling him past the lower cell
        double pastEdge = dropPastEdge(terrain != null && terrain.hollow(v.cx(), v.cy(), v.cz()));
        if (aligned && restNow < 0.5 + pastEdge && restIfPressed <= 0.5 + DROP_MAX_PAST_EDGE + 0.25) {
            c.forward = true;
            note = "walking off the edge";
        }
    }

    // ================================================================== progress, edge guard

    private void checkProgress(MoveState s, Controls c) {
        if (status != Status.MOVING || airborne || (phase == Phase.JUMP && jumpAge >= 0)) {
            bestTick = ticks;
            return;
        }
        double rem = remaining(s);
        if (rem < bestRemaining - 0.15) {
            bestRemaining = rem;
            bestTick = ticks;
        } else if (phase == Phase.POSITION && s.speed() > 0.02 && !c.anyMove()) {
            bestTick = ticks; // gliding into place with the keys off (pressing keys while sliding along a wall is not progress: Grim run, 24 minutes)
        }
        if (phase == Phase.POSITION && rem > bestRemaining + WALKED_AWAY) {
            fail(Status.STUCK, String.format(Locale.ROOT, "walked away from the point: %.1f blocks to go, was %.1f (at %.2f,%.2f,%.2f)", rem, bestRemaining, s.x(), s.y(), s.z()));
            return;
        }
        if (ticks - bestTick > prof.stuckTicks()) {
            fail(Status.STUCK, String.format(Locale.ROOT, "no progress for %d ticks (%.1f blocks still to go, at %.2f,%.2f,%.2f)", prof.stuckTicks(), rem, s.x(), s.y(), s.z()));
            return;
        }
        // pushed far away from the route (a mob, water, a piston): a new route is needed
        if (phase == Phase.CRUISE) {
            Node n = at(idx);
            double dx = n.x() - ax, dz = n.z() - az;
            double len = Math.hypot(dx, dz);
            if (len > 1e-6) {
                double cross = Math.abs(-(s.x() - ax) * dz / len + (s.z() - az) * dx / len);
                if (cross > OFF_ROUTE_DISTANCE) fail(Status.OFF_ROUTE, String.format(Locale.ROOT, "%.1f blocks off the route", cross));
            }
        }
    }

    /**
     * Never let the player slide off an edge the route does not go over: brake and sneak (sneaking cannot fall off an edge). The sneak
     * is held for a few ticks after the danger passed (no sneak flicker).
     */
    private void guardEdge(MoveState s, Controls c) {
        if (terrain == null || !s.onGround() || phase == Phase.DROP) return;
        if (ticks < guardUntil) c.sneak = true;
        if (s.speed() < 0.05) return;
        double f = s.friction();
        double rx = s.x() + s.vx() / (1.0 - f), rz = s.z() + s.vz() / (1.0 - f);
        if (!terrain.supported(rx, rz, s.y())) {
            c.forward = c.left = c.right = false;
            c.sprint = false;
            c.sneak = true;
            endSprint();
            guardUntil = ticks + GUARD_HOLD_TICKS;
            note = "edge guard: braking";
        }
    }

    private void fail(Status st, String why) {
        status = st;
        stuckReason = why;
    }

    // ================================================================== small maths

    /** The yaw (Minecraft: forward = (-sin yaw, cos yaw)) that looks along the horizontal direction (dx, dz). */
    public static double yawToward(double dx, double dz) {
        return Math.toDegrees(Math.atan2(-dx, dz));
    }

    public static double wrap(double deg) {
        double d = deg % 360.0;
        if (d >= 180.0) d -= 360.0;
        if (d < -180.0) d += 360.0;
        return d;
    }
}
