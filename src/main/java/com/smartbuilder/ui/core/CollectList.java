package com.smartbuilder.ui.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The COLLECT LIST: the items the build is short of, pinned to the HUD so the owner can go and gather them without opening the menu. "Short" here means short
 * everywhere the builder knows ({@link MaterialRow#missing}: not loose in the inventory, not in a shulker box carried, not in a marked / nearby chest) - what the
 * owner still has to go and get; an item that only sits in a chest is the builder's job, not the owner's.
 *
 * <p>Pinning takes a snapshot of those items; the list then follows the live counts (a pick-up, a stack put into a shulker box, a chest filled all show up on
 * the next update), items reaching 0 are ticked off and stay in their place (the list never reshuffles under the eye), an item that becomes missing later joins
 * the end. When every item is ticked the list says so ({@link Event#COMPLETED}, for a toast), stays visible for {@link #HOLD_MILLIS} so the last tick can be seen
 * and then hides itself ({@link Event#HIDE}). Pure logic, no Minecraft imports: unit-tested.
 */
public final class CollectList {
    /** How long a finished list stays on the HUD (so the last tick is seen) before it hides itself. */
    public static final long HOLD_MILLIS = 2500;

    public enum Event {
        NONE,
        /** Every item is ticked off (show the toast now). */
        COMPLETED,
        /** The finished list has been shown long enough: it is unpinned. */
        HIDE
    }

    /** One line of the list. {@code missing} is what is still to collect now; 0 = ticked off. */
    public record Entry(Object icon, String name, int missing) {
        public boolean done() {
            return missing <= 0;
        }
    }

    private boolean pinned;
    /** icon -> last known entry, in pin order. */
    private final LinkedHashMap<Object, Entry> tracked = new LinkedHashMap<>();
    private boolean complete;
    private long completeSince;

    public boolean pinned() {
        return pinned;
    }

    /**
     * Pins the list from the current rows: every row that is missing something. False (and nothing pinned) when nothing is missing - there is nothing to collect.
     * Pinning again while pinned starts the snapshot over (the owner pressed the button again to refresh the list).
     */
    public boolean pin(List<MaterialRow> rows) {
        tracked.clear();
        complete = false;
        for (MaterialRow r : MaterialRow.view(rows, "", MaterialRow.Sort.MISSING_FIRST)) {
            if (r.missing() > 0) tracked.put(r.icon(), new Entry(r.icon(), r.name(), r.missing()));
        }
        pinned = !tracked.isEmpty();
        return pinned;
    }

    public void unpin() {
        pinned = false;
        complete = false;
        tracked.clear();
    }

    /** The button / key: pins when not pinned, unpins when pinned. Returns whether the list is pinned afterwards. */
    public boolean toggle(List<MaterialRow> rows) {
        if (pinned) {
            unpin();
            return false;
        }
        return pin(rows);
    }

    /** Follows the live rows. Call once per tick (or per frame) while pinned; {@code nowMillis} is any steady clock. */
    public Event update(List<MaterialRow> rows, long nowMillis) {
        if (!pinned) return Event.NONE;
        Map<Object, MaterialRow> byIcon = new LinkedHashMap<>();
        for (MaterialRow r : rows) byIcon.put(r.icon(), r);
        // an item that became missing after the pin joins the end of the list
        for (MaterialRow r : MaterialRow.view(rows, "", MaterialRow.Sort.MISSING_FIRST)) {
            if (r.missing() > 0 && !tracked.containsKey(r.icon())) tracked.put(r.icon(), new Entry(r.icon(), r.name(), r.missing()));
        }
        boolean all = !tracked.isEmpty();
        for (Map.Entry<Object, Entry> e : tracked.entrySet()) {
            MaterialRow r = byIcon.get(e.getKey());
            int missing = r == null ? 0 : r.missing(); // an item the build no longer needs is done too
            e.setValue(new Entry(e.getKey(), e.getValue().name(), missing));
            if (missing > 0) all = false;
        }
        if (!all) {
            complete = false;
            return Event.NONE;
        }
        if (!complete) {
            complete = true;
            completeSince = nowMillis;
            return Event.COMPLETED;
        }
        if (nowMillis - completeSince >= HOLD_MILLIS) {
            unpin();
            return Event.HIDE;
        }
        return Event.NONE;
    }

    /** The lines to draw, in the order they were pinned. */
    public List<Entry> entries() {
        return new ArrayList<>(tracked.values());
    }

    /** How many items are still to collect (not ticked off). */
    public int remainingKinds() {
        int n = 0;
        for (Entry e : tracked.values()) if (!e.done()) n++;
        return n;
    }

    /** True while every line is ticked (the finished list is being held on the HUD). */
    public boolean complete() {
        return pinned && complete;
    }
}
