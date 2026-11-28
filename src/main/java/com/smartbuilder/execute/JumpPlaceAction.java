package com.smartbuilder.execute;

import com.smartbuilder.execute.solve.Click;
import com.smartbuilder.execute.solve.ClickSolver;
import com.smartbuilder.execute.solve.Posture;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.PlayerModel;
import com.smartbuilder.report.PlanReport;
import net.minecraft.block.BlockState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.Locale;

/**
 * JUMP_PLACE_BELOW (pillaring up): standing on the stand block, look straight down, press the REAL jump key, and near the top of the
 * jump - when the feet are above the top of the cell being filled - click the top face of the block below, so the new block appears
 * under the feet and the player lands on it. Then check that he really stands on it. A jump that ends without a block is retried at
 * most {@link ExecSettings#MAX_RETRIES} times, then the build stops (JUMP_FAILED).
 *
 * <p>Vanilla jump (1.21.1, {@code LivingEntity.jump}: velocity 0.42, gravity 0.08, drag 0.98): the feet are 1.00 above the start after 3
 * ticks and 1.25 at the top (tick 6), so there are about three ticks in which the click works.
 */
final class JumpPlaceAction extends Action {
    private enum Phase { CHECK, ITEM, POSITION, AIM, JUMP, AIR, VERIFY, LAND }

    /** Feet at least this far above the top of the cell being filled when clicking (the block must not touch the player). */
    private static final double CLEARANCE = 0.02;
    /** The walker centres the player this well in the pillar column before every jump (blocks from the middle). */
    static final double CENTRE_TOLERANCE = 0.15;

    /** Most phases one tick may run through (CHECK, ITEM, POSITION, AIM, JUMP, VERIFY, LAND: 7). */
    private static final int MAX_PHASES_PER_TICK = 8;

    private final boolean temp;
    private final Item item;
    private final BlockPos stand;
    /** Set by {@link #advance}: the phase that just ran handed over to the next one, which runs in the same tick. */
    private boolean again;
    /** The horizontal facing the player must have when the block goes in (null: any): repeaters, comparators, chests, stairs... */
    private final Face requiredYaw;
    private Phase phase = Phase.CHECK;
    private int airTicks, landTicks, headWaitTicks;
    /** How long the jump waits for head room before the plan is made again (3 seconds). */
    private static final int HEAD_WAIT_TICKS = 60;
    private Clicks.Pending pending;
    private AckWait wait;
    private String lastMiss = "";
    /** The yaw the jump look keeps when it points straight down (set when the aim starts). */
    private float aimYaw = Float.NaN;

    JumpPlaceAction(int index, PlanStep step, BlockPos pos, BlockState target, boolean temp) {
        super(index, step, pos, target);
        this.temp = temp;
        this.item = target.getBlock().asItem();
        this.stand = new BlockPos(step.stand().x(), step.stand().y(), step.stand().z());
        this.requiredYaw = temp ? null : com.smartbuilder.export.BlockRulesMapper.rulesFor(target).requiredYaw();
    }

    @Override
    String describe() {
        return "Pillar up: jump and place " + (temp ? "scaffold " : "") + PlanReport.stateText(target) + " under you at " + pos.toShortString();
    }

    private boolean accepted(ExecContext c, BlockState st) {
        if (temp) return st.isOf(target.getBlock()) || StateMatch.naturalSwap(target, st); // a scaffold of dirt that grass spread onto is still our scaffold
        return StateMatch.acceptsPlacement(target, st, c.mc.world, pos);
    }

    @Override
    Status tick(ExecContext c) {
        rec.ticks++;
        ClientPlayerEntity p = c.player();
        // The bookkeeping phases before the jump and after the click hand over in the same tick (advance), as in PlaceAction. The jump
        // itself (JUMP -> AIR) keeps its ticks: the physics of the jump decide when the click can be made.
        Status s;
        int phases = 0;
        do {
            again = false;
            s = run(c, p);
        } while (again && s == Status.RUNNING && ++phases < MAX_PHASES_PER_TICK);
        return s;
    }

    /** One phase's work (see {@link #tick}). */
    private Status run(ExecContext c, ClientPlayerEntity p) {
        switch (phase) {
            case CHECK -> {
                BlockState now = c.state(pos);
                if (accepted(c, now) && (!temp || c.temps.contains(pos))) {
                    rec.extra.add("already there");
                    return advance(Phase.LAND);
                }
                if (!now.isAir() && !now.isReplaceable()) {
                    return Status.replan("something is already at " + pos.toShortString() + ": " + PlanReport.stateText(now) + " (the plan pillars up there)");
                }
                return advance(Phase.ITEM);
            }
            case ITEM -> {
                Hands.Result r = c.hands.select(c.mc, s -> s.isOf(item), c.tick);
                if (r == Hands.Result.MISSING) {
                    neededItem = item;
                    return Status.fail("MISSING_ITEM", "No " + item.getName().getString() + " left to pillar up at " + pos.toShortString() + ".");
                }
                if (r == Hands.Result.BUSY) return Status.waiting("Close the open screen.", hint);
                if (r == Hands.Result.READY) return advance(Phase.POSITION);
                return Status.RUNNING;
            }
            case POSITION -> {
                if (!p.getMainHandStack().isOf(item)) return next(Phase.ITEM);
                BlockPos floor = c.floor();
                if (floor == null || !floor.equals(stand)) return Status.walk(hint, "stand on " + stand.toShortString() + " to pillar up");
                // the middle of the column (Stage 3 log: standing 0.47 off the middle, the ray hit the neighbouring column and 2 jumps were wasted)
                double off = Math.hypot(p.getX() - (stand.getX() + 0.5), p.getZ() - (stand.getZ() + 0.5));
                if (off > CENTRE_TOLERANCE) return Status.walk(hint, String.format(Locale.ROOT, "centre in the column (%.2f off the middle)", off));
                if (!c.still()) return Status.waiting("Stand still on " + stand.toShortString() + ".", hint);
                // The body swept up as far as the click needs (a block over the edge of the hitbox stops the jump): the plan promises the feet
                // PILLAR_FEET_ABOVE_FLOOR above the floor top at the click, and the click itself only wants the feet CLEARANCE above the top of the
                // new block (heightCheck), so a ceiling that allows 1.12 is enough. (Waiting for the whole apex, 1.30, made a jump under a chest
                // wait for ever: the plan is right, the ceiling is 1.2 above the jump - found by the farm in runSelftest, which stood 27 minutes.)
                if (!c.mc.world.isSpaceEmpty(p, p.getBoundingBox().stretch(0, PlayerModel.PILLAR_FEET_ABOVE_FLOOR + CLEARANCE, 0))) {
                    // never wait for ever (CLAUDE.md: stuck detection): a ceiling that really is too low is a plan the world does not allow - plan again
                    if (++headWaitTicks > HEAD_WAIT_TICKS) return Status.replan("no head room to jump at " + stand.toShortString() + ": something above stops the pillar jump");
                    return Status.waiting(String.format(Locale.ROOT, "Something above you would stop the jump at %.1f %.1f %.1f.", hint.x(), hint.y(), hint.z()), hint);
                }
                headWaitTicks = 0;
                if (c.entityIn(pos) != null) return Status.waiting("Something is in the way at " + pos.toShortString() + ".", hint);
                c.keys.sneak(c.mc, step.sneak());
                aimYaw = p.getYaw(); // looking straight down needs no particular yaw: keep this one for the whole jump (a target that follows the drift of the view is re-planned every tick)
                return advance(Phase.AIM);
            }
            case AIM -> {
                // before the jump: the view goes to the look that stays on the block while the eye rises (a hand cannot turn during the jump)
                Click k = jumpLook(c, p);
                if (k == null) return Status.waiting("Cannot see the top of " + stand.toShortString() + " from here.", hint);
                if (!c.aim.step(p, k.yaw(), k.pitch(), c.settings)) return Status.RUNNING;
                if (!c.mayClick()) return Status.RUNNING;
                return advance(Phase.JUMP);
            }
            case JUMP -> {
                if (!p.isOnGround()) return Status.RUNNING;
                c.aim.hold(p);
                c.keys.jump(c.mc, MoveTrace.Jump.PILLAR, "pillar: the block under the feet at " + pos.toShortString());
                airTicks = 0;
                pending = null;
                return next(Phase.AIR);
            }
            case AIR -> {
                airTicks++;
                if (pending != null && pending.sent) {
                    if (temp) c.scaffoldPlaced(pos); // ours from the moment the click is sent (a stop right now must know it)
                    wait = new AckWait(pending.sequence, c.tick);
                    return advance(Phase.VERIFY);
                }
                if (pending != null && pending.ran) lastMiss = pending.why;
                if (airTicks > 2 && p.isOnGround()) { // landed again without placing
                    rec.extra.add("jump " + (rec.retries + 1) + " missed: " + lastMiss);
                    if (++rec.retries >= ExecSettings.MAX_RETRIES) {
                        return Status.fail("JUMP_FAILED", "could not place " + PlanReport.stateText(target) + " under you at " + pos.toShortString()
                            + " while jumping (" + rec.retries + " jumps): " + lastMiss);
                    }
                    return next(Phase.POSITION);
                }
                // every tick of the jump: check the crosshair from the ACTUAL eye (it moves up during the jump and the player may hang a little
                // to one side), and turn to the look that keeps the block if it is not on it. That look is the one the AIM phase chose, so
                // normally there is nothing to turn.
                Click k = jumpLook(c, p);
                if (k == null) {
                    lastMiss = "no clear view of the top of " + stand.toShortString() + " from the eye at " + String.format(Locale.ROOT, "%.2f,%.2f,%.2f", p.getX(), p.getEyeY(), p.getZ());
                    return Status.RUNNING;
                }
                HitResult h = p.raycast(c.settings.reach(), 1.0f, false);
                boolean on = h instanceof BlockHitResult b && h.getType() == HitResult.Type.BLOCK && b.getBlockPos().equals(stand) && b.getSide() == Direction.UP;
                if (!on) {
                    c.aim.step(p, k.yaw(), k.pitch(), c.settings);
                    return Status.RUNNING;
                }
                pending = Clicks.schedule(c, k, b -> heightCheck(c, b), rec);
                return Status.RUNNING;
            }
            case VERIFY -> {
                if (!wait.ready(c)) return Status.RUNNING;
                BlockState now = c.state(pos);
                if (accepted(c, now)) {
                    if (temp) c.scaffoldPlaced(pos);
                    landTicks = 0;
                    return advance(Phase.LAND);
                }
                if (now.isAir() || now.isReplaceable()) {
                    if (temp) c.scaffoldRejected(pos);
                    rec.extra.add("jump " + (rec.retries + 1) + ": the block did not stay (" + (wait.acked() ? "server reverted it" : "no answer") + ")");
                    if (++rec.retries >= ExecSettings.MAX_RETRIES) {
                        return Status.fail(wait.acked() ? "ANTICHEAT_REJECTED" : "JUMP_FAILED", "the block under you at " + pos.toShortString() + " did not stay after "
                            + rec.retries + " jumps | " + rec.click);
                    }
                    return next(Phase.POSITION);
                }
                return Status.fail("WRONG_STATE", "jump-placed " + PlanReport.stateText(now) + " at " + pos.toShortString() + " but the target is " + PlanReport.stateText(target)
                    + " | " + rec.click);
            }
            case LAND -> {
                landTicks++;
                BlockPos floor = c.floor();
                if (floor != null && floor.equals(pos)) return Status.done("on the new block");
                if (landTicks > 40 && p.isOnGround()) {
                    return Status.replan(String.format(Locale.ROOT, "did not land on the new block at %s (feet at %.2f,%.2f,%.2f)", pos.toShortString(), p.getX(), p.getY(), p.getZ()));
                }
                return Status.RUNNING;
            }
        }
        return Status.RUNNING;
    }

    /**
     * The look for this jump: solved for the eye where it will be when the click is made and checked from the eye as it is now, so the
     * crosshair stays on the top of the stand block for the whole jump ({@link ClickSolver#topFaceForJump}). The player never has to
     * turn while he is in the air - which the smooth, human-speed aim of the CAREFUL profile could not do in time (NEW AUTO BREWER).
     */
    private Click jumpLook(ExecContext c, net.minecraft.client.network.ClientPlayerEntity p) {
        Posture now = c.posture();
        double clickFeet = stand.getY() + 1.0 + PlayerModel.PILLAR_FEET_ABOVE_FLOOR;
        Posture raised = Posture.at(p.getX(), Math.max(now.feetY(), clickFeet), p.getZ(), now.sneaking());
        return ClickSolver.topFaceForJump(stand.getX(), stand.getY(), stand.getZ(), now, raised, c.settings.reach(), Float.isNaN(aimYaw) ? p.getYaw() : aimYaw, p.getPitch(),
            c.view, requiredYaw);
    }

    /** Go to another phase; it runs in the NEXT tick (failures, retries and the jump itself). */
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

    /** In the callback: the feet must be above the top of the new block's cell, and the game must predict the right block. */
    private String heightCheck(ExecContext c, net.minecraft.util.hit.BlockHitResult b) {
        ClientPlayerEntity p = c.player();
        double need = pos.getY() + 1.0 + CLEARANCE;
        if (p.getY() < need) return String.format(Locale.ROOT, "feet at %.3f, not yet above %.2f", p.getY(), need);
        BlockState st = c.view.wanting(item, s -> accepted(c, s)).predict(pos, stand, Face.UP, b.getPos(), p.getYaw(), p.getPitch(), p.isSneaking());
        if (st == null || !accepted(c, st)) return "the game predicts " + (st == null ? "nothing" : PlanReport.stateText(st)) + " under the feet";
        rec.extra.add(String.format(Locale.ROOT, "clicked at feet %.3f (%.2f above the floor top, planned %.2f)", p.getY(), p.getY() - stand.getY() - 1.0,
            PlayerModel.PILLAR_FEET_ABOVE_FLOOR));
        return null;
    }

    @Override
    boolean movingPlayer() {
        return phase == Phase.AIR || phase == Phase.VERIFY || phase == Phase.LAND;
    }

    @Override
    String phaseName() {
        return phase.name();
    }

    @Override
    void cancel(ExecContext c) {
        if (phase == Phase.AIR || phase == Phase.JUMP || phase == Phase.AIM) phase = Phase.CHECK;
    }
}
