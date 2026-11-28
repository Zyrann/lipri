package com.smartbuilder.execute;

import com.smartbuilder.execute.solve.Click;
import com.smartbuilder.materials.MaterialStock;
import com.smartbuilder.planner.Phase;
import com.smartbuilder.planner.Plan.PlanStep;
import com.smartbuilder.planner.Plan.StepType;
import com.smartbuilder.planner.Pos;
import net.minecraft.block.Blocks;
import net.minecraft.item.Items;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.RaycastContext;

/** A bounded native empty-bucket use; a refill never advances schematic progress or replans it. */
final class WaterRefillAction extends Action {
    private enum Stage { WALK, SELECT, AIM, USE, VERIFY }
    private Stage stage = Stage.WALK;
    private Click click;
    private AckWait answer;
    private int startTick = -1, emptyBefore, waterBefore, bucketTotalBefore, aimCorrections;

    WaterRefillAction(BlockPos source, StandHint stand, Click click) {
        super(-4, new PlanStep(StepType.PLACE, new Pos(source.getX(), source.getY(), source.getZ()), -1,
            Phase.FLUIDS, null, false, false, null, null, 0, 0, 0, null, "refill water bucket"), source, Blocks.WATER.getDefaultState());
        hint = stand;
        this.click = click;
    }

    @Override String describe() { return "Refilling water at " + pos.toShortString(); }
    @Override String phaseName() { return stage.name(); }

    @Override void cancel(ExecContext c) {
        // Pausing must not spend the refill's execution deadline. Preserve a
        // pending exchange so resuming cannot drain a second bucket by mistake.
        startTick = -1;
    }

    @Override Status tick(ExecContext c) {
        rec.ticks++;
        if (startTick < 0) startTick = c.tick;
        if (c.tick - startTick > 600) return Status.fail("WATER_REFILL", "Water refill timed out at " + pos.toShortString());
        var player = c.player();
        if (stage != Stage.WALK) c.keys.sneak(c.mc, false);
        switch (stage) {
            case WALK -> {
                if (!c.nearSpot(hint)) return Status.walk(hint, "a dry stand for refilling water", click.yaw(), click.pitch());
                stage = Stage.SELECT;
            }
            case SELECT -> {
                Hands.Result hand = c.hands.select(c.mc, stack -> stack.isOf(Items.BUCKET), c.tick);
                if (hand == Hands.Result.MISSING) return Status.fail("WATER_REFILL", "An empty bucket is needed; no source was drained");
                if (hand != Hands.Result.READY) return Status.RUNNING;
                // Yarn ItemUsage.exchangeStack: a stacked input may drop its filled output
                // when the inventory cannot insert it. A single input replaces itself safely.
                if (player.getMainHandStack().getCount() > 1) {
                    boolean room = false;
                    for (int slot = 0; slot < 36; slot++) if (player.getInventory().getStack(slot).isEmpty()) { room = true; break; }
                    if (!room) return Status.fail("WATER_REFILL", "Leave one inventory slot free before refilling a stacked empty bucket");
                }
                stage = Stage.AIM;
            }
            case AIM -> {
                if (player.isSneaking() || !c.still()) return Status.RUNNING;
                // The certified stand has walking tolerance. Recompute from the
                // actual eye: 0.04 sideways at Bone's pond made the old nominal
                // ray hit the grassy bank before the water surface.
                Click actual = WaterRefillSites.aim(c, pos, c.posture());
                if (actual == null) return Status.fail("WATER_REFILL", "No visible source ray from the actual refill stand at " + player.getPos());
                click = actual;
                if (!c.aim.step(player, click.yaw(), click.pitch(), c.settings) || !c.still()) return Status.RUNNING;
                stage = Stage.USE;
            }
            case USE -> {
                if (!c.mayClick()) return Status.RUNNING;
                var stock = MaterialStock.read(c.mc, null);
                emptyBefore = stock.loose(Items.BUCKET);
                waterBefore = stock.loose(Items.WATER_BUCKET);
                bucketTotalBefore = emptyBefore + waterBefore + stock.loose(Items.LAVA_BUCKET);
                if (!WaterRefillSites.regenerates(c.mc.world, pos)) return Status.fail("WATER_REFILL", "The water source is no longer certified to regenerate");
                // Yarn BucketItem.use / ClientPlayerInteractionManager.interactItem:
                // an empty bucket uses the visible SOURCE_ONLY fluid face directly.
                // Filled source placement still uses its ordinary visible block face.
                boolean sent = c.aim.clickNow(player, () -> {
                    var eye = player.getEyePos();
                    var end = eye.add(player.getRotationVec(1).multiply(c.settings.reach()));
                    var sourceHit = c.mc.world.raycast(new RaycastContext(eye, end, RaycastContext.ShapeType.OUTLINE,
                        RaycastContext.FluidHandling.SOURCE_ONLY, player));
                    if (sourceHit.getType() != HitResult.Type.BLOCK || !sourceHit.getBlockPos().equals(pos)) return;
                    rec.clickedFrom(player, "native source-only bucket use at " + pos.toShortString());
                    var result = c.mc.interactionManager.interactItem(player, net.minecraft.util.Hand.MAIN_HAND);
                    if (result.isAccepted() && result.shouldSwingHand()) player.swingHand(net.minecraft.util.Hand.MAIN_HAND);
                    answer = new AckWait(c.acks.lastSent(), c.tick);
                    c.clicked();
                });
                if (!sent) return Status.RUNNING;
                if (answer == null) {
                    if (++aimCorrections >= 3) return Status.fail("WATER_REFILL", "The source ray changed during three bounded aims; no bucket click was sent");
                    stage = Stage.AIM;
                    return Status.RUNNING;
                }
                stage = Stage.VERIFY;
            }
            case VERIFY -> {
                if (!answer.ready(c)) return Status.RUNNING;
                var stock = MaterialStock.read(c.mc, null);
                int empty = stock.loose(Items.BUCKET), water = stock.loose(Items.WATER_BUCKET);
                int total = empty + water + stock.loose(Items.LAVA_BUCKET);
                if (total != bucketTotalBefore) return Status.fail("BUCKET_CONSERVATION", "Bucket count changed during the refill; stopped at " + pos.toShortString());
                if (empty == emptyBefore - 1 && water == waterBefore + 1 && WaterRefillSites.regenerates(c.mc.world, pos))
                    return Status.done("one empty bucket became water; the actual source regenerated");
                if (answer.waited(c.tick) > 200) return Status.fail("WATER_REFILL", "The bucket exchange or actual source regeneration was not confirmed at " + pos.toShortString());
            }
        }
        return Status.RUNNING;
    }
}
