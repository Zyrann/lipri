package com.smartbuilder.walk;

/** What the walker may ask the world beyond its route (implemented over the real world by the adapter, over a test map in tests). */
public interface Terrain {
    /**
     * Is there something to stand on under the horizontal point (x, z), at most about a step (0.6) below {@code feetY}? Used to
     * notice that the player is about to slide off an edge that the route does not mean to go over.
     */
    boolean supported(double x, double z, double feetY);

    /** A recovery backstep must be able to coast to a stop over supported ground. */
    default boolean canBackstep(MoveState from) {
        if (!from.onGround()) return false;
        double angle = Math.toRadians(from.yaw());
        double accel = Physics.accel(from.slipperiness(), false, true);
        double dx = Physics.coast(from.vx() + Math.sin(angle) * accel, from.friction());
        double dz = Physics.coast(from.vz() - Math.cos(angle) * accel, from.friction());
        return supported(from.x() + dx * 0.5, from.z() + dz * 0.5, from.y())
            && supported(from.x() + dx, from.z() + dz, from.y()) && clearMove(from, dx, dz);
    }

    /** Can the body reach this horizontal displacement without clipping a wall? Used for ground corrections, never jumps. */
    default boolean clearMove(MoveState from, double dx, double dz) {
        return true;
    }

    /**
     * Is the floor cell (cx, cy, cz) a BOWL - its standing surface lies below a rim around it (a composter, a hopper, a cauldron)? A drop INTO such a cell must carry the
     * body further over the edge than an ordinary drop: the 0.6 wide body only fits in the middle (a composter's inside is 0.75 wide, so the centre must be within 0.075 of
     * the middle), and at the edge of the rim it simply stands on the rim. Default: no.
     */
    default boolean hollow(int cx, int cy, int cz) {
        return false;
    }
}
