package com.smartbuilder.execute.solve;

import com.smartbuilder.planner.Face;

import java.util.Locale;

/**
 * One concrete click: the block that is clicked, the face of it, the exact hit point, the look (Minecraft yaw / pitch in degrees,
 * pitch &gt; 0 = looking down), whether to sneak, and the distance from the eye to the hit point.
 */
public record Click(int cx, int cy, int cz, Face side, double hx, double hy, double hz, float yaw, float pitch, boolean sneak,
                    double distance) {

    public String describe() {
        return String.format(Locale.ROOT, "click %d,%d,%d face %s at %.3f,%.3f,%.3f yaw %.1f pitch %.1f%s (%.2f blocks)",
            cx, cy, cz, side, hx, hy, hz, yaw, pitch, sneak ? " sneaking" : "", distance);
    }
}
