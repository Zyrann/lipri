package com.smartbuilder.compare;

/** How one target block compares with what is really in the world at its position. */
public enum TargetStatus {
    /** The world has exactly the wanted block state. */
    CORRECT,
    /** Nothing there (air) or something the game simply replaces when placing (water, tall grass, snow...). */
    EMPTY,
    /** A different block is there. */
    WRONG_BLOCK,
    /** The right block, but a property differs (facing, half, open, delay ...). */
    WRONG_STATE,
    /**
     * The right block; only properties the game changes by itself differ (powered, lit, connections to neighbours,
     * stair/rail shape...). Not drawn and not counted as wrong, but always reported separately so it is never hidden.
     */
    SETTLING_ONLY,
    /** The chunk is not loaded in the real world, so we cannot tell. */
    UNKNOWN
}
