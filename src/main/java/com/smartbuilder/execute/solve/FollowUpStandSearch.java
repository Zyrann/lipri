package com.smartbuilder.execute.solve;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A nearby follow-up search whose native collision/ray checks are spread across ticks. */
public final class FollowUpStandSearch {
    public record Spot(int floorX, int floorY, int floorZ, double x, double z) {}
    public record Found(Spot spot, double feet) {}
    public interface World {
        /** Absolute standing height, or NaN when the floor is unsafe. */
        double feet(int x, int y, int z);
        boolean usable(Spot spot, double feet);
    }
    private record Floor(int x, int y, int z) {}
    private final List<Spot> spots = new ArrayList<>();
    private final Map<Floor, Double> heights = new HashMap<>();
    private int cursor;

    public FollowUpStandSearch(int x, int y, int z, double fromX, double fromY, double fromZ, double reach) {
        this(x, y, z, fromX, fromY, fromZ, reach, null);
    }

    public FollowUpStandSearch(int x, int y, int z, double fromX, double fromY, double fromZ, double reach, Spot preferred) {
        int radius = (int) Math.ceil(reach);
        double[] poses = {.5, .35, .65};
        for (int dy = -5; dy <= 3; dy++) for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
            for (double px : poses) for (double pz : poses) spots.add(new Spot(x + dx, y + dy - 1, z + dz, x + dx + px, z + dz + pz));
        }
        spots.sort(Comparator.comparingDouble(s -> square(s.x() - fromX) + square(s.floorY() + 1 - fromY) + square(s.z() - fromZ)));
        if (preferred != null) spots.addFirst(preferred);
    }

    private static double square(double n) { return n * n; }
    public boolean done() { return cursor == spots.size(); }

    public Found next(World world, int checks, long nanos) {
        long end = System.nanoTime() + nanos;
        int tested = 0, visited = 0;
        while (!done() && tested < checks && (visited == 0 || System.nanoTime() < end)) {
            Spot spot = spots.get(cursor++);
            visited++;
            double feet = heights.computeIfAbsent(new Floor(spot.floorX(), spot.floorY(), spot.floorZ()),
                f -> world.feet(f.x(), f.y(), f.z()));
            if (Double.isNaN(feet)) continue;
            tested++;
            if (world.usable(spot, feet)) return new Found(spot, feet);
        }
        return null;
    }
}
