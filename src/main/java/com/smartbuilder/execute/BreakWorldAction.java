package com.smartbuilder.execute;

import com.smartbuilder.execute.solve.Click;
import com.smartbuilder.execute.solve.ClickSolver;
import com.smartbuilder.execute.solve.Posture;
import com.smartbuilder.export.BlockRulesMapper;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.report.PlanReport;
import net.minecraft.block.BlockState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.screen.slot.Slot;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.Locale;

/**
 * Stage 5 (CLAUDE.md tasks 1-2): mining a block of the REAL world - a wrong block sitting in a target cell, terrain the plan clears, or a block
 * that only had to go because it rested on / hung off one of those (a {@link com.smartbuilder.planner.Plan.BreakKind}). Always from a stand
 * (never the block under the feet: {@link JumpPlaceAction}/BREAK_BELOW handle scaffold that way, and the planner never plans BREAK_WORLD under
 * the feet - the validator refuses it too).
 *
 * <p>Legit survival mining only, exactly like {@link BreakAction}'s scaffold mining: the best tool the inventory has, held on the block tick by
 * tick through the game's own {@code ClientPlayerInteractionManager.updateBlockBreakingProgress}, one at a time, from a spot with a clear,
 * in-reach view of an exposed face. Two things a scaffold (always dirt/cobblestone/netherrack) never needs:
 * <ul>
 * <li><b>Durability reserve</b> - a tool is never run down to its last {@link #DURABILITY_RESERVE} uses ({@link Hands#selectTool(net.minecraft.client.MinecraftClient, BlockState, int, int)}).
 *     If the block needs a specific tool and every one in the inventory is that low (or there is none at all), the block is reported instead of
 *     mined "forever" (CLAUDE.md: "report it with coordinates instead of trying").</li>
 * <li><b>Containers</b> - a chest, barrel, hopper, furnace, dispenser/dropper or brewing stand is never broken while it still holds items unless
 *     the setting {@code allow-break-containers-with-items} is on: the action waits (so the owner can empty it or flip the setting) instead of
 *     breaking it by itself. It first LOOKS INSIDE the way a player does - opens it with a right-click, reads the slots the server sends, closes
 *     the screen (LESSONS.md S5-18: the client is never told what a chest holds until it is opened, so the client-side block entity always
 *     looks empty; the first version read that and broke a chest full of diamonds). A container it cannot open is treated as holding items.</li>
 * </ul>
 */
final class BreakWorldAction extends Action {
    private enum Phase { CHECK, LOOK_SOLVE, LOOK_AIM, LOOK_CLICK, LOOK_WAIT, LOOK_READ, TOOL, SOLVE, AIM, MINE }

    /** CLAUDE.md Stage 5: never mine with a tool down to its last 10 uses. */
    static final int DURABILITY_RESERVE = 10;

    private Phase phase = Phase.CHECK;
    private Click click;
    private Direction side;
    private int mineTicks, expectedTicks, aimFails, noViewTicks, exactWalks;
    /** When the start call of this block was made (real time): see {@link MiningFlow#tooSoonToFinish}. */
    private long startNanos;
    private static final double EXACT_LOOSE = 0.04, EXACT_TOLERANCE = 0.04;
    private static final int MAX_EXACT_WALKS = 3;
    private BlockState broken;
    private String lastWaitLogged = "";
    // looking inside a container (see CHECK): the click that opens it, and the counters of the waits
    private Click lookClick;
    private Clicks.Pending lookPending;
    private int lookTicks, lookNoView, lookExactWalks;
    /** Ticks of the server slot data to wait for after the container screen shows (it arrives with the open packet, a tick or two later). */
    private static final int LOOK_READ_TICKS = 6, LOOK_SCREEN_TICKS = 40, LOOK_RECHECK_TICKS = 200;

    BreakWorldAction(int index, PlanStep step, BlockPos pos, BlockState target) {
        super(index, step, pos, target);
    }

    @Override
    String describe() {
        String why = step.breakKind() == null ? "" : " (" + step.breakKind() + ")";
        return "Mine " + pos.toShortString() + why;
    }

    @Override
    String phaseName() {
        return phase.name();
    }

    @Override
    Status tick(ExecContext c) {
        rec.ticks++;
        ClientPlayerEntity p = c.player();
        switch (phase) {
            case CHECK -> {
                BlockState now = c.state(pos);
                if (now.isAir() || now.isReplaceable()) return Status.done("already gone");
                if (mustLookInside(c, now)) {
                    if (now.isOf(net.minecraft.block.Blocks.TRAPPED_CHEST)) {
                        // a trapped chest gives redstone power for as long as a player has it open: opening it to look inside could fire a piston or a dropper
                        // next to it (power-model audit). It is never opened by the builder; it counts as "may hold items" until the owner empties it or
                        // allows breaking it.
                        c.looked.put(pos.toImmutable(), new ExecContext.Look(c.tick, true, "a trapped chest powers redstone while it is open, so it is not opened to look inside"));
                    }
                    ExecContext.Look look = c.looked.get(pos);
                    // never looked yet, or it held items last time and a while has passed (the owner may have emptied it since)
                    if (look == null || look.holdsItems() && c.tick - look.tick() > LOOK_RECHECK_TICKS) {
                        lookTicks = 0;
                        lookNoView = 0;
                        return next(Phase.LOOK_SOLVE);
                    }
                    if (look.holdsItems()) {
                        String name = now.getBlock().getName().getString();
                        String msg = look.note().isEmpty()
                            ? "A " + name + " at " + pos.toShortString() + " still holds items: turn on \"allow-break-containers-with-items\" or empty it yourself, then the build continues."
                            : "A " + name + " at " + pos.toShortString() + " may still hold items (" + look.note() + "): turn on \"allow-break-containers-with-items\" or empty it yourself, then the build continues.";
                        if (!msg.equals(lastWaitLogged)) {
                            lastWaitLogged = msg;
                            com.smartbuilder.SmartBuilder.buildLog().warn("step #" + (index + 1) + " " + msg);
                        }
                        return Status.waiting(msg, hint);
                    }
                }
                broken = now;
                return next(Phase.TOOL);
            }
            case LOOK_SOLVE -> {
                if (c.mc.currentScreen != null) return Status.waiting("Close the open screen.", hint);
                if (hint != null && !c.nearSpot(hint)) {
                    Click preview = ClickSolver.use(pos.getX(), pos.getY(), pos.getZ(), Posture.at(hint.x(), hint.y(), hint.z(), false), c.settings.reach(), p.getYaw(), p.getPitch(), null, c.view);
                    return preview == null ? Status.walk(hint, hint.text()) : Status.walk(hint, hint.text(), preview.yaw(), preview.pitch());
                }
                if (!c.still()) return Status.waiting("Stand still.", hint);
                if (p.isSneaking()) { // a sneaking right-click would not open it
                    c.keys.sneak(c.mc, false);
                    return Status.RUNNING;
                }
                lookClick = ClickSolver.use(pos.getX(), pos.getY(), pos.getZ(), c.posture(), c.settings.reach(), p.getYaw(), p.getPitch(), null, c.view);
                if (lookClick == null) {
                    if (hint != null && lookExactWalks < MAX_EXACT_WALKS) {
                        double dx = p.getX() - hint.x(), dz = p.getZ() - hint.z();
                        if (dx * dx + dz * dz >= EXACT_LOOSE * EXACT_LOOSE) {
                            lookExactWalks++;
                            return Status.walk(hint.withTolerance(EXACT_TOLERANCE), "cannot see " + pos.toShortString() + " from here: to the exact planned spot");
                        }
                    }
                    if (++lookNoView > 100) return lookFailed(c, "no face of it can be clicked from the planned spot");
                    return Status.waiting("Cannot see " + pos.toShortString() + " from here. " + (hint == null ? "" : hint.text()), hint);
                }
                return next(Phase.LOOK_AIM);
            }
            case LOOK_AIM -> {
                if (!c.still() || p.isSneaking()) return next(Phase.LOOK_SOLVE);
                if (!c.aim.step(p, lookClick.yaw(), lookClick.pitch(), c.settings)) return Status.RUNNING;
                return next(Phase.LOOK_CLICK);
            }
            case LOOK_CLICK -> {
                if (!c.mayClick() || !c.still()) {
                    c.aim.hold(p);
                    return c.still() ? Status.RUNNING : next(Phase.LOOK_SOLVE);
                }
                lookPending = Clicks.schedule(c, lookClick, null, rec);
                if (lookPending != null) {
                    c.expectScreenUntil = c.tick + LOOK_SCREEN_TICKS + LOOK_READ_TICKS + 20; // the screen this click opens is ours
                    lookTicks = 0;
                    phase = Phase.LOOK_WAIT;
                }
                return Status.RUNNING;
            }
            case LOOK_WAIT -> {
                if (!lookPending.ran) {
                    if (c.tick - lookPending.scheduledTick > 3) return lookFailed(c, "the click was not made");
                    return Status.RUNNING;
                }
                if (!lookPending.sent) return lookFailed(c, lookPending.why);
                if (c.mc.currentScreen instanceof HandledScreen<?>) {
                    lookTicks = 0;
                    return next(Phase.LOOK_READ);
                }
                if (++lookTicks > LOOK_SCREEN_TICKS) return lookFailed(c, "no container screen opened");
                return Status.RUNNING;
            }
            case LOOK_READ -> {
                if (!(c.mc.currentScreen instanceof HandledScreen<?> screen)) return lookFailed(c, "the screen closed too early");
                if (++lookTicks < LOOK_READ_TICKS) return Status.RUNNING;
                int slots = 0;
                boolean items = false;
                for (Slot slot : screen.getScreenHandler().slots) {
                    if (slot.inventory instanceof PlayerInventory) continue; // the players own slots are not the container's
                    slots++;
                    if (!slot.getStack().isEmpty()) items = true;
                }
                c.mc.player.closeHandledScreen();
                c.expectScreenUntil = c.tick + 5;
                if (slots == 0) return lookFailed(c, "the screen showed no container slots");
                c.looked.put(pos.toImmutable(), new ExecContext.Look(c.tick, items, ""));
                rec.extra.add("looked inside: " + (items ? "it holds items" : "it is empty") + " (" + slots + " slots)");
                com.smartbuilder.SmartBuilder.buildLog().info("step #" + (index + 1) + " looked inside the " + c.state(pos).getBlock().getName().getString() + " at "
                    + pos.toShortString() + ": " + (items ? "it holds items" : "it is empty"));
                return next(Phase.CHECK);
            }
            case TOOL -> {
                Hands.Result r = c.hands.selectTool(c.mc, c.state(pos), c.tick, DURABILITY_RESERVE);
                if (r == Hands.Result.BUSY) return Status.waiting("Close the open screen.", hint);
                if (r == Hands.Result.MISSING && c.state(pos).isToolRequired()) {
                    return Status.fail("UNSUPPORTED", "no tool in the inventory can mine " + PlanReport.stateText(c.state(pos)) + " at " + pos.toShortString()
                        + " (every suitable tool is down to its last " + DURABILITY_RESERVE + " uses, or none is carried): report it and get / repair a tool, "
                        + "then /sb resume");
                }
                if (r == Hands.Result.READY || r == Hands.Result.MISSING) phase = Phase.SOLVE;
                return Status.RUNNING;
            }
            case SOLVE -> {
                return solve(c, p);
            }
            case AIM -> {
                if (!c.aim.step(p, click.yaw(), click.pitch(), c.settings)) {
                    MiningFlow.burnCooldown(c, p); // the cooldown of the block before runs down while the view turns (see MiningFlow)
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
                expectedTicks = MiningFlow.expectedTicks(c, delta);
                mineTicks = 0;
                rec.clickedFrom(p, String.format(Locale.ROOT, "mine %s face %s with %s (%d ticks: %d of cooldown to run + %d calls at delta %.3f)", pos.toShortString(), side.name(),
                    p.getMainHandStack().isEmpty() ? "hand" : p.getMainHandStack().getName().getString(), expectedTicks, MiningFlow.cooldownLeft(c),
                    BreakMath.callsToBreak(delta), delta));
                return next(Phase.MINE);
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
                MiningHold.hold();
                if (MiningFlow.tooSoonToFinish(c, startNanos, c.state(pos).calcBlockBreakingDelta(p, c.mc.world, pos))) { // (after a client stall: the server's ticks must catch up)
                    MiningFlow.animateHeldBreak(c, pos, side);
                    mineTicks++;
                    return Status.RUNNING;
                }
                if (MiningFlow.tooSoonToStart(c)) { // (after a client stall: the anti-cheat measures real time from the last finish to this start)
                    mineTicks++;
                    return Status.RUNNING;
                }
                if (!MiningFlow.accessor(c).smartbuilder$breaking() && MiningFlow.cooldownLeft(c) == 0) startNanos = System.nanoTime();
                if (c.mc.interactionManager.updateBlockBreakingProgress(pos, side)) {
                    c.mc.particleManager.addBlockBreakingParticles(pos, side);
                    p.swingHand(Hand.MAIN_HAND);
                }
                MiningFlow.afterCall(c);
                mineTicks++;
                if (c.state(pos).isAir()) {
                    // Not waited for (the next step starts at once); the session looks at the server's answer while it goes on (ExecContext.pendingBreaks)
                    c.pendingBreaks.add(new ExecContext.PendingBreak(pos.toImmutable(), new AckWait(c.acks.lastSent(), c.tick), broken, false));
                    rec.extra.add("broken in " + mineTicks + " ticks");
                    return Status.done("broken");
                }
                if (mineTicks > expectedTicks * 2 + 30) {
                    MiningHold.release();
                    c.mc.interactionManager.cancelBlockBreaking();
                    return retry(c, "still not broken after " + mineTicks + " ticks (expected about " + expectedTicks + ")", false);
                }
                return Status.RUNNING;
            }
        }
        return Status.RUNNING;
    }

    /** A container the setting does not allow to be broken with items in it: it has to be looked inside first. */
    private boolean mustLookInside(ExecContext c, BlockState now) {
        return !c.settings.allowBreakContainersWithItems() && BlockRulesMapper.rulesFor(now).container();
    }

    /** The look failed (out of sight, no screen...): an unknown is never "empty" - the build waits and asks, and looks again in a while. */
    private Status lookFailed(ExecContext c, String why) {
        if (c.mc.currentScreen != null && c.mc.player != null) c.mc.player.closeHandledScreen();
        c.expectScreenUntil = c.tick + 5;
        c.looked.put(pos.toImmutable(), new ExecContext.Look(c.tick, true, "cannot look inside: " + why));
        rec.extra.add("could not look inside: " + why);
        return next(Phase.CHECK);
    }

    private Status next(Phase ph) {
        phase = ph;
        return Status.RUNNING;
    }

    private Status solve(ExecContext c, ClientPlayerEntity p) {
        BlockState nowHere = c.state(pos);
        if (rec.retries > 0 && (nowHere.isAir() || nowHere.isReplaceable())) {
            rec.extra.add("gone by itself after the retry");
            return Status.done("gone by itself");
        }
        MiningFlow.burnCooldown(c, p);
        if (c.supportsPlayer(pos)) return Status.walk(hint, "step off " + pos.toShortString() + ": it is being mined now");
        if (hint != null && !c.nearSpot(hint)) {
            Click preview = ClickSolver.hit(pos.getX(), pos.getY(), pos.getZ(), c.posture(), c.settings.reach(), p.getYaw(), p.getPitch(), planned(), c.view);
            return preview == null ? Status.walk(hint, hint.text()) : Status.walk(hint, hint.text(), preview.yaw(), preview.pitch());
        }
        if (!c.still()) return Status.waiting("Stand still.", hint);
        click = ClickSolver.hit(pos.getX(), pos.getY(), pos.getZ(), c.posture(), c.settings.reach(), p.getYaw(), p.getPitch(), planned(), c.view);
        if (click == null) {
            if (hint != null && exactWalks < MAX_EXACT_WALKS) {
                double dx = p.getX() - hint.x(), dz = p.getZ() - hint.z();
                if (dx * dx + dz * dz >= EXACT_LOOSE * EXACT_LOOSE) {
                    exactWalks++;
                    return Status.walk(hint.withTolerance(EXACT_TOLERANCE), "cannot see " + pos.toShortString() + " from here: to the exact planned spot");
                }
            }
            if (++noViewTicks > 100) {
                if (hint != null) failedBreakStand = hint.floor();
                return Status.replan("cannot see the block at " + pos.toShortString() + " even from the planned spot");
            }
            return Status.waiting("Cannot see " + pos.toShortString() + " from here. " + (hint == null ? "" : hint.text()), hint);
        }
        noViewTicks = 0;
        return next(Phase.AIM);
    }

    /** The click the plan chose for this block (tried by the solver when its own points find nothing). */
    private com.smartbuilder.execute.solve.Planned planned() {
        if (step == null || step.face() == null) return null;
        return new com.smartbuilder.execute.solve.Planned(pos.getX(), pos.getY(), pos.getZ(), step.face(), step.hx(), step.hy(), step.hz());
    }

    private Status retry(ExecContext c, String why, boolean serverAnswered) {
        rec.extra.add("try " + (rec.retries + 1) + ": " + why);
        if (++rec.retries >= ExecSettings.MAX_RETRIES) {
            return Status.fail(serverAnswered ? "ANTICHEAT_REJECTED" : "BREAK_FAILED", "mining " + pos.toShortString() + " failed " + rec.retries + " times: " + why);
        }
        return next(Phase.SOLVE);
    }

    @Override
    boolean movingPlayer() {
        return false;
    }

    @Override
    void cancel(ExecContext c) {
        MiningHold.release();
        if (phase == Phase.MINE && c.mc.interactionManager != null) c.mc.interactionManager.cancelBlockBreaking();
        if (phase == Phase.MINE || phase == Phase.AIM) phase = Phase.SOLVE;
        if (phase == Phase.LOOK_WAIT || phase == Phase.LOOK_READ) {
            if (c.mc.currentScreen != null && c.mc.player != null) c.mc.player.closeHandledScreen();
            c.expectScreenUntil = c.tick + 5;
            phase = Phase.CHECK;
        }
    }
}
