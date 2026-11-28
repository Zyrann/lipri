package com.smartbuilder.walk;

import java.util.Random;

/**
 * How the view (yaw and pitch) MOVES over time, like a hand on a mouse: smooth from the first frame to the last, no random noise. Pure
 * Java (no Minecraft): the game adapter calls {@link #advance} once per RENDER FRAME with the real time since the previous frame and
 * applies the change to the player exactly the way the mouse does; the tests call it with 50 ms per tick.
 *
 * <p>Two kinds of motion:
 * <ul>
 * <li><b>AIM</b> - to an exact look (a click): a <i>minimum-jerk</i> curve (a quintic polynomial: ease-in, ease-out, the smoothest
 *     motion between two poses). It starts from the CURRENT position, velocity and acceleration (so a new target in mid-turn continues
 *     smoothly), reaches the target EXACTLY, with zero velocity, and never overshoots. HOW LONG it takes is what a hand takes: Fitts's
 *     law, {@code T = a + b * log2(1 + D / W)} ({@link MovementProfile#turnSeconds}) - a small correction is quick, a big turn takes
 *     longer, but never so short that the peak speed passes the profile's limit in degrees per SECOND (so at 60 fps no frame moves the
 *     view by more than that limit / 60) or the peak acceleration passes its limit. A 90 degree turn takes 0.4 s (FAST) to 0.6 s
 *     (CAREFUL). The duration of each turn is varied a little as a whole (a random factor picked once per turn: a person is not equally
 *     fast every time), never per step.</li>
 * <li><b>TRACK</b> - after a target that keeps moving (the direction of the path while walking). Near the target a critically damped
 *     spring follows it with a short lag (no overshoot, no wobble, small noise in the target is smoothed away). When the target is
 *     FAR away (the path turns a sharp corner: the target swings 100 degrees in a few ticks, faster than any spring could follow
 *     without lagging tens of degrees behind, which makes the walker swing wide of the corner) the view is FLICKED to it with the
 *     same minimum-jerk curve an aim uses, re-planned from the present speed whenever the target has moved on, and handed back to the
 *     spring only when it has arrived. So a corner is turned in a fraction of a second, smoothly, like a person turns the mouse.</li>
 * </ul>
 * Yaw is continuous (never wrapped): a target is always reached by the SHORT way round.
 */
public final class HeadMotion {
    public enum Mode { IDLE, AIM, TRACK }

    /** A new AIM target closer than this (degrees) to the one being flown to is the same target (no re-planning for noise). */
    private static final double SAME_TARGET = 0.02;
    /** Longest step the spring is integrated in one go (seconds). */
    private static final double SUB_STEP = 0.0025;
    private static final double MAX_DT = 0.1;
    /** Average speed of a minimum-jerk move times this = its peak speed. */
    public static final double PEAK_OVER_AVERAGE = 1.875;
    /** Following a target: a flick starts when the view is more than this many degrees away from it (the spring copes with less). */
    static final double FLICK_START_DEG = 30;
    /** A flick in progress is re-planned when its target has moved by more than this (degrees). */
    static final double FLICK_RETARGET_DEG = 3;

    private final Random rnd;
    private MovementProfile profile = MovementProfile.CAREFUL;

    private Mode mode = Mode.IDLE;
    private double yaw, pitch;
    private double vYaw, vPitch;   // degrees per second
    private double aYaw, aPitch;   // degrees per second squared

    /** One minimum-jerk curve of both angles (an AIM, or a flick while tracking). */
    private static final class Curve {
        final double[] qy = new double[6], qp = new double[6]; // x0, V0, A0/2, c3, c4, c5 (in units of the normalised time)
        double t, dur, ty, tp;
    }

    private final Curve aim = new Curve();
    private final Curve flick = new Curve();
    private double aimFactor = 1.0;
    private boolean flicking;
    // TRACK
    private double trackYaw, trackPitch;

    public HeadMotion(Random rnd) {
        this.rnd = rnd;
    }

    // ================================================================== state

    public Mode mode() {
        return mode;
    }

    public double yaw() {
        return yaw;
    }

    public double pitch() {
        return pitch;
    }

    public double yawSpeed() {
        return vYaw;
    }

    public double pitchSpeed() {
        return vPitch;
    }

    /** Is the head standing still on an exact aim (an AIM that has finished, or nothing moving at all)? */
    public boolean atRest() {
        return mode == Mode.IDLE;
    }

    /** Is the view being flicked to a far heading right now (tracking, but not by the spring)? */
    public boolean flicking() {
        return flicking;
    }

    /** The exact target of the AIM being flown or just finished (NaN if the last motion was not an AIM). */
    public double aimYaw() {
        return aim.ty;
    }

    public double aimPitch() {
        return aim.tp;
    }

    /** The head is where the real player's view is: (re)start from there, at rest (first frame, or something else moved the view). */
    public void reset(double yaw, double pitch) {
        this.yaw = yaw;
        this.pitch = clampPitch(pitch);
        vYaw = vPitch = aYaw = aPitch = 0;
        mode = Mode.IDLE;
        flicking = false;
        aim.ty = aim.tp = Double.NaN;
    }

    public void setProfile(MovementProfile p) {
        this.profile = p;
    }

    // ================================================================== commands

    /**
     * Fly to the exact look (yaw, pitch). The same target as the one being flown to keeps the curve going; a different one plans a new
     * curve from the present state (position, velocity, acceleration).
     *
     * @return the duration of the planned curve in seconds (0 if the same target is already being flown to)
     */
    public double aimAt(double targetYaw, double targetPitch) {
        double ty = yaw + wrap(targetYaw - yaw);
        double tp = clampPitch(targetPitch);
        if (mode == Mode.AIM && Math.abs(ty - aim.ty) < SAME_TARGET && Math.abs(tp - aim.tp) < SAME_TARGET) return 0;
        if (Math.abs(ty - yaw) < 1e-6 && Math.abs(tp - pitch) < 1e-6 && Math.abs(vYaw) < 1e-6 && Math.abs(vPitch) < 1e-6) {
            yaw = ty; // already exactly there and standing still: nothing to fly
            pitch = tp;
            aim.ty = ty;
            aim.tp = tp;
            vYaw = vPitch = aYaw = aPitch = 0;
            mode = Mode.IDLE;
            flicking = false;
            return 0;
        }
        if (mode != Mode.AIM) aimFactor = 1.0 + profile.turnVariation() * (rnd.nextDouble() * 2 - 1);
        flicking = false;
        plan(aim, ty, tp, aimFactor);
        mode = Mode.AIM;
        return aim.dur;
    }

    /**
     * Follow a moving target (the heading of the path). NaN keeps following the last value (or, when this is the first call, stays
     * where the view is). Near the target the view follows it with a short damped lag; far from it (a sharp corner) it is flicked there
     * with a minimum-jerk curve (see the class comment).
     */
    public void track(double targetYaw, double targetPitch) {
        if (mode != Mode.TRACK) {
            mode = Mode.TRACK;
            aim.ty = aim.tp = Double.NaN;
            trackYaw = yaw;
            trackPitch = pitch;
            flicking = false;
        }
        if (!Double.isNaN(targetYaw)) trackYaw = yaw + wrap(targetYaw - yaw);
        if (!Double.isNaN(targetPitch)) trackPitch = clampPitch(targetPitch);
        double away = Math.hypot(trackYaw - yaw, trackPitch - pitch);
        if (!flicking) {
            if (away > FLICK_START_DEG) startFlick();
        } else if (Math.hypot(trackYaw - flick.ty, trackPitch - flick.tp) > FLICK_RETARGET_DEG) {
            startFlick(); // the target has moved on: fly on to where it is now, from the present speed
        }
    }

    private void startFlick() {
        plan(flick, trackYaw, trackPitch, 1.0);
        flicking = true;
    }

    // ================================================================== time

    /** Moves the head on by {@code dt} seconds of real time. */
    public void advance(double dt) {
        if (!(dt > 0)) return;
        dt = Math.min(dt, MAX_DT);
        switch (mode) {
            case AIM -> {
                if (step(aim, dt)) mode = Mode.IDLE;
            }
            case TRACK -> {
                if (flicking) {
                    if (step(flick, dt)) flicking = false;
                } else {
                    advanceSpring(dt);
                }
            }
            default -> {
            }
        }
    }

    /**
     * Moves along a curve by dt seconds; true when the curve has ended (the view is exactly on its target, at rest). Whatever the curve
     * says, the view never moves further in a frame than the speed limit allows: then the curve's clock runs slower for that frame
     * (the same path, walked at the limit). The planner keeps curves inside the limit, so this only catches a state that was already
     * beyond it - it is the guarantee that no frame of a 60 fps screen jumps by more than limit / 60 degrees.
     */
    private boolean step(Curve c, double dt) {
        double y0 = yaw, p0 = pitch, t0 = c.t;
        double maxStep = maxSpeed() * dt;
        double advance = dt;
        for (int i = 0; ; i++) {
            c.t = t0 + advance;
            if (c.t >= c.dur) {
                double d = Math.hypot(c.ty - y0, c.tp - p0);
                if (d <= maxStep || i >= 6) {
                    yaw = c.ty;
                    pitch = c.tp;
                    vYaw = vPitch = aYaw = aPitch = 0;
                    return true;
                }
            } else {
                double tau = c.t / c.dur;
                double ny = eval(c.qy, tau, 0), np = eval(c.qp, tau, 0);
                double d = Math.hypot(ny - y0, np - p0);
                if (d <= maxStep * 1.0001 || i >= 6) {
                    yaw = ny;
                    pitch = np;
                    vYaw = eval(c.qy, tau, 1) / c.dur;
                    vPitch = eval(c.qp, tau, 1) / c.dur;
                    aYaw = eval(c.qy, tau, 2) / (c.dur * c.dur);
                    aPitch = eval(c.qp, tau, 2) / (c.dur * c.dur);
                    return false;
                }
            }
            // too far for this frame: run the curve's clock slower and look again (the path is smooth, a few rounds settle it)
            double d = c.t >= c.dur ? Math.hypot(c.ty - y0, c.tp - p0) : Math.hypot(eval(c.qy, c.t / c.dur, 0) - y0, eval(c.qp, c.t / c.dur, 0) - p0);
            advance *= maxStep / d * 0.98;
        }
    }

    private void advanceSpring(double dt) {
        double w = profile.headSpring();
        double vMax = maxSpeed(), aMax = maxAccel();
        double left = dt;
        while (left > 1e-9) {
            double h = Math.min(SUB_STEP, left);
            left -= h;
            aYaw = clamp(w * w * (trackYaw - yaw) - 2 * w * vYaw, -aMax, aMax);
            aPitch = clamp(w * w * (trackPitch - pitch) - 2 * w * vPitch, -aMax, aMax);
            vYaw += aYaw * h;
            vPitch += aPitch * h;
            double speed = Math.hypot(vYaw, vPitch); // the limit is on the speed of the view (both angles together), not on each angle
            if (speed > vMax) {
                vYaw *= vMax / speed;
                vPitch *= vMax / speed;
            }
            yaw += vYaw * h;
            pitch += vPitch * h;
        }
        if (pitch > 90) {
            pitch = 90;
            vPitch = Math.min(vPitch, 0);
        } else if (pitch < -90) {
            pitch = -90;
            vPitch = Math.max(vPitch, 0);
        }
    }

    // ================================================================== planning

    /** The view never turns faster than this (degrees per second): the spring's speed limit, the curves' peak speed limit. */
    private double maxSpeed() {
        return profile.maxTurnSpeed();
    }

    /** The view never accelerates harder than this (degrees per second squared). */
    private double maxAccel() {
        return profile.maxTurnAccel();
    }

    /**
     * Plans the curve from the present state to (ty, tp): as long as a hand takes for that angle ({@link MovementProfile#turnSeconds},
     * times this turn's variation factor) when that curve neither overshoots the target nor passes the speed / acceleration limits.
     * Starting from rest that is the first candidate. From a fast turn already under way to a target close ahead or behind (the walker's
     * heading moved, a new click) it may not exist: a longer curve travels further on the present speed before it turns round, so the
     * candidates run from the hand's duration upwards. The speed and acceleration limits are HARD: a curve over them is never taken to
     * save a little overshoot (Task B, first farm trace: a re-planned flick took a 0.1 s curve to avoid half a degree of overshoot and
     * turned the view at 1400 degrees per second, three times the limit); of the curves inside the limits the one with the least
     * overshoot wins, and only if none is inside the limits the one that passes them least.
     */
    private void plan(Curve c, double ty, double tp, double factor) {
        double distance = Math.hypot(ty - yaw, tp - pitch);
        double t0 = Math.max(profile.minTurnSeconds(), profile.turnSeconds(distance) * factor);
        // the state the curve starts from may itself be beyond a limit (a turn already under way): only what the CURVE adds is limited
        double vLimit = Math.max(maxSpeed(), Math.hypot(vYaw, vPitch)) * 1.02, aLimit = Math.max(maxAccel(), Math.hypot(aYaw, aPitch)) * 1.02;
        double bestT = t0, bestCost = Double.MAX_VALUE;
        for (int i = 0; i <= 20; i++) {
            double t = t0 * Math.pow(1.12, i);
            double cost = curveCost(c, ty, tp, t, t0, vLimit, aLimit);
            if (cost < bestCost) {
                bestCost = cost;
                bestT = t;
            }
            if (i == 0 && cost == 0) break; // the hand's own duration is clean: nothing beats it
        }
        if (bestCost > 0) {
            for (int i = 1; i <= 14; i++) {
                double t = t0 * Math.pow(0.9, i);
                double cost = curveCost(c, ty, tp, t, t0, vLimit, aLimit);
                if (cost < bestCost) {
                    bestCost = cost;
                    bestT = t;
                }
            }
        }
        coefficients(c.qy, yaw, vYaw, aYaw, ty, bestT);
        coefficients(c.qp, pitch, vPitch, aPitch, tp, bestT);
        c.dur = bestT;
        c.t = 0;
        c.ty = ty;
        c.tp = tp;
    }

    /** An overshoot up to this many degrees is no overshoot (nobody sees it; it is what a little speed left over from the last motion costs). */
    static final double OVERSHOOT_FREE = 0.25;

    /**
     * How bad a curve of duration t is: 0 for the hand's own duration {@code t0} when the curve is clean (no overshoot past
     * {@link #OVERSHOOT_FREE} degrees, speed and acceleration inside the limits). Passing a limit costs far more than any overshoot:
     * 1 % over the speed limit weighs as much as 50 degrees of overshoot. A curve much longer or shorter than {@code t0} costs a
     * little too (1 per e-fold: a curve ten times as long is only taken to save more than 2 degrees of overshoot), so that of two curves that overshoot alike the ordinary one is taken, and a longer one only when it
     * really overshoots less (a state with a whisper of speed left in the yaw made a 6 s curve for a 0.6 s turn: only that one
     * overshot under the free amount).
     */
    private double curveCost(Curve c, double ty, double tp, double t, double t0, double vLimit, double aLimit) {
        coefficients(c.qy, yaw, vYaw, aYaw, ty, t);
        coefficients(c.qp, pitch, vPitch, aPitch, tp, t);
        double over = Math.max(overshootAmount(c.qy, ty), overshootAmount(c.qp, tp));
        double peakV = 0, peakA = 0;
        for (int i = 0; i <= 24; i++) {
            double tau = i / 24.0;
            peakV = Math.max(peakV, Math.hypot(eval(c.qy, tau, 1), eval(c.qp, tau, 1)) / t);
            peakA = Math.max(peakA, Math.hypot(eval(c.qy, tau, 2), eval(c.qp, tau, 2)) / (t * t));
        }
        double cost = Math.abs(Math.log(t / t0));
        if (over > OVERSHOOT_FREE) cost += over - OVERSHOOT_FREE;
        if (peakV > vLimit) cost += 5000 * (peakV / vLimit - 1) + 50;
        if (peakA > aLimit) cost += 5000 * (peakA / aLimit - 1) + 50;
        return cost;
    }

    /** Quintic from (x0, v0, a0) to x1 at rest after {@code T} seconds (standard quintic Hermite with zero end velocity and acceleration). */
    private static void coefficients(double[] q, double x0, double v0, double a0, double x1, double T) {
        double d = x1 - x0, big0 = v0 * T, acc0 = a0 * T * T;
        q[0] = x0;
        q[1] = big0;
        q[2] = acc0 / 2;
        q[3] = 10 * d - 6 * big0 - 1.5 * acc0;
        q[4] = -15 * d + 8 * big0 + 1.5 * acc0;
        q[5] = 6 * d - 3 * big0 - 0.5 * acc0;
    }

    /** Value (order 0), first (1) or second (2) derivative with respect to the normalised time. */
    private static double eval(double[] q, double tau, int order) {
        return switch (order) {
            case 0 -> q[0] + tau * (q[1] + tau * (q[2] + tau * (q[3] + tau * (q[4] + tau * q[5]))));
            case 1 -> q[1] + tau * (2 * q[2] + tau * (3 * q[3] + tau * (4 * q[4] + tau * 5 * q[5])));
            default -> 2 * q[2] + tau * (6 * q[3] + tau * (12 * q[4] + tau * 20 * q[5]));
        };
    }

    /** How far (degrees) the curve goes past its end value on the side it arrives from (0 if it does not). */
    private static double overshootAmount(double[] q, double x1) {
        double side = Math.signum(x1 - q[0]);
        if (side == 0) return 0;
        double worst = 0;
        for (int i = 1; i <= 24; i++) {
            double x = eval(q, i / 24.0, 0);
            worst = Math.max(worst, (x - x1) * side);
        }
        return worst;
    }

    // ================================================================== small maths

    public static double wrap(double deg) {
        double d = deg % 360.0;
        if (d >= 180.0) d -= 360.0;
        if (d < -180.0) d += 360.0;
        return d;
    }

    private static double clampPitch(double p) {
        return p < -90 ? -90 : Math.min(p, 90);
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : Math.min(v, hi);
    }
}
