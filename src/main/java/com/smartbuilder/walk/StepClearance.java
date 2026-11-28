package com.smartbuilder.walk;

import java.util.List;

/** Conservative horizontal clearance, including vanilla's automatic ground step. */
public final class StepClearance {
    private StepClearance() { }

    public record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        Box raise(double dy) { return new Box(minX, minY + dy, minZ, maxX, maxY + dy, maxZ); }
        Box sweep(double dx, double dy, double dz) {
            return new Box(minX + Math.min(0, dx), minY + Math.min(0, dy), minZ + Math.min(0, dz),
                maxX + Math.max(0, dx), maxY + Math.max(0, dy), maxZ + Math.max(0, dz));
        }
        boolean intersects(Box b) {
            return minX < b.maxX && maxX > b.minX && minY < b.maxY && maxY > b.minY && minZ < b.maxZ && maxZ > b.minZ;
        }
    }

    /**
     * Yarn 1.21.1 Entity.adjustMovementForCollisions tries obstacle-top heights
     * up to LivingEntity.getStepHeight when grounded. Require a completely
     * clear upward move and raised horizontal sweep; never rely on clipping
     * an unwanted axis, and never turn an airborne correction into a step.
     */
    public static boolean clear(Box body, double dx, double dz, List<Box> obstacles, boolean grounded, double maxStep) {
        Box swept = body.sweep(dx, 0, dz);
        double rise = 0;
        boolean blocked = false;
        for (Box obstacle : obstacles) if (obstacle.intersects(swept)) {
            blocked = true;
            rise = Math.max(rise, obstacle.maxY - body.minY);
        }
        if (!blocked) return true;
        if (!grounded || rise <= 0 || rise > maxStep) return false;
        Box upward = body.sweep(0, rise, 0);
        Box raised = body.raise(rise).sweep(dx, 0, dz);
        for (Box obstacle : obstacles) if (obstacle.intersects(upward) || obstacle.intersects(raised)) return false;
        return true;
    }
}
