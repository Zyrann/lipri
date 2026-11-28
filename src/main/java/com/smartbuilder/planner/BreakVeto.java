package com.smartbuilder.planner;

/**
 * "Do not break the block at {@code target} from the stand {@code stand} (the block the player stands on) again": the executor stood
 * on the planned spot and could not make the click the plan promised (the plan's model of the view was wrong there), so the next plan has
 * to find another spot. Without this the same plan came back every time and the build stopped in a re-plan loop at its very end.
 */
public record BreakVeto(Pos target, Pos stand) {
}
