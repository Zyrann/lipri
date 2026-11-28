package com.smartbuilder.walk;

/**
 * What the walker "presses" for one tick: the movement keys and where to turn the view. The adapter applies these to the real key
 * bindings (exactly what a person pressing keys does) and turns the camera with the turn-speed limit of the profile.
 */
public final class Controls {
    public boolean forward, back, left, right, jump, sprint, sneak;
    /** Yaw to turn towards (degrees, Minecraft convention), NaN = leave the view alone. */
    public double yaw = Double.NaN;
    /** Pitch to turn towards, NaN = leave it. */
    public double pitch = Double.NaN;
    /** What the walker is doing, for the HUD and the log ("walking", "jumping up", "positioning"...). */
    public String note = "";
    /** Why {@link #jump} is set, for the log and the movement trace ("step-up onto -66,-55,214", "stuck handler attempt 1"). */
    public String jumpReason = "";

    public boolean anyMove() {
        return forward || back || left || right;
    }

    @Override
    public String toString() {
        return (forward ? "W" : "") + (left ? "A" : "") + (back ? "S" : "") + (right ? "D" : "") + (jump ? "+jump" : "")
            + (sprint ? "+sprint" : "") + (sneak ? "+sneak" : "") + (Double.isNaN(yaw) ? "" : String.format(java.util.Locale.ROOT, " yaw %.1f", yaw))
            + (note.isEmpty() ? "" : " (" + note + ")");
    }
}
