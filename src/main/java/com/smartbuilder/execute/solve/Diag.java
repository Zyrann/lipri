package com.smartbuilder.execute.solve;

import java.util.Locale;

/**
 * Why the click solver found no click: how many (face, point, sneak) candidates each rule threw out. One line for the log when a
 * placement is stuck (LESSONS.md R8: never "no clean click" without the reason).
 */
public final class Diag {
    public int neighbours, notClickable, noShape, facesTried;
    public int backFace, tooFar, lookMismatch, halfMismatch, rayMiss, notSteady, notRobust, denied;
    /** The first ray test that missed, for the message: what the crosshair hit instead. */
    public String firstRayMiss = "";
    /** Every block face the crosshair hit instead of the wanted one, with how many candidates it spoiled (the message shows the top three). */
    public final java.util.Map<String, Integer> rayBlockers = new java.util.LinkedHashMap<>();
    /** The first candidate that failed the placement prediction. */
    public String firstUnrobust = "";

    public boolean any() {
        return neighbours > 0;
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "%d neighbour(s) [%d not clickable, %d without a shape]; candidates thrown out: %d facing away, %d too far, %d wrong look/facing, %d wrong half, "
                + "%d ray hit something else%s, %d not steady, %d game predicts another state%s, %d refused by earlier misses",
            neighbours, notClickable, noShape, backFace, tooFar, lookMismatch, halfMismatch, rayMiss, blockers(),
            notSteady, notRobust, firstUnrobust.isEmpty() ? "" : " (e.g. " + firstUnrobust + ")", denied);
    }

    private String blockers() {
        if (rayBlockers.isEmpty()) return firstRayMiss.isEmpty() ? "" : " (e.g. " + firstRayMiss + ")";
        StringBuilder b = new StringBuilder(" (in the way: ");
        rayBlockers.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(3)
            .forEach(e -> b.append(b.length() > 14 ? ", " : "").append(e.getKey()).append(" x").append(e.getValue()));
        return b.append(')').toString();
    }
}
