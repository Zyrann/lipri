package com.smartbuilder.walk;

/**
 * The player as the walker sees him at the start of a tick (all read from the game by the adapter, never invented here).
 *
 * @param x, y, z          feet position
 * @param vx, vz           horizontal velocity left after the previous tick's friction (what the game keeps in the entity)
 * @param onGround         standing on something
 * @param sneaking         the sneak input is on
 * @param sprinting        the player is sprinting right now
 * @param collided         the last move was stopped by a wall (horizontal collision)
 * @param yaw              the view yaw in degrees (Minecraft: 0 = south, 90 = west, -90 = east, 180 = north)
 * @param pitch            the view pitch in degrees (positive = looking down)
 * @param slipperiness     of the block under the feet (0.6 normal, 0.98 ice)
 * @param speedFactor      the block's velocity multiplier (soul sand / honey slow the player: 1.0 normal)
 * @param canSprint        the hunger bar allows sprinting (more than 6 food points)
 */
public record MoveState(double x, double y, double z, double vx, double vz, boolean onGround, boolean sneaking, boolean sprinting,
                        boolean collided, double yaw, double pitch, double slipperiness, double speedFactor, boolean canSprint) {

    public double friction() {
        return Physics.friction(slipperiness);
    }

    public double speed() {
        return Math.sqrt(vx * vx + vz * vz);
    }

    /** A player standing still on normal ground at (x, y, z) looking along {@code yaw}. */
    public static MoveState at(double x, double y, double z, double yaw) {
        return new MoveState(x, y, z, 0, 0, true, false, false, false, yaw, 0, Physics.NORMAL_SLIPPERINESS, 1.0, true);
    }
}
