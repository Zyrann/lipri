package com.smartbuilder.execute;

import com.smartbuilder.walk.HeadMotion;
import com.smartbuilder.walk.MovementProfile;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.MathHelper;

import java.util.Random;

/**
 * Turning the view like a hand on a mouse. The view is moved EVERY RENDER FRAME (from {@code MouseMixin}, at the place in the frame
 * where the game applies the real mouse: {@code MinecraftClient.render -> Mouse.tick -> updateMouse -> Entity.changeLookDirection}) by
 * a smooth curve over real time ({@link HeadMotion}: a minimum-jerk aim to an exact look, or a critically damped follow of the path's
 * heading while walking), so the camera moves on every frame and never in 20 Hz steps.
 *
 * <p><b>Interpolation.</b> Minecraft draws the camera at {@code lerp(partialTick, prevYaw, yaw)}. Changing only {@code yaw} between
 * ticks would make the picture jump by the whole change at the next frame and the tick's {@code baseTick} copies yaw into prevYaw
 * anyway. So the view is changed the way {@code Entity.changeLookDirection} changes it for the mouse: yaw and pitch are set and
 * prevYaw and prevPitch are moved by the SAME amount, so the camera shows exactly the new view on this very frame. (The Stage 4
 * version set the yaw once per tick, before {@code baseTick}: in every trace frame prevYaw was equal to yaw, the camera froze for
 * a whole tick and then jumped by the tick's turn, up to 116 degrees in one frame.)
 *
 * <p><b>The server.</b> Exactly one rotation per tick, made of the view the player really has at that tick: the movement packet of a tick carries
 * {@code ClientPlayerEntity.getYaw() / getPitch()} (vanilla {@code sendMovementPackets}), and the view is only ever changed BEFORE it (here, at the start of the
 * tick, and per frame by {@code MouseMixin}). So there is nothing to hand to anyone: {@link #request} only records which tick "asked" and what the view was, which is
 * what the click rule below needs. (Before the standalone migration this was a call into a rotation library with the view the player already had - a no-op by
 * construction; see MIGRATION.md section 2.7.)
 *
 * <p><b>The click.</b> Made at the start of the executor's tick, before this tick's movement packet, exactly where vanilla makes it
 * ({@code MinecraftClient.handleInputEvents} runs before the entities tick), and only when the view is the SAME as the one the previous
 * tick's movement packet carried, so the server already knows the look the click is made with. The packets of a tick are then
 * [reply to the server's transaction ping, click, movement], like a real player's. (Stage 4 server test: a click sent from a rotation
 * callback, AFTER the movement packet, was flagged by GrimAC's "Post" check 67 times in one run and nothing else.)
 *
 * <p>At most ONE rotation request per tick (a mouse sends one look per tick, not several).
 */
final class Aim {
    /** Two views closer than this (degrees) are the same view. */
    private static final double SAME = 1e-3;

    private final HeadMotion head;
    private MovementProfile profile = MovementProfile.CAREFUL;
    private int tick;
    private int requestedTick = Integer.MIN_VALUE;
    /** The view of the last request (this tick or an earlier one). */
    private float reqYaw = Float.NaN, reqPitch = Float.NaN;
    /** What the previous tick's movement packet carried (NaN: no request was made in the previous tick). */
    private float sentYaw = Float.NaN, sentPitch = Float.NaN;
    private boolean active;
    private long lastNanos;
    /** The view as the driver last put it into the player: another value means something else moved the view. */
    private float setYaw = Float.NaN, setPitch = Float.NaN;
    private int outsideMoves;
    private int frames;

    Aim(Random rnd) {
        this.head = new HeadMotion(rnd);
    }

    // ================================================================== life cycle and time

    /**
     * Called once at the start of every executor tick. {@code p} is null when nothing may move the view now (paused, stopped): the driver lets go until the next call with a player.
     */
    void newTick(int tick, ClientPlayerEntity p) {
        this.tick = tick;
        if (p == null) {
            release();
            return;
        }
        if (!active) {
            active = true;
            head.reset(p.getYaw(), p.getPitch());
            lastNanos = System.nanoTime();
            setYaw = p.getYaw();
            setPitch = p.getPitch();
        }
        advanceTo(p, System.nanoTime());
        sentYaw = reqYaw; // the request of the previous tick: what the server has been told by now
        sentPitch = reqPitch;
        p.setHeadYaw(p.getYaw());
    }

    /** Let go: the view is the player's again (no target, nothing requested). */
    void release() {
        active = false;
        reqYaw = reqPitch = sentYaw = sentPitch = setYaw = setPitch = Float.NaN;
        requestedTick = Integer.MIN_VALUE;
    }

    /** Once per rendered frame (from the mouse mixin): moves the view on by the real time since the last time. */
    void frame(MinecraftClient mc) {
        if (!active) return;
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null) {
            release();
            return;
        }
        frames++;
        if (mc.isPaused()) { // the integrated server is paused: the game's time stands still
            lastNanos = System.nanoTime();
            return;
        }
        boolean turning = Math.abs(head.yawSpeed()) + Math.abs(head.pitchSpeed()) > 20; // degrees per second: really turning, not just following a steady heading
        float oy = p.getYaw(), op = p.getPitch();
        advanceTo(p, System.nanoTime());
        if (turning) AimStats.frame(Math.hypot(HeadMotion.wrap(p.getYaw() - oy), p.getPitch() - op));
    }

    /** Number of times something other than this driver moved the view (a server correction, the real mouse) - for the trace and tests. */
    int outsideMoves() {
        return outsideMoves;
    }

    private void advanceTo(ClientPlayerEntity p, long now) {
        double dt = lastNanos == 0 ? 0 : (now - lastNanos) / 1e9;
        lastNanos = now;
        if (!Float.isNaN(setYaw) && (Math.abs(p.getYaw() - setYaw) > SAME || Math.abs(p.getPitch() - setPitch) > SAME)) {
            // something else moved the view (the real mouse, a server correction): carry on from where it is, and say so in the trace, so that a
            // stretch of fast turning that is not ours can be told from one that is (Task B: a Grim run had a 0.3 s sweep of 107 degrees that the
            // planned curve knew nothing about)
            if (MoveTrace.enabled()) {
                MoveTrace.event("OUTSIDE-MOVE", String.format(java.util.Locale.ROOT, "the view was moved by something else: %.2f / %.2f -> %.2f / %.2f", setYaw, setPitch, p.getYaw(), p.getPitch()));
            }
            head.reset(p.getYaw(), p.getPitch());
            outsideMoves++;
        }
        if (dt > 0) {
            head.advance(dt);
            apply(p);
        }
        setYaw = p.getYaw();
        setPitch = p.getPitch();
    }

    /**
     * Puts the head's view into the player the way the mouse does ({@code Entity.changeLookDirection}): yaw and pitch, and the previous
     * yaw and pitch by the same amount, so the interpolation of the frame shows the new view at once.
     */
    private void apply(ClientPlayerEntity p) {
        float oy = p.getYaw(), op = p.getPitch();
        float ny = (float) head.yaw(), np = MathHelper.clamp((float) head.pitch(), -90.0F, 90.0F);
        if (ny == oy && np == op) return;
        p.setYaw(ny);
        p.setPitch(np);
        p.prevYaw += ny - oy;
        p.prevPitch = MathHelper.clamp(p.prevPitch + (np - op), -90.0F, 90.0F);
    }

    // ================================================================== the executor's calls

    /** Has a rotation been requested this tick already? */
    boolean usedThisTick() {
        return requestedTick == tick;
    }

    /**
     * Flies the view to exactly (yaw, pitch) (a minimum-jerk curve from wherever it is and however fast it turns). Returns true once
     * the view IS exactly there AND the server has been told (the previous tick's movement packet carried it): the click comes after that.
     */
    boolean step(ClientPlayerEntity p, float yaw, float pitch, ExecSettings s) {
        use(s.profile());
        double planned = head.aimAt(yaw, pitch);
        if (planned > 0 && MoveTrace.enabled()) { // a new curve was planned: the trace can then judge each curve on its own (overshoot, duration)
            MoveTrace.event("AIM", String.format(java.util.Locale.ROOT, "to %.3f %.3f in %.3f s from %.3f %.3f", head.aimYaw(), head.aimPitch(), planned, p.getYaw(), p.getPitch()));
        }
        boolean settled = head.mode() == HeadMotion.Mode.IDLE && Math.abs(HeadMotion.wrap(p.getYaw() - yaw)) < SAME
            && Math.abs(p.getPitch() - MathHelper.clamp(pitch, -90.0F, 90.0F)) < SAME && lookSent(p);
        // Settled: the tick's rotation is left to the caller, who may click in this very tick (a click is made BEFORE the tick's rotation
        // request, see clickNow); whatever the caller does, finishTick still sends the view the player has.
        if (!settled) hold(p);
        return settled;
    }

    /**
     * The click, made NOW - before this tick's movement packet (see the class comment) - and the look held for that packet. Returns
     * false (nothing done) if a rotation was already requested this tick, or if the view is not the one the server was told last tick.
     */
    boolean clickNow(ClientPlayerEntity p, Runnable click) {
        if (usedThisTick()) return false;
        if (!lookSent(p)) {
            hold(p);
            return false;
        }
        click.run();
        hold(p);
        return true;
    }

    /**
     * The walker's heading: the view follows this yaw / pitch (the direction of the path) with a short damped lag while it changes.
     * NaN = keep following the last one.
     */
    void look(ClientPlayerEntity p, double yaw, double pitch, MovementProfile prof) {
        use(prof);
        head.track(yaw, pitch);
        hold(p);
    }

    /** Keeps the current view on the server this tick (while mining, the look must stay on the block); an aim under way carries on. */
    void hold(ClientPlayerEntity p) {
        if (!usedThisTick()) request(p.getYaw(), p.getPitch());
    }

    /** End of the executor's tick: whatever happened, this tick's movement packet carries the view the player has. */
    void finishTick(ClientPlayerEntity p) {
        if (active && !usedThisTick()) request(p.getYaw(), p.getPitch());
    }

    /** Is the head standing still on an exact aim (nothing is turning)? */
    boolean still() {
        return head.mode() == HeadMotion.Mode.IDLE;
    }

    /** Is the head following a target (the walker's heading) and how many degrees is it still away from it? (tests and the trace) */
    HeadMotion head() {
        return head;
    }

    int frames() {
        return frames;
    }

    private void use(MovementProfile prof) {
        profile = prof;
        head.setProfile(prof);
    }

    private boolean lookSent(ClientPlayerEntity p) {
        return !Float.isNaN(sentYaw) && Math.abs(p.getYaw() - sentYaw) < SAME && Math.abs(p.getPitch() - sentPitch) < SAME;
    }

    private void request(float yaw, float pitch) {
        requestedTick = tick;
        reqYaw = yaw;
        reqPitch = pitch;
    }
}
