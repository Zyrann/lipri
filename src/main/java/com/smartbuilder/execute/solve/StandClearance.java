package com.smartbuilder.execute.solve;

/** Body clearance for placing blocks and dropping through a mined scaffold cell. */
public final class StandClearance {
    private StandClearance() { }
    public record Point(double x, double z) { }

    /** Stay inside the planner's eye-slack cube while clearing a neighboring wall lip. */
    public static Point nearby(double x, double z, java.util.function.Predicate<Point> clear) {
        double e = com.smartbuilder.planner.PlayerModel.EYE_SLACK;
        double[][] offsets = {{0, 0}, {-e, 0}, {e, 0}, {0, -e}, {0, e}, {-e, -e}, {-e, e}, {e, -e}, {e, e}};
        for (double[] offset : offsets) {
            Point point = new Point(x + offset[0], z + offset[1]);
            if (clear.test(point)) return point;
        }
        return null;
    }

    /** No neighboring block may retain even a sliver of the feet after the supporting block is removed. */
    public static boolean insideCell(double minX, double minZ, double maxX, double maxZ, int x, int z) {
        double margin = 0.01;
        return minX >= x + margin && minZ >= z + margin && maxX <= x + 1 - margin && maxZ <= z + 1 - margin;
    }

    public static Point clear(double x, double z, int floorX, int floorZ, int targetX, int targetZ, double gap) {
        double half = 0.3 + gap;
        if (!(x + half > targetX && x - half < targetX + 1 && z + half > targetZ && z - half < targetZ + 1)) {
            return new Point(x, z);
        }
        double[][] options = {{targetX - half, z}, {targetX + 1 + half, z},
            {x, targetZ - half}, {x, targetZ + 1 + half}};
        Point best = new Point(x, z);
        double bestPush = Double.MAX_VALUE;
        for (double[] option : options) {
            if (option[0] < floorX + 0.05 || option[0] > floorX + 0.95 || option[1] < floorZ + 0.05 || option[1] > floorZ + 0.95) continue;
            double push = Math.abs(option[0] - x) + Math.abs(option[1] - z);
            if (push < bestPush) {
                bestPush = push;
                best = new Point(option[0], option[1]);
            }
        }
        return best;
    }
}
