package com.smartbuilder.execute;

import com.smartbuilder.execute.CleanupClock.Cat;
import com.smartbuilder.execute.solve.Click;
import com.smartbuilder.execute.solve.ClickSolver;
import com.smartbuilder.execute.solve.Planned;
import com.smartbuilder.execute.solve.Posture;
import com.smartbuilder.execute.solve.StandClearance;
import com.smartbuilder.export.BlockRulesMapper;
import com.smartbuilder.mixin.ClientPlayerInteractionManagerAccessor;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.report.PlanReport;
import net.minecraft.block.BlockState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.Locale;

/**
 * BREAK (a temporary block the player looks at) and BREAK_BELOW (the temporary block he stands on: pillaring down).
 *
 * <p>Legit survival mining only: the best tool from the inventory, look at the block (smooth turn), then hold "attack" on it tick by
 * tick exactly like the game's own {@code MinecraftClient.handleBlockBreaking}: {@code ClientPlayerInteractionManager
 * .updateBlockBreakingProgress(pos, side)} (its first call starts mining with {@code attackBlock}, it adds the block's real breaking
 * speed every tick and sends STOP_DESTROY_BLOCK only when the progress reaches 1) plus an arm swing. No instant-break packets. Every
 * tick the game's crosshair ray must still be on the block, otherwise mining stops. Vanilla aborts mining every tick in which the
 * attack key is not held; {@link MiningHold} (+ our mixin) keeps it from aborting the executor's own mining.
 *
 * <p>Only blocks this build placed itself are ever broken ({@link ExecContext#temps}); the block under the player is broken only in
 * BREAK_BELOW, and only when the block under it will catch him (a fall of one block, as planned).
 */
final class BreakAction extends Action {
    private enum Phase { CHECK, TOOL, SOLVE, AIM, MINE, LAND, RETURN }

    private static final int LAND_TICKS = 40;

    /** Most phases one tick may run through (CHECK, TOOL, SOLVE, AIM, MINE, LAND: 6). */
    private static final int MAX_PHASES_PER_TICK = 6;

    private final boolean below;
    private Phase phase = Phase.CHECK;
    /** Set by {@link #advance}: the phase that just ran handed over to the next one, which runs in the same tick. */
    private boolean again;
    private Click click;
    private Direction side;
    private int mineTicks, expectedTicks, landTicks, aimFails, noViewTicks, exactWalks;
    /** When the start call of this block was made (real time): see {@link MiningFlow#tooSoonToFinish}. */
    private long startNanos;
    /**
     * A scaffold block that cannot be seen from a spot the player is "near" gets an exact walk to the planned spot when he is further than
     * {@link #EXACT_LOOSE} from it; the walk stops within {@link #EXACT_TOLERANCE}. (The plan's line of sight holds for an eye 0.03 off. It
     * used to be 0.09 here: a player who happened to stand 0.05 off the spot - after a pillar-down, on the test server - was "there", could
     * not see the block and waited 100 ticks, 5 times, until REPLAN_LOOP; the same run passed on the single-player server by 0.14.)
     */
    private static final double EXACT_LOOSE = 0.04, EXACT_TOLERANCE = 0.04;
    private BlockState broken;
    /** The cleanup timing table (CleanupClock): every tick of this action in exactly one category. */
    private final int[] spent = new int[CleanupClock.N];
    /** What the mining call of this tick was (cooldown / start / progress); set by the MINE phase, valid when {@link #minedThisTick}. */
    private Cat mineCat = Cat.MINE;
    private boolean minedThisTick, burnedThisTick;

    BreakAction(int index, PlanStep step, BlockPos pos, BlockState target, boolean below) {
        super(index, step, pos, target);
        this.below = below;
    }

    @Override
    String describe() {
        return below ? "Pillar down: break the scaffold under you at " + pos.toShortString() : "Break the scaffold at " + pos.toShortString();
    }

    @Override
    Status tick(ExecContext c) {
        rec.ticks++;
        ClientPlayerEntity p = c.player();
        // A phase that finished its work hands over to the next one in the same tick (advance), as in PlaceAction: CHECK, TOOL, SOLVE, the
        // step from a finished aim to mining, VERIFY, LAND each cost a tick of nothing.
        Status s;
        int phases = 0;
        Phase ran;
        minedThisTick = false;
        burnedThisTick = false;
        do {
            again = false;
            ran = phase;
            s = run(c, p);
        } while ((again && s.kind() == Status.Kind.RUNNING) && ++phases < MAX_PHASES_PER_TICK);
        // the tick belongs to what it did: a mining call (cooldown / start / progress), else the phase it ended in; a turn or a fall during which the
        // cooldown ran down is "overlap" (one tick doing two jobs)
        spent[catOf(ran).ordinal()]++;
        return s;
    }

    private Cat catOf(Phase ph) {
        if (minedThisTick) return mineCat;
        return switch (ph) {
            case CHECK, TOOL, SOLVE -> burnedThisTick ? Cat.OVERLAP : Cat.PREP;
            case AIM -> burnedThisTick ? Cat.OVERLAP : Cat.TURN;
            case MINE -> mineCat;
            case LAND, RETURN -> burnedThisTick ? Cat.OVERLAP : Cat.LAND;
        };
    }

    /** Ticks per cleanup category, the walker's ticks for this block included (a copy). */
    int[] spentTicks() {
        int[] out = spent.clone();
        out[Cat.WALK.ordinal()] += walkTicks;
        return out;
    }

    boolean below() {
        return below;
    }

    /** One phase's work (see {@link #tick}). */
    private Status run(ExecContext c, ClientPlayerEntity p) {
        switch (phase) {
            case CHECK -> {
                BlockState now = c.state(pos);
                if (now.isAir() || now.isReplaceable()) {
                    c.scaffoldBroken(pos);
                    rec.extra.add("already gone");
                    return below ? advance(Phase.LAND) : Status.done("already gone");
                }
                if (!c.temps.contains(pos)) {
                    return Status.fail("UNSUPPORTED", "refusing to break " + PlanReport.stateText(now) + " at " + pos.toShortString()
                        + ": it is not a temporary block this build placed");
                }
                if (below) {
                    BlockPos land = pos.down();
                    if (c.state(land).getCollisionShape(c.mc.world, land).isEmpty()) {
                        return Status.replan("breaking the block under you at " + pos.toShortString() + " would drop you more than one block");
                    }
                }
                broken = now;
                return advance(Phase.TOOL);
            }
            case TOOL -> {
                Hands.Result r = c.hands.selectTool(c.mc, c.state(pos), c.tick);
                if (r == Hands.Result.BUSY) return Status.waiting("Close the open screen.", hint);
                if (r == Hands.Result.READY || r == Hands.Result.MISSING) return advance(Phase.SOLVE);
                return Status.RUNNING;
            }
            case SOLVE -> {
                return solve(c, p);
            }
            case AIM -> {
                // The cooldown of the previous block runs down WHILE the view turns, exactly like a player who keeps the mouse button held (MiningFlow)
                if (!c.aim.step(p, click.yaw(), click.pitch(), c.settings)) {
                    burn(c, p);
                    return Status.RUNNING;
                }
                HitResult h = p.raycast(c.settings.reach(), 1.0f, false);
                if (!(h instanceof BlockHitResult b) || h.getType() != HitResult.Type.BLOCK || !b.getBlockPos().equals(pos)) {
                    if (++aimFails > 20) return Status.fail("BREAK_FAILED", "cannot keep the crosshair on " + pos.toShortString() + " (" + Clicks.describe(h) + ")");
                    return next(Phase.SOLVE);
                }
                if (!MiningFlow.visibleTarget(c, pos)) return Status.RUNNING;
                side = b.getSide();
                float delta = c.state(pos).calcBlockBreakingDelta(p, c.mc.world, pos);
                float estimate = BreakEstimate.delta(p, p.getMainHandStack(), c.state(pos), c.mc.world, pos); // (the formula the tool and scaffold choice use must equal the game's)
                if (Math.abs(estimate - delta) > 1e-4f * Math.max(1f, delta)) {
                    com.smartbuilder.SmartBuilder.buildLog().warn("BREAK ESTIMATE MISMATCH at " + pos.toShortString() + ": the game says delta " + delta + ", BreakEstimate says " + estimate);
                }
                expectedTicks = MiningFlow.expectedTicks(c, delta);
                mineTicks = 0;
                rec.clickedFrom(p, String.format(Locale.ROOT, "mine %s face %s with %s (%d ticks: %d of cooldown to run + %d calls at delta %.3f)", pos.toShortString(), side.name(),
                    p.getMainHandStack().isEmpty() ? "hand" : p.getMainHandStack().getName().getString(), expectedTicks, MiningFlow.cooldownLeft(c),
                    BreakMath.callsToBreak(delta), delta));
                return advance(Phase.MINE);
            }
            case MINE -> {
                c.aim.hold(p);
                HitResult h = p.raycast(c.settings.reach(), 1.0f, false);
                if (!(h instanceof BlockHitResult b) || h.getType() != HitResult.Type.BLOCK || !b.getBlockPos().equals(pos)) {
                    MiningHold.release();
                    c.mc.interactionManager.cancelBlockBreaking();
                    rec.extra.add("crosshair left the block while mining (" + Clicks.describe(h) + ")");
                    if (++aimFails > 20) return Status.fail("BREAK_FAILED", "cannot keep the crosshair on " + pos.toShortString());
                    return next(Phase.SOLVE);
                }
                MiningHold.hold(); // vanilla's per-tick cancel (attack key not held) must not abort this tick's progress
                ClientPlayerInteractionManagerAccessor acc = MiningFlow.accessor(c);
                boolean onThis = acc.smartbuilder$breaking() && pos.equals(acc.smartbuilder$breakingPos());
                if (MiningFlow.tooSoonToFinish(c, startNanos, c.state(pos).calcBlockBreakingDelta(p, c.mc.world, pos))) { // (after a client stall: the server's ticks must catch up)
                    MiningFlow.animateHeldBreak(c, pos, side);
                    mineTicks++;
                    return Status.RUNNING;
                }
                if (MiningFlow.tooSoonToStart(c)) { // (after a client stall: the anti-cheat measures real time from the last finish to this start)
                    mineCat = Cat.COOLDOWN;
                    mineTicks++;
                    return Status.RUNNING;
                }
                mineCat = acc.smartbuilder$cooldown() > 0 ? Cat.COOLDOWN : onThis ? Cat.MINE : Cat.START;
                if (mineCat == Cat.START) startNanos = System.nanoTime();
                minedThisTick = true;
                if (c.mc.interactionManager.updateBlockBreakingProgress(pos, side)) {
                    c.mc.particleManager.addBlockBreakingParticles(pos, side);
                    p.swingHand(Hand.MAIN_HAND);
                }
                MiningFlow.afterCall(c);
                mineTicks++;
                if (c.state(pos).isAir()) { // the client's own prediction: the STOP packet with its sequence number has just gone out
                    // Not waited for: the next step starts at once. The server's answer is looked at while it goes on (ExecContext.pendingBreaks, checked
                    // by the session every tick): a block that comes back is a re-plan.
                    c.pendingBreaks.add(new ExecContext.PendingBreak(pos.toImmutable(), new AckWait(c.acks.lastSent(), c.tick), broken, true));
                    c.scaffoldBroken(pos);
                    rec.extra.add("broken in " + mineTicks + " ticks");
                    landTicks = 0;
                    return below ? advance(Phase.LAND) : step.edge() ? advance(Phase.RETURN) : Status.done("broken");
                }
                if (mineTicks > expectedTicks * 2 + 30) {
                    MiningHold.release();
                    c.mc.interactionManager.cancelBlockBreaking();
                    return retry(c, "still not broken after " + mineTicks + " ticks (expected about " + expectedTicks + ")", false);
                }
                return Status.RUNNING;
            }
            case LAND -> {
                landTicks++;
                burn(c, p); // (the fall is as long as the cooldown: the cooldown runs down while he drops onto the next block)
                BlockPos floor = c.floor();
                if (floor != null && floor.equals(pos.down())) return Status.done("broken");
                if (landTicks > LAND_TICKS && p.isOnGround()) {
                    return Status.replan(String.format(Locale.ROOT, "after breaking %s the player is not on %s (feet at %.2f,%.2f,%.2f)", pos.toShortString(),
                        pos.down().toShortString(), p.getX(), p.getY(), p.getZ()));
                }
                return Status.RUNNING;
            }
            case RETURN -> {
                double x = hint.floor().getX() + .5, z = hint.floor().getZ() + .5;
                if (Math.hypot(p.getX() - x, p.getZ() - z) > .12) {
                    return Status.walk(new StandHint(x, hint.y(), z, hint.floor(), true, .1, true), "return to the centre of the stair tread");
                }
                if (rec.sneak && rec.eye != null && (Math.abs(rec.eye.x - x) > .5 || Math.abs(rec.eye.z - z) > .5)) {
                    rec.extra.add("crouched stair riser break");
                }
                return Status.done("broken");
            }
        }
        return Status.RUNNING;
    }

    private void burn(ExecContext c, ClientPlayerEntity p) {
        if (MiningFlow.burnCooldown(c, p)) burnedThisTick = true;
    }

    /** Go to another phase; it runs in the NEXT tick (failures, retries and everything that must let a tick pass). */
    private Status next(Phase ph) {
        phase = ph;
        return Status.RUNNING;
    }

    /** Go to the next phase and run it in THIS tick as well (see {@link #tick}). */
    private Status advance(Phase ph) {
        phase = ph;
        again = true;
        return Status.RUNNING;
    }

    private Status solve(ExecContext c, ClientPlayerEntity p) {
        // Gone in the meantime: after "the server put the block back" the server can still finish the mining by itself a few ticks later
        // (it treats the player as still mining). Nothing left to break; looking for it would end in "cannot see it" and a re-plan (Stage 4
        // forced-descent run: 5 re-plans, then REPLAN_LOOP, with the block already gone).
        BlockState nowHere = c.state(pos);
        if (rec.retries > 0 && (nowHere.isAir() || nowHere.isReplaceable())) {
            c.scaffoldBroken(pos);
            rec.extra.add("gone by itself after the retry");
            landTicks = 0;
            return below ? next(Phase.LAND) : step.edge() ? next(Phase.RETURN) : Status.done("gone by itself");
        }
        c.keys.sneak(c.mc, step.sneak());
        burn(c, p);
        if (below) {
            BlockPos floor = c.floor();
            // Entity.getBoundingBox() (Yarn 1.21.1): the center can be over this scaffold while a neighboring
            // glass wall still supports the body's edge. Center the whole footprint before mining, not after a failed fall.
            var body = p.getBoundingBox();
            if (floor == null || !floor.equals(pos)
                || !StandClearance.insideCell(body.minX, body.minZ, body.maxX, body.maxZ, pos.getX(), pos.getZ())) {
                hint = new StandHint(pos.getX() + 0.5, StandHint.feetOn(pos), pos.getZ() + 0.5, pos, step.sneak(), EXACT_TOLERANCE);
                // the view turns to the look of the first break while he walks there (the walker's look hint), like the breaks from a stand
                Click preview = hint == null ? null : ClickSolver.topFaceDown(pos.getX(), pos.getY(), pos.getZ(), Posture.at(hint.x(), hint.y(), hint.z(), hint.sneak()), c.settings.reach(), p.getYaw(), p.getPitch(), c.view);
                return preview == null ? Status.walk(hint, "stand on " + pos.toShortString() + " (it is broken under you)")
                    : Status.walk(hint, "stand on " + pos.toShortString() + " (it is broken under you)", preview.yaw(), preview.pitch());
            }
        } else {
            if (c.supportsPlayer(pos)) return Status.walk(hint, "step off " + pos.toShortString() + ": it is a scaffold block that gets broken now");
            if (step.edge() && !BlockRulesMapper.rulesFor(c.state(hint.floor())).fullSolid())
                return Status.replan("the stair tread at " + hint.floor().toShortString() + " changed before mining the riser");
            boolean atHint = hint == null || (step.edge() ? p.isOnGround() && Math.abs(p.getY() - hint.y()) < .05
                && Math.hypot(p.getX() - hint.x(), p.getZ() - hint.z()) <= EXACT_LOOSE : c.nearSpot(hint));
            if (!atHint) {
                Click preview = ClickSolver.hit(pos.getX(), pos.getY(), pos.getZ(), Posture.at(hint.x(), hint.y(), hint.z(), hint.sneak()), c.settings.reach(), p.getYaw(), p.getPitch(), planned(), c.view);
                return preview == null ? Status.walk(hint, hint.text()) : Status.walk(hint, hint.text(), preview.yaw(), preview.pitch());
            }
            if (step.edge() && !p.isSneaking()) return Status.RUNNING;
        }
        if (!c.still()) return Status.waiting("Stand still.", hint);
        double reach = c.settings.reach();
        click = below ? ClickSolver.topFaceDown(pos.getX(), pos.getY(), pos.getZ(), c.posture(), reach, p.getYaw(), p.getPitch(), c.view)
            : ClickSolver.hit(pos.getX(), pos.getY(), pos.getZ(), c.posture(), reach, p.getYaw(), p.getPitch(), planned(), c.view);
        if (click == null) {
            if (hint != null && !below && exactWalks < 3) {
                double dx = p.getX() - hint.x(), dz = p.getZ() - hint.z();
                if (dx * dx + dz * dz >= EXACT_LOOSE * EXACT_LOOSE) {
                    exactWalks++;
                    return Status.walk(hint.withTolerance(EXACT_TOLERANCE), "cannot see the scaffold at " + pos.toShortString() + " from here: to the exact planned spot");
                }
            }
            if (++noViewTicks > 100) {
                // the plan promised this click from that spot and it does not exist here: the next plan must break the block from elsewhere
                if (hint != null) failedBreakStand = hint.floor();
                return Status.replan("cannot see the scaffold block at " + pos.toShortString() + " even from the planned spot");
            }
            return Status.waiting("Cannot see the scaffold at " + pos.toShortString() + " from here. " + (hint == null ? "" : hint.text()), hint);
        }
        noViewTicks = 0;
        return advance(Phase.AIM);
    }

    /** The click the plan chose for this block (the face of it and the point), tried by the solver when its own points find nothing. */
    private Planned planned() {
        if (step == null || step.face() == null) return null;
        return new Planned(pos.getX(), pos.getY(), pos.getZ(), step.face(), step.hx(), step.hy(), step.hz());
    }

    private Status retry(ExecContext c, String why, boolean serverAnswered) {
        rec.extra.add("try " + (rec.retries + 1) + ": " + why);
        if (++rec.retries >= ExecSettings.MAX_RETRIES) {
            return Status.fail(serverAnswered ? "ANTICHEAT_REJECTED" : "BREAK_FAILED", "breaking the scaffold at " + pos.toShortString() + " failed "
                + rec.retries + " times: " + why);
        }
        return next(Phase.SOLVE);
    }

    @Override
    String phaseName() {
        return phase.name();
    }

    @Override
    boolean movingPlayer() {
        return below && (phase == Phase.MINE || phase == Phase.LAND);
    }

    @Override
    void cancel(ExecContext c) {
        MiningHold.release();
        if (phase == Phase.MINE && c.mc.interactionManager != null) c.mc.interactionManager.cancelBlockBreaking();
        if (phase == Phase.MINE || phase == Phase.AIM) phase = Phase.SOLVE;
    }
}
