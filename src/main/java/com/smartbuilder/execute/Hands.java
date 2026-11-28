package com.smartbuilder.execute;

import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;

import java.util.function.Predicate;

/**
 * The item in hand. {@link InvMoves#select} selects a hotbar slot (and syncs it to the server), {@link InvMoves#moveToHotbar} moves a stack from the main
 * inventory with the normal inventory click packets. Moving is only done while no screen is open, and the slot is never changed in the same
 * tick as a click (the executor waits a tick after every change).
 */
final class Hands {
    enum Result { READY, CHANGED, BUSY, MISSING }

    private int lastChangeTick = -100;

    /** Make a stack matching {@code want} the selected item. READY only if it has been in hand since before this tick. */
    Result select(MinecraftClient mc, Predicate<ItemStack> want, int tick) {
        PlayerInventory inv = mc.player.getInventory();
        if (want.test(inv.getMainHandStack())) return tick > lastChangeTick ? Result.READY : Result.CHANGED;
        for (int i = 0; i < 9; i++) {
            if (want.test(inv.getStack(i))) {
                InvMoves.select(mc, i);
                lastChangeTick = tick;
                return Result.CHANGED;
            }
        }
        for (int i = 9; i < 36; i++) {
            if (!want.test(inv.getStack(i))) continue;
            if (mc.currentScreen != null) return Result.BUSY;
            InvMoves.moveToHotbar(mc, i, hotbarSlotToFill(inv));
            lastChangeTick = tick;
            return Result.CHANGED;
        }
        // Yarn PlayerInventory.OFF_HAND_SLOT is 40; MaterialStock includes this
        // stack too. Use normal inventory clicks rather than reporting it missing.
        if (want.test(inv.getStack(PlayerInventory.OFF_HAND_SLOT))) {
            if (mc.currentScreen != null) return Result.BUSY;
            InvMoves.moveToHotbar(mc, PlayerInventory.OFF_HAND_SLOT, hotbarSlotToFill(inv));
            lastChangeTick = tick;
            return Result.CHANGED;
        }
        return Result.MISSING;
    }

    /** The best tool for breaking {@code state} (or keep the current item if nothing is faster than a hand). */
    Result selectTool(MinecraftClient mc, BlockState state, int tick) {
        return selectTool(mc, state, tick, 0);
    }

    /**
     * Like {@link #selectTool(MinecraftClient, BlockState, int)}; a tool whose remaining uses (max durability minus damage) would fall to
     * {@code reserve} or below after this one break is never chosen (CLAUDE.md Stage 5: "Never use a tool's last 10 durability"), even if it is
     * the fastest or the only one that is suitable. A tool with no durability (unbreakable, or none set) is never excluded by this.
     */
    Result selectTool(MinecraftClient mc, BlockState state, int tick, int reserve) {
        PlayerInventory inv = mc.player.getInventory();
        // The fastest item by the vanilla break delta (BreakEstimate: tool speed + Efficiency, Haste, fatigue...), not by the bare tool speed: an iron shovel
        // with Efficiency V (6 + 26) is far faster than a plain diamond one (8), and only the delta knows.
        net.minecraft.util.math.BlockPos at = net.minecraft.util.math.BlockPos.ORIGIN;
        int best = -1;
        float bestDelta = BreakEstimate.delta(mc.player, ItemStack.EMPTY, state, mc.world, at);
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getStack(i);
            if (s.isEmpty()) continue;
            if (state.isToolRequired() && !s.isSuitableFor(state)) continue;
            if (s.getMaxDamage() > 0 && s.getMaxDamage() - s.getDamage() <= reserve) continue;
            float delta = BreakEstimate.delta(mc.player, s, state, mc.world, at);
            if (delta > bestDelta + 1e-6f) {
                bestDelta = delta;
                best = i;
            }
        }
        if (best < 0) {
            // a hand is as good as anything carried usable - unless the block NEEDS a tool and every one that fits is down to its reserve
            if (state.isToolRequired() && anySuitableToolIsJustTooWorn(inv, state, reserve)) return Result.MISSING;
            return tick > lastChangeTick ? Result.READY : Result.CHANGED;
        }
        ItemStack chosen = inv.getStack(best);
        return select(mc, s -> ItemStack.areItemsAndComponentsEqual(s, chosen), tick);
    }

    /** Is there a tool that WOULD work for {@code state} but only the durability reserve kept it out of {@link #selectTool}? */
    private static boolean anySuitableToolIsJustTooWorn(PlayerInventory inv, BlockState state, int reserve) {
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getStack(i);
            if (s.isSuitableFor(state) && s.getMaxDamage() > 0 && s.getMaxDamage() - s.getDamage() <= reserve) return true;
        }
        return false;
    }

    /**
     * An empty hand for right-clicking a block to change it (repeater delay, trapdoor...): if the block ever ignored the click, an
     * empty hand places nothing by accident. MISSING = no empty hotbar slot (the caller then keeps the current item).
     */
    Result selectEmpty(MinecraftClient mc, int tick) {
        PlayerInventory inv = mc.player.getInventory();
        if (inv.getMainHandStack().isEmpty()) return tick > lastChangeTick ? Result.READY : Result.CHANGED;
        for (int i = 0; i < 9; i++) {
            if (inv.getStack(i).isEmpty()) {
                InvMoves.select(mc, i);
                lastChangeTick = tick;
                return Result.CHANGED;
            }
        }
        return Result.MISSING;
    }

    /** An empty hotbar slot if there is one, else the selected slot. */
    private static int hotbarSlotToFill(PlayerInventory inv) {
        for (int i = 0; i < 9; i++) if (inv.getStack(i).isEmpty()) return i;
        return inv.selectedSlot;
    }

    int lastChangeTick() {
        return lastChangeTick;
    }
}
