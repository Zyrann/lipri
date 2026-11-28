package com.smartbuilder.walk;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Runs a follower on the simulated player and measures the same things tools/analyze_trace.py measures on a real trace: key flips,
 * twitching (forward then back, left then right, a key pressed again within 5 ticks of being let go), stops in the middle of a walk,
 * left-right-left flips of the view while walking straight, corrections.
 */
final class WalkMetrics {
    final List<Controls> controls = new ArrayList<>();
    final List<String> phases = new ArrayList<>();
    final List<double[]> states = new ArrayList<>(); // x, z, vx, vz, yaw
    /** The yaw the walker wanted at every tick (NaN = none). */
    final List<Double> wantedYaws = new ArrayList<>();
    /** Degrees the view moved in every 1/60 s frame (see {@link PlayerSim#frameSteps}). */
    List<Double> frameSteps = new ArrayList<>();
    PathFollower.Status status;
    /** Why the walk failed (the follower's own words), or null. */
    String stuckReason;
    double endX, endZ;
    int ticks;

    static WalkMetrics run(TestField f, Route route, MovementProfile p, double sx, double sy, double sz, double yaw, long seed, boolean sneakAtGoal) {
        return run(f, route, p, sx, sy, sz, yaw, seed, sneakAtGoal, Double.NaN, Double.NaN);
    }

    /** Like {@link #run(TestField, Route, MovementProfile, double, double, double, double, long, boolean)}; the view turns to the click look (finalYaw, finalPitch) while he walks, as in the game. */
    static WalkMetrics run(TestField f, Route route, MovementProfile p, double sx, double sy, double sz, double yaw, long seed, boolean sneakAtGoal,
                           double finalYaw, double finalPitch) {
        WalkMetrics m = new WalkMetrics();
        PlayerSim sim = new PlayerSim(f, sx, sy, sz, yaw);
        sim.profile = p;
        PathFollower pf = new PathFollower(route, p, f, new Random(seed), sneakAtGoal);
        if (!Double.isNaN(finalYaw)) pf.setFinalLook(finalYaw, finalPitch);
        int t = 0;
        while (pf.status() == PathFollower.Status.MOVING && t < 2000) {
            MoveState s = sim.state();
            Controls c = pf.tick(s);
            m.controls.add(c);
            m.wantedYaws.add(c.yaw);
            m.phases.add(pf.activity());
            m.states.add(new double[]{s.x(), s.z(), s.vx(), s.vz(), s.yaw()});
            sim.tick(c);
            t++;
        }
        m.frameSteps = new ArrayList<>(sim.frameSteps);
        for (int i = 0; i < 30; i++) sim.tick(new Controls());
        m.status = pf.status();
        m.stuckReason = pf.stuckReason();
        m.endX = sim.x;
        m.endZ = sim.z;
        m.ticks = t;
        return m;
    }

    private static boolean key(Controls c, char k) {
        return switch (k) {
            case 'F' -> c.forward;
            case 'B' -> c.back;
            case 'L' -> c.left;
            case 'R' -> c.right;
            case 'P' -> c.sprint;
            case 'N' -> c.sneak;
            default -> false;
        };
    }

    /** Changes of state of forward / back / left / right / sprint / sneak between consecutive ticks. */
    int keyFlips() {
        int n = 0;
        for (int i = 1; i < controls.size(); i++) for (char k : "FBLRPN".toCharArray()) if (key(controls.get(i), k) != key(controls.get(i - 1), k)) n++;
        return n;
    }

    /** Presses of one key of the pair while the other had been pressed within the last 5 ticks (opposite keys in quick succession). */
    int opposite(char a, char b) {
        int n = 0;
        for (int i = 1; i < controls.size(); i++) {
            for (char[] pair : new char[][]{{a, b}, {b, a}}) {
                if (key(controls.get(i), pair[0]) && !key(controls.get(i - 1), pair[0])) {
                    for (int j = Math.max(0, i - 5); j < i; j++) {
                        if (key(controls.get(j), pair[1])) {
                            n++;
                            break;
                        }
                    }
                }
            }
        }
        return n;
    }

    /**
     * A key pressed again within 5 ticks of being let go (on, off, on) while the player is still MOVING (faster than 0.02 blocks per
     * tick): that is the twitch. Pressing again after he has come to rest (a stop, then the jump or a correction) is not.
     */
    int onOffOn(char k) {
        int n = 0;
        int lastOff = -100;
        for (int i = 1; i < controls.size(); i++) {
            boolean now = key(controls.get(i), k), before = key(controls.get(i - 1), k);
            if (!now && before) lastOff = i;
            double[] s = states.get(i);
            boolean moving = Math.hypot(s[2], s[3]) > 0.02;
            if (now && !before && i - lastOff <= 5 && moving) n++;
        }
        return n;
    }

    /** Ticks in the walking phase (after {@code fromTick}) in which forward is not held. */
    int forwardReleasedWhileWalking(int fromTick) {
        int n = 0;
        for (int i = fromTick; i < controls.size(); i++) if (phases.get(i).equals("Walking") && !controls.get(i).forward) n++;
        return n;
    }

    /** Left-right-left turns of the view (steps over 0.4 degrees) within 8 ticks while walking. */
    int headingFlips() {
        int n = 0;
        List<int[]> hist = new ArrayList<>();
        for (int i = 1; i < states.size(); i++) {
            if (!phases.get(i).equals("Walking") || !phases.get(i - 1).equals("Walking")) {
                hist.clear();
                continue;
            }
            double d = PathFollower.wrap(states.get(i)[4] - states.get(i - 1)[4]);
            if (Math.abs(d) <= 0.4) continue;
            final int at = i;
            hist.add(new int[]{i, d > 0 ? 1 : -1});
            hist.removeIf(h -> at - h[0] > 8);
            int k = hist.size();
            if (k >= 3 && hist.get(k - 1)[1] == hist.get(k - 3)[1] && hist.get(k - 2)[1] != hist.get(k - 1)[1]) n++;
        }
        return n;
    }

    /**
     * Correction taps at the end of a stop: after the approach (movement keys held in the positioning phase) was let go of, how many times
     * a movement key is pressed again from (nearly) standing still (a tap of any direction = one) - what tools/analyze_trace.py calls
     * correction_presses. A press made while he is still moving (the approach going on after the sneak key came on, a sideways step of
     * the approach) is part of the approach, not a correction.
     */
    int correctionPresses() {
        boolean approached = false, released = false, prev = false;
        int presses = 0;
        for (int i = 0; i < controls.size(); i++) {
            boolean any = controls.get(i).anyMove();
            if (!phases.get(i).equals("Positioning")) {
                prev = any;
                continue;
            }
            if (any) approached = true;
            if (approached && !any) released = true;
            double[] s = states.get(i);
            if (released && any && !prev && Math.hypot(s[2], s[3]) < TAP_SPEED) presses++;
            prev = any;
        }
        return presses;
    }

    /** A movement key pressed at less than this speed (blocks per tick) is a tap that starts from rest. */
    static final double TAP_SPEED = 0.02;

    /** The biggest step the view made in one frame of a 60 fps screen (degrees). */
    double maxFrameJump() {
        double worst = 0;
        for (double d : frameSteps) worst = Math.max(worst, d);
        return worst;
    }

    /** The p-th percentile (0..100) of the view's angular speed in degrees per second over the frames in which it turned. */
    double viewSpeedPercentile(double p) {
        List<Double> v = new ArrayList<>();
        for (double d : frameSteps) if (d > 0.01) v.add(d * 60);
        if (v.isEmpty()) return 0;
        java.util.Collections.sort(v);
        return v.get(Math.min(v.size() - 1, (int) Math.round(p / 100.0 * (v.size() - 1))));
    }

    /**
     * After a corner: does the view swing past the yaw the walker wants and back? Counts the times the error (view - wanted) changes sign
     * with more than 3 degrees on both sides while walking and while the wanted yaw stands still (it changed by less than 2 degrees in the
     * last 4 ticks): a target that itself reverses (an S curve) makes the view cross it legitimately, a target that stands still must not
     * be crossed back and forth (what tools/analyze_trace.py calls sway_flips_over_3deg).
     */
    int swayFlips() {
        int flips = 0, prev = 0;
        for (int i = 0; i < states.size(); i++) {
            double w = wantedYaws.get(i);
            if (!phases.get(i).equals("Walking") || Double.isNaN(w)) {
                prev = 0;
                continue;
            }
            if (i >= 4 && !Double.isNaN(wantedYaws.get(i - 4)) && Math.abs(PathFollower.wrap(w - wantedYaws.get(i - 4))) >= 2.0) { // the target is moving
                prev = 0;
                continue;
            }
            double e = PathFollower.wrap(states.get(i)[4] - w);
            if (Math.abs(e) <= 3.0) continue;
            int sg = e > 0 ? 1 : -1;
            if (prev != 0 && sg != prev) flips++;
            prev = sg;
        }
        return flips;
    }

    /** Ticks after {@code fromTick} in the walking phase in which no movement key is pressed and the player has (nearly) stopped. */
    int idleTicksWhileWalking(int fromTick) {
        int n = 0;
        for (int i = fromTick; i < controls.size(); i++) {
            double[] s = states.get(i);
            if (phases.get(i).equals("Walking") && !controls.get(i).anyMove() && Math.hypot(s[2], s[3]) < 0.06) n++;
        }
        return n;
    }

    /** Largest distance from the straight line from (x0, z0) to (x1, z1) over the whole walk. */
    double maxCrossTrack(double x0, double z0, double x1, double z1) {
        double dx = x1 - x0, dz = z1 - z0, len = Math.hypot(dx, dz);
        double worst = 0;
        for (double[] s : states) worst = Math.max(worst, Math.abs(-(s[0] - x0) * dz / len + (s[1] - z0) * dx / len));
        return worst;
    }

    /** Presses of exactly one tick (a deliberate tap) of forward / back / left / right. */
    int singleTicks() {
        int n = 0;
        for (char k : "FBLR".toCharArray()) {
            for (int i = 1; i + 1 < controls.size(); i++) {
                if (key(controls.get(i), k) && !key(controls.get(i - 1), k) && !key(controls.get(i + 1), k)) n++;
            }
        }
        return n;
    }

    String keyString() {
        StringBuilder sb = new StringBuilder();
        for (Controls c : controls) sb.append(keys(c)).append(' ');
        return sb.toString();
    }

    static String keys(Controls c) {
        return (c.forward ? "F" : "-") + (c.back ? "B" : "-") + (c.left ? "L" : "-") + (c.right ? "R" : "-") + (c.jump ? "J" : "-") + (c.sprint ? "P" : "-")
            + (c.sneak ? "N" : "-");
    }
}
