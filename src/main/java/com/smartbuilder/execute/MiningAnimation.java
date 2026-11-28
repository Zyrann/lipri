package com.smartbuilder.execute;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;

/** Only the executor's local crack overlay; mining progress and packets stay vanilla. */
public final class MiningAnimation {
    private MiningAnimation() {
    }

    private static ClientWorld world;
    private static BlockPos pos;
    private static int playerId;
    private static long started;
    private static long duration;
    private static int stage = -1;
    private static boolean rendered;
    private static int lastRenderedStage = -1;

    static boolean waitingForFinalFrame() {
        return pos != null && !MiningCracks.finalFrameVisible(duration, lastRenderedStage);
    }

    static void afterCall(ExecContext c) {
        var acc = MiningFlow.accessor(c);
        if (!acc.smartbuilder$breaking()) {
            clear();
            return;
        }
        BlockPos target = acc.smartbuilder$breakingPos();
        if (world != c.mc.world || !target.equals(pos)) {
            clear();
            world = c.mc.world;
            pos = target.toImmutable();
            playerId = c.mc.player.getId();
            started = System.nanoTime();
            float delta = c.state(pos).calcBlockBreakingDelta(c.mc.player, world, pos);
            duration = MiningCracks.duration(delta, c.mc.isInSingleplayer() ? 0 : c.settings.serverSafetyMarginMillis());
        }
        frame(true);
    }

    /** GameRenderer.renderWorld calls Camera.update before WorldRenderer draws the cracks (Yarn 1.21.1). */
    public static void frame() {
        frame(false);
    }

    private static void frame(boolean progressCall) {
        if (pos == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world != world || mc.player == null || mc.player.getId() != playerId || !MiningHold.active()
            || mc.interactionManager == null) {
            clear();
            return;
        }
        var acc = (com.smartbuilder.mixin.ClientPlayerInteractionManagerAccessor) mc.interactionManager;
        if (!acc.smartbuilder$breaking() || !pos.equals(acc.smartbuilder$breakingPos()) || world.getBlockState(pos).isAir()) {
            clear();
            return;
        }
        int next = MiningCracks.displayStage(System.nanoTime() - started, duration, rendered);
        // A slow first tick must still show the lightest texture once. Native
        // progress calls may happen before Camera.update draws the first frame.
        if (!progressCall) {
            rendered = true;
            lastRenderedStage = next;
        }
        if (!progressCall && next == stage) return;
        stage = next;
        // ClientWorld.setBlockBreakingInfo delegates to WorldRenderer's local texture map.
        // After a progress call, update even at the same stage: vanilla may have written 4 or 8.
        // This neither rebuilds chunks nor changes ClientPlayerInteractionManager progress.
        world.setBlockBreakingInfo(playerId, pos, stage);
    }

    static void clear() {
        if (pos != null) world.setBlockBreakingInfo(playerId, pos, -1);
        world = null;
        pos = null;
        stage = -1;
        rendered = false;
        lastRenderedStage = -1;
    }

}
