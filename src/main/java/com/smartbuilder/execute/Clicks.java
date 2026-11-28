package com.smartbuilder.execute;

import com.smartbuilder.execute.solve.Click;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;

import java.util.Locale;
import java.util.function.Function;

/**
 * Making a right-click the way the game does it for a real player. The click is made in the executor's tick, before the tick's
 * movement packet and one tick after the look was final (see {@link Aim}); it checks once more, with the game's own
 * crosshair ray from the REAL eye along the REAL look ({@code Entity.raycast(maxDistance, tickDelta, includeFluids)}, OUTLINE shapes),
 * that the crosshair is on the planned block and face within reach, then clicks with exactly that hit result through
 * {@code ClientPlayerInteractionManager.interactBlock(player, hand, hitResult)} (which also sends the packet with its sequence
 * number) and swings the arm when the game says so - the same as {@code MinecraftClient.doItemUse}. No packet is ever made by hand.
 */
final class Clicks {
    private Clicks() {
    }

    /** What happened to a click (filled in as it is made). */
    static final class Pending {
        final int scheduledTick;
        boolean ran;
        boolean sent;
        String why = "";
        int sequence = -1;
        BlockHitResult hit;

        Pending(int tick) {
            this.scheduledTick = tick;
        }
    }

    /**
     * Makes the click on {@code click}'s block and face now. {@code check} gets the real crosshair hit and returns null if the click may
     * be made, or the reason why not (the prediction of the resulting state, the feet height of a jump...). Returns null if no click
     * could be made this tick (a rotation was already requested).
     */
    static Pending schedule(ExecContext c, Click click, Function<BlockHitResult, String> check, Action.Record rec) {
        Pending pending = new Pending(c.tick);
        BlockPos clicked = new BlockPos(click.cx(), click.cy(), click.cz());
        boolean ok = c.aim.clickNow(c.player(), () -> {
            pending.ran = true;
            ClientPlayerEntity p = c.player();
            if (p == null || c.mc.interactionManager == null || c.mc.currentScreen != null) {
                pending.why = "no player / a screen is open";
                return;
            }
            HitResult h = p.raycast(c.settings.reach(), 1.0f, false);
            if (!(h instanceof BlockHitResult b) || h.getType() != HitResult.Type.BLOCK || !b.getBlockPos().equals(clicked)
                || b.getSide() != LiveWorldView.dir(click.side())) {
                pending.why = "the crosshair is not on " + clicked.toShortString() + " " + click.side() + " (" + describe(h) + ")"
                    + String.format(Locale.ROOT, " | eye %.4f,%.4f,%.4f yaw %.3f pitch %.3f sneaking %s | planned hit %.4f,%.4f,%.4f look %.3f/%.3f | real hit %s",
                    p.getEyePos().x, p.getEyePos().y, p.getEyePos().z, p.getYaw(), p.getPitch(), p.isSneaking(), click.hx(), click.hy(), click.hz(),
                    click.yaw(), click.pitch(), h.getPos().toString());
                com.smartbuilder.execute.solve.RayHit mine = c.view.raycast(p.getEyePos().x, p.getEyePos().y, p.getEyePos().z, click.hx(), click.hy(), click.hz(),
                    c.settings.reach());
                pending.why += " | re-solver ray to the planned hit: " + (mine == null ? "nothing" : mine.x() + "," + mine.y() + "," + mine.z() + " " + mine.face()
                    + String.format(Locale.ROOT, " at %.4f,%.4f,%.4f", mine.hx(), mine.hy(), mine.hz()));
                return;
            }
            if (p.getEyePos().distanceTo(b.getPos()) > c.settings.reach() + 1e-6) {
                pending.why = String.format(Locale.ROOT, "out of reach (%.2f)", p.getEyePos().distanceTo(b.getPos()));
                return;
            }
            String no = check == null ? null : check.apply(b);
            if (no != null) {
                pending.why = no;
                return;
            }
            rec.clickedFrom(p, String.format(Locale.ROOT, "click %s face %s at %.3f,%.3f,%.3f (%.2f from the eye)", clicked.toShortString(),
                b.getSide().name(), b.getPos().x, b.getPos().y, b.getPos().z, p.getEyePos().distanceTo(b.getPos())));
            ActionResult r = c.mc.interactionManager.interactBlock(p, Hand.MAIN_HAND, b);
            // The same two steps a real right-click makes (MinecraftClient.doItemUse): interactBlock alone only reaches a block's own
            // onUse or an item's block-targeted onUseWithItem/useOnBlock. BucketItem (and any item that only overrides the general
            // use(World, PlayerEntity, Hand), not useOnBlock) is NEVER reached by interactBlock alone - Item.useOnBlock's own default
            // is a bare "return PASS", so the click is accepted by nothing, sent, acknowledged, and changes nothing. Found by adding a
            // one-line diagnostic around interactBlock's real return value (NEW AUTO BREWER's waterlogged trapdoor, 2026-09-27): every
            // fill-with-water click logged "-> PASS accepted=false", proving the game had already given up before ever trying the
            // bucket's own fill logic. Falling back to interactItem (which does invoke Item.use) when interactBlock did not accept is
            // exactly what happens automatically for a real player's right-click.
            if (!r.isAccepted()) r = c.mc.interactionManager.interactItem(p, Hand.MAIN_HAND);
            if (r.isAccepted() && r.shouldSwingHand()) p.swingHand(Hand.MAIN_HAND);
            pending.sent = true;
            pending.hit = b;
            pending.sequence = c.acks.lastSent();
            pending.why = "sent (" + r + ")";
            c.clicked();
        });
        return ok ? pending : null;
    }

    static String describe(HitResult h) {
        if (h instanceof BlockHitResult b && h.getType() == HitResult.Type.BLOCK) return "looking at " + b.getBlockPos().toShortString() + " " + b.getSide().name();
        return "looking at nothing in reach";
    }
}
