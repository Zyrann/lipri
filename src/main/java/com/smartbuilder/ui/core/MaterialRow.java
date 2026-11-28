package com.smartbuilder.ui.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * One line of the materials grid: an item the build still needs, how many, and where they are. The colour of the tile follows {@link #status()}.
 * No Minecraft imports ({@code icon} is an opaque handle the drawing code turns into an item stack): unit-tested.
 *
 * @param icon       what the drawing code draws (an {@code Item}); opaque here
 * @param name       the item's display name ("Oak Planks")
 * @param needed     how many the rest of the build places
 * @param have       how many are loose in the inventory
 * @param inShulkers how many are inside the shulker boxes carried (the item stacks carry their contents: counted without opening one)
 * @param inChests   how many the marked / nearby containers held when the builder last looked inside
 */
public record MaterialRow(Object icon, String name, int needed, int have, int inShulkers, int inChests) {

    public enum Status {
        /** The loose items in the inventory alone are enough (green). */
        ENOUGH,
        /** Enough only together with a shulker box carried or a chest - a restock trip fetches the rest (yellow). */
        IN_STORAGE,
        /** Not enough anywhere the builder knows (red). */
        MISSING
    }

    public enum Sort {
        MISSING_FIRST("Missing first"), BY_COUNT("Most needed"), BY_NAME("Name");

        public final String label;

        Sort(String label) {
            this.label = label;
        }

        public Sort next() {
            Sort[] v = values();
            return v[(ordinal() + 1) % v.length];
        }
    }

    public Status status() {
        if (have >= needed) return Status.ENOUGH;
        if (have + stored() >= needed) return Status.IN_STORAGE;
        return Status.MISSING;
    }

    /** Inside shulker boxes carried plus inside containers: what the builder can fetch without the owner doing anything. */
    public int stored() {
        return inShulkers + inChests;
    }

    /** What is missing even with every shulker box and chest the builder knows: what the owner still has to go and get. */
    public int missing() {
        return Math.max(0, needed - have - stored());
    }

    /** What the inventory lacks (a shulker box or chest may hold it). */
    public int lacking() {
        return Math.max(0, needed - have);
    }

    /** "shulker boxes", "chests" or "shulker boxes and chests": where the stored items are. */
    public String storedWhere() {
        return inShulkers > 0 && inChests > 0 ? "shulker boxes and chests" : inShulkers > 0 ? "shulker boxes" : "chests";
    }

    /** What the item's tooltip says: the numbers by place, then what that means for the build. The same words on the Dashboard and the Materials tab. */
    public String tooltip() {
        String verdict = switch (status()) {
            case ENOUGH -> "You have enough.";
            case IN_STORAGE -> lacking() + " will be fetched from your " + storedWhere() + " when needed.";
            case MISSING -> "Missing: " + missing() + (stored() > 0 ? " (even with your " + storedWhere() + ")" : "");
        };
        return "Needed: " + needed + "\nIn your inventory: " + have + "\nIn shulker boxes you carry: " + inShulkers + "\nIn marked chests: " + inChests + "\n" + verdict;
    }

    /** Filter by a typed search (any part of the name, upper or lower case) and sort. A blank query keeps everything. */
    public static List<MaterialRow> view(List<MaterialRow> rows, String query, Sort sort) {
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        List<MaterialRow> out = new ArrayList<>();
        for (MaterialRow r : rows) {
            if (q.isEmpty() || r.name().toLowerCase(Locale.ROOT).contains(q)) out.add(r);
        }
        Comparator<MaterialRow> byName = Comparator.comparing(r -> r.name().toLowerCase(Locale.ROOT));
        switch (sort) {
            case MISSING_FIRST -> out.sort(Comparator.comparingInt((MaterialRow r) -> r.status() == Status.MISSING ? 0 : r.status() == Status.IN_STORAGE ? 1 : 2)
                .thenComparingInt(r -> -r.lacking()).thenComparing(byName));
            case BY_COUNT -> out.sort(Comparator.comparingInt((MaterialRow r) -> -r.needed()).thenComparing(byName));
            case BY_NAME -> out.sort(byName);
        }
        return out;
    }
}
