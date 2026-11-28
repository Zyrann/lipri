package com.smartbuilder.execute.solve;

import com.smartbuilder.planner.PlayerModel;

/**
 * Where the player really is right now: feet position, whether sneaking, and the real eye height (during the switch between
 * standing and sneaking the eye moves over a tick or two, so the current eye is taken from the game, not assumed).
 */
public record Posture(double feetX, double feetY, double feetZ, boolean sneaking, double eyeY) {

    /** The eye with the given sneak state: the real one if that is the current state, else where it would be. */
    public double[] eye(boolean sneak) {
        double y = sneak == sneaking ? eyeY : feetY + (sneak ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND);
        return new double[]{feetX, y, feetZ};
    }

    /** A posture from the feet alone (standing or sneaking with the model eye height): for tests and plans. */
    public static Posture at(double feetX, double feetY, double feetZ, boolean sneaking) {
        return new Posture(feetX, feetY, feetZ, sneaking, feetY + (sneaking ? PlayerModel.EYE_SNEAK : PlayerModel.EYE_STAND));
    }
}
