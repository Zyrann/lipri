package com.smartbuilder.watch;

import com.smartbuilder.planner.Pos;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/** One build's scaffold history, retained across replans. Pickup credits come from server pickup packets, never entity disappearance. */
public final class ScaffoldLedger {
    private final Map<Pos, String> standing = new LinkedHashMap<>();
    private record Drop(Pos pos, String item) { }
    private final Map<Drop, Integer> drops = new LinkedHashMap<>();
    private final Consumer<String> log;
    private long sequence;
    private int picked;

    public ScaffoldLedger(Consumer<String> log) {
        this.log = log;
    }

    public void placed(Pos pos, String item) {
        if (standing.putIfAbsent(pos, item) == null) event("PLACED " + item + " at " + pos);
    }

    public void recovered(Pos pos, String item) {
        if (standing.containsKey(pos)) return;
        Drop drop = new Drop(pos, item);
        drops.computeIfPresent(drop, (key, count) -> count == 1 ? null : count - 1);
        if (standing.putIfAbsent(pos, item) == null) event("RECOVERED standing " + item + " at " + pos);
    }

    public void rejected(Pos pos) {
        String item = standing.remove(pos);
        if (item != null) event("PLACEMENT REJECTED " + item + " at " + pos);
    }

    public void broken(Pos pos) {
        String item = standing.remove(pos);
        if (item == null) return;
        drops.merge(new Drop(pos, item), 1, Integer::sum);
        event("BROKEN " + item + " at " + pos + "; its drop is not credited yet");
    }

    public void picked(String item, int count, double x, double y, double z) {
        if (count <= 0) return;
        picked += count;
        int attributed = 0;
        // Origin attribution is approximate: Yarn ItemEntity.tryMerge moves a source
        // stack into another entity, and drops also roll/fall. Prefer the nearest
        // origin rather than spending a nearby pickup on the oldest distant break.
        // Bone Bottem's recorded merged pickup travelled 2.02 blocks horizontally.
        // The three-block search never credits disappearance or changes stock.
        var candidates = drops.keySet().stream()
            .filter(d -> d.item().equals(item) && distance(d.pos(), x, z) <= 3 && y <= d.pos().y() + 1.5)
            .sorted(java.util.Comparator.comparingDouble(d -> distance(d.pos(), x, z))).toList();
        for (Drop drop : candidates) {
            if (attributed == count) break;
            int taken = Math.min(count - attributed, drops.get(drop));
            int left = drops.get(drop) - taken;
            if (left == 0) drops.remove(drop);
            else drops.put(drop, left);
            attributed += taken;
        }
        event("PICKED UP " + count + " x " + item + " at " + x + "," + y + "," + z
            + "; " + attributed + " matched broken scaffold, " + (count - attributed) + " other material");
    }

    public int pickedCount() { return picked; }
    public int standingCount() { return standing.size(); }
    public int uncreditedDrops() { return drops.values().stream().mapToInt(Integer::intValue).sum(); }

    private static double distance(Pos p, double x, double z) {
        return Math.hypot(p.x() + 0.5 - x, p.z() + 0.5 - z);
    }

    private void event(String message) {
        log.accept("SCAFFOLD LEDGER #" + (++sequence) + " " + message + " | standing " + standing.size() + ", uncredited drops " + uncreditedDrops());
    }
}
