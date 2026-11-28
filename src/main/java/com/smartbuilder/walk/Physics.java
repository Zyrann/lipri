package com.smartbuilder.walk;

/**
 * The vanilla 1.21.1 player movement numbers the walker plans with (source: {@code LivingEntity.travel / jump / applyMovementInput},
 * {@code Entity.updateVelocity}, {@code ClientPlayerEntity.tickMovement}; all read in the Yarn-named 1.21.1 sources).
 *
 * <p>Ground movement, per tick, for the horizontal velocity vector v (the value left after the previous tick's friction):
 * <pre>
 *   v' = v + a          a = input * speed   (speed = 0.1, sprint x1.3, sneak input x0.3, key input 0.98)
 *   position += v'
 *   v'' = v' * friction  (friction = block slipperiness 0.6 * 0.91 = 0.546; in the air 0.91)
 * </pre>
 * This is LINEAR, so if the player applies input {@code a} now and then lets go of every key, he comes to rest exactly at
 * {@code position + (v + a) / (1 - friction)}: every one-tick key tap moves him {@code a / (1 - friction)} = 0.216 blocks (walking)
 * however the taps are spaced. The walker uses that to stop within a tenth of a block of a point.
 */
public final class Physics {
    private Physics() {
    }

    /** {@code generic.movement_speed} of a player. */
    public static final double BASE_SPEED = 0.1;
    /** {@code LivingEntity.tickMovement} scales the key input by this. */
    public static final double INPUT = 0.98;
    public static final double SPRINT_FACTOR = 1.3;
    /** {@code player.sneaking_speed} attribute (1.21). */
    public static final double SNEAK_FACTOR = 0.3;
    /** The horizontal velocity factor per tick on a block of slipperiness s is s * 0.91; in the air it is 0.91. */
    public static final double DRAG = 0.91;
    public static final double NORMAL_SLIPPERINESS = 0.6;
    public static final double AIR_ACCEL = 0.02;
    public static final double GRAVITY = 0.08;
    public static final double VERTICAL_DRAG = 0.98;
    public static final double JUMP_VELOCITY = 0.42;
    /** Below this a velocity component is set to zero ({@code LivingEntity.tickMovement}). */
    public static final double VELOCITY_CUTOFF = 0.003;
    public static final double HALF_WIDTH = 0.3;

    /** Friction factor on a block of the given slipperiness. */
    public static double friction(double slipperiness) {
        return slipperiness * DRAG;
    }

    /**
     * Acceleration per tick on the ground for one key (input 0.98): the speed the game passes to {@code updateVelocity} is
     * {@code movementSpeed * (0.216 / slipperiness^3)}, which is exactly the movement speed on normal blocks (0.6^3 = 0.216).
     */
    public static double accel(double slipperiness, boolean sprint, boolean sneak) {
        double speed = BASE_SPEED * (sprint ? SPRINT_FACTOR : 1.0) * (0.216 / (slipperiness * slipperiness * slipperiness));
        return speed * INPUT * (sneak ? SNEAK_FACTOR : 1.0);
    }

    /** Where the player comes to rest along one axis if he applies {@code a} now and then nothing. */
    public static double rest(double pos, double v, double a, double friction) {
        return pos + (v + a) / (1.0 - friction);
    }

    /** How far he still slides if he lets go of every key right now (velocity {@code v} before this tick's move). */
    public static double coast(double v, double friction) {
        return v / (1.0 - friction);
    }

    /**
     * Horizontal distance covered in the first {@code ticks} ticks after pressing jump while walking forward with speed {@code v}
     * (velocity component before the jump tick). Tick 1 still uses the ground rules (the jump velocity is set, then {@code travel}
     * sees the player on the ground); later ticks are in the air (acceleration 0.02, factor 0.91).
     */
    public static double jumpTravel(double v, int ticks, double friction, boolean sprint) {
        double a1 = accel(NORMAL_SLIPPERINESS, sprint, false);
        double aAir = AIR_ACCEL * INPUT * (sprint ? SPRINT_FACTOR : 1.0);
        double vel = v + a1, dist = vel;
        vel *= friction;
        for (int t = 2; t <= ticks; t++) {
            vel += aAir;
            dist += vel;
            vel *= DRAG;
        }
        return dist;
    }

    /** Feet height above the take-off floor after {@code ticks} ticks of a jump (1: 0.42, 3: 1.0013, 5: 1.2492, apex about 1.2522). */
    public static double jumpHeight(int ticks) {
        double y = 0, vy = JUMP_VELOCITY;
        for (int t = 1; t <= ticks; t++) {
            y += vy;
            vy = (vy - GRAVITY) * VERTICAL_DRAG;
        }
        return y;
    }

    /** Ticks a fall of {@code height} blocks takes (from standing still at the edge). */
    public static int fallTicks(double height) {
        double y = 0, vy = 0;
        int t = 0;
        while (y < height && t < 200) {
            vy = (vy - GRAVITY) * VERTICAL_DRAG;
            y -= vy;
            t++;
        }
        return t;
    }
}
