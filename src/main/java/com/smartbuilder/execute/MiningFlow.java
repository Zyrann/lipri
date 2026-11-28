package com.smartbuilder.execute;

import com.smartbuilder.mixin.ClientPlayerInteractionManagerAccessor;
import net.minecraft.block.BlockState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

/**
 * The parts of mining that {@link BreakAction} (scaffold) and {@link BreakWorldAction} (wrong blocks, terrain) share.
 *
 * <p><b>The cooldown runs while the view turns.</b> After every block that was finished by progress the game sets {@code blockBreakingCooldown = 5}
 * ({@code ClientPlayerInteractionManager.updateBlockBreakingProgress}), and counts it down ONLY in calls of that method; the call does nothing else while the
 * cooldown is above 0. {@code MinecraftClient.handleBlockBreaking} makes that call every tick for a player who HOLDS the mouse button, whenever the crosshair
 * is on a block (any block: the position is not used by the cooldown branch). So a person who keeps the button down while moving the mouse on to the next
 * block loses no time to the cooldown at all: it runs down during the turn. {@link #burnCooldown} does exactly that - the same call, under the same
 * condition (the crosshair is on a block that is not air), and ONLY while the cooldown is above 0, so a call can never start a block that was not meant (the
 * first call after the cooldown is the one that starts mining, and that one is only made by the mining phase, on the block it chose).
 * Cooldown-only calls emit no swing or particles: the next intended block must be visibly aimed at before an attack is shown.
 */
final class MiningFlow {
    private MiningFlow() {
    }

    /** When (real time, client tick) the last call that FINISHED a block by progress was made: the vanilla cooldown of 5 was set by that very call. */
    private static long lastFinishNanos;
    private static int lastFinishTick = Integer.MIN_VALUE;

    /**
     * To be called right after every mining call ({@code updateBlockBreakingProgress}) of a mining phase: a call that leaves the cooldown at 5 is the one that
     * finished a block (every later call only counts it down), so that is the moment the anti-cheat sees the STOP packet.
     */
    static void afterCall(ExecContext c) {
        if (c.mc.interactionManager == null) return;
        MiningAnimation.afterCall(c);
        if (accessor(c).smartbuilder$cooldown() == BreakMath.COOLDOWN_CALLS) {
            lastFinishNanos = System.nanoTime();
            lastFinishTick = c.tick;
        }
    }

    /**
     * The call that would START the next block must wait until {@link BreakMath#MIN_START_GAP_NANOS} of real time have passed since a block was finished
     * (GrimAC's FastBreak, see there). With 20 ticks per second the 6th tick after the finish is 300 ms later, so this never waits; it holds the start back only when
     * the client ran its ticks in a burst (found by the first Grim run of the faster cleanup: a start 235 ms after the finish, flagged).
     */
    static boolean tooSoonToStart(ExecContext c) {
        ClientPlayerInteractionManagerAccessor acc = accessor(c);
        if (acc.smartbuilder$breaking() || acc.smartbuilder$cooldown() > 0 || lastFinishNanos == 0L) return false; // (not the start call)
        return !BreakMath.startAllowed(System.nanoTime() - lastFinishNanos, serverMargin(c));
    }

    static ClientPlayerInteractionManagerAccessor accessor(ExecContext c) {
        return (ClientPlayerInteractionManagerAccessor) c.mc.interactionManager;
    }

    /** Yarn GameRenderer.updateCrosshairTarget records the interpolated ray used by the rendered crosshair. */
    static boolean visibleTarget(ExecContext c, BlockPos target) {
        HitResult visible = c.mc.crosshairTarget;
        return visible instanceof BlockHitResult block && visible.getType() == HitResult.Type.BLOCK && target.equals(block.getBlockPos());
    }

    /** Calls of the vanilla break cooldown still to run (0 = the next call starts a block). */
    static int cooldownLeft(ExecContext c) {
        return c.mc.interactionManager == null ? 0 : accessor(c).smartbuilder$cooldown();
    }

    /**
     * One tick of the cooldown, if there is a cooldown and the crosshair is on a block. Returns true when it was counted down.
     * Never called with a cooldown of 0, so it can never start (or instantly break) anything.
     */
    static boolean burnCooldown(ExecContext c, ClientPlayerEntity p) {
        if (c.mc.interactionManager == null || c.mc.world == null || cooldownLeft(c) <= 0) return false;
        if (c.tick == lastFinishTick) return false; // (a held mouse button makes ONE call per tick, and this tick's call was the one that finished the block)
        if (accessor(c).smartbuilder$breaking()) return false; // (a block is being mined: that is the mining phase's business)
        HitResult h = p.raycast(c.settings.reach(), 1.0f, false);
        if (!(h instanceof BlockHitResult b) || h.getType() != HitResult.Type.BLOCK) return false;
        BlockPos hit = b.getBlockPos();
        BlockState state = c.mc.world.getBlockState(hit);
        if (state.isAir()) return false;
        // Yarn ClientPlayerInteractionManager.updateBlockBreakingProgress returns
        // from its cooldown branch before mining starts. Do not animate an attack
        // on an unrelated block while the view is travelling to the chosen target.
        c.mc.interactionManager.updateBlockBreakingProgress(hit, b.getSide());
        return true;
    }

    /**
     * The server must see the STOP at least as many of ITS ticks after the START as the progress needs: {@code ServerPlayerInteractionManager} accepts a finished
     * break only when {@code delta * (server ticks since START + 1) >= 0.7}. The client counts its own ticks, and after a stall (a garbage collection, a JIT
     * compile: measured 2026-10-02, a 544 ms tick) it runs several in a row at once, so START and STOP could reach the server in the same tick and the break is
     * turned down - the block comes back and the server puts the player back. A person at the keyboard would have the same fate; the builder just does not make
     * the call that FINISHES a block before the real time that many ticks take has passed ({@code startNanos}: when the start call was made). At the normal 20
     * ticks per second this never waits.
     *
     * @return true when the finishing call must wait this tick
     */
    static boolean tooSoonToFinish(ExecContext c, long startNanos, float delta) {
        ClientPlayerInteractionManagerAccessor acc = accessor(c);
        if (!acc.smartbuilder$breaking() || startNanos == 0L) return false; // (the start call itself, or an instant break: no STOP at all)
        if (acc.smartbuilder$progress() + delta < 1.0f) return false;      // (not the call that finishes it)
        // Catch-up ticks after a slow frame can otherwise consume the final
        // progress call before any frame draws texture 9. Keep holding attack
        // until it has rendered; progress, finish packets and cooldown remain
        // vanilla, and the real-time anti-cheat minimum is never shortened.
        return System.nanoTime() - startNanos < BreakMath.minProgressNanos(delta, serverMargin(c))
            || MiningAnimation.waitingForFinalFrame();
    }

    /** Keep the held-mouse animation continuous while the final progress call waits for server time. */
    static void animateHeldBreak(ExecContext c, BlockPos pos, Direction side) {
        // Yarn 1.21.1 MinecraftClient.handleBlockBreaking: a held attack swings and emits
        // particles on every accepted progress tick. Waiting must not freeze that animation.
        // Callers have already verified the real visible target; this sends no mining progress.
        c.mc.particleManager.addBlockBreakingParticles(pos, side);
        c.mc.player.swingHand(Hand.MAIN_HAND);
    }

    private static int serverMargin(ExecContext c) {
        // MinecraftClient.isInSingleplayer (Yarn 1.21.1+build.3): the integrated server is running.
        return c.mc.isInSingleplayer() ? 0 : c.settings.serverSafetyMarginMillis();
    }

    /**
     * Ticks this block will take from now with the item in hand (cooldown still to run + the start call + the progress calls): what Stage 3 printed as
     * "about 3 ticks" was the progress alone; the real figure with an iron shovel on dirt is 5 + 1 + 3 = 9.
     */
    static int expectedTicks(ExecContext c, float delta) {
        int calls = BreakMath.callsToBreak(delta);
        return calls >= BreakMath.NEVER ? BreakMath.NEVER : calls + cooldownLeft(c);
    }
}
