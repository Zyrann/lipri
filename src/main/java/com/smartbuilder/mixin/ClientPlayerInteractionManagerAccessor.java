package com.smartbuilder.mixin;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Read-only view of the three private fields that decide how long mining takes (Minecraft 1.21.1,
 * {@code ClientPlayerInteractionManager.updateBlockBreakingProgress}).
 *
 * <p>WHY: the vanilla "block breaking cooldown" (5 calls after every block that was finished by progress) is only ever counted down by calls of
 * {@code updateBlockBreakingProgress} made while the crosshair is on a block. The executor has to know how much of it is left to (a) tell, per tick, whether
 * a mining tick was cooldown, the start call or real progress (the cleanup timing table), and (b) let the cooldown run while the view is still turning to
 * the next block - exactly what a player holding the mouse button does - without ever starting a block that was not meant. Nothing is written.
 */
@Mixin(ClientPlayerInteractionManager.class)
public interface ClientPlayerInteractionManagerAccessor {
    @Accessor("blockBreakingCooldown")
    int smartbuilder$cooldown();

    @Accessor("breakingBlock")
    boolean smartbuilder$breaking();

    @Accessor("currentBreakingPos")
    BlockPos smartbuilder$breakingPos();

    @Accessor("currentBreakingProgress")
    float smartbuilder$progress();

    /**
     * The vanilla (private) {@code syncSelectedSlot()}: sends {@code UpdateSelectedSlotC2SPacket} when the selected hotbar slot differs from the one the server was last
     * told. Vanilla calls it before every interaction and each tick; {@code InvMoves.select} calls it right after changing the slot so the server knows at once.
     */
    @Invoker("syncSelectedSlot")
    void smartbuilder$syncSelectedSlot();
}
