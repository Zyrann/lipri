package com.smartbuilder.execute;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A repair schedule can run before its future replacement stock exists.
 * This grants permission to attempt recovery; it never changes inventory counts. */
final class RepairMaterials {
    record Event<K>(K item, int count, boolean recovery) {}

    static <K> boolean canRecover(Map<K, Integer> needed, Map<K, Integer> held, List<Event<K>> events) {
        var balance = new HashMap<>(held);
        var consumed = new HashMap<K, Integer>();
        for (var event : events) {
            if (!needed.containsKey(event.item())) continue;
            int count = Math.max(0, event.count());
            int next = balance.getOrDefault(event.item(), 0) + (event.recovery() ? count : -count);
            if (next < 0) return false;
            balance.put(event.item(), next);
            if (!event.recovery()) consumed.merge(event.item(), count, Integer::sum);
        }
        for (var item : needed.entrySet())
            if (balance.getOrDefault(item.getKey(), 0) < item.getValue() - consumed.getOrDefault(item.getKey(), 0)) return false;
        return true;
    }
}
