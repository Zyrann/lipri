package com.smartbuilder.ui.model;

/**
 * Everything the interface shows about the build, in one plain value: the dashboard, the HUD and the toasts all read this and
 * nothing else, so they can never disagree about what is going on. Built once per tick by {@link UiModel}; no Minecraft imports (unit-tested).
 *
 * @param state       what the build is doing
 * @param name        the schematic's name ("" when none is loaded)
 * @param size        "7 x 16 x 7" ("" when unknown)
 * @param total       blocks the schematic has (after the player's ignore / replace rules)
 * @param done        blocks that are already right in the world
 * @param etaSeconds  seconds left at the measured speed; negative = not known yet
 * @param phase       the phase of the step being worked on, in plain words ("structure", "redstone"...); "" when none
 * @param action      what the builder is doing this moment, in plain words ("Placing Stone Bricks")
 * @param note        why it is paused / stopped / waiting, or the problem it is stuck on (plain words); "" when there is nothing to say
 * @param profile     the movement profile ("Careful")
 * @param problem     true when {@link #note} is a problem the player should look at
 * @param elapsedMs   how long this build has been going (wall clock)
 */
public record BuildView(State state, String name, String size, int total, int done, double etaSeconds, String phase, String action, String note,
                        String profile, boolean problem, long elapsedMs) {

    public enum State {
        /** No Litematica placement is loaded: nothing to build. */
        NONE("No schematic"),
        /** A placement is loaded and no build is running. */
        READY("Ready"),
        PLANNING("Planning"),
        RUNNING("Building"),
        PAUSED("Paused"),
        DONE("Finished"),
        /** The build stopped itself (missing materials, an error). */
        FAILED("Stopped");

        public final String label;

        State(String label) {
            this.label = label;
        }

        /** Is a build in progress (the pause / stop buttons make sense)? */
        public boolean active() {
            return this == PLANNING || this == RUNNING || this == PAUSED;
        }
    }

    public static final BuildView NONE = new BuildView(State.NONE, "", "", 0, 0, -1, "", "", "", "", false, 0);

    /** 0..1; 0 when the schematic is empty. */
    public double fraction() {
        return total <= 0 ? 0 : Math.min(1.0, done / (double) total);
    }

    public boolean loaded() {
        return state != State.NONE;
    }
}
