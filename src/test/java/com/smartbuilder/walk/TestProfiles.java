package com.smartbuilder.walk;

/**
 * The faster movement profiles the shipped code no longer has (the owner kept only the careful one): the unit tests still run the walker,
 * the head and the aim model with them, so the algorithms are proven for a range of speeds and turn rates and not tuned to one set of numbers.
 * The numbers are the ones FAST and NORMAL had in Task B.
 */
final class TestProfiles {
    private TestProfiles() {
    }

    /** Quick turning, one click every 1-2 ticks, sprints on long straight flat runs. */
    static final MovementProfile FAST = new MovementProfile("FAST", 22, 0.08, 0.08, 13, 1, 2, true, 8, 0.11, 1, 1.0, 60,
        0.08, 0.055, 4.0, 440, 6000);

    /** In between. */
    static final MovementProfile NORMAL = new MovementProfile("NORMAL", 16, 0.12, 0.10, 11, 2, 3, true, 12, 0.11, 2, 0.8, 60,
        0.10, 0.065, 4.0, 340, 4500);
}
