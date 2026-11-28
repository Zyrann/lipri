package com.smartbuilder.execute;

import com.smartbuilder.mixin.ClientPlayerInteractionManagerAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;

/**
 * The two inventory actions the executor needs, made the way a player makes them (MIGRATION.md section 2.8; they replaced Meteor's {@code InvUtils}). Minecraft 1.21.1
 * sources: {@code PlayerInventory.selectedSlot}, {@code ClientPlayerInteractionManager.syncSelectedSlot()} (private; reached through
 * {@link ClientPlayerInteractionManagerAccessor}) and {@code ClientPlayerInteractionManager.clickSlot(syncId, slotId, button, SlotActionType, player)}.
 *
 * <p>Slot numbers: a hotbar INDEX is 0-8 and the main inventory 9-35 ({@code PlayerInventory}); in the player's own screen handler ({@link PlayerScreenHandler}, the
 * one that is open while no screen is) the main inventory has the ids 9-35 and the hotbar 36-44.
 */
final class InvMoves {
    private InvMoves() {
    }

    /** Selects a hotbar slot (0-8) and tells the server at once. False when {@code slot} is not a hotbar slot. */
    static boolean select(MinecraftClient mc, int slot) {
        if (slot < 0 || slot > 8) return false;
        mc.player.getInventory().selectedSlot = slot;
        ((ClientPlayerInteractionManagerAccessor) mc.interactionManager).smartbuilder$syncSelectedSlot();
        return true;
    }

    /**
     * Moves the stack in inventory index {@code from} (9-35, or 0-8) to hotbar slot {@code hotbar} (0-8): pick it up, put it down on the hotbar slot (which swaps what
     * was there), and when that left something on the cursor, put it where the first stack came from - three clicks, like a player's, all through the normal click
     * packet. Nothing happens when the open screen handler is not the player's own.
     */
    static void moveToHotbar(MinecraftClient mc, int from, int hotbar) {
        PlayerEntity player = mc.player;
        ScreenHandler handler = player.currentScreenHandler;
        if (!(handler instanceof PlayerScreenHandler)) return;
        int fromId = id(from), toId = id(hotbar);
        boolean emptyCursor = handler.getCursorStack().isEmpty();
        click(mc, handler, fromId);
        click(mc, handler, toId);
        ItemStack cursor = handler.getCursorStack();
        if (emptyCursor && !cursor.isEmpty()) click(mc, handler, fromId); // what was on the hotbar slot comes back to where the moved stack was
    }

    /** Inventory index (0-8 hotbar, 9-35 main) to the slot id in {@link PlayerScreenHandler}. */
    static int id(int index) {
        // Yarn PlayerScreenHandler maps PlayerInventory.OFF_HAND_SLOT (40) to 45.
        if (index == net.minecraft.entity.player.PlayerInventory.OFF_HAND_SLOT) return PlayerScreenHandler.OFFHAND_ID;
        return index < 9 ? 36 + index : index;
    }

    private static void click(MinecraftClient mc, ScreenHandler handler, int slotId) {
        mc.interactionManager.clickSlot(handler.syncId, slotId, 0, SlotActionType.PICKUP, mc.player);
    }
}
