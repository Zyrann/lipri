package com.smartbuilder.materials;

import com.smartbuilder.materials.BlockMaterials.ItemNeed;
import com.smartbuilder.schematic.TargetBlock;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.ToIntFunction;

/**
 * The totals for a whole schematic: how many of each item it needs, and which blocks cannot be made from an item.
 * Compare it with what the player carries via {@link #compare}.
 */
public final class MaterialReport {

    /**
     * One row of the needed / have / missing table.
     *
     * @param have        loose items in the inventory
     * @param inShulkers  items inside the shulker boxes carried (counted since 2026-10-03: the item stack carries them)
     * @param inContainers items the marked / nearby containers held when last seen
     */
    public record Line(Item item, int needed, int have, int inShulkers, int inContainers) {
        /** Without containers (what the inventory alone says). */
        public Line(Item item, int needed, int have) {
            this(item, needed, have, 0, 0);
        }

        /** Shulker boxes carried plus containers: everything the builder can fetch on its own. */
        public int inSources() {
            return inShulkers + inContainers;
        }

        /** What is missing even with every shulker box and container the builder knows (Stage 7: "missing everywhere"). */
        public int missing() {
            return Math.max(0, needed - have - inSources());
        }

        /** What the inventory lacks and a shulker box or container holds: fetched by a restock trip. */
        public int toFetch() {
            return Math.max(0, Math.min(needed - have, inSources()));
        }
    }

    /**
     * Blocks that cannot be built from an item, grouped by block and reason.
     *
     * @param example the first position where it occurs (so the player can go and look)
     */
    public record ManualEntry(String blockId, String reason, int count, BlockPos example) {
    }

    private final Map<Item, Integer> needed = new LinkedHashMap<>();
    private final Map<String, ManualEntry> manual = new TreeMap<>();
    private final Map<String, ManualEntry> later = new TreeMap<>();
    private int blocksCounted;
    private BlockPos min, max;

    /** Adds up the needs of every target block. */
    public static MaterialReport build(List<TargetBlock> targets) {
        MaterialReport report = new MaterialReport();
        for (TargetBlock target : targets) {
            report.add(target);
        }
        return report;
    }

    private void add(TargetBlock target) {
        blocksCounted++;
        BlockPos p = target.pos();
        min = min == null ? p : new BlockPos(Math.min(min.getX(), p.getX()), Math.min(min.getY(), p.getY()), Math.min(min.getZ(), p.getZ()));
        max = max == null ? p : new BlockPos(Math.max(max.getX(), p.getX()), Math.max(max.getY(), p.getY()), Math.max(max.getZ(), p.getZ()));
        BlockMaterials materials = MaterialMapper.forState(target.state());
        if (materials.needsManual()) {
            Block block = target.state().getBlock();
            String id = Registries.BLOCK.getId(block).toString();
            String key = id + "|" + materials.manualReason();
            ManualEntry old = manual.get(key);
            manual.put(key, old == null
                ? new ManualEntry(id, materials.manualReason(), 1, target.pos())
                : new ManualEntry(id, old.reason(), old.count() + 1, old.example()));
            return;
        }
        for (ItemNeed need : materials.items()) {
            needed.merge(need.item(), need.count(), Integer::sum);
        }
        if (materials.laterStage() != null) {
            String id = Registries.BLOCK.getId(target.state().getBlock()).toString();
            String key = id + "|" + materials.laterStage();
            ManualEntry old = later.get(key);
            later.put(key, old == null
                ? new ManualEntry(id, materials.laterStage(), 1, target.pos())
                : new ManualEntry(id, old.reason(), old.count() + 1, old.example()));
        }
    }

    /** Blocks that are placed but need a detail SmartBuilder cannot build yet (water in a waterlogged block). */
    public List<ManualEntry> laterStageEntries() {
        return new ArrayList<>(later.values());
    }

    public int laterStageBlockCount() {
        int total = 0;
        for (ManualEntry entry : later.values()) total += entry.count();
        return total;
    }

    public int blocksCounted() {
        return blocksCounted;
    }

    /** Needed item counts, keyed by item. */
    public Map<Item, Integer> needed() {
        var client = net.minecraft.client.MinecraftClient.getInstance();
        Map<Item, Integer> result = new LinkedHashMap<>(WaterSupplyPolicy.carriedRequirements(needed, client == null ? null : client.world, min, max));
        com.smartbuilder.execute.BuildSession.outsideSealMaterials(min, max).forEach((item, count) -> result.merge(item, count, Integer::sum));
        return result;
    }

    public List<ManualEntry> manualEntries() {
        return new ArrayList<>(manual.values());
    }

    public int manualBlockCount() {
        int total = 0;
        for (ManualEntry entry : manual.values()) total += entry.count();
        return total;
    }

    /**
     * Needed vs carried, one line per item. Missing items come first (largest shortfall first), then the rest by name.
     *
     * @param have how many of an item the player carries
     */
    public List<Line> compare(ToIntFunction<Item> have) {
        return compare(have, item -> 0, item -> 0);
    }

    /** Needed vs the one shared count ({@link MaterialStock}): loose, inside shulker boxes carried, inside the marked / nearby containers. */
    public List<Line> compare(MaterialStock.Counts stock) {
        return compare(stock::loose, stock::inShulkers, stock::inContainers);
    }

    public List<Line> compare(MaterialStock.Counts stock, Map<Item, Integer> additional) {
        Map<Item, Integer> requirements = needed();
        additional.forEach((item, count) -> requirements.merge(item, count, Integer::sum));
        return compare(requirements, stock::loose, stock::inShulkers, stock::inContainers);
    }

    /** Needed vs carried vs held by shulker boxes carried vs held by containers. */
    public List<Line> compare(ToIntFunction<Item> have, ToIntFunction<Item> inShulkers, ToIntFunction<Item> inContainers) {
        return compare(needed(), have, inShulkers, inContainers);
    }

    private List<Line> compare(Map<Item, Integer> requirements, ToIntFunction<Item> have,
                               ToIntFunction<Item> inShulkers, ToIntFunction<Item> inContainers) {
        List<Line> lines = new ArrayList<>(requirements.size());
        for (Map.Entry<Item, Integer> entry : requirements.entrySet()) {
            Item item = entry.getKey();
            lines.add(new Line(item, entry.getValue(), have.applyAsInt(item), inShulkers.applyAsInt(item), inContainers.applyAsInt(item)));
        }
        lines.sort(Comparator.comparingInt((Line l) -> -l.missing())
            .thenComparing(l -> Registries.ITEM.getId(l.item()).toString()));
        return lines;
    }
}
