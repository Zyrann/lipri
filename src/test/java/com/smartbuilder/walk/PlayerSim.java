package com.smartbuilder.walk;

/**
 * A model of the vanilla 1.21.1 client player on a {@link TestField}: input scaling (0.98, sprint x1.3, sneak x0.3), ground and
 * air acceleration, friction 0.6 * 0.91 / 0.91, gravity, jumping (0.42), auto-step (0.6), collisions with walls, the sneak ledge
 * clip, and the double-tap sprint. Written from the game code ({@code ClientPlayerEntity.tickMovement}, {@code LivingEntity.travel},
 * {@code Entity.move}) as an independent check of {@link PathFollower}; the real game is the final judge (runSelftest).
 */
final class PlayerSim {
    final TestField w;
    double x, y, z, vx, vy, vz;
    double yaw, pitch;
    /** The view follows the wanted heading like the game's view motion does between two ticks (see HeadMotion). */
    final HeadMotion head = new HeadMotion(new java.util.Random(1));
    MovementProfile profile = TestProfiles.FAST;
    boolean onGround = true, sprinting, sneakInput, sneakPose, collided;
    boolean hunger = true;
    /** Optional ceiling over the take-off cell, independent of the heightfield floor. */
    int ceilingX, ceilingZ;
    double ceilingBottom = Double.POSITIVE_INFINITY;
    /** Optional narrow support over the heightfield, for a non-full floor shape. */
    StepClearance.Box narrowSupport;
    // vanilla state
    int doubleTapTimer, jumpCooldown;
    boolean prevWalking;
    // bookkeeping for tests
    int ticks;
    double maxFall;
    boolean touchedHazard;
    int forwardPresses, sprintTicks, jumpsPressed;
    private double fallStart = Double.NaN;

    PlayerSim(TestField w, double x, double y, double z, double yaw) {
        this.w = w;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
    }

    MoveState state() {
        return new MoveState(x, y, z, vx, vz, onGround, sneakInput, sprinting, collided, yaw, pitch, Physics.NORMAL_SLIPPERINESS, 1.0, hunger);
    }

    /**
     * One client tick with these controls. The physics of the tick uses the view as it is at the START of the tick (the game moves the
     * view between ticks, per frame); the wanted heading of the controls only steers where the view goes AFTER the tick.
     */
    void tick(Controls c) {
        ticks++;
        // ---- ClientPlayerEntity.tickMovement
        if (doubleTapTimer > 0) doubleTapTimer--;
        boolean prevSneakInput = sneakInput;
        boolean wasWalking = prevWalking;
        boolean pose = sneakPose;
        sneakInput = c.sneak;
        double forward = (c.forward ? 1 : 0) - (c.back ? 1 : 0), sideways = (c.left ? 1 : 0) - (c.right ? 1 : 0);
        if (pose) { // slow down applies with the pose, which lags the input by a tick
            forward *= Physics.SNEAK_FACTOR;
            sideways *= Physics.SNEAK_FACTOR;
        }
        boolean walking = forward >= 0.8;
        sneakPose = sneakInput;
        if (prevSneakInput) doubleTapTimer = 0;
        boolean canStart = !sprinting && walking && hunger;
        if (onGround && !prevSneakInput && !wasWalking && canStart) {
            if (doubleTapTimer <= 0 && !c.sprint) doubleTapTimer = 7;
            else sprinting = true;
        }
        if (canStart && c.sprint) sprinting = true;
        if (sprinting) {
            boolean stop = !(forward > 1e-5) || !hunger;
            if (stop || collided) sprinting = false;
        }
        prevWalking = walking;
        if (c.forward) forwardPresses++;
        if (sprinting) sprintTicks++;
        // jumping
        if (c.jump) {
            if (onGround && jumpCooldown == 0) {
                vy = Physics.JUMP_VELOCITY;
                if (sprinting) {
                    vx += -Math.sin(Math.toRadians(yaw)) * 0.2;
                    vz += Math.cos(Math.toRadians(yaw)) * 0.2;
                }
                jumpCooldown = 10;
                jumpsPressed++;
            }
        } else jumpCooldown = 0;
        if (jumpCooldown > 0) jumpCooldown--;
        // ---- LivingEntity.travel
        forward *= Physics.INPUT;
        sideways *= Physics.INPUT;
        double speed = onGround ? Physics.BASE_SPEED * (sprinting ? Physics.SPRINT_FACTOR : 1.0) : Physics.AIR_ACCEL * (sprinting ? Physics.SPRINT_FACTOR : 1.0);
        double len2 = forward * forward + sideways * sideways;
        if (len2 < 1e-7) {
            forward = sideways = 0;
        } else if (len2 > 1.0) {
            double k = 1.0 / Math.sqrt(len2);
            forward *= k;
            sideways *= k;
        }
        double sin = Math.sin(Math.toRadians(yaw)), cos = Math.cos(Math.toRadians(yaw));
        double f = onGround ? Physics.NORMAL_SLIPPERINESS * Physics.DRAG : Physics.DRAG;
        vx += (sideways * cos - forward * sin) * speed;
        vz += (forward * cos + sideways * sin) * speed;
        move(vx, vy, vz);
        vx *= f;
        vz *= f;
        vy = (vy - Physics.GRAVITY) * Physics.VERTICAL_DRAG;
        if (onGround) vy = 0;
        if (Math.abs(vx) < Physics.VELOCITY_CUTOFF) vx = 0;
        if (Math.abs(vz) < Physics.VELOCITY_CUTOFF) vz = 0;
        int cx = (int) Math.floor(x), cz = (int) Math.floor(z);
        if (w.hazardAt(cx, cz) || w.hazardAt((int) Math.floor(x - 0.3), cz) || w.hazardAt((int) Math.floor(x + 0.3), cz)
            || w.hazardAt(cx, (int) Math.floor(z - 0.3)) || w.hazardAt(cx, (int) Math.floor(z + 0.3))) touchedHazard = true;
        // ---- the view between this tick and the next
        head.setProfile(profile);
        if (Math.abs(head.yaw() - yaw) > 1e-9 || Math.abs(head.pitch() - pitch) > 1e-9) head.reset(yaw, pitch); // a test moved the view
        head.track(c.yaw, c.pitch);
        // three rendered frames of 1/60 s per tick: what the camera shows, so a test can measure the view's speed and the biggest step of a frame
        double fy = head.yaw(), fp = head.pitch();
        for (int i = 0; i < 3; i++) {
            head.advance(1.0 / 60);
            frameSteps.add(Math.hypot(head.yaw() - fy, head.pitch() - fp));
            fy = head.yaw();
            fp = head.pitch();
        }
        yawStep = head.yaw() - yaw;
        yaw = head.yaw();
        pitch = head.pitch();
    }

    /** How far the view turned after the last tick (degrees). */
    double yawStep;
    /** Degrees the view (yaw and pitch together) moved in every simulated frame of 1/60 s. */
    final java.util.List<Double> frameSteps = new java.util.ArrayList<>();

    /** Highest floor top under the footprint among columns at or below {@code feet}. */
    private double floorUnder(double px, double pz, double feet) {
        double best = TestField.VOID;
        for (int cx = (int) Math.floor(px - 0.3 + 1e-9); cx <= (int) Math.floor(px + 0.3 - 1e-9); cx++) {
            for (int cz = (int) Math.floor(pz - 0.3 + 1e-9); cz <= (int) Math.floor(pz + 0.3 - 1e-9); cz++) {
                double t = w.topAt(cx, cz);
                if (t <= feet + 1e-9 && t > best) best = t;
            }
        }
        if (overlapsSupport(px, pz) && narrowSupport.maxY() <= feet + 1e-9)
            best = Math.max(best, narrowSupport.maxY());
        return best;
    }

    private boolean overlapsSupport(double px, double pz) {
        return narrowSupport != null && px + Physics.HALF_WIDTH > narrowSupport.minX() + 1e-9
            && px - Physics.HALF_WIDTH < narrowSupport.maxX() - 1e-9
            && pz + Physics.HALF_WIDTH > narrowSupport.minZ() + 1e-9
            && pz - Physics.HALF_WIDTH < narrowSupport.maxZ() - 1e-9;
    }

    /** Entity.adjustMovementForCollisions: the step-height alternative requires ground contact; an ascending jump cannot auto-step. */
    private boolean blocked(double px, double pz, double feet) {
        for (int cx = (int) Math.floor(px - 0.3 + 1e-9); cx <= (int) Math.floor(px + 0.3 - 1e-9); cx++) {
            for (int cz = (int) Math.floor(pz - 0.3 + 1e-9); cz <= (int) Math.floor(pz + 0.3 - 1e-9); cz++) {
                double t = w.topAt(cx, cz);
                if (t > feet + (onGround ? 0.6 : 0) + 1e-9) return true;
            }
        }
        return overlapsSupport(px, pz) && narrowSupport.maxY() > feet + (onGround ? 0.6 : 0) + 1e-9
            && narrowSupport.minY() < feet + 1.8 - 1e-9;
    }

    /** {@code Entity.move}: vertical first, then the larger horizontal axis first. */
    private void move(double dx, double dy, double dz) {
        collided = false;
        boolean wasGround = onGround;
        double ny = y + dy;
        if (dy > 0 && Math.floor(x - 0.3) <= ceilingX && Math.floor(x + 0.3) >= ceilingX
            && Math.floor(z - 0.3) <= ceilingZ && Math.floor(z + 0.3) >= ceilingZ && ny + 1.8 > ceilingBottom) {
            ny = ceilingBottom - 1.8;
            vy = 0; // Entity.move clips the upward axis before gravity is applied.
        }
        boolean nowGround = false;
        if (dy <= 0) {
            // the highest floor between the old and the new feet (a block whose top the feet pass through is landed on)
            double land = floorUnder(x, z, y);
            if (ny <= land + 1e-9 && land > TestField.VOID / 2) {
                ny = land;
                nowGround = true;
            }
        }
        if (!nowGround && wasGround) fallStart = y;
        if (nowGround && !Double.isNaN(fallStart)) {
            maxFall = Math.max(maxFall, fallStart - ny);
            fallStart = Double.NaN;
        }
        onGround = nowGround;
        y = ny;
        if (Math.abs(dx) < Math.abs(dz)) {
            moveZ(dz);
            moveX(dx);
        } else {
            moveX(dx);
            moveZ(dz);
        }
        // walked off an edge?
        if (onGround && floorUnder(x, z, y + 1e-9) < y - 1e-9) {
            onGround = false;
            fallStart = y;
        }
    }

    private void moveX(double dx) {
        if (dx == 0) return;
        double nx = x + dx;
        if (sneakPose && onGround && !supportedAt(nx, z)) {
            double step = Math.signum(dx) * 0.05;
            nx = x;
            while (Math.abs(nx + step - x) <= Math.abs(dx) + 1e-9 && supportedAt(nx + step, z)) nx += step;
        }
        if (blocked(nx, z, y)) {
            collided = true;
            double lo = x, hi = nx;
            for (int i = 0; i < 20; i++) {
                double mid = (lo + hi) / 2;
                if (blocked(mid, z, y)) hi = mid;
                else lo = mid;
            }
            nx = lo;
            // Entity.move zeroes the velocity component clipped by a horizontal collision, before LivingEntity.travel applies drag.
            vx = 0;
        }
        if (onGround) {
            double f = floorUnder(nx, z, y + 0.6 + 1e-9);
            if (f > y) y = f; // auto-step
        }
        x = nx;
    }

    private void moveZ(double dz) {
        if (dz == 0) return;
        double nz = z + dz;
        if (sneakPose && onGround && !supportedAt(x, nz)) {
            double step = Math.signum(dz) * 0.05;
            nz = z;
            while (Math.abs(nz + step - z) <= Math.abs(dz) + 1e-9 && supportedAt(x, nz + step)) nz += step;
        }
        if (blocked(x, nz, y)) {
            collided = true;
            double lo = z, hi = nz;
            for (int i = 0; i < 20; i++) {
                double mid = (lo + hi) / 2;
                if (blocked(x, mid, y)) hi = mid;
                else lo = mid;
            }
            nz = lo;
            vz = 0;
        }
        if (onGround) {
            double f = floorUnder(x, nz, y + 0.6 + 1e-9);
            if (f > y) y = f;
        }
        z = nz;
    }

    /** Sneak rule: some column under the footprint holds the feet up (within a step below). */
    private boolean supportedAt(double px, double pz) {
        return floorUnder(px, pz, y + 0.6 + 1e-9) >= y - 0.6 - 1e-9;
    }
}
