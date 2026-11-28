package com.smartbuilder.materials;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import java.util.HashMap;
import java.util.Map;

/**
 * Counts what the player carries: the 36 main slots (hotbar + inventory) and the off hand.
 *
 * Armor is ignored on purpose. This is only the LOOSE items: anything that asks "what is there to build with" reads
 * {@link MaterialStock} instead, which adds the items inside the shulker boxes carried and the known containers (the screen,
 * the HUDs, {@code /sb materials} and the builder's start check all share that one count).
 */
public final class InventoryCounter {
    private InventoryCounter() {
    }

    public static Map<Item, Integer> count(PlayerEntity player) {
        Map<Item, Integer> counts = new HashMap<>();
        PlayerInventory inventory = player.getInventory();
        for (ItemStack stack : inventory.main) add(counts, stack);
        for (ItemStack stack : inventory.offHand) add(counts, stack);
        return counts;
    }

    private static void add(Map<Item, Integer> counts, ItemStack stack) {
        if (!stack.isEmpty()) counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
    }
}
