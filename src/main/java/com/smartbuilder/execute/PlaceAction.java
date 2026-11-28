package com.smartbuilder.execute;

import com.smartbuilder.execute.solve.Click;
import com.smartbuilder.execute.solve.ClickSolver;
import com.smartbuilder.execute.solve.Posture;
import com.smartbuilder.export.BlockRulesMapper;
import com.smartbuilder.planner.BlockRules;
import com.smartbuilder.planner.Face;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.report.PlanReport;
import net.minecraft.block.BlockState;
import net.minecraft.block.FluidBlock;
import net.minecraft.block.enums.SlabType;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.BucketItem;
import net.minecraft.item.Item;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;

import java.util.Locale;
import java.util.function.Predicate;

/**
 * A CLICK step: place the target block (or a temporary scaffold block) against a neighbour, from wherever the player really stands,
 * then make the follow-up clicks the state needs (second slab, open, repeater delay, comparator mode, note).
 *
 * <p>Order of work, one tick at a time: check the cell (empty? something in the way?) -> the item in hand -> RE-SOLVE the click from
 * the real eye ({@link ClickSolver#place}: reach, the game's raycast, the game's placement prediction) -> sneak or not (real key) ->
 * turn smoothly -> re-solve once more from the final look -> click (before this tick's movement packet) after a last crosshair + prediction
 * check ({@link Clicks}) -> wait for the server -> compare the FULL state ({@link StateMatch#acceptsPlacement}) -> follow-ups.
 * A reverted click is retried at most {@link ExecSettings#MAX_RETRIES} times with a fresh re-solve; a wrong state stops the build
 * (breaking wrong blocks is Stage 5).
 */
final class PlaceAction extends Action {
    private enum Phase { CHECK, ITEM, SOLVE, SNEAK, AIM, CLICK, CLICK_WAIT, VERIFY, FOLLOW }

    /** Standing still at the exact planned point this long without any legal click: the plan and the world disagree -> re-plan. */
    private static final int STUCK_AT_SPOT_TICKS = 100;
    /**
     * A valid current look is retained by ClickSolver. If the eye moves enough
     * to invalidate it after settling, allow one final small correction per
     * interaction. A second change needs another approach, not the historical
     * sixty-tick close-range wobble loop (NEW AUTO BREWER, 2026-09-27).
     */
    static final int MAX_FINAL_CORRECTIONS = 1;
    /**
     * No forward progress at all (still somewhere in SOLVE/SNEAK/AIM/CLICK, never reached CLICK_WAIT) for this many ticks: give up on
     * this approach and re-plan. This is deliberately broader than {@link #MAX_FINAL_CORRECTIONS} - a counter that lives inside one phase's
     * own branch is only as good as the assumption that the loop stays in that branch. SELFTEST RUN 2026-09-27 (NEW AUTO BREWER, step
     * 95) showed that assumption can be wrong: {@link ExecContext#still()} can flicker false at a marginal stand spot (right after a
     * step-up jump), which bounces AIM and CLICK straight back to SOLVE - and SOLVE resets every phase-local counter the moment it
     * finds a click again, so a loop that bounces THROUGH SOLVE never accumulates in any one phase's own counter, no matter how long it
     * runs. Counting ticks across the whole "still trying to click this one cell" span, independent of which phase we bounce through,
     * is the only way to guarantee this can never again loop silently (CLAUDE.md's own rule) for however many minutes are left in a run.
     */
    private static final int NO_PROGRESS_TICKS = 300;
    /** The walker goes to the exact planned point to within this many blocks (its taps get about 0.03-0.05). */
    private static final double EXACT_TOLERANCE = 0.04;
    /** Counted as "at the exact point" within this (a walk that ended a little loose is not repeated for ever). */
    private static final double EXACT_LOOSE = 0.04; // (was 0.09, then 0.06: a stop 0.05 - 0.08 off the point counted as "there" and the click that needed the point was never made - brewer test, farm on the Grim server; 0.04 is what the walk stops within)
    private static final int MAX_EXACT_WALKS = 3;
    /** Clicks that could not be made (crosshair moved, prediction changed) before giving up. */
    private static final int MAX_CLICK_FAILS = 20;

    /** Most phases one tick may run through (CHECK, ITEM, SOLVE, AIM, CLICK, CLICK_WAIT, VERIFY, FOLLOW: 8). */
    private static final int MAX_PHASES_PER_TICK = 8;

    private final boolean temp;
    private final Item item;
    private final BlockRules rules;
    private Phase phase = Phase.CHECK;
    /** Set by {@link #advance}: the phase that just ran handed over to the next one, which runs in the same tick. */
    private boolean again;
    private Click click;
    private Clicks.Pending pending;
    private AckWait wait;
    private FollowUp follow;
    private BlockState before;
    private boolean wantSneak;
    private boolean mayChangeSneak = true;
    private int sneakTicks, sneakWait, sneakChanges, clickFails, stuckAtSpot, followClicks, exactWalks, aimSettleTries, noProgressTicks;
    private String lastWhy = "";
    /** Water buckets in the inventory when a fill-with-water click starts, and the ticks waited for a block update that is late (see {@link #verify}). */
    private int waterBucketsBefore, lateStateTicks;
    private int fluidSettleStart = -1, fluidStableTicks;
    private static final int LATE_STATE_TICKS = 30;
    /** Why the solver found no click the last time (logged once when the click stays impossible at the planned spot). */
    private com.smartbuilder.execute.solve.Diag lastDiag;
    private boolean diagLogged;
    private boolean followSpotSearched;
    private final java.util.Set<String> badFaces = new java.util.HashSet<>();
    private java.util.function.BiConsumer<BlockPos, BlockState> placementSent = (position, state) -> { };

    PlaceAction recordPlacement(java.util.function.BiConsumer<BlockPos, BlockState> callback) { placementSent = callback; return this; }
    private int faceFails;
    private int fluidStandCorrections;
    private com.smartbuilder.execute.solve.FollowUpStandSearch fluidStandSearch;
    private boolean checkedCurrentStand, currentStandApproved;

    PlaceAction(int index, PlanStep step, BlockPos pos, BlockState target, boolean temp) {
        super(index, step, pos, target);
        this.temp = temp;
        // Yarn 1.21.1 BucketItem.use/placeFluid: a fluid source has no BlockItem.
        this.item = target.isOf(net.minecraft.block.Blocks.BUBBLE_COLUMN) ? net.minecraft.item.Items.WATER_BUCKET
            : target.getBlock() instanceof FluidBlock && target.getFluidState().isStill()
            ? target.getFluidState().getFluid().getBucketItem() : com.smartbuilder.materials.MaterialMapper.blockItemForState(target);
        this.rules = temp ? BlockRules.solid() : BlockRulesMapper.map(target).rules();
    }

    @Override
    String phaseName() {
        return phase.name();
    }

    @Override
    String describe() {
        String what = temp ? "scaffold " : "";
        String extra = follow == null ? "" : ": " + follow.describe(target);
        return "Place " + what + PlanReport.stateText(target) + " at " + pos.toShortString() + extra;
    }

    /** Is this (what a click puts there, or what is there now) right for the placement itself? Follow-ups may still be missing. */
    private boolean accepted(ExecContext c, BlockState st) {
        if (temp) return st.isOf(target.getBlock()) || StateMatch.naturalSwap(target, st); // a scaffold of dirt that grass spread onto is still our scaffold
        return StateMatch.acceptsPlacement(target, st, c.mc.world, pos);
    }

    @Override
    Status tick(ExecContext c) {
        rec.ticks++;
        ClientPlayerEntity p = c.player();
        if (phase == Phase.SOLVE || phase == Phase.SNEAK || phase == Phase.AIM || phase == Phase.CLICK) {
            if (++noProgressTicks > NO_PROGRESS_TICKS) {
                com.smartbuilder.SmartBuilder.buildLog().warn("step #" + (index + 1) + " " + PlanReport.stateText(target) + " at " + pos.toShortString()
                    + ": no progress for " + NO_PROGRESS_TICKS + " ticks (last phase " + phase + ", stand " + (hint == null ? "none" : hint.text())
                    + ") - giving up on this approach and re-planning");
                return Status.replan("stuck " + NO_PROGRESS_TICKS + " ticks trying to click " + pos.toShortString() + " (phase " + phase + ")");
            }
        } else {
            noProgressTicks = 0;
        }
        // A phase that finished its work hands over to the next one in the SAME tick (advance): CHECK, ITEM, SOLVE, CLICK_WAIT and FOLLOW
        // are bookkeeping, and giving each its own tick cost 5-6 ticks (a quarter second) per block for nothing. Nothing the server sees
        // changes: still one click per tick at most, only after the view was sent, never in the tick the hotbar slot changed.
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
                if (!(item instanceof BlockItem) && !(item instanceof BucketItem && (target.isOf(net.minecraft.block.Blocks.BUBBLE_COLUMN)
                    || target.getBlock() instanceof FluidBlock && target.getFluidState().isStill()))) {
                    return Status.fail("UNSUPPORTED", "placing " + PlanReport.stateText(target) + " needs " + item + ", which is not a block item: place it by hand");
                }
                BlockState now = c.state(pos);
                if (step.type() == com.smartbuilder.planner.Plan.StepType.PREPARE_WATER && StateMatch.preparedWater(now)) {
                    rec.extra.add("already there");
                    rec.extra.add("full water already present (including aquatic growth)");
                    return advance(Phase.FOLLOW);
                }
                if (accepted(c, now)) {
                    if (temp && !c.temps.contains(pos)) return Status.replan("a " + PlanReport.stateText(now) + " the plan did not expect is at " + pos.toShortString());
                    rec.extra.add("already there");
                    return advance(Phase.FOLLOW);
                }
                Status settling = waitForFluidFeed(c);
                if (settling != null) return settling;
                if (!now.isAir() && !now.isReplaceable()) {
                    return Status.replan("something is already at " + pos.toShortString() + ": " + PlanReport.stateText(now) + " (the plan expected it empty)");
                }
                return advance(Phase.ITEM);
            }
            case ITEM -> {
                return selectItem(c) ? advance(Phase.SOLVE) : itemStatus;
            }
            case SOLVE -> {
                return solve(c, p);
            }
            case SNEAK -> {
                c.keys.sneak(c.mc, wantSneak);
                double eye = p.getEyeY() - p.getY();
                boolean settled = p.isSneaking() == wantSneak && Math.abs(eye - p.getStandingEyeHeight()) < 1e-3
                    && (wantSneak ? eye < 1.45 : eye > 1.45);
                sneakTicks = settled ? sneakTicks + 1 : 0;
                if (!settled && ++sneakWait > 30) {
                    return Status.waiting(wantSneak ? "Cannot sneak here." : "Let go of the sneak key (or step out from under the block above you): this click needs you standing.", hint);
                }
                if (sneakTicks >= 2) { // the server has the sneak state (sent with the movement packet) and the eye is where it will stay
                    sneakChanges++;
                    mayChangeSneak = sneakChanges < 3;
                    phase = Phase.SOLVE;
                }
                return Status.RUNNING;
            }
            case AIM -> {
                if (!c.still() || p.isSneaking() != click.sneak()) return next(Phase.SOLVE);
                if (!c.aim.step(p, click.yaw(), click.pitch(), c.settings)) return Status.RUNNING;
                // exactly on the look now: re-solve from here (the eye may have moved a hair); the same click wins if it still works
                Click again = resolve(c, c.posture(), false);
                if (again == null) return next(Phase.SOLVE);
                double correction = ClickSolver.angle(p.getYaw(), p.getPitch(), again.yaw(), again.pitch());
                boolean same = correction < 0.05 && again.sneak() == click.sneak();
                click = again;
                if (same) return advance(Phase.CLICK);
                if (correction > 1.0 || ++aimSettleTries > MAX_FINAL_CORRECTIONS)
                    return Status.replan("the legal aim at " + pos.toShortString() + " changed again after settling; another stable approach is needed");
                MoveTrace.event("AIM_FINAL_CORRECTION", "step #" + (index + 1) + " at " + pos.toShortString()
                    + ": " + correction + " degrees, correction " + aimSettleTries);
                return Status.RUNNING;
            }
            case CLICK -> {
                if (!c.mayClick() || !c.still()) {
                    c.aim.hold(p);
                    return c.still() ? Status.RUNNING : next(Phase.SOLVE);
                }
                if (item instanceof BucketItem && follow == null
                    || follow != null && follow.kind() == FollowUp.Kind.FILL_WATER) {
                    LiveFluidSafety.Check safety = LiveFluidSafety.check(c, pos, target);
                    if (safety.refusal() != null) {
                        // A narrow planned witness can be safe while the actual walking stop is not.
                        // Move before pouring; never relax the live two-block lava margin.
                        if (safety.flow().safe() && fluidStandCorrections < 3) {
                            StandHint safer = saferFluidStand(c, safety);
                            if (safer != null) {
                                fluidStandCorrections++;
                                rec.extra.add("FLUID STAND correction " + fluidStandCorrections + ": " + safer.text());
                                hint = safer;
                                checkedCurrentStand = true;
                                currentStandApproved = false;
                                fluidStandSearch = null;
                                phase = Phase.SOLVE;
                                return Status.walk(hint, "move clear of the predicted fluid before pouring");
                            }
                            if (fluidStandSearch != null && !fluidStandSearch.done())
                                return Status.waiting("Finding a safe visible bucket click.", null);
                        }
                        return Status.fail("FLUID_ESCAPE", safety.refusal());
                    }
                }
                pending = Clicks.schedule(c, click, this::lastCheck, rec);
                // (the click runs inside schedule: its result is known in this very tick)
                return pending != null ? advance(Phase.CLICK_WAIT) : Status.RUNNING;
            }
            case CLICK_WAIT -> {
                if (!pending.ran) {
                    if (c.tick - pending.scheduledTick > 3) return clickFailed("the click was not made");
                    return Status.RUNNING;
                }
                if (!pending.sent) return clickFailed(pending.why);
                aimSettleTries = 0; // the next follow-up interaction gets its own final correction
                if (!temp && follow == null) placementSent.accept(pos, target);
                // a scaffold block is ours from the moment the click is sent: a stop / relog right now must still know it
                if (temp && follow == null) c.scaffoldPlaced(pos);
                wait = new AckWait(pending.sequence, c.tick);
                return advance(Phase.VERIFY);
            }
            case VERIFY -> {
                return verify(c);
            }
            case FOLLOW -> {
                return nextFollowUp(c);
            }
        }
        return Status.RUNNING;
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

    // ------------------------------------------------------------------ item

    private Status itemStatus = Status.RUNNING;

    /** Puts the right item in hand; true when it is ready. {@link #itemStatus} says why not. */
    private boolean selectItem(ExecContext c) {
        Hands.Result r;
        boolean fillWater = follow != null && follow.kind() == FollowUp.Kind.FILL_WATER;
        if (follow != null && follow.kind() == FollowUp.Kind.USE) {
            r = c.hands.selectEmpty(c.mc, c.tick);
            if (r == Hands.Result.MISSING) r = Hands.Result.READY; // no empty slot: keep the item (the block's own action comes first)
        } else if (fillWater) {
            r = c.hands.select(c.mc, s -> s.isOf(net.minecraft.item.Items.WATER_BUCKET), c.tick);
        } else {
            r = c.hands.select(c.mc, s -> s.isOf(item), c.tick);
        }
        switch (r) {
            case READY -> {
                itemStatus = Status.RUNNING;
                return true;
            }
            case MISSING -> {
                neededItem = fillWater ? net.minecraft.item.Items.WATER_BUCKET : item;
                itemStatus = Status.fail("MISSING_ITEM", "No " + (fillWater ? "water bucket" : item.getName().getString())
                    + " left in your inventory (needed at " + pos.toShortString() + ").");
            }
            case BUSY -> itemStatus = Status.waiting("Close the open screen: " + (fillWater ? "water bucket" : item.getName().getString()) + " must be moved to your hotbar.", hint);
            default -> itemStatus = Status.RUNNING;
        }
        return false;
    }

    private boolean rightItemInHand(ExecContext c) {
        if (follow != null && follow.kind() == FollowUp.Kind.USE) return true;
        if (follow != null && follow.kind() == FollowUp.Kind.FILL_WATER) return c.player().getMainHandStack().isOf(net.minecraft.item.Items.WATER_BUCKET);
        return c.player().getMainHandStack().isOf(item);
    }

    // ------------------------------------------------------------------ solving

    /**
     * Does the player's body in the target cell stop the placement? The game (BlockItem#canPlace, World#canPlace) only refuses a block whose COLLISION shape
     * hits an entity, so a torch, lever, button or dust goes in where the player stands. The plan may rightly stand him there (a wall torch in the cell of
     * his own head: found by runSelftest, the brewer's torch at 101,-59,700 - "step out" repeated for 300 ticks, four re-plans, the build stopped).
     */
    private boolean bodyBlocksPlacement(ExecContext c) {
        return target == null || !target.getCollisionShape(c.mc.world, pos).isEmpty();
    }

    /** The planned stand point has been moved clear of the target cell, once (see {@link #clearOfCell}). */
    private boolean hintClearChecked;

    /**
     * The planner stands the player so that his hitbox ENDS exactly on the edge of the cell the block goes into (the stand column allows x up to cell + 0.7,
     * the box is 0.3 each way). The walker stops within 0.03 - 0.06 of a point, and a hitbox that is only 0.05 inside the cell stops a block with a
     * collision shape (the game's {@code canPlace}). Found by the first Stage 6 disruption run: "step out of 103,-60,1601" repeated 300 ticks, three times, and
     * a repeater was given up. Ordinary clicks retain 0.10 clearance. A directional click instead uses 0.04 clearance and a 0.025 stop tolerance:
     * moving the farm's observer witness by 0.09 destroyed its required downward look. The smaller adjustment preserves the planner's 0.03 eye slack,
     * and its clearance still exceeds the walker's tighter stopping tolerance. Native placement is always rechecked from the actual eye.
     */
    private StandHint clearOfCell(StandHint h) {
        boolean directional = rules.requiredLook() != null || rules.requiredYaw() != null;
        double gap = directional ? com.smartbuilder.planner.PlayerModel.EYE_SLACK + 0.01 : 0.10;
        var best = com.smartbuilder.execute.solve.StandClearance.clear(h.x(), h.z(), h.floor().getX(), h.floor().getZ(), pos.getX(), pos.getZ(), gap);
        if (best.x() == h.x() && best.z() == h.z()) return h;
        com.smartbuilder.SmartBuilder.buildLog().info("step #" + (index + 1) + ": the planned stand point " + String.format(Locale.ROOT, "%.2f,%.2f", h.x(), h.z()) + " puts the hitbox against the cell "
            + pos.toShortString() + ": moved to " + String.format(Locale.ROOT, "%.2f,%.2f", best.x(), best.z()));
        double tolerance = directional ? (Double.isNaN(h.tolerance()) ? 0.025 : Math.min(0.025, h.tolerance())) : h.tolerance();
        return new StandHint(best.x(), h.y(), best.z(), h.floor(), h.sneak(), tolerance);
    }

    private StandHint saferFluidStand(ExecContext c, LiveFluidSafety.Check safety) {
        ClientPlayerEntity p = c.player();
        boolean lava = rules.traits().fluid() == com.smartbuilder.planner.Fluid.LAVA;
        // Bone's stopped body can need the adjacent floor, not just a different
        // point in its current cell. Spread native ray/route checks across ticks.
        if (fluidStandSearch == null) fluidStandSearch = new com.smartbuilder.execute.solve.FollowUpStandSearch(
            pos.getX(), pos.getY(), pos.getZ(), p.getX(), p.getY(), p.getZ(), c.settings.reach());
        var found = fluidStandSearch.next(new com.smartbuilder.execute.solve.FollowUpStandSearch.World() {
            public double feet(int x, int y, int z) {
                BlockPos floor = new BlockPos(x, y, z);
                if (BlockRulesMapper.hazard(c.state(floor)) || BlockRulesMapper.hazard(c.state(floor.up()))
                    || BlockRulesMapper.hazard(c.state(floor.up(2)))) return Double.NaN;
                // Yarn AbstractBlock.AbstractBlockState.getCollisionShape: only
                // supported standing surfaces; never invent an air standing spot.
                var shape = c.state(floor).getCollisionShape(c.mc.world, floor);
                if (shape.isEmpty()) return Double.NaN;
                double top = shape.getMax(net.minecraft.util.math.Direction.Axis.Y);
                return top <= 1 + 1e-6 ? y + top : Double.NaN;
            }
            public boolean usable(com.smartbuilder.execute.solve.FollowUpStandSearch.Spot spot, double y) {
                double x = spot.x(), z = spot.z();
                // Yarn Entity.getBoundingBox and World.isSpaceEmpty: retain the
                // actual body dimensions and reserve stopping error as well.
                var body = p.getBoundingBox().offset(x - p.getX(), y - p.getY(), z - p.getZ());
                if (!LiveFluidSafety.clearBody(safety.flow(), body, lava, .05)
                    || !c.mc.world.isSpaceEmpty(p, body.expand(.025, 0, .025))
                    || resolve(c, Posture.at(x, y, z, p.isSneaking()), false) == null) return false;
                return c.walker.canWalkTo(new StandHint(x, y, z,
                    new BlockPos(spot.floorX(), spot.floorY(), spot.floorZ()), p.isSneaking(), .025));
            }
        }, 8, 2_000_000);
        if (found == null) return null;
        var spot = found.spot();
        return new StandHint(spot.x(), found.feet(), spot.z(),
            new BlockPos(spot.floorX(), spot.floorY(), spot.floorZ()), p.isSneaking(), .025);
    }

    private Status solve(ExecContext c, ClientPlayerEntity p) {
        if (!rightItemInHand(c)) return next(Phase.ITEM);
        if (step.edge() && !BlockRulesMapper.rulesFor(c.state(hint.floor())).fullSolid()) {
            return Status.replan("the supporting floor for the stair riser changed");
        }
        if (!hintClearChecked) {
            hintClearChecked = true;
            // Edge scaffold goes below the feet. Its horizontal overlap is
            // deliberate, and the real entity collision check below still runs.
            if (hint != null && follow == null && !step.edge() && bodyBlocksPlacement(c)) hint = clearOfCell(hint);
            if (hint != null && !(item instanceof BucketItem) && !rules.traits().waterlogged()) hint = clearOfObstacles(c, hint);
        }
        if (hint == null && follow != null && !followSpotSearched) {
            hint = spotForFollowUp(c);
            followSpotSearched = hint != null || followSearch.done();
            if (hint == null && !followSpotSearched) return Status.waiting("Finding a visible follow-up click.", null);
        }
        Entity e = c.entityIn(pos);
        if (e != null) return Status.waiting("A " + e.getName().getString() + " is in the way at " + pos.toShortString() + ": waiting for it to move.", hint);
        if (follow == null && c.playerIn(pos) && bodyBlocksPlacement(c)) {
            // the plan stands him somewhere else: the walker takes him there (Stage 4); without a planned spot only waiting is left
            if (hint != null) return Status.walk(hint, "step out of " + pos.toShortString() + ": the block goes where you stand");
            return Status.waiting("Step out of " + pos.toShortString() + ": the block goes where you stand.", hint);
        }
        if (hint != null && !c.nearSpot(hint) && !currentStandApproved && !checkedCurrentStand && c.still()) {
            checkedCurrentStand = true;
            // The planned spot is a safe witness, not a demand to walk there
            // when the actual eye already has a legal click. Certify an exit in
            // the post-placement grid before using this shorter approach.
            if (!temp && follow == null && !(item instanceof BucketItem) && !rules.traits().waterlogged()
                && resolve(c, c.posture(), mayChangeSneak) != null
                && c.walker.canReachPlannedStandAfter(hint, pos, target)) {
                currentStandApproved = true;
                rec.extra.add("placed from current stand; post-placement route to planned stand certified");
            }
        }
        boolean atHint = hint == null || (step.edge()
            ? atExactPoint(p) && p.isOnGround() && Math.abs(p.getY() - hint.y()) < .05
            : c.nearSpot(hint));
        if (!atHint && !currentStandApproved) {
            // the click as it will be made from the planned spot: the view turns to it while the player glides to a stop
            Click preview = resolve(c, Posture.at(hint.x(), hint.y(), hint.z(), hint.sneak()), false);
            if (preview != null) return Status.walk(hint, hint.text(), preview.yaw(), preview.pitch());
            if (follow == null && step.neighbor() != null) {
                // Native placement prediction still sees the current body's
                // collision box. It can reject a preview from another posture
                // while the plan's geometric look remains useful for walking.
                // This only steers the camera; the stopped-body solver and final
                // native crosshair/prediction checks still authorize the click.
                double dx = step.hx() - hint.x(), dz = step.hz() - hint.z();
                double eye = hint.y() + (hint.sneak() ? com.smartbuilder.planner.PlayerModel.EYE_SNEAK : com.smartbuilder.planner.PlayerModel.EYE_STAND);
                float yaw = Math.hypot(dx, dz) < 1e-6 ? p.getYaw() : ClickSolver.yawOf(dx, dz);
                return Status.walk(hint, hint.text(), yaw, ClickSolver.pitchOf(dx, step.hy() - eye, dz));
            }
            return Status.walk(hint, hint.text());
        }
        if (!c.still()) return Status.waiting("Stand still.", hint);
        if (follow != null && follow.kind() == FollowUp.Kind.USE && p.isSneaking()) {
            wantSneak = false; // sneaking with an item in hand would skip the block's own action
            sneakWait = 0;
            return next(Phase.SNEAK);
        }
        if ((step.edge() || waterNeedsSneak(c)) && !p.isSneaking()) {
            // the opposite of the USE case above: a bucket click WITHOUT sneaking would trigger the block's own action (re-toggle a
            // trapdoor/fence gate) instead of placing water (ClickSolver#useSneaking refuses to resolve until this is held).
            wantSneak = true;
            sneakWait = 0;
            return next(Phase.SNEAK);
        }
        Click found = resolve(c, c.posture(), mayChangeSneak && !step.edge());
        if (found == null) {
            if (follow != null && !followSpotSearched) {
                StandHint alternative = spotForFollowUp(c);
                followSpotSearched = alternative != null || followSearch.done();
                if (alternative != null) {
                    hint = alternative;
                    exactWalks = 0;
                    stuckAtSpot = 0;
                    com.smartbuilder.SmartBuilder.buildLog().info("FOLLOW-UP STAND: " + follow.describe(target)
                        + " at " + pos.toShortString() + " needs " + alternative.text());
                    return Status.walk(hint, "a visible face for " + follow.describe(target));
                }
                if (!followSpotSearched) return Status.waiting("Finding a visible follow-up click.", hint);
            }
            if (follow == null && step.neighbor() != null && !anyNeighbourClickable(c)) {
                return Status.replan("nothing to click against at " + pos.toShortString() + " (the plan clicks " + step.neighbor() + ", which is gone)");
            }
            if (hint != null) {
                // the click the plan found may need the EXACT planned point (a steep look on a knife edge): the walker goes there, to
                // within 0.04 blocks, at most 3 times (Stage 4 self-test: 0.19 off the point was enough to lose the click)
                if (!atExactPoint(p) && exactWalks < MAX_EXACT_WALKS) {
                    exactWalks++;
                    double tolerance = Double.isNaN(hint.tolerance()) ? EXACT_TOLERANCE : Math.min(EXACT_TOLERANCE, hint.tolerance());
                    return Status.walk(hint.withTolerance(tolerance), "no clean click on " + pos.toShortString() + " from here: to the exact planned point");
                }
                if (stuckAtSpot == 20 && !diagLogged && lastDiag != null) {
                    diagLogged = true;
                    rec.extra.add("NO CLICK from the planned spot: " + lastDiag);
                    com.smartbuilder.SmartBuilder.buildLog().warn("step #" + (index + 1) + " " + PlanReport.stateText(target) + " at " + pos.toShortString()
                        + ": no legal click from " + String.format(Locale.ROOT, "%.2f,%.2f,%.2f", p.getX(), p.getY(), p.getZ()) + (p.isSneaking() ? " sneaking" : "")
                        + " - " + lastDiag + " | plan: clicks " + step.neighbor() + " " + step.face() + " at " + String.format(Locale.ROOT, "%.2f,%.2f,%.2f", step.hx(), step.hy(), step.hz()));
                }
                if (++stuckAtSpot > STUCK_AT_SPOT_TICKS) {
                    // the plan clicked that neighbour and the game says it cannot be done from the planned spot: the next plan must find
                    // another way (Stage 4 farm test: the same plan came back 4 times and the build stopped)
                    if (step.neighbor() != null) failedNeighbour = new BlockPos(step.neighbor().x(), step.neighbor().y(), step.neighbor().z());
                    return Status.replan("no legal click on " + pos.toShortString() + " even from the planned spot" + (lastDiag == null ? "" : " (" + lastDiag + ")"));
                }
            }
            return Status.waiting("No clean click on " + pos.toShortString() + " from here. " + (hint == null ? "" : hint.text()), hint);
        }
        stuckAtSpot = 0;
        click = found;
        if (click.sneak() != p.isSneaking()) {
            wantSneak = click.sneak();
            sneakWait = 0;
            return next(Phase.SNEAK);
        }
        if (click.sneak()) c.keys.sneak(c.mc, true); // hold it ourselves (the player may be holding shift by hand right now)
        return advance(Phase.AIM);
    }

    private Click resolve(ExecContext c, Posture po, boolean mayChange) {
        ClientPlayerEntity p = c.player();
        double reach = c.settings.reach();
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        if (follow == null) {
            c.view.wanting(item, st -> accepted(c, st));
            lastDiag = new com.smartbuilder.execute.solve.Diag();
            com.smartbuilder.execute.solve.Planned planned = step.neighbor() == null || step.face() == null ? null
                : new com.smartbuilder.execute.solve.Planned(step.neighbor().x(), step.neighbor().y(), step.neighbor().z(), step.face(), step.hx(), step.hy(), step.hz());
            return ClickSolver.place(x, y, z, rules, po, reach, p.getYaw(), p.getPitch(), mayChange, c.view, c.view,
                k -> !badFaces.contains(k.cx() + "," + k.cy() + "," + k.cz() + "," + k.side()), lastDiag, planned);
        }
        if (follow.kind() == FollowUp.Kind.SECOND_SLAB) {
            c.view.wanting(item, doubleSlab());
            return ClickSolver.placeInto(x, y, z, po, reach, p.getYaw(), p.getPitch(), c.view);
        }
        if (follow.kind() == FollowUp.Kind.FILL_WATER) {
            if (waterNeedsSneak(c)) return ClickSolver.useSneaking(x, y, z, po, reach, p.getYaw(), p.getPitch(), c.view);
            // Yarn AbstractBlock.onUse returns PASS for a ladder; unlike a
            // trapdoor it has no action to bypass. Preserve a valid standing
            // bucket ray, including one above a low wall.
            Click current = ClickSolver.hit(x, y, z, po, reach, p.getYaw(), p.getPitch(), c.view);
            if (current != null || !mayChange) return current;
            Posture other = Posture.at(po.feetX(), po.feetY(), po.feetZ(), !po.sneaking());
            return ClickSolver.hit(x, y, z, other, reach, p.getYaw(), p.getPitch(), c.view);
        }
        Face avoid = follow.avoidFacing() == null ? null : LiveWorldView.face(follow.avoidFacing());
        return ClickSolver.use(x, y, z, po, reach, p.getYaw(), p.getPitch(), avoid, c.view);
    }

    /**
     * A place to stand for the follow-up clicks of a block found half-done (no plan step): the closest standable cell within 3
     * blocks from which the re-solver finds the click, standing. Null if none.
     */
    private com.smartbuilder.execute.solve.FollowUpStandSearch followSearch;

    private boolean waterNeedsSneak(ExecContext c) {
        return follow != null && follow.kind() == FollowUp.Kind.FILL_WATER
            && c.view.opensWhenClicked(pos.getX(), pos.getY(), pos.getZ());
    }

    private StandHint spotForFollowUp(ExecContext c) {
        ClientPlayerEntity p = c.player();
        boolean needSneak = waterNeedsSneak(c);
        if (followSearch == null) followSearch = new com.smartbuilder.execute.solve.FollowUpStandSearch(
            pos.getX(), pos.getY(), pos.getZ(), p.getX(), p.getY(), p.getZ(), c.settings.reach(), powerStand);
        var found = followSearch.next(new com.smartbuilder.execute.solve.FollowUpStandSearch.World() {
            public double feet(int x, int y, int z) {
                BlockPos floor = new BlockPos(x, y, z);
                if (BlockRulesMapper.hazard(c.state(floor)) || BlockRulesMapper.hazard(c.state(floor.up()))
                    || BlockRulesMapper.hazard(c.state(floor.up(2)))) return Double.NaN;
                var shape = c.state(floor).getCollisionShape(c.mc.world, floor);
                if (shape.isEmpty()) return Double.NaN;
                double top = shape.getMax(net.minecraft.util.math.Direction.Axis.Y);
                return top <= 1 + 1e-6 ? y + top : Double.NaN;
            }
            public boolean usable(com.smartbuilder.execute.solve.FollowUpStandSearch.Spot spot, double y) {
                double x = spot.x(), z = spot.z();
                // Yarn World.isSpaceEmpty: leave room for the walker's stopping
                // error, so an adjacent 1.5-high wall cannot catch the feet.
                var body = new net.minecraft.util.math.Box(x - .33, y + 1e-3, z - .33, x + .33, y + 1.8, z + .33);
                if (!c.mc.world.isSpaceEmpty(p, body) || resolve(c, Posture.at(x, y, z, needSneak), false) == null) return false;
                StandHint hint = new StandHint(x, y, z, new BlockPos(spot.floorX(), spot.floorY(), spot.floorZ()), needSneak, .025);
                return p.squaredDistanceTo(x, y, z) < .04 || c.walker.roundTrip(hint);
            }
        }, 8, 2_000_000);
        if (found == null) return null;
        var spot = found.spot();
        return new StandHint(spot.x(), found.feet(), spot.z(), new BlockPos(spot.floorX(), spot.floorY(), spot.floorZ()), needSneak, .025);
    }

    private StandHint clearOfObstacles(ExecContext c, StandHint h) {
        var player = c.player();
        var broad = new net.minecraft.util.math.Box(h.x() - .4, h.y() + 1e-3, h.z() - .4, h.x() + .4, h.y() + 1.8, h.z() + .4);
        if (c.mc.world.isSpaceEmpty(player, broad)) return h;
        var point = com.smartbuilder.execute.solve.StandClearance.nearby(h.x(), h.z(), candidate ->
            c.mc.world.isSpaceEmpty(player, new net.minecraft.util.math.Box(candidate.x() - .33, h.y() + 1e-3,
                candidate.z() - .33, candidate.x() + .33, h.y() + 1.8, candidate.z() + .33)));
        if (point == null) return h;
        if (point.x() != h.x() || point.z() != h.z()) {
            com.smartbuilder.SmartBuilder.buildLog().info("STAND CLEARANCE: " + pos.toShortString() + " from "
                + h.x() + "," + h.z() + " to " + point.x() + "," + point.z() + " (neighboring collision)");
        }
        double tolerance = Double.isNaN(h.tolerance()) ? .025 : Math.min(.025, h.tolerance());
        return new StandHint(point.x(), h.y(), point.z(), h.floor(), h.sneak(), tolerance, h.edge());
    }

    private Predicate<BlockState> doubleSlab() {
        return st -> st.isOf(target.getBlock()) && st.get(Properties.SLAB_TYPE) == SlabType.DOUBLE;
    }

    /** The last check at the moment of the click (in the rotation callback): what does the game predict for this exact look? */
    private String lastCheck(net.minecraft.util.hit.BlockHitResult b) {
        if (powerRefusal != null) return powerRefusal.get();
        if (follow != null && follow.kind() == FollowUp.Kind.USE) return null;
        return null == predictNow ? null : predictNow.apply(b);
    }

    private java.util.function.Function<net.minecraft.util.hit.BlockHitResult, String> predictNow;
    private java.util.function.Supplier<String> powerRefusal;
    private com.smartbuilder.execute.solve.FollowUpStandSearch.Spot powerStand;

    PlaceAction withFinalPowerCheck(java.util.function.Supplier<String> check, StandHint originalStand) {
        powerRefusal = check;
        if (originalStand != null) {
            BlockPos floor = originalStand.floor();
            powerStand = new com.smartbuilder.execute.solve.FollowUpStandSearch.Spot(
                floor.getX(), floor.getY(), floor.getZ(), originalStand.x(), originalStand.z());
        }
        return this;
    }

    private boolean anyNeighbourClickable(ExecContext c) {
        for (Face f : Face.ALL) {
            if (c.view.clickable(pos.getX() + f.dx, pos.getY() + f.dy, pos.getZ() + f.dz)) return true;
        }
        return false;
    }

    private boolean atExactPoint(ClientPlayerEntity p) {
        double dx = p.getX() - hint.x(), dz = p.getZ() - hint.z();
        return dx * dx + dz * dz < EXACT_LOOSE * EXACT_LOOSE;
    }

    private Status clickFailed(String why) {
        if (!why.equals(lastWhy) || clickFails < 2) rec.extra.add("click not made: " + why);
        lastWhy = why;
        // the same face refused 3 times: try the other faces (the plan's click is only one of the ways to place the block)
        if (click != null && why.startsWith("the crosshair") && ++faceFails >= 3) {
            badFaces.add(click.cx() + "," + click.cy() + "," + click.cz() + "," + click.side());
            rec.extra.add("avoiding face " + click.side() + " of " + click.cx() + "," + click.cy() + "," + click.cz() + " from now on");
            faceFails = 0;
        }
        if (++clickFails > MAX_CLICK_FAILS) return Status.fail("PLACEMENT_FAILED", "could not make a clean click on " + pos.toShortString() + ": " + why);
        return next(Phase.SOLVE);
    }

    // ------------------------------------------------------------------ verifying

    private Status verify(ExecContext c) {
        if (!wait.ready(c)) return Status.RUNNING;
        BlockState now = c.state(pos);
        String details = rec.click + String.format(Locale.ROOT, " | eye %s | look yaw %.1f pitch %.1f | sneak %s",
            rec.eye == null ? "?" : String.format(Locale.ROOT, "%.2f,%.2f,%.2f", rec.eye.x, rec.eye.y, rec.eye.z), rec.yaw, rec.pitch, rec.sneak ? "yes" : "no");
        if (follow == null) {
            if (accepted(c, now)) {
                if (temp) c.scaffoldPlaced(pos);
                return advance(Phase.FOLLOW);
            }
            if (now.isAir() || now.isReplaceable()) {
                if (temp) c.scaffoldRejected(pos);
                String kind = wait.acked() ? "ANTICHEAT_REJECTED" : "PLACEMENT_FAILED";
                String why = wait.acked() ? "the server answered but the block is not there (reverted)" : "no answer from the server within " + c.settings.verifyTicks() + " ticks";
                rec.extra.add("try " + (rec.retries + 1) + ": " + why);
                if (++rec.retries >= ExecSettings.MAX_RETRIES) {
                    return Status.fail(kind, "placing " + PlanReport.stateText(target) + " at " + pos.toShortString() + " failed " + rec.retries + " times: " + why + " | " + details);
                }
                return next(Phase.SOLVE);
            }
            return Status.fail("WRONG_STATE", "wrong block state at " + pos.toShortString() + ": target " + PlanReport.stateText(target) + ", actual "
                + PlanReport.stateText(now) + " | " + details);
        }
        // a follow-up click
        if (!StateMatch.sameBlock(target, now)) return Status.replan("the block at " + pos.toShortString() + " changed to " + PlanReport.stateText(now) + " during a follow-up click");
        if (now == before && follow.kind() == FollowUp.Kind.FILL_WATER && waterBuckets(c) < waterBucketsBefore && ++lateStateTicks <= LATE_STATE_TICKS) {
            // The bucket is empty now: the water went in and the block update is only on its way. Clicking again would spend a SECOND bucket on the same
            // block (seen in runSelftest: the trapdoor took two, the stairs had none left) - wait for the state instead.
            return Status.RUNNING;
        }
        if (now == before) {
            rec.extra.add(follow.describe(target) + ": no change, try " + (rec.retries + 1));
            if (++rec.retries >= ExecSettings.MAX_RETRIES) {
                return Status.fail(wait.acked() ? "ANTICHEAT_REJECTED" : "PLACEMENT_FAILED", "the follow-up click (" + follow.describe(target) + ") on "
                    + pos.toShortString() + " changed nothing " + rec.retries + " times | " + details);
            }
        }
        return advance(Phase.FOLLOW);
    }

    private Status nextFollowUp(ExecContext c) {
        BlockState now = c.state(pos);
        FollowUp f = temp ? null : powerRefusal == null ? FollowUp.duringConstruction(target, now) : FollowUp.next(target, now);
        if (f == null) {
            if (step.edge() && rec.eye != null) {
                double centreX = hint.floor().getX() + .5, centreZ = hint.floor().getZ() + .5;
                var player = c.player();
                if (Math.hypot(player.getX() - centreX, player.getZ() - centreZ) > .12) {
                    return Status.walk(new StandHint(centreX, hint.y(), centreZ, hint.floor(), true, .1, true),
                        "return to the centre of the stair tread");
                }
                double x = rec.eye.x - hint.floor().getX(), z = rec.eye.z - hint.floor().getZ();
                if (rec.sneak && (x < 0 || x > 1 || z < 0 || z > 1)) rec.extra.add("crouched stair riser placement");
            }
            if (followClicks > 0) rec.extra.add(followClicks + " follow-up click(s)");
            return Status.done(temp ? "scaffold placed" : "placed");
        }
        if (follow == null || follow.kind() != f.kind()) sneakChanges = 0;
        follow = f;
        followSpotSearched = false;
        followSearch = null;
        before = now;
        waterBucketsBefore = waterBuckets(c);
        lateStateTicks = 0;
        followClicks++;
        mayChangeSneak = false;
        // the prediction check at click time only applies to placing a second slab
        predictNow = f.kind() == FollowUp.Kind.SECOND_SLAB ? b -> {
            ClientPlayerEntity p = c.player();
            BlockState st = c.view.wanting(item, doubleSlab()).predict(pos, b.getBlockPos(), LiveWorldView.face(b.getSide()), b.getPos(), p.getYaw(), p.getPitch(), p.isSneaking());
            return st != null && doubleSlab().test(st) ? null : "the game predicts " + (st == null ? "nothing" : PlanReport.stateText(st)) + " for this exact look";
        } : null;
        return advance(Phase.ITEM);
    }

    private static int waterBuckets(ExecContext c) {
        return com.smartbuilder.materials.InventoryCounter.count(c.mc.player).getOrDefault(net.minecraft.item.Items.WATER_BUCKET, 0);
    }

    /** Wait for native source updates before an observing block or a power source is clicked. */
    private Status waitForFluidFeed(ExecContext c) {
        java.util.List<BlockPos> relevant = new java.util.ArrayList<>();
        var redstone = rules.redstone();
        if (redstone.isSource()) {
            for (var entry : c.fluidTargets.entrySet()) if (!entry.getValue().getFluidState().isEmpty()) relevant.add(entry.getKey());
        } else if (redstone.kind() == com.smartbuilder.planner.Redstone.Kind.OBSERVER && redstone.face() != null) {
            BlockPos watched = pos.offset(LiveWorldView.dir(redstone.face()));
            BlockState wanted = c.fluidTargets.get(watched);
            if (wanted != null && !wanted.getFluidState().isEmpty()) relevant.add(watched);
        }
        if (relevant.isEmpty()) return null;
        relevant.sort(java.util.Comparator.comparingInt(BlockPos::getX).thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getZ));
        if (fluidSettleStart < 0) fluidSettleStart = c.tick;
        for (BlockPos at : relevant) {
            BlockState wanted = c.fluidTargets.get(at);
            BlockState actual = c.state(at);
            if (StateMatch.finalDifference(wanted, actual, c.mc.world, at) != null
                || wanted.isOf(net.minecraft.block.Blocks.BUBBLE_COLUMN) && !actual.isOf(net.minecraft.block.Blocks.BUBBLE_COLUMN)) {
                fluidStableTicks = 0;
                String note = "Waiting for the fluid at " + at.toShortString() + " to be fed before " + pos.toShortString();
                if (c.tick - fluidSettleStart > 400) return Status.fail("FLUID_SETTLE", note + "; no observer or power-source click was sent");
                return Status.waiting(note, hint);
            }
        }
        return ++fluidStableTicks < 3 ? Status.RUNNING : null;
    }

    /** Called by the constructor's users before the first tick: the click-time prediction for the placement itself. */
    PlaceAction withPlacementCheck(ExecContext c) {
        predictNow = b -> {
            ClientPlayerEntity p = c.player();
            BlockState st = c.view.wanting(item, s -> accepted(c, s)).predict(pos, b.getBlockPos(), LiveWorldView.face(b.getSide()), b.getPos(),
                p.getYaw(), p.getPitch(), p.isSneaking());
            return st != null && accepted(c, st) ? null : "the game predicts " + (st == null ? "nothing" : PlanReport.stateText(st)) + " for this exact look";
        };
        return this;
    }

    @Override
    void cancel(ExecContext c) {
        if (phase == Phase.CLICK_WAIT || phase == Phase.AIM || phase == Phase.CLICK) phase = Phase.SOLVE;
    }
}
