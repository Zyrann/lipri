package com.smartbuilder.execute;

import net.minecraft.block.BlockState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectUtil;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;

import java.util.concurrent.atomic.AtomicReference;

/**
 * How fast a block breaks with a given item, BEFORE the item is in the hand: the vanilla formula of Minecraft 1.21.1 for the player standing on the ground,
 * so a tool (and a scaffold block) can be chosen by the time it takes.
 *
 * <p>Read from {@code PlayerEntity.getBlockBreakingSpeed} and {@code AbstractBlock.calcBlockBreakingDelta}: the tool's speed
 * ({@code ItemStack.getMiningSpeedMultiplier}), plus the player's {@code player.mining_efficiency} attribute when that speed is above 1 (the Efficiency
 * enchantment adds {@code level^2 + 1}; the attribute comes from the item IN THE MAIN HAND, so for another stack it is read from the enchantment's own
 * attribute effect with {@link EnchantmentHelper#applyAttributeModifiers}), Haste, Mining Fatigue, the player's block-break-speed attribute and the
 * water penalty; then {@code / hardness / 30} (or {@code / 100} when the block needs a tool the item is not). Airborne (the /5 penalty) is left out on
 * purpose: the executor only ever mines on the ground, and waits to land.
 *
 * <p>Checked against the game by the self-test (the real {@code calcBlockBreakingDelta} of the stack in hand must equal this value).
 */
final class BreakEstimate {
    private BreakEstimate() {
    }

    /** The Efficiency-like bonus the attribute system would give while {@code tool} is in the main hand. */
    static float efficiency(ItemStack tool) {
        if (tool.isEmpty()) return 0f;
        AtomicReference<Double> sum = new AtomicReference<>(0.0);
        EnchantmentHelper.applyAttributeModifiers(tool, EquipmentSlot.MAINHAND, (attribute, modifier) -> {
            if (attribute.matches(EntityAttributes.PLAYER_MINING_EFFICIENCY) && modifier.operation() == EntityAttributeModifier.Operation.ADD_VALUE) {
                sum.accumulateAndGet(modifier.value(), Double::sum);
            }
        });
        return sum.get().floatValue();
    }

    /** The break delta (progress per tick) of {@code state} at {@code pos} with {@code tool} in hand, on the ground. 0 = cannot be mined. */
    static float delta(ClientPlayerEntity p, ItemStack tool, BlockState state, BlockView world, BlockPos pos) {
        float hardness = state.getHardness(world, pos);
        if (hardness == -1.0f) return 0f;
        float f = tool.isEmpty() ? 1.0f : tool.getMiningSpeedMultiplier(state);
        if (f > 1.0f) f += efficiency(tool);
        if (StatusEffectUtil.hasHaste(p)) f *= 1.0f + (StatusEffectUtil.getHasteAmplifier(p) + 1) * 0.2f;
        if (p.hasStatusEffect(StatusEffects.MINING_FATIGUE)) {
            f *= switch (p.getStatusEffect(StatusEffects.MINING_FATIGUE).getAmplifier()) {
                case 0 -> 0.3f;
                case 1 -> 0.09f;
                case 2 -> 0.0027f;
                default -> 8.1E-4f;
            };
        }
        f *= (float) p.getAttributeValue(EntityAttributes.PLAYER_BLOCK_BREAK_SPEED);
        if (p.isSubmergedIn(FluidTags.WATER)) {
            EntityAttributeInstance submerged = p.getAttributeInstance(EntityAttributes.PLAYER_SUBMERGED_MINING_SPEED);
            if (submerged != null) f *= (float) submerged.getValue();
        }
        boolean harvest = !state.isToolRequired() || (!tool.isEmpty() && tool.isSuitableFor(state));
        return f / hardness / (harvest ? 30 : 100);
    }

    /** What the best item the player carries does to {@code state}: the slot (-1 = the bare hand) and its delta. */
    record Best(int slot, float delta, ItemStack stack) {
        boolean hand() {
            return slot < 0;
        }
    }

    /**
     * The fastest way to break {@code state} with what is in the inventory (hotbar and main inventory). A tool whose remaining durability would fall to
     * {@code reserve} or below is not used; a block that needs a tool is not broken by a hand or by an unsuitable item. Ties keep the lower slot.
     */
    static Best best(ClientPlayerEntity p, BlockState state, BlockView world, BlockPos pos, int reserve) {
        PlayerInventory inv = p.getInventory();
        int slot = -1;
        float best = delta(p, ItemStack.EMPTY, state, world, pos);
        ItemStack bestStack = ItemStack.EMPTY;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getStack(i);
            if (s.isEmpty()) continue;
            if (state.isToolRequired() && !s.isSuitableFor(state)) continue;
            if (s.getMaxDamage() > 0 && s.getMaxDamage() - s.getDamage() <= reserve) continue;
            float d = delta(p, s, state, world, pos);
            if (d > best + 1e-6f) {
                best = d;
                slot = i;
                bestStack = s;
            }
        }
        return new Best(slot, best, bestStack);
    }

    /** Ticks per block of a long run of blocks of this kind, broken one after the other, with the best item carried (the vanilla floor). */
    static int steadyTicks(ClientPlayerEntity p, BlockState state, BlockView world, int reserve) {
        return BreakMath.steadyFloor(best(p, state, world, BlockPos.ORIGIN, reserve).delta());
    }
}
