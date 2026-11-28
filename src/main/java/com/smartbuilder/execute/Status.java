package com.smartbuilder.execute;

/**
 * What an action reports each tick.
 * <ul>
 * <li>RUNNING - busy (turning, sneaking, mining, waiting for the server);</li>
 * <li>DONE - finished (with a short note for the log);</li>
 * <li>WAITING - cannot act from where the player is: the message says what to do ("Go to x y z", "close the screen") and the hint
 *     where to stand (drawn in the world);</li>
 * <li>WALK - the player has to be at the hint first: the walker takes him there by itself (Stage 4), the action is ticked again
 *     once he stands there; the look of the click that comes next (solved from the hint's own posture) may come with it, so the view
 *     turns to it while he glides to a stop;</li>
 * <li>REPLAN - the world or the player is not what the plan expects: pause, re-read the world, plan again;</li>
 * <li>FAIL - stop the build (with a kind: MISSING_ITEM, ANTICHEAT_REJECTED, PLACEMENT_FAILED, WRONG_STATE, JUMP_FAILED,
 *     BREAK_FAILED, UNSUPPORTED).</li>
 * </ul>
 */
record Status(Kind kind, String message, StandHint hint, String failKind, double lookYaw, double lookPitch) {
    enum Kind { RUNNING, DONE, WAITING, WALK, REPLAN, FAIL }

    static final Status RUNNING = new Status(Kind.RUNNING, "", null, null, Double.NaN, Double.NaN);

    static Status done(String note) {
        return new Status(Kind.DONE, note, null, null, Double.NaN, Double.NaN);
    }

    static Status waiting(String message, StandHint hint) {
        return new Status(Kind.WAITING, message, hint, null, Double.NaN, Double.NaN);
    }

    static Status walk(StandHint hint, String why) {
        return new Status(Kind.WALK, why, hint, null, Double.NaN, Double.NaN);
    }

    /** Walk to the hint, and turn the view towards (lookYaw, lookPitch) - the look of the click made from there - on the way. */
    static Status walk(StandHint hint, String why, double lookYaw, double lookPitch) {
        return new Status(Kind.WALK, why, hint, null, lookYaw, lookPitch);
    }

    static Status replan(String reason) {
        return new Status(Kind.REPLAN, reason, null, null, Double.NaN, Double.NaN);
    }

    static Status fail(String kind, String message) {
        return new Status(Kind.FAIL, message, null, kind, Double.NaN, Double.NaN);
    }
}
