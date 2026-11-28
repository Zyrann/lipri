package com.smartbuilder.walk;

/** How the player gets ONTO a route node from the node before it. */
public enum Move {
    /** Start of the route (where the player is now). */
    START,
    /** Level ground, or a step of at most 0.6 (slab, stair, carpet): plain walking, the game steps up by itself. */
    WALK,
    /** One block up (more than a step): jump. */
    JUMP,
    /** Down by more than a step (at most the planner's drop limit): walk off the edge and fall. */
    DROP
}
