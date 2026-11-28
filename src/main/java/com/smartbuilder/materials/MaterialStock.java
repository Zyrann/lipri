package com.smartbuilder.materials;

import com.smartbuilder.execute.Restocker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;

import java.util.HashMap;
import java.util.Map;

/**
 * The ONE count of what the owner has to build with (2026-10-03, after the owner found items inside shulker boxes called "missing"): loose items in the
 * inventory, items inside the shulker boxes carried (read from the item stacks' container data: the client knows them, no screen is needed), and what the
 * marked / nearby containers held when the builder last looked inside. The Dashboard's "Short on" table, the Materials tab, the HUDs, {@code /sb materials}
 * and the builder's own start check ({@code BuildSession.missingMaterials}) all read this class, so a number can never differ between them.
 *
 * <p>The sources follow the same rules as the builder's trips ({@link Restocker}): shulker boxes count only while the setting "use-shulkers-in-inventory" is
 * on, containers only the ones the builder may really use (never the schematic's own, never an unmarked trapped chest...).
 */
public final class MaterialStock {
    private MaterialStock() {
    }

    /**
     * @param loose      items in the inventory (36 slots and the off hand), per item
     * @param shulkers   items inside shulker boxes in the inventory, per item
     * @param containers items the marked / nearby containers held when last seen, per item
     */
    public record Counts(Map<Item, Integer> loose, Map<Item, Integer> shulkers, Map<Item, Integer> containers) {
        public static final Counts EMPTY = new Counts(Map.of(), Map.of(), Map.of());

        public int loose(Item item) {
            return loose.getOrDefault(item, 0);
        }

        public int inShulkers(Item item) {
            return shulkers.getOrDefault(item, 0);
        }

        public int inContainers(Item item) {
            return containers.getOrDefault(item, 0);
        }

        /** What the builder can fetch for this item without the owner doing anything: shulkers carried + containers. */
        public int stored(Item item) {
            return inShulkers(item) + inContainers(item);
        }

        /** Everything there is for this item. */
        public int available(Item item) {
            return loose(item) + stored(item);
        }

        /** {@link #available} for every item at once. */
        public Map<Item, Integer> totals() {
            Map<Item, Integer> out = new HashMap<>(loose);
            for (Map.Entry<Item, Integer> e : shulkers.entrySet()) out.merge(e.getKey(), e.getValue(), Integer::sum);
            for (Map.Entry<Item, Integer> e : containers.entrySet()) out.merge(e.getKey(), e.getValue(), Integer::sum);
            return out;
        }
    }

    /** What the player carries and the sources hold, now. {@code restocker} decides which containers count (it is the builder's own rule set). */
    public static Counts read(MinecraftClient mc, Restocker restocker) {
        PlayerEntity player = mc.player;
        if (player == null) return Counts.EMPTY;
        Map<Item, Integer> loose = InventoryCounter.count(player);
        if (restocker == null) return new Counts(loose, Map.of(), Map.of());
        Restocker.Held held = restocker.held();
        return new Counts(loose, held.shulkers(), held.containers());
    }
}
