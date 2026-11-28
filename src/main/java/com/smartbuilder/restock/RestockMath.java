package com.smartbuilder.restock;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;

/**
 * The arithmetic of restocking, with no Minecraft class in it (items are their ids, "minecraft:stone"), so it is unit-tested without a game:
 * what the next steps of the plan need, which whole stacks of an opened container to take so that they fit into the inventory, which containers to visit and
 * in what order, and what is missing everywhere. The in-game side ({@code execute.RestockAction}) only turns these answers into clicks.
 */
public final class RestockMath {
    private RestockMath() {
    }

    /** One item the plan places: its id and how many. */
    public record Need(String item, int count) {
    }

    /**
     * What the plan's steps from {@code from} up to (not including) {@code to} place, summed per item in the order of FIRST USE: the item needed soonest comes
     * first. {@code perStep.get(i)} is what step i places (an empty list for a step that places nothing).
     */
    public static LinkedHashMap<String, Integer> needs(List<List<Need>> perStep, int from, int to) {
        LinkedHashMap<String, Integer> out = new LinkedHashMap<>();
        for (int i = Math.max(0, from); i < Math.min(to, perStep.size()); i++) {
            for (Need n : perStep.get(i)) out.merge(n.item(), n.count(), Integer::sum);
        }
        return out;
    }

    /** What is still lacking after the inventory: item -> count, only the items where something is lacking, in the order of {@code need}. */
    public static LinkedHashMap<String, Integer> lacking(Map<String, Integer> need, Map<String, Integer> inventory) {
        LinkedHashMap<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : need.entrySet()) {
            int missing = e.getValue() - inventory.getOrDefault(e.getKey(), 0);
            if (missing > 0) out.put(e.getKey(), missing);
        }
        return out;
    }

    /** What is lacking even with every source: item -> count (the "missing everywhere" of the materials report). */
    public static LinkedHashMap<String, Integer> missingEverywhere(Map<String, Integer> need, Map<String, Integer> inventory, Map<String, Integer> inSources) {
        LinkedHashMap<String, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : need.entrySet()) {
            int missing = e.getValue() - inventory.getOrDefault(e.getKey(), 0) - inSources.getOrDefault(e.getKey(), 0);
            if (missing > 0) out.put(e.getKey(), missing);
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------ taking from one container

    /** One slot of an opened container: the screen's slot index, what is in it, how many. */
    public record Stack(int slot, String item, int count) {
    }

    /**
     * How much of the inventory is free.
     *
     * @param freeSlots   empty slots (hotbar and main inventory)
     * @param partialRoom item -> how many more of it fit into stacks that exist already (a shift-click fills those first)
     */
    public record Room(int freeSlots, Map<String, Integer> partialRoom) {
    }

    /** Take this whole stack (shift-click slot {@code slot}): {@code count} of {@code item}. */
    public record Pick(int slot, String item, int count) {
    }

    /** The result of {@link #pick}: the stacks to take, what is still wanted after them, and whether something was left because it did not fit. */
    public record Picked(List<Pick> picks, LinkedHashMap<String, Integer> stillWanted, boolean leftForRoom) {
    }

    /**
     * Which stacks of the container to shift-click into the inventory. Whole stacks only (a shift-click moves a whole stack; splitting one needs the cursor, which a
     * hurried player does not do either): visit slots in ascending order until each wanted count is reached, each only if it fits - the stacks that
     * already exist take what they can, the rest needs free slots, and {@code reserveSlots} of those stay free for whatever the build picks up on the way (the
     * drops of its scaffold). The order of an item map never changes which slot is clicked. Taking a stack of 64 for a need of 10 is fine: the rest stays in
     * the inventory for the next blocks.
     */
    public static Picked pick(List<Stack> container, Map<String, Integer> wanted, Room room, int reserveSlots, ToIntFunction<String> stackSize) {
        return pick(container, wanted, room, reserveSlots, stackSize, java.util.Set.of());
    }

    /** Reserve capacity for the next build steps before later materials; actual clicks still ascend by slot. */
    public static Picked pick(List<Stack> container, Map<String, Integer> wanted, Room room, int reserveSlots, ToIntFunction<String> stackSize,
                              java.util.Set<String> neededSoon) {
        int free = Math.max(0, room.freeSlots() - Math.max(0, reserveSlots));
        Map<String, Integer> partial = new HashMap<>(room.partialRoom());
        List<Pick> picks = new ArrayList<>();
        Map<String, Integer> remaining = new java.util.TreeMap<>(wanted);
        List<Stack> slotsInOrder = new ArrayList<>(container);
        long slotsForAll = 0;
        for (var entry : wanted.entrySet()) {
            int rest = Math.max(0, entry.getValue() - partial.getOrDefault(entry.getKey(), 0));
            int size = Math.max(1, stackSize.applyAsInt(entry.getKey()));
            slotsForAll += (rest + (long) size - 1) / size;
        }
        // A partial load must leave later items in storage: filling spare slots with them can strand the next trip.
        boolean upcomingOnly = !neededSoon.isEmpty() && slotsForAll > free;
        if (upcomingOnly) {
            Map<String, Integer> priority = new HashMap<>();
            for (String item : neededSoon) priority.put(item, priority.size());
            slotsInOrder.sort(Comparator.comparingInt((Stack s) -> priority.getOrDefault(s.item(), Integer.MAX_VALUE))
                .thenComparingInt(Stack::slot));
        } else slotsInOrder.sort(Comparator.comparingInt(Stack::slot));
        boolean left = false;
        for (Stack s : slotsInOrder) {
            String item = s.item();
            int need = remaining.getOrDefault(item, 0);
            if (need <= 0 || s.count() <= 0) continue;
            if (upcomingOnly && !neededSoon.contains(item)) {
                left = true;
                continue;
            }
            int size = Math.max(1, stackSize.applyAsInt(item));
            int toPartial = Math.min(s.count(), partial.getOrDefault(item, 0));
            int rest = s.count() - toPartial;
            int slots = rest <= 0 ? 0 : (rest + size - 1) / size;
            if (slots > free) {
                left = true;
                continue;
            }
            partial.put(item, partial.getOrDefault(item, 0) - toPartial + (slots * size - rest));
            free -= slots;
            remaining.put(item, need - s.count());
            picks.add(new Pick(s.slot(), item, s.count()));
        }
        LinkedHashMap<String, Integer> still = new LinkedHashMap<>();
        remaining.forEach((item, need) -> { if (need > 0) still.put(item, need); });
        picks.sort(Comparator.comparingInt(Pick::slot));
        return new Picked(picks, still, left);
    }

    // ------------------------------------------------------------------------------------------------ which containers, in what order

    /**
     * A place to take from.
     *
     * @param id      what the executor knows it by ("world:x,y,z" or "inventory:slot")
     * @param shulker a shulker box carried in the inventory: it is placed, opened, emptied of what is needed and picked up again (no walk to it)
     * @param looked  the builder has seen its contents ({@code seen} is then what it held)
     */
    public record Stop(String id, String label, boolean shulker, double x, double y, double z, boolean looked, Map<String, Integer> seen) {
        public boolean has(Iterable<String> items) {
            for (String i : items) if (seen.getOrDefault(i, 0) > 0) return true;
            return false;
        }
    }

    /**
     * The containers worth a visit for {@code wanted}, in the order to go: carried shulker boxes first (nothing to walk), then the containers by the shortest
     * chain from the player's position (nearest first, each next one nearest to the last). A container whose contents are known and hold none of the wanted items
     * is left out; one never looked into is in (it may hold them).
     */
    public static List<Stop> route(List<Stop> candidates, Iterable<String> wanted, double fromX, double fromY, double fromZ) {
        List<Stop> shulkers = new ArrayList<>(), world = new ArrayList<>();
        for (Stop s : candidates) {
            if (s.looked() && !s.has(wanted)) continue;
            (s.shulker() ? shulkers : world).add(s);
        }
        shulkers.sort(Comparator.comparingInt(RestockMath::inventorySlot).thenComparing(Stop::id));
        Comparator<Stop> tieOrder = Comparator.comparingDouble(Stop::x).thenComparingDouble(Stop::y).thenComparingDouble(Stop::z).thenComparing(Stop::id);
        List<Stop> out = new ArrayList<>(shulkers);
        double cx = fromX, cy = fromY, cz = fromZ;
        while (!world.isEmpty()) {
            Stop best = null;
            double bestD = Double.MAX_VALUE;
            for (Stop s : world) {
                double d = Math.sqrt((s.x() - cx) * (s.x() - cx) + (s.y() - cy) * (s.y() - cy) + (s.z() - cz) * (s.z() - cz));
                if (d < bestD || (Double.compare(d, bestD) == 0 && (best == null || tieOrder.compare(s, best) < 0))) {
                    bestD = d;
                    best = s;
                }
            }
            world.remove(best);
            out.add(best);
            cx = best.x();
            cy = best.y();
            cz = best.z();
        }
        return out;
    }

    private static int inventorySlot(Stop stop) {
        if (stop.id().startsWith("inventory:")) {
            try { return Integer.parseInt(stop.id().substring("inventory:".length())); }
            catch (NumberFormatException ignored) { }
        }
        return Integer.MAX_VALUE;
    }

    // ------------------------------------------------------------------------------------------------ when

    /** How many steps ahead the next trip looks (the setting's default): an item that runs out within this many steps is fetched at the next good moment. */
    public static final int DEFAULT_LOOKAHEAD = 40;

    /** Does anything the next {@code window} steps place run out? The items that do, item -> how many are lacking. */
    public static LinkedHashMap<String, Integer> runsOutSoon(List<List<Need>> perStep, int from, int window, Map<String, Integer> inventory) {
        return lacking(needs(perStep, from, from + window), inventory);
    }
}
